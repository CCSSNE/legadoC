package io.legado.app.help.tts

import io.legado.app.utils.GSON
import io.legado.app.utils.MD5Utils
import splitties.init.appCtx
import java.io.File

/**
 * 章节分镜缓存：文件存储，key = 书 + 章 + 内容MD5 + 模型。
 * 内容或模型变化自动失效，重读同章零 AI 调用。
 */
object StoryboardCacheStore {

    private const val DIR = "ai_tts_storyboard"

    private fun cacheDirectory(): File = File(appCtx.cacheDir, DIR)

    fun cacheKey(
        bookUrl: String,
        chapterIndex: Int,
        chapterTitle: String,
        contentHash: String,
        providerId: String,
        modelId: String
    ): String {
        // contentHash 不参与 key：同一章从不同入口取到的正文只要有细微差异（标题空白、
        // 分页符、替换规则处理先后），hash 就不同，结果同一章存出好几份缓存。
        // 章节正文本身由「重新生成」按钮按需覆盖，不需要靠 hash 区分。
        @Suppress("UNUSED_PARAMETER")
        val ignoredHash = contentHash
        return MD5Utils.md5Encode(
            listOf(bookUrl, chapterIndex, chapterTitle, providerId, modelId)
                .joinToString("\n")
        )
    }

    fun contentHash(content: String): String = MD5Utils.md5Encode(content)

    fun save(key: String, storyboard: ChapterStoryboard) {
        val dir = cacheDirectory()
        dir.mkdirs()
        val tmp = File(dir, "$key.tmp")
        tmp.writeText(GSON.toJson(storyboard), Charsets.UTF_8)
        val target = File(dir, "$key.json")
        if (target.exists()) target.delete()
        tmp.renameTo(target)
        chapterLookup.clear()
    }

    fun load(key: String): ChapterStoryboard? {
        val file = File(cacheDirectory(), "$key.json")
        if (!file.isFile) return null
        return try {
            val storyboard = GSON.fromJson(file.readText(Charsets.UTF_8), ChapterStoryboard::class.java)
            storyboard?.takeIf { it.cacheVersion == ChapterStoryboard.CACHE_VERSION }
        } catch (e: Exception) {
            null
        }
    }

    fun delete(key: String) {
        chapterLookup.clear()
        File(cacheDirectory(), "$key.json").delete()
    }

    fun list(): List<Pair<String, ChapterStoryboard>> {
        val dir = cacheDirectory()
        if (!dir.isDirectory) return emptyList()
        return dir.listFiles { file -> file.name.endsWith(".json") }
            .orEmpty()
            .mapNotNull { file ->
                val name = file.name.removeSuffix(".json")
                load(name)?.let { name to it }
            }.sortedWith(
                compareBy({ it.second.bookName }, { it.second.chapterIndex })
            )
    }

    private val chapterLookup = HashMap<String, ChapterStoryboard?>()

    /** 按书 + 章节找分镜缓存（不依赖 provider/model/内容 hash，供阅读页角色标注使用）。 */
    @Synchronized
    fun findByChapter(bookUrl: String, chapterIndex: Int, chapterTitle: String): ChapterStoryboard? {
        val key = "$bookUrl|$chapterIndex|$chapterTitle"
        if (chapterLookup.containsKey(key)) return chapterLookup[key]
        val found = list().firstOrNull { (_, storyboard) ->
            storyboard.bookUrl == bookUrl &&
                (storyboard.chapterIndex == chapterIndex || storyboard.chapterTitle == chapterTitle)
        }?.second
        chapterLookup[key] = found
        return found
    }

    fun clear() {
        chapterLookup.clear()
        cacheDirectory().deleteRecursively()
    }

    /** 删除指定书的分镜缓存：缓存 JSON 自带 bookUrl，按其精确匹配，不影响其他书。 */
    fun clearBook(bookUrl: String) {
        chapterLookup.clear()
        list().forEach { (key, storyboard) ->
            if (storyboard.bookUrl == bookUrl) {
                delete(key)
            }
        }
    }
}
