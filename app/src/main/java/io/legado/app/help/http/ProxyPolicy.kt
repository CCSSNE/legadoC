package io.legado.app.help.http

import io.legado.app.constant.AppLog
import io.legado.app.help.config.AppConfig
import io.legado.app.help.proxy.MihomoCore
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.Socket
import java.net.URI

/**
 * 代理策略：默认全部直连，只有白名单命中的地址才走代理。

 * 白名单一行一条：
 *   example.com      → 匹配 example.com 及其所有子域
 *   https://a.com/x  → 按整串前缀匹配
 * 空行与 # 开头的行会被忽略。
 */
object ProxyPolicy {

    data class Endpoint(val proxy: Proxy, val host: String, val port: Int)

    private val endpointCache = arrayOfNulls<Endpoint>(1)

    /** 只有「启用内建内核」才算开启代理；不再单独提供代理开关与地址。 */
    fun enabled(): Boolean = AppConfig.mihomoEnabled

    fun whitelist(): List<String> = AppConfig.proxyWhitelist
        .lineSequence()
        .map { it.trim() }
        .filter { it.isNotEmpty() && !it.startsWith("#") }
        .toList()

    /** 该 URL 是否应该走代理：开关打开 + 白名单命中。 */
    fun shouldProxy(url: String?): Boolean {
        if (!enabled() || url.isNullOrBlank()) return false
        val list = whitelist()
        if (list.isEmpty()) return false
        val lowerUrl = url.lowercase()
        val host = runCatching { URI(url).host?.lowercase() }.getOrNull()
        return list.any { entry ->
            val rule = entry.lowercase()
            if (rule.contains("://")) {
                lowerUrl.startsWith(rule)
            } else {
                val bare = rule.removePrefix("*.").trimStart('.')
                host != null && (host == bare || host.endsWith("." + bare))
            }
        }
    }

    /**
     * 该书源是否需要走代理。
     *
     * 判定来源（任一命中即可）：
     * 1. 导入/导出的 useProxy 字段为 true；
     * 2. 书源 URL 主机在全局代理白名单里（编辑页勾选状态）；
     * 3. 书源分组或注释带「需代理」标记（排除「无需代理」）。
     *
     * 检验、搜索、发现、目录、正文都按这个判定走代理，
     * 避免只按目标 URL 白名单匹配时，跨主机/重定向的请求又退回直连。
     */
    fun sourceNeedsProxy(source: io.legado.app.data.entities.BookSource?): Boolean {
        if (source == null) return false
        if (source.useProxy == true) return true
        if (isHostRule(hostOf(source.bookSourceUrl))) return true
        val groups = source.bookSourceGroup.orEmpty().split(',').map { it.trim() }
        if (groups.any { it.contains("需代理") && !it.contains("无需代理") }) return true
        val comment = source.bookSourceComment.orEmpty()
        return Regex("(?<!无)需代理").containsMatchIn(comment)
    }

    @Volatile
    private var proxyStarting = false

    /**
     * 需要代理时确保内建内核已经启动，并等本地 mixed-port 真正可连。
     * 导入书源/勾选“使用代理”只会改 mihomoEnabled 这个偏好，不会自动拉起内核；
     * 如果本次启动时内核没开，这里负责补上，避免请求打到未监听的 127.0.0.1:7890。
     */
    fun ensureReadyForProxy(): Boolean {
        val config = MihomoCore.configFile()
        if (!config.isFile || config.length() == 0L) {
            return false
        }
        if (!AppConfig.mihomoEnabled) {
            AppConfig.mihomoEnabled = true
        }
        if (MihomoCore.isRunning) {
            if (!isProxyPortOpen() && !waitForProxyPort(3000)) return false
            return true
        }
        val result = MihomoCore.ensureStarted()
        if (result.isFailure) {
            AppLog.put("mihomo 启动失败\n" + result.exceptionOrNull()?.localizedMessage, result.exceptionOrNull())
            return false
        }
        return waitForProxyPort(5000) || MihomoCore.isRunning
    }

    /** 后台准备内核，供 setHostRule 调用，避免在 UI 线程启动内核阻塞。 */
    private fun startProxyAsync() {
        if (MihomoCore.isRunning || proxyStarting) return
        val config = MihomoCore.configFile()
        if (!config.isFile || config.length() == 0L) return
        proxyStarting = true
        Thread {
            try {
                ensureReadyForProxy()
            } finally {
                proxyStarting = false
            }
        }.apply {
            isDaemon = true
            name = "mihomo-ensure"
        }.start()
    }

    private fun isProxyPortOpen(): Boolean {
        return runCatching {
            Socket().use { socket ->
                socket.connect(InetSocketAddress(BUILT_IN_HOST, BUILT_IN_PORT), 300)
                true
            }
        }.getOrDefault(false)
    }

    private fun waitForProxyPort(timeoutMs: Long): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (isProxyPortOpen()) return true
            runCatching { Thread.sleep(100) }
        }
        return isProxyPortOpen()
    }

    /** 从 URL 取主机名（不带 scheme 时按 http 补全）。 */
    fun hostOf(url: String?): String? {
        if (url.isNullOrBlank()) return null
        return runCatching { URI(url).host }.getOrNull()?.takeIf { it.isNotBlank() }
            ?: runCatching { URI("http://$url").host }.getOrNull()?.takeIf { it.isNotBlank() }
    }

    /** 该主机是否已在白名单里（按 host 精确比较，忽略 *. 前缀）。 */
    fun isHostRule(host: String?): Boolean {
        val target = host?.lowercase() ?: return false
        return whitelist().any { it.removePrefix("*.").lowercase() == target }
    }

    /** 把主机加入/移出白名单；加入时顺带打开代理总开关。 */
    fun setHostRule(host: String?, enable: Boolean) {
        val target = host?.trim() ?: return
        if (target.isEmpty()) return
        val rules = whitelist()
            .filterNot { it.removePrefix("*.").equals(target, ignoreCase = true) }
            .toMutableList()
        if (enable) {
            rules.add(target)
            AppConfig.mihomoEnabled = true
            startProxyAsync()
        }
        AppConfig.proxyWhitelist = rules.joinToString("\n")
    }

    /** 按书源 URL 的主机把导出用的 useProxy 状态回填到书源对象上。 */
    fun fillExportProxy(source: io.legado.app.data.entities.BookSource) {
        source.useProxy = isHostRule(hostOf(source.bookSourceUrl))
    }

    fun fillExportProxy(sources: List<io.legado.app.data.entities.BookSource>) {
        sources.forEach { fillExportProxy(it) }
    }

    /**
     * 导入后应用书源携带的代理状态：useProxy=true 加入白名单，false 移出白名单，
     * null（旧版 JSON 未携带）保持现状不动。
     */
    fun applyImportedProxy(source: io.legado.app.data.entities.BookSource) {
        val flag = source.useProxy ?: return
        setHostRule(hostOf(source.bookSourceUrl), flag)
    }

    /** 解析代理地址，支持 http://host:port、socks5://host:port、http://user@pass@host:port */
    /** 端点固定为内建内核的本地 mixed-port，用户无需也不能改。 */
    fun endpoint(): Endpoint? {
        if (!enabled()) return null
        endpointCache[0]?.let { return it }
        val endpoint = Endpoint(
            Proxy(Proxy.Type.HTTP, InetSocketAddress(BUILT_IN_HOST, BUILT_IN_PORT)),
            BUILT_IN_HOST,
            BUILT_IN_PORT
        )
        endpointCache[0] = endpoint
        return endpoint
    }

    const val BUILT_IN_HOST = "127.0.0.1"
    const val BUILT_IN_PORT = 7890
}
