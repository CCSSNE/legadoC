package io.legado.app.ui.book.changesource

import io.legado.app.constant.AppLog
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.data.entities.BookSource
import io.legado.app.model.webBook.WebBook
import kotlinx.coroutines.withTimeoutOrNull

/**
 * 关键词校验配置（对齐 Z·阅读 `KeywordCheck(chapterKey=, mustHave=, forbidden=)`）。
 *
 * 作为换源搜索的**过滤条件**生效，不是事后二次校验：
 * 搜索过程中对每个候选书源抓指定章节正文，只显示「找到该章 + 正文含全部必含词 +
 * 不含任何禁词」的书源。设置不保存，关闭换源窗口即失效。
 */
data class KeywordCheckConfig(
    val chapterKey: String,
    val mustHave: List<String>,
    val forbidden: List<String>,
) {
    companion object {
        /** Z·阅读 `gt/g1.C0`：按 `|` 或全角 `｜` 分割并去空白。 */
        fun parseWords(raw: String?): List<String> =
            raw?.split('|', '｜')
                ?.map { it.trim() }
                ?.filter { it.isNotEmpty() }
                .orEmpty()
    }
}

object KeywordVerifier {

    data class FilterResult(
        val passed: Boolean,
        val reason: String,
        val chapterTitle: String? = null,
    )

    /**
     * 在换源搜索流程里判断一个书源是否通过关键词校验。
     * 抓取正文 use `needSave = false`，不污染本地缓存。
     */
    suspend fun filter(
        bookSource: BookSource,
        book: Book,
        config: KeywordCheckConfig,
        timeoutMs: Long = 45_000L,
    ): FilterResult = withTimeoutOrNull(timeoutMs) {
        runCatching {
            val chapters = WebBook.getChapterListAwait(bookSource, book, isFromBookInfo = true)
                .getOrThrow()
            val target = findChapter(chapters, config.chapterKey)
                ?: return@runCatching FilterResult(
                    false,
                    "未找到包含「${config.chapterKey}」的章节，已过滤"
                )
            val content = WebBook.getContentAwait(
                bookSource = bookSource,
                book = book,
                bookChapter = target,
                needSave = false
            )
            val text = content.replace(Regex("\\s+"), "")
            val hitForbidden = config.forbidden.firstOrNull {
                text.contains(it.replace(Regex("\\s+"), ""))
            }
            if (hitForbidden != null) {
                return@runCatching FilterResult(false, "命中禁词：$hitForbidden", target.title)
            }
            val missing = config.mustHave.firstOrNull {
                !text.contains(it.replace(Regex("\\s+"), ""))
            }
            if (missing != null) {
                return@runCatching FilterResult(false, "缺必含词：$missing", target.title)
            }
            FilterResult(true, "通过（${text.length} 字）", target.title)
        }.getOrElse { error ->
            AppLog.put("关键词校验失败：${bookSource.bookSourceName}\n${error.localizedMessage}", error)
            FilterResult(false, "校验失败：${error.localizedMessage ?: "未知错误"}")
        }
    } ?: FilterResult(false, "校验超时")

    fun findChapter(
        chapters: List<BookChapter>,
        chapterKey: String,
    ): BookChapter? {
        val key = chapterKey.replace(Regex("\\s+"), "")
        if (key.isEmpty()) return chapters.firstOrNull()
        // Z·阅读：忽略大小写、包含匹配，跳过卷标题
        return chapters.firstOrNull {
            !it.isVolume && it.title.replace(Regex("\\s+"), "").contains(key, ignoreCase = true)
        }
    }
}
