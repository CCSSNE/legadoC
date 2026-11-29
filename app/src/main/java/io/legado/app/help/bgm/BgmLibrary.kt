package io.legado.app.help.bgm

import io.legado.app.constant.AppLog
import java.io.File

/**
 * 背景音乐库：扫描用户指定的音乐目录。
 *
 * 约定命名 `题材_场景_情绪_序号`（如 `恐怖_地狱_压迫_001.mp3`），
 * 这三个维度会一并送进 AI 提示词，模型不必听音频就能按题材与情绪选曲。
 */
object BgmLibrary {

    data class Entry(
        val file: File,
        /** 不含扩展名的文件名，切曲与 AI 回传都用它 */
        val name: String,
        val theme: String,
        val scene: String,
        val mood: String
    ) {
        val describe: String
            get() = listOf(theme, scene, mood).filter { it.isNotBlank() }.joinToString("/")
    }

    private val AUDIO_EXT = setOf("mp3", "wav", "flac", "m4a", "aac", "ogg", "opus")

    @Volatile
    private var cached: List<Entry>? = null

    fun entries(): List<Entry> {
        cached?.let { return it }
        val list = runCatching {
            BgmPaths.root()
                .walkTopDown()
                .filter { it.isFile && it.extension.lowercase() in AUDIO_EXT }
                .map { parse(it) }
                .sortedBy { it.name }
                .toList()
        }.onFailure { AppLog.put("音乐库扫描失败", it) }.getOrDefault(emptyList())
        cached = list
        return list
    }

    private fun parse(file: File): Entry {
        val bare = file.name.substringBeforeLast('.')
        val parts = bare.split('_')
        return Entry(
            file = file,
            name = bare,
            theme = parts.getOrNull(0).orEmpty(),
            scene = parts.getOrNull(1).orEmpty(),
            mood = parts.getOrNull(2).orEmpty()
        )
    }

    fun names(): List<String> = entries().map { it.name }

    fun findByName(name: String): File? {
        val key = name.trim().substringBeforeLast('.')
        if (key.isEmpty()) return null
        entries().firstOrNull { it.name == key }?.let { return it.file }
        return entries().firstOrNull { it.name.equals(key, true) }?.file
    }

    /** 送进 AI 的候选：文件名 + 题材/场景/情绪。 */
    fun promptCandidates(limit: Int = 400): List<String> =
        entries().take(limit).map { entry ->
            if (entry.describe.isBlank()) entry.name else entry.name + "  [" + entry.describe + "]"
        }

    fun refresh() {
        cached = null
    }
}
