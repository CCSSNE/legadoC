package io.legado.app.help.storage

import android.content.Context
import android.net.Uri
import androidx.core.net.toUri
import androidx.documentfile.provider.DocumentFile
import io.legado.app.constant.AppLog
import io.legado.app.constant.PreferKey
import io.legado.app.data.appDb
import io.legado.app.exception.NoStackTraceException
import io.legado.app.help.AppWebDav
import io.legado.app.help.DirectLinkUpload
import io.legado.app.help.config.AppConfig
import io.legado.app.help.config.LocalConfig
import io.legado.app.help.config.ReadBookConfig
import io.legado.app.help.config.ThemeConfig
import io.legado.app.help.config.ThemePackageManager
import io.legado.app.help.config.NavigationBarIconConfig
import io.legado.app.help.coroutine.Coroutine
import io.legado.app.lib.webdav.ProgressListener
import io.legado.app.model.BookCover
import io.legado.app.utils.FileUtils
import io.legado.app.utils.GSON
import io.legado.app.utils.LogUtils
import io.legado.app.utils.compress.ZipUtils
import io.legado.app.utils.createFolderIfNotExist
import io.legado.app.utils.defaultSharedPreferences
import io.legado.app.utils.externalFiles
import io.legado.app.utils.getFile
import io.legado.app.utils.getSharedPreferences
import io.legado.app.utils.isContentScheme
import io.legado.app.utils.normalizeFileName
import io.legado.app.utils.openOutputStream
import io.legado.app.utils.outputStream
import io.legado.app.utils.writeToOutputStream
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import splitties.init.appCtx
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit
import androidx.core.content.edit
import io.legado.app.model.VideoPlay.VIDEO_PREF_NAME

/**
 * 只保留真正存在于 [dir] 下的条目。
 *
 * 备份目录里的 json 由 [Backup.writeListToJson] 按「列表非空」写出，空表不会落盘；
 * 而 `ZipUtils.zipFile` 已改为 `require` 源文件存在，把不存在的路径交给它会让
 * 一个空表直接中止整次备份。所以打包前必须按实际落盘结果过滤，而不是按清单全量拼路径。
 *
 * 独立成顶层函数（不挂在 `Backup` object 上）以便不依赖 Android 依赖即可覆盖。
 */
internal fun existingZipSources(dir: String, names: Collection<String>): List<String> {
    return names.map { File(dir, it) }.filter { it.exists() }.map { it.absolutePath }
}

/**
 * 备份
 */
object Backup {

    val backupPath: String by lazy {
        appCtx.filesDir.getFile("backup").createFolderIfNotExist().absolutePath
    }
    val zipFilePath = "${appCtx.externalFiles.absolutePath}${File.separator}tmp_backup.zip"

    private const val TAG = "Backup"

    private val mutex = Mutex()

    private val backgroundAssetDirNames = arrayOf(
        "bg",
        "font",
        "covers",
        "readRecordGoalAvatar",
        "illustrations",
        PreferKey.bgImage,
        PreferKey.bgImageN,
        PreferKey.bookInfoBgImage,
        PreferKey.bookInfoBgImageN
    )

    private val backupFileNames by lazy {
        arrayOf(
            "bookshelf.json",
            "bookmark.json",
            "bookIllustration.json",
            "bookGroup.json",
            "bookSource.json",
            "rssSources.json",
            "rssStar.json",
            "replaceRule.json",
            "readRecord.json",
            "readRecordDaily.json",
            "searchHistory.json",
            "sourceSub.json",
            "txtTocRule.json",
            "httpTTS.json",
            "keyboardAssists.json",
            "dictRule.json",
            "servers.json",
            DirectLinkUpload.ruleFileName,
            ReadBookConfig.configFileName,
            ReadBookConfig.shareConfigFileName,
            ThemeConfig.configFileName,
            BookCover.configFileName,
            "config.xml",
            "videoConfig.xml",
            io.legado.app.help.agent.AgentBackup.FILE_NAME
        )
    }

    private fun getNowZipFileName(): String {
        val backupDate = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault())
            .format(Date(System.currentTimeMillis()))
        val deviceName = AppConfig.webDavDeviceName
        return if (deviceName?.isNotBlank() == true) {
            "backup${backupDate}-${deviceName}.zip"
        } else {
            "backup${backupDate}.zip"
        }.normalizeFileName()
    }

    /**
     * 把书架/分组自定义封面指向的本地图片复制进 covers 目录，
     * 恢复时才能按文件名重新映射路径
     */
    private fun prepareCustomCoverBackup() {
        val coversDir = appCtx.externalFiles.getFile("covers").apply {
            createFolderIfNotExist()
        }
        val coverPaths = arrayListOf<String>()
        appDb.bookDao.all.forEach { book ->
            book.customCoverUrl?.let { coverPaths.add(it) }
        }
        appDb.bookGroupDao.all.forEach { group ->
            group.cover?.let { coverPaths.add(it) }
        }
        coverPaths.distinct().forEach { path ->
            if (path.isBlank() ||
                path.startsWith("http", ignoreCase = true) ||
                path.isContentScheme()
            ) {
                return@forEach
            }
            if (!path.contains(File.separator)) return@forEach
            if (path.startsWith(coversDir.absolutePath)) return@forEach
            val source = File(path)
            if (!source.isFile) return@forEach
            val fileName = source.name.takeIf { it.isNotBlank() } ?: return@forEach
            runCatching {
                source.copyTo(File(coversDir, fileName), overwrite = true)
            }.onFailure {
                AppLog.put("备份自定义封面失败 $path\n${it.localizedMessage}", it)
            }
        }
    }

    private fun shouldBackup(): Boolean {
        val lastBackup = LocalConfig.lastBackup
        return lastBackup + TimeUnit.DAYS.toMillis(1) < System.currentTimeMillis()
    }

    fun autoBack(context: Context) {
        if (shouldBackup()) {
            Coroutine.async {
                mutex.withLock {
                    if (shouldBackup()) {
                        val backupZipFileName = getNowZipFileName()
                        if (!AppWebDav.hasBackUp(backupZipFileName)) {
                            backup(context, AppConfig.backupPath)
                        } else {
                            LocalConfig.lastBackup = System.currentTimeMillis()
                        }
                    }
                }
            }.onError {
                AppLog.put("自动备份失败\n${it.localizedMessage}")
            }
        }
    }

    suspend fun backupLocked(
        context: Context,
        path: String?,
        onWebDavUploadProgress: ProgressListener? = null,
        targets: Set<String>? = null
    ) {
        mutex.withLock {
            withContext(IO) {
                backup(context, path, onWebDavUploadProgress, targets)
            }
        }
    }

    private suspend fun backup(
        context: Context,
        path: String?,
        onWebDavUploadProgress: ProgressListener? = null,
        targets: Set<String>? = null
    ) {
        LogUtils.d(TAG, "开始备份 path:$path")
        LocalConfig.lastBackup = System.currentTimeMillis()
        val aes = BackupAES()
        FileUtils.delete(backupPath)
        writeListToJson(appDb.bookDao.all, "bookshelf.json", backupPath)
        if (targets.shouldBackupTarget(io.legado.app.help.agent.AgentBackup.FILE_NAME)) {
            io.legado.app.help.agent.AgentBackup.write(File(backupPath, io.legado.app.help.agent.AgentBackup.FILE_NAME))
        }
        writeListToJson(appDb.bookmarkDao.all, "bookmark.json", backupPath)
        writeListToJson(appDb.bookIllustrationDao.all, "bookIllustration.json", backupPath)
        writeListToJson(appDb.bookGroupDao.all, "bookGroup.json", backupPath)
        val bookSourcesForBackup = appDb.bookSourceDao.all.also {
            io.legado.app.help.http.ProxyPolicy.fillExportProxy(it)
        }
        writeListToJson(bookSourcesForBackup, "bookSource.json", backupPath)
        writeListToJson(appDb.rssSourceDao.all, "rssSources.json", backupPath)
        writeListToJson(appDb.rssStarDao.all, "rssStar.json", backupPath)
        writeListToJson(appDb.replaceRuleDao.all, "replaceRule.json", backupPath)
        writeListToJson(appDb.readRecordDao.all, "readRecord.json", backupPath)
        writeListToJson(appDb.readRecordDailyDao.allDesc, "readRecordDaily.json", backupPath)
        writeListToJson(appDb.searchKeywordDao.all, "searchHistory.json", backupPath)
        writeListToJson(appDb.ruleSubDao.all, "sourceSub.json", backupPath)
        writeListToJson(appDb.txtTocRuleDao.all, "txtTocRule.json", backupPath)
        writeListToJson(appDb.httpTTSDao.all, "httpTTS.json", backupPath)
        writeListToJson(appDb.keyboardAssistsDao.all, "keyboardAssists.json", backupPath)
        writeListToJson(appDb.dictRuleDao.all, "dictRule.json", backupPath)
        GSON.toJson(appDb.serverDao.all).let { json ->
            // 加密失败必须中止备份：静默退明文会把 Web 服务配置以明文写进备份包
            val encrypted = aes.runCatching {
                encryptBase64(json)
            }.getOrElse {
                throw IllegalStateException("Web服务配置加密失败", it)
            }
            FileUtils.createFileIfNotExist(backupPath + File.separator + "servers.json")
                .writeText(encrypted)
        }
        currentCoroutineContext().ensureActive()
        GSON.toJson(ReadBookConfig.configList.toList()).let {
            FileUtils.createFileIfNotExist(backupPath + File.separator + ReadBookConfig.configFileName)
                .writeText(it)
        }
        GSON.toJson(ReadBookConfig.shareConfig).let {
            FileUtils.createFileIfNotExist(backupPath + File.separator + ReadBookConfig.shareConfigFileName)
                .writeText(it)
        }
        GSON.toJson(ThemeConfig.configList.toList()).let {
            FileUtils.createFileIfNotExist(backupPath + File.separator + ThemeConfig.configFileName)
                .writeText(it)
        }
        DirectLinkUpload.getConfig()?.let {
            FileUtils.createFileIfNotExist(backupPath + File.separator + DirectLinkUpload.ruleFileName)
                .writeText(GSON.toJson(it))
        }
        BookCover.getConfig()?.let {
            FileUtils.createFileIfNotExist(backupPath + File.separator + BookCover.configFileName)
                .writeText(GSON.toJson(it))
        }
        currentCoroutineContext().ensureActive()
        appCtx.getSharedPreferences(backupPath, "config")?.let { sp ->
            val edit = sp.edit()
            appCtx.defaultSharedPreferences.all.forEach { (key, value) ->
                if (BackupConfig.keyIsNotIgnore(key)) {
                    when (key) {
                        PreferKey.webDavPassword -> {
                            // 加密失败必须中止备份：静默退明文等于把 WebDAV 密码明文落盘
                            val encrypted = aes.runCatching {
                                encryptBase64(value.toString())
                            }.getOrElse {
                                throw IllegalStateException("WebDAV密码加密失败", it)
                            }
                            edit.putString(key, encrypted)
                        }

                        else -> when (value) {
                            is Int -> edit.putInt(key, value)
                            is Boolean -> edit.putBoolean(key, value)
                            is Long -> edit.putLong(key, value)
                            is Float -> edit.putFloat(key, value)
                            is String -> edit.putString(key, value)
                        }
                    }
                }
            }
            edit.commit()
        }
        currentCoroutineContext().ensureActive()
        appCtx.getSharedPreferences(backupPath, "videoConfig")?.let { sp ->
            sp.edit(commit = true) {
                appCtx.getSharedPreferences(VIDEO_PREF_NAME, Context.MODE_PRIVATE).all.forEach { (key, value) ->
                    when (value) {
                        is Int -> putInt(key, value)
                        is Boolean -> putBoolean(key, value)
                        is Long -> putLong(key, value)
                        is Float -> putFloat(key, value)
                        is String -> putString(key, value)
                    }
                }
            }
        }
        currentCoroutineContext().ensureActive()
        val zipFileName = getNowZipFileName()
        val paths = existingZipSources(
            backupPath,
            backupFileNames.filter { targets.shouldBackupTarget(it) }
        ).toMutableList()
        // 先落盘 covers 再做存在性过滤：covers 属于 backgroundAssetDirNames，
        // 目录若在过滤之后才创建就会漏出打包清单
        if (targets.shouldBackupTarget("covers")) {
            prepareCustomCoverBackup()
        }
        backgroundAssetDirNames.forEach { dirName ->
            if (targets.shouldBackupTarget(dirName)) {
                val dir = appCtx.externalFiles.getFile(dirName)
                // 同上：从未配置过背景/字体/封面时这些目录不存在，不是错误，跳过即可
                if (dir.exists()) paths.add(dir.absolutePath)
            }
        }
        if (targets.shouldBackupTarget(BackupThemePackageDedupe.themePackagesDirName)) {
            BackupThemePackageDedupe.prepareBackupThemePackages(
                sourceRoot = ThemePackageManager.rootDir,
                backupRoot = File(backupPath)
            )?.let {
                paths.add(it.absolutePath)
                // manifest 仅在存在重复字体时才写出（见 prepareBackupThemePackages），
                // 无重复字体时该文件不存在，不能强加进 zip
                val manifest = File(backupPath, BackupThemePackageDedupe.manifestFileName)
                if (manifest.exists()) paths.add(manifest.absolutePath)
            }
        }
        if (targets.shouldBackupTarget(NavigationBarIconConfig.rootDir.name)) {
            // rootDir 未预建目录，用户从未自定义导航栏图标时并不存在
            val iconDir = NavigationBarIconConfig.rootDir
            if (iconDir.exists()) paths.add(iconDir.absolutePath)
        }
        FileUtils.delete(zipFilePath)
        FileUtils.delete(zipFilePath.replace("tmp_", ""))
        val backupFileName = if (AppConfig.onlyLatestBackup) {
            "backup.zip"
        } else {
            zipFileName
        }
        if (ZipUtils.zipFiles(paths, zipFilePath)) {
            when {
                path.isNullOrBlank() -> {
                    copyBackup(context.getExternalFilesDir(null)!!, backupFileName)
                }

                path.isContentScheme() -> {
                    copyBackup(context, path.toUri(), backupFileName)
                }

                else -> {
                    copyBackup(File(path), backupFileName)
                }
            }
            try {
                AppWebDav.backUpWebDav(zipFileName, onWebDavUploadProgress)
            } catch (e: Exception) {
                AppLog.put("上传备份至webdav失败\n$e", e)
                if (onWebDavUploadProgress != null) {
                    throw e
                }
            }
        }
        FileUtils.delete(backupPath)
        FileUtils.delete(zipFilePath)
        currentCoroutineContext().ensureActive()
        ReadBookConfig.getAllPicBgStr().map {
            if (it.contains(File.separator)) {
                File(it)
            } else {
                appCtx.externalFiles.getFile("bg", it)
            }
        }.let {
            AppWebDav.upBgs(it.toTypedArray())
        }
    }

    private fun Set<String>?.shouldBackupTarget(target: String): Boolean {
        return this == null || contains(target)
    }

    private suspend fun writeListToJson(list: List<Any>, fileName: String, path: String) {
        currentCoroutineContext().ensureActive()
        withContext(IO) {
            if (list.isNotEmpty()) {
                LogUtils.d(TAG, "阅读备份 $fileName 列表大小 ${list.size}")
                val file = FileUtils.createFileIfNotExist(path + File.separator + fileName)
                file.outputStream().buffered().use {
                    GSON.writeToOutputStream(it, list)
                }
                LogUtils.d(TAG, "阅读备份 $fileName 写入大小 ${file.length()}")
            } else {
                LogUtils.d(TAG, "阅读备份 $fileName 列表为空")
            }
        }
    }

    @Throws(Exception::class)
    @Suppress("SameParameterValue")
    private fun copyBackup(context: Context, uri: Uri, fileName: String) {
        val treeDoc = DocumentFile.fromTreeUri(context, uri)!!
        treeDoc.findFile(fileName)?.delete()
        val fileDoc = treeDoc.createFile("", fileName)
            ?: throw NoStackTraceException("创建文件失败")
        val outputS = fileDoc.openOutputStream()
            ?: throw NoStackTraceException("打开OutputStream失败")
        outputS.use {
            FileInputStream(zipFilePath).use { inputS ->
                inputS.copyTo(outputS)
            }
        }
    }

    @Throws(Exception::class)
    @Suppress("SameParameterValue")
    private fun copyBackup(rootFile: File, fileName: String) {
        FileInputStream(File(zipFilePath)).use { inputS ->
            val file = FileUtils.createFileIfNotExist(rootFile, fileName)
            FileOutputStream(file).use { outputS ->
                inputS.copyTo(outputS)
            }
        }
    }

    fun clearCache() {
        FileUtils.delete(backupPath)
        FileUtils.delete(zipFilePath)
    }
}
