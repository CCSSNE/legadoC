package io.legado.app.help.proxy

import io.legado.app.constant.AppLog
import io.legado.app.help.config.AppConfig
import io.legado.app.help.http.okHttpClient
import io.legado.app.help.tts.ReadAloudDebugLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import splitties.init.appCtx
import java.io.File

/**
 * 内建 mihomo 内核。

 * 内核以 `libmihomo.so` 随包，安装时解压到 nativeLibraryDir —— 这是 Android 10+ 唯一允许
 * 执行可执行文件的目录（app 私有目录会被 SELinux 拒绝 execve）。
 * 启动方式是普通子进程：`libmihomo.so -d <工作目录> -f <配置>`，监听本地 mixed-port。
 */
object MihomoCore {

    private const val BINARY_NAME = "libmihomo.so"
    const val MIXED_PORT = 7890
    private const val CONTROLLER_PORT = 9090

    /**
     * 订阅请求必须伪装成内核自己。
     * 实测机场按 UA 放行：不带 UA 或带 ClashMetaForAndroid 一律 403，clash-verge / mihomo 才 200。
     */
    private const val SUBSCRIPTION_UA = "mihomo/1.19.34"

    @Volatile
    private var process: Process? = null

    val isRunning: Boolean
        get() = process?.isAlive == true

    private fun workDir(): File = File(appCtx.filesDir, "mihomo").apply { mkdirs() }

    fun configFile(): File = File(workDir(), "config.yaml")

    /** 内核运行日志，单独一个文件，便于排查订阅与节点问题。 */
    fun logFile(): File = File(workDir(), "mihomo.log")

    private fun appendLog(line: String) {
        runCatching {
            val file = logFile()
            if (file.length() > 512L * 1024L) {
                val tail = file.readLines(Charsets.UTF_8).takeLast(300)
                file.writeText(tail.joinToString("\n") + "\n", Charsets.UTF_8)
            }
            file.appendText(line + "\n", Charsets.UTF_8)
        }
    }

    private fun binary(): File = File(appCtx.applicationInfo.nativeLibraryDir, BINARY_NAME)

    /**
     * GeoIP 库必须随包提供。
     *
     * 订阅规则里有 GEOIP,CN,DIRECT；内核首次启动会自己去 GitHub 下 geoip.metadb，
     * 国内直连直接被断开（software caused connection abort），随后 fatal 退出。
     * 这里把内置的 metadb 复制到工作目录，内核就不会再联网。
     */
    private fun ensureGeoData() {
        val target = File(workDir(), "geoip.metadb")
        val assetSize = runCatching {
            appCtx.assets.open("mihomo/geoip.metadb").use { it.available().toLong() }
        }.getOrDefault(0L)
        if (target.isFile && assetSize > 0 && target.length() == assetSize) return
        runCatching {
            appCtx.assets.open("mihomo/geoip.metadb").use { input ->
                target.outputStream().use { output -> input.copyTo(output) }
            }
            appendLog("已释放内置 geoip.metadb：" + target.length() + " 字节")
        }.onFailure {
            appendLog("释放 geoip.metadb 失败：" + (it.localizedMessage ?: ""))
            AppLog.put("geoip.metadb 释放失败", it)
        }
    }

    /** 拉订阅并生成配置；返回配置文件。 */
    suspend fun updateConfig(subscriptionUrl: String): Result<File> =
        withContext(Dispatchers.IO) {
            runCatching {
                require(subscriptionUrl.isNotBlank()) { "订阅地址为空" }
                appendLog("[" + System.currentTimeMillis() + "] 拉取订阅 " + subscriptionUrl)
                // 订阅请求单独用短超时的 client：默认 60 秒 callTimeout 会让“更新订阅”看起来没反应
                val downloadClient = okHttpClient.newBuilder()
                    .connectTimeout(10, java.util.concurrent.TimeUnit.SECONDS)
                    .readTimeout(20, java.util.concurrent.TimeUnit.SECONDS)
                    .callTimeout(25, java.util.concurrent.TimeUnit.SECONDS)
                    .build()
                val request = Request.Builder()
                    .url(subscriptionUrl)
                    .header("User-Agent", SUBSCRIPTION_UA)
                    .get()
                    .build()
                val body = downloadClient.newCall(request).execute().use { response ->
                    require(response.isSuccessful) {
                        when (response.code) {
                            401, 403 -> "订阅被拒绝（HTTP " + response.code + "），链接可能已失效，请在机场重新复制订阅"
                            404 -> "订阅地址不存在（HTTP 404）"
                            else -> "订阅下载失败 HTTP " + response.code
                        }
                    }
                    response.body?.string().orEmpty()
                }
                require(body.isNotBlank()) { "订阅内容为空" }
                configFile().writeText(mergeConfig(body), Charsets.UTF_8)
                appendLog("订阅已写入：" + configFile().length() + " 字节")
                ReadAloudDebugLog.add("代理", "订阅已更新：" + configFile().length() + " 字节")
                configFile()
            }.onFailure {
                appendLog("订阅更新失败：" + (it.localizedMessage ?: it.javaClass.simpleName))
                AppLog.put("mihomo 订阅更新失败\n" + it.localizedMessage, it)
            }
        }

    /**
     * 端口与控制端口统一成内置约定值，其余（规则、代理组）原样保留。
     * 先删订阅自带的同名键再追加，避免重复键导致 YAML 解析失败。
     */
    private fun mergeConfig(raw: String): String {
        val dropKeys = setOf(
            "mixed-port", "port", "socks-port", "redir-port", "tproxy-port",
            "external-controller", "external-ui", "allow-lan", "bind-address",
            "mode", "log-level", "ipv6", "secret"
        )
        // 只能删「顶层键」：proxies 里每个节点自己的 port: 443 必须保留，
        // 之前用 trimStart 判断把节点的 port 也删了，mihomo 直接报
        // "proxy 0: has unset fields: port" 退出。
        var dropped = 0
        val kept = raw.lineSequence().filterNot { line ->
            val isTopLevel = line.isNotEmpty() && !line[0].isWhitespace()
            val shouldDrop = isTopLevel && dropKeys.any { line.startsWith(it + ":") }
            if (shouldDrop) dropped++
            shouldDrop
        }.toMutableList()
        appendLog("配置整理：删除顶层键 " + dropped + " 行")
        kept.add("")
        kept.add("# ---- 阅读C 内建内核覆盖项 ----")
        kept.add("mixed-port: " + MIXED_PORT)
        kept.add("allow-lan: false")
        kept.add("bind-address: 127.0.0.1")
        kept.add("mode: rule")
        kept.add("log-level: warning")
        kept.add("ipv6: false")
        kept.add("external-controller: 127.0.0.1:" + CONTROLLER_PORT)
        kept.add("geodata-mode: true")
        kept.add("geo-auto-update: false")
        return kept.joinToString("\n")
    }

    /** 已运行则直接成功，否则启动内核。 */
    @Synchronized
    fun ensureStarted(): Result<Unit> {
        if (isRunning) return Result.success(Unit)
        return start()
    }

    /** 启动内核；已有实例先停掉。 */
    fun start(): Result<Unit> = runCatching {
        val bin = binary()
        require(bin.isFile) { "内核文件缺失：" + bin.absolutePath }
        val config = configFile()
        require(config.isFile && config.length() > 0) { "还没有配置，请先更新订阅" }
        ensureGeoData()
        stop()
        val started = ProcessBuilder(
            bin.absolutePath,
            "-d", workDir().absolutePath,
            "-f", config.absolutePath
        )
            .directory(workDir())
            .redirectErrorStream(true)
            .start()
        process = started
        AppConfig.proxyUrl = "http://127.0.0.1:" + MIXED_PORT
        AppConfig.proxyEnabled = true
        appendLog("内核已启动，端口 " + MIXED_PORT)
        ReadAloudDebugLog.add("代理", "内核已启动，本地端口 " + MIXED_PORT)
        drainOutput(started)
    }.onFailure {
        AppLog.put("mihomo 启动失败\n" + it.localizedMessage, it)
    }

    /** 后台读走内核输出，避免管道写满把子进程卡死。 */
    private fun drainOutput(target: Process) {
        Thread({
            runCatching {
                target.inputStream.bufferedReader().useLines { lines ->
                    lines.forEach { line ->
                        if (line.isNotBlank()) {
                            appendLog(line)
                            ReadAloudDebugLog.add("代理内核", line)
                        }
                    }
                }
            }
        }, "mihomo-log").apply { isDaemon = true }.start()
    }

    fun stop() {
        val running = process ?: return
        runCatching { running.destroy() }
        runCatching { running.waitFor() }
        process = null
        appendLog("内核已停止")
        ReadAloudDebugLog.add("代理", "内核已停止")
    }
}
