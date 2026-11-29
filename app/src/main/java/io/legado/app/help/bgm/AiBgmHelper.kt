package io.legado.app.help.bgm

import com.google.gson.annotations.SerializedName
import io.legado.app.constant.AppLog
import io.legado.app.help.ai.AiChatService
import io.legado.app.help.ai.AiStoryboardConfig
import io.legado.app.utils.GSON
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import splitties.init.appCtx
import java.io.File
import java.security.MessageDigest

/**
 * AI 配乐编排：
 * 1. 分段编排（优先）：给出「第几段开始换哪首」，播放时随朗读段落切换；
 * 2. 整章一首（兜底）：编排失败时退化成整章一首循环。
 *
 * 结果按「书 + 章」缓存，重复朗读不再请求模型。
 */
object AiBgmHelper {

    data class Timeline(
        @SerializedName("bookUrl") val bookUrl: String = "",
        @SerializedName("chapterIndex") val chapterIndex: Int = -1,
        @SerializedName("cues") val cues: List<BgmCue> = emptyList(),
        @SerializedName("chapterTrack") val chapterTrack: String = "",
        @SerializedName("createdAt") val createdAt: Long = 0L
    ) {
        fun trackFor(segmentIndex: Int): String? =
            cues.filter { it.segmentIndex <= segmentIndex }.maxByOrNull { it.segmentIndex }?.name
    }

    private val cacheDir: File
        get() = File(appCtx.filesDir, "bgmTimeline").apply { mkdirs() }

    fun isAvailable(): Boolean =
        BgmLibrary.entries().isNotEmpty() &&
            runCatching { AiStoryboardConfig.isConfigured() }.getOrDefault(false)

    fun loadCached(bookUrl: String, chapterIndex: Int): Timeline? {
        if (bookUrl.isBlank() || chapterIndex < 0) return null
        val file = cacheFile(bookUrl, chapterIndex)
        if (!file.isFile) return null
        return runCatching {
            GSON.fromJson(file.readText(Charsets.UTF_8), Timeline::class.java)
        }.onFailure { AppLog.put("配乐时间线读取失败", it) }.getOrNull()
            ?.takeIf { it.cues.isNotEmpty() || it.chapterTrack.isNotBlank() }
    }

    fun save(timeline: Timeline) {
        if (timeline.bookUrl.isBlank() || timeline.chapterIndex < 0) return
        runCatching {
            cacheFile(timeline.bookUrl, timeline.chapterIndex).apply {
                parentFile?.mkdirs()
                writeText(GSON.toJson(timeline), Charsets.UTF_8)
            }
        }.onFailure { AppLog.put("配乐时间线写入失败", it) }
    }

    fun clear(bookUrl: String) {
        if (bookUrl.isBlank()) return
        val prefix = bookHash(bookUrl) + "_"
        cacheDir.listFiles()?.filter { it.name.startsWith(prefix) }?.forEach { it.delete() }
    }

    suspend fun generate(
        bookUrl: String,
        chapterIndex: Int,
        segments: List<String>
    ): Timeline = withContext(Dispatchers.IO) {
        require(segments.isNotEmpty()) { "章节内容为空，无法编排配乐" }
        val target = AiStoryboardConfig.requireModelTarget()
        val provider = target.first
        val modelId = target.second
        val candidates = BgmLibrary.promptCandidates()
        require(candidates.isNotEmpty()) { "音乐目录为空，请先把配乐放进去" }

        val cues = runCatching {
            requestCues(provider, modelId, segments, candidates)
        }.onFailure {
            if (it is kotlinx.coroutines.CancellationException) throw it
            AppLog.put("分段配乐编排失败，回退整章一首", it)
        }.getOrDefault(emptyList())

        var chapterTrack = ""
        if (cues.isEmpty()) {
            chapterTrack = runCatching {
                requestChapterTrack(provider, modelId, segments, candidates)
            }.onFailure {
                if (it is kotlinx.coroutines.CancellationException) throw it
                AppLog.put("整章配乐选择失败", it)
            }.getOrDefault("")
        }

        val timeline = Timeline(
            bookUrl = bookUrl,
            chapterIndex = chapterIndex,
            cues = cues,
            chapterTrack = chapterTrack,
            createdAt = System.currentTimeMillis()
        )
        save(timeline)
        timeline
    }

    private suspend fun requestCues(
        provider: io.legado.app.ui.main.ai.AiProviderConfig,
        modelId: String,
        segments: List<String>,
        candidates: List<String>
    ): List<BgmCue> {
        val builder = StringBuilder()
        builder.append("【音乐库】（格式：文件名  [题材/场景/情绪]）\n")
        builder.append(candidates.joinToString("\n"))
        builder.append("\n\n【分段正文】\n")
        segments.forEachIndexed { index, text ->
            builder.append("第").append(index + 1).append("段\n")
            builder.append(text.take(300)).append("\n\n")
        }
        val raw = AiChatService.generateStructuredText(
            provider = provider,
            model = modelId,
            systemPrompt = BgmConfig.promptSegments,
            userContent = builder.toString().trimEnd(),
            temperature = 0.3,
            requestTemplate = AiStoryboardConfig.storyboardRequestTemplate
        )
        if (raw.isBlank()) return emptyList()
        val root = runCatching {
            GSON.fromJson(extractJson(raw), RawCues::class.java)
        }.getOrNull() ?: return emptyList()
        val valid = BgmLibrary.names().toSet()
        return root.bgm.orEmpty().mapNotNull { cue ->
            val p = cue.p ?: return@mapNotNull null
            if (p < 1 || p > segments.size) return@mapNotNull null
            val name = cue.name?.trim().orEmpty()
            if (name !in valid) {
                AppLog.put("丢弃不存在的配乐：" + name)
                return@mapNotNull null
            }
            BgmCue(segmentIndex = p - 1, name = name)
        }.sortedBy { it.segmentIndex }.distinctBy { it.segmentIndex }
    }

    private suspend fun requestChapterTrack(
        provider: io.legado.app.ui.main.ai.AiProviderConfig,
        modelId: String,
        segments: List<String>,
        candidates: List<String>
    ): String {
        val body = segments.joinToString("\n").take(2000)
        val userContent = body + "\n\n---\n\n当前可用音乐：\n" + candidates.joinToString("\n")
        val raw = AiChatService.generateStructuredText(
            provider = provider,
            model = modelId,
            systemPrompt = BgmConfig.promptChapter,
            userContent = userContent,
            temperature = 0.3,
            requestTemplate = AiStoryboardConfig.storyboardRequestTemplate
        )
        val cleaned = raw.trim().removeSurrounding("\"").substringBeforeLast('.').trim()
        val valid = BgmLibrary.names()
        return valid.firstOrNull { it == cleaned }
            ?: valid.firstOrNull { cleaned.isNotBlank() && it.contains(cleaned, true) }.orEmpty()
    }

    private fun extractJson(raw: String): String {
        var text = raw.trim()
        val fence = "```"
        if (text.startsWith(fence)) {
            text = text.removePrefix(fence + "json").removePrefix(fence)
            val close = text.lastIndexOf(fence)
            if (close >= 0) text = text.substring(0, close)
        }
        val start = text.indexOf('{')
        val end = text.lastIndexOf('}')
        return if (start >= 0 && end > start) text.substring(start, end + 1) else text.trim()
    }

    private fun cacheFile(bookUrl: String, chapterIndex: Int): File =
        File(cacheDir, bookHash(bookUrl) + "_" + chapterIndex + ".json")

    private fun bookHash(bookUrl: String): String =
        MessageDigest.getInstance("MD5").digest(bookUrl.toByteArray())
            .joinToString("") { byte -> String.format("%02x", byte) }

    private data class RawCues(val bgm: List<RawCue>? = null)
    private data class RawCue(val p: Int? = null, val name: String? = null)
}
