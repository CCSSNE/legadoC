package io.legado.app.help.bgm

import android.net.Uri
import android.os.Environment
import android.provider.DocumentsContract
import io.legado.app.constant.AppLog
import io.legado.app.utils.getPrefString
import splitties.init.appCtx
import java.io.File

/**
 * 音乐目录解析。
 *
 * 优先使用用户在设置里通过系统文件夹选择器选定的目录（SAF tree uri），
 * 解析成真实路径后按普通文件读写；解析不出或不可写时回退到 Download/yuedu/music。
 */
object BgmPaths {

    const val PREF_TREE_URI = "aloudBgmTreeUri"
    const val PREF_DIR_PATH = "aloudBgmDirPath"
    const val DEFAULT_RELATIVE = "Download/yuedu/music"

    private const val PROBE_NAME = ".write_probe"

    @Volatile
    private var resolved: File? = null

    fun root(): File {
        resolved?.let { return it }
        val candidates = buildList {
            treePath()?.let { add(it) }
            val custom = appCtx.getPrefString(PREF_DIR_PATH).orEmpty().trim()
            if (custom.isNotBlank()) add(File(custom))
            add(File(Environment.getExternalStorageDirectory(), DEFAULT_RELATIVE))
        }
        var picked = candidates.last()
        for (dir in candidates) {
            if (writable(dir)) {
                picked = dir
                break
            }
        }
        picked.mkdirs()
        resolved = picked
        return picked
    }

    fun status(): Pair<String, Boolean> {
        val dir = root()
        return dir.absolutePath to writable(dir)
    }

    fun invalidate() {
        resolved = null
    }

    fun treePath(): File? = treeUriToPath(appCtx.getPrefString(PREF_TREE_URI).orEmpty())

    /** SAF tree uri 还原真实路径：primary 映射主存储，其他卷映射 /storage/<卷>。 */
    fun treeUriToPath(raw: String): File? {
        if (raw.isBlank()) return null
        return runCatching {
            val docId = DocumentsContract.getTreeDocumentId(Uri.parse(raw))
            val parts = docId.split(":")
            val volume = parts.getOrNull(0).orEmpty()
            val relative = parts.getOrNull(1).orEmpty()
            val base = when {
                volume.equals("primary", true) -> Environment.getExternalStorageDirectory()
                volume.isBlank() -> return null
                else -> File("/storage", volume)
            }
            File(base, relative)
        }.onFailure { AppLog.put("音乐目录解析失败", it) }.getOrNull()
    }

    fun writable(dir: File): Boolean = runCatching {
        dir.mkdirs()
        if (!dir.isDirectory) return@runCatching false
        val probe = File(dir, PROBE_NAME)
        probe.writeText("1")
        probe.delete()
        true
    }.getOrDefault(false)
}
