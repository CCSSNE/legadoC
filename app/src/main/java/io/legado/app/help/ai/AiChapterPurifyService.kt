package io.legado.app.help.ai

import io.legado.app.constant.AppLog
import io.legado.app.data.appDb
import io.legado.app.data.entities.AiChapterPurifyRecord
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.ReplaceRule
import io.legado.app.help.book.BookHelp
import io.legado.app.help.book.ContentProcessor
import io.legado.app.help.tts.AiTtsStoryboardHelper
import io.legado.app.help.tts.AiStoryboardBatchAnalyzer
import io.legado.app.help.tts.TtsCacheStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.security.MessageDigest

data class AiChapterPurifyRunResult(
    val requestedChapters: Int,
    val inspectedChapters: Int,
    val skippedCompleted: Int,
    val skippedUncached: Int,
    val addedRules: Int
)

object AiChapterPurifyService {

    private const val RULE_GROUP = "AI净化"

    suspend fun processCachedRange(
        book: Book,
        startChapterIndex: Int,
        chapterCount: Int = AiChapterPurifyConfig.chapterCount,
        force: Boolean = false,
        triggerSource: String? = null,
        onProgress: suspend (AiChapterPurifyProgress) -> Unit = {}
    ): AiChapterPurifyRunResult {
        require(chapterCount >= AiChapterPurifyConfig.MIN_CHAPTER_COUNT) {
            "章节处理数量必须为正数"
        }
        check(book.getUseReplaceRule()) {
            "AI 章节净化需要先开启净化替换"
        }
        AppLog.putAi(
            "CHAPTER_PURIFY TRIGGER\n" +
                "book=${book.name}\n" +
                "origin=${book.origin}\n" +
                "bookUrl=${book.bookUrl}\n" +
                "startChapter=${startChapterIndex + 1}\n" +
                "requestedChapters=$chapterCount\n" +
                "force=$force\n" +
                "triggerSource=${triggerSource ?: "<none>"}\n" +
                "replaceEnabled=${book.getUseReplaceRule()}\n" +
                "types=typo:${AiChapterPurifyConfig.typoEnabled}," +
                "noise:${AiChapterPurifyConfig.noiseEnabled}," +
                "ad:${AiChapterPurifyConfig.adEnabled}," +
                "dialogue:${AiChapterPurifyConfig.dialogueEnabled}"
        )
        val chapters = appDb.bookChapterDao.getChapterList(
            book.bookUrl,
            startChapterIndex,
            startChapterIndex + chapterCount - 1
        )
        AppLog.putAi("CHAPTER_PURIFY CHAPTERS_FOUND count=${chapters.size}")
        var inspected = 0
        var skippedCompleted = 0
        var skippedUncached = 0
        var addedRules = 0
        // 该章指纹 = 本书缓存原文的 SHA-256（不含任何替换规则、预处理配置或显示层设置）
        val enabledTypes = AiChapterPurifyConfig.enabledTypes()
        // 旧版把 AI 净化结果生成为 ReplaceRule；升级到净化正文层后，清掉历史生成规则，避免规则库膨胀。
        runCatching { appDb.replaceRuleDao.deleteByGroup(RULE_GROUP) }
            .onFailure { AppLog.put("AI净化旧规则清理失败", it) }
        runCatching { ContentProcessor.upReplaceRules() }
            .onFailure { AppLog.put("AI净化旧规则清理后刷新失败", it) }
        chapters.forEach { chapter ->
            currentCoroutineContext().ensureActive()
            val cachedContent = BookHelp.getRawContent(book, chapter)
            if (cachedContent == null) {
                skippedUncached++
                AppLog.putAi(
                    "CHAPTER_PURIFY SKIP_UNCACHED chapter=${chapter.index + 1}"
                )
                return@forEach
            }
            inspected++
            val fingerprint = cachedContent.sha256()
            // force 只作用于本次批次的起始章（用户实际刷新/换源的那一章），
            // 窗口内其它已完成章节仍按「指纹 + 已处理功能覆盖」判定跳过，
            // 避免刷新一章连坐重处理后续章节。
            val chapterForce = force && chapter.index == startChapterIndex
            val existingRecord = appDb.aiChapterPurifyRecordDao.get(book.bookUrl, chapter.index)
            val hasPurifiedLayer = BookHelp.getPurifiedContent(book, chapter) != null
            if (!chapterForce &&
                hasPurifiedLayer &&
                existingRecord?.contentFingerprint == fingerprint &&
                existingRecord.state == AiChapterPurifyRecord.STATE_COMPLETED
            ) {
                skippedCompleted++
                AppLog.putAi(
                    "CHAPTER_PURIFY SKIP_COMPLETED chapter=${chapter.index + 1}\n" +
                        "fingerprint=$fingerprint\n" +
                        "enabledTypes=${enabledTypes.joinToString(",")}\n" +
                        "recordProcessedTypes=${existingRecord.processedTypes}\n" +
                        "recordRuleCount=${existingRecord.ruleCount}"
                )
                return@forEach
            }
            try {
                if (enabledTypes.isEmpty()) {
                    throw AiChapterPurifyException(
                        "请至少启用一种净化类型"
                    )
                }
                val contentProcessor = ContentProcessor.get(book)
                val processedContent = contentProcessor.getContent(
                    book = book,
                    chapter = chapter,
                    content = cachedContent,
                    includeTitle = false,
                    useReplace = false
                )
                val preprocessRules = AiChapterPurifyConfig.preprocessRules
                AppLog.putAi(
                    "CHAPTER_PURIFY PREPROCESS_CONFIG chapter=${chapter.index + 1}\n" +
                        "ruleCount=${preprocessRules.size}\n" +
                        "enabledRuleCount=${preprocessRules.count { it.enabled }}\n" +
                        "rules=${preprocessRules.joinToString(" || ") { rule ->
                            "name=${rule.name},enabled=${rule.enabled},order=${rule.order}," +
                                "scopes=${rule.effectiveScopes().joinToString(",")}," +
                                "pattern=${rule.pattern},replacement=${rule.replacement}"
                        }.ifBlank { "<none>" }}"
                )
                val paragraphs = processedContent.textList.mapIndexedNotNull { index, content ->
                    val normalized = content.trim()
                    normalized.takeIf { it.isNotEmpty() }?.let {
                        val preprocessedByType = AiChapterPurifyConfig.supportedTypes.associateWith { type ->
                            AiChapterPurifyHelper.prepareParagraphForModel(
                                content = it,
                                scope = type,
                                rules = preprocessRules
                            )
                        }
                        val nonBlankTypes = enabledTypes.filter { type ->
                            preprocessedByType.getValue(type).text.isNotBlank()
                        }
                        if (nonBlankTypes.isEmpty()) {
                            AppLog.putAi(
                                "CHAPTER_PURIFY SKIP_PREPROCESSED_EMPTY chapter=${chapter.index + 1}\n" +
                                    "paragraph=${index + 1}\n" +
                                    "sourceChars=${it.length}\n" +
                                    "enabledTypes=${enabledTypes.joinToString(",")}\n" +
                                    "appliedPreprocessRules=${preprocessedByType.values.flatMap { value -> value.appliedRuleNames }.distinct().joinToString(",")}"
                            )
                            null
                        } else {
                            AiChapterPurifyParagraph(
                                id = index + 1,
                                content = it,
                                preprocessedByType = preprocessedByType
                            )
                        }
                    }
                }
                if (paragraphs.isEmpty()) {
                    throw AiChapterPurifyException(
                        "章节没有可处理的内容：第 ${chapter.index + 1} 章没有可用缓存段落"
                    )
                }
                AppLog.putAi(
                    "CHAPTER_PURIFY CHAPTER_PREPARED chapter=${chapter.index + 1}\n" +
                        "fingerprint=$fingerprint\n" +
                        "rawChars=${cachedContent.length}\n" +
                        "processedChars=${processedContent.toString().length}\n" +
                        "paragraphCount=${paragraphs.size}\n" +
                        "paragraphChars=${paragraphs.sumOf { it.content.length }}\n" +
                        "enabledTypes=${enabledTypes.joinToString(",")}\n" +
                        "modelInputChars=${paragraphs.sumOf { paragraph ->
                            enabledTypes.sumOf { type -> paragraph.preprocessedByType.getValue(type).text.length }
                        }}\n" +
                        "preprocessedCharsRemovedAcrossScopes=${paragraphs.sumOf { paragraph ->
                            enabledTypes.sumOf { type ->
                                paragraph.content.length - paragraph.preprocessedByType.getValue(type).text.length
                            }
                        }}\n" +
                        "preprocessRuleCount=${preprocessRules.size}\n" +
                        "preprocessEnabledRuleCount=${preprocessRules.count { it.enabled }}\n" +
                        "appliedPreprocessRules=${paragraphs.flatMap { paragraph ->
                            enabledTypes.flatMap { type -> paragraph.preprocessedByType.getValue(type).appliedRuleNames }
                        }.distinct().joinToString(",")}\n" +
                        "existingRuleCount=${contentProcessor.getContentReplaceRules().size}\n" +
                        "effectiveRuleCount=${processedContent.effectiveReplaceRules?.size ?: 0}\n" +
                        "rulesAppliedBeforeAi=true"
                )
                val purifiedText = AiChapterPurifyHelper.generatePurifiedText(
                    paragraphs = paragraphs,
                    chapterIndex = chapter.index,
                    onProgress = onProgress
                )
                currentCoroutineContext().ensureActive()
                val saved = BookHelp.savePurifiedContent(book, chapter, purifiedText)
                if (!saved) {
                    throw AiChapterPurifyException("净化正文为空，未写入净化层")
                }
                addedRules += 1
                AppLog.putAi(
                    "CHAPTER_PURIFY PURIFIED_TEXT_SAVED chapter=${chapter.index + 1}\n" +
                        "chars=${purifiedText.length}"
                )
                // 正文层变化后：清当前章 TTS 缓存，重新生成分镜并同步角色分析。
                runCatching { TtsCacheStore.deleteChapter(book, chapter) }
                    .onFailure { AppLog.putAi("CHAPTER_PURIFY TTS_CACHE_CLEAR_FAILED chapter=${chapter.index + 1}", it) }
                runCatching {
                    AiStoryboardBatchAnalyzer.analyzeChapterByContent(
                        book = book,
                        chapterIndex = chapter.index,
                        chapterTitle = chapter.title ?: "",
                        content = purifiedText,
                        force = true
                    )
                }.onFailure {
                    AppLog.putAi(
                        "CHAPTER_PURIFY STORYBOARD_REFRESH_FAILED chapter=${chapter.index + 1}",
                        it
                    )
                }
                appDb.aiChapterPurifyRecordDao.insert(
                    AiChapterPurifyRecord(
                        bookUrl = book.bookUrl,
                        chapterIndex = chapter.index,
                        contentFingerprint = fingerprint,
                        ruleCount = 0,
                        processedTypes = enabledTypes.joinToString(",")
                    )
                )
                onProgress(
                    AiChapterPurifyProgress.ChapterPurified(
                        chapterIndex = chapter.index,
                        chars = purifiedText.length
                    )
                )
            } catch (exception: CancellationException) {
                throw exception
            } catch (throwable: Throwable) {
                val failure = AiChapterPurifyException(
                    "第 ${chapter.index + 1} 章处理失败：" +
                        (throwable.message ?: throwable.javaClass.simpleName),
                    throwable
                )
                AppLog.putAi(
                    "CHAPTER_PURIFY CHAPTER_FAILED chapter=${chapter.index + 1}\n" +
                        "fingerprint=$fingerprint",
                    failure
                )
                try {
                    appDb.aiChapterPurifyRecordDao.insert(
                        AiChapterPurifyRecord(
                            bookUrl = book.bookUrl,
                            chapterIndex = chapter.index,
                            contentFingerprint = fingerprint,
                            ruleCount = 0,
                            processedTypes = enabledTypes.joinToString(","),
                            state = AiChapterPurifyRecord.STATE_FAILED,
                            failureMessage = failure.message
                        )
                    )
                } catch (recordFailure: Throwable) {
                    failure.addSuppressed(recordFailure)
                }
                throw failure
            }
        }
        if (addedRules > 0) {
            AppLog.putAi(
                "CHAPTER_PURIFY REPLACEMENT_CACHE_REFRESHED totalAddedRules=$addedRules"
            )
        } else {
            AppLog.putAi("CHAPTER_PURIFY NO_NEW_RULES")
        }
        onProgress(AiChapterPurifyProgress.ReplacementApplied(addedRules))
        AppLog.putAi(
            "CHAPTER_PURIFY COMPLETE\n" +
                "requestedChapters=$chapterCount\n" +
                "inspectedChapters=$inspected\n" +
                "skippedCompleted=$skippedCompleted\n" +
                "skippedUncached=$skippedUncached\n" +
                "addedRules=$addedRules"
        )
        return AiChapterPurifyRunResult(
            requestedChapters = chapterCount,
            inspectedChapters = inspected,
            skippedCompleted = skippedCompleted,
            skippedUncached = skippedUncached,
            addedRules = addedRules
        )
    }

    /**
     * 用户主动编辑/反转章节内容后，内容已由用户认定为最终形态（受控改动）：
     * 无条件把该章记录为「已处理」——指纹更新为当前缓存原文 SHA-256、状态置为
     * COMPLETED、已处理类型并入编辑时启用的全部净化功能，此后任何自动 run 都跳过它，
     * 绝不重跑 AI、绝不为它生成替换规则。
     * 从未处理过或之前处理失败的章节同样生效：编辑即受控，不再被自动处理。
     * 之后若用户再启用新的净化功能，则该章因类型未覆盖而按常规判定自动重处理。
     */
    suspend fun markChapterEdited(book: Book, chapterIndex: Int) {
        if (!book.getUseReplaceRule() || !book.getAiChapterPurifyEnabled()) return
        val chapter = appDb.bookChapterDao.getChapter(book.bookUrl, chapterIndex) ?: return
        val content = BookHelp.getContent(book, chapter) ?: return
        val fingerprint = content.sha256()
        val enabledTypes = AiChapterPurifyConfig.enabledTypes()
        val existing = appDb.aiChapterPurifyRecordDao.get(book.bookUrl, chapterIndex)
        if (existing != null) {
            // 幂等：指纹未变、已 COMPLETED、且已覆盖当前全部启用类型时不重复标记
            if (BookHelp.getPurifiedContent(book, chapter) != null &&
                existing.contentFingerprint == fingerprint &&
                existing.state == AiChapterPurifyRecord.STATE_COMPLETED
            ) {
                return
            }
            val mergedTypes =
                (existing.processedTypes.split(',').map { it.trim() }.filter { it.isNotBlank() } + enabledTypes)
                    .distinct()
                    .joinToString(",")
            appDb.aiChapterPurifyRecordDao.insert(
                existing.copy(
                    contentFingerprint = fingerprint,
                    processedTypes = mergedTypes,
                    state = AiChapterPurifyRecord.STATE_COMPLETED,
                    failureMessage = null
                )
            )
        } else {
            appDb.aiChapterPurifyRecordDao.insert(
                AiChapterPurifyRecord(
                    bookUrl = book.bookUrl,
                    chapterIndex = chapterIndex,
                    contentFingerprint = fingerprint,
                    ruleCount = 0,
                    processedTypes = enabledTypes.joinToString(",")
                )
            )
        }
        AppLog.putAi(
            "CHAPTER_PURIFY MARK_EDITED chapter=${chapterIndex + 1}\n" +
                "fingerprint=$fingerprint\n" +
                "processedTypes=${enabledTypes.joinToString(",")}"
        )
    }

    /**
     * 清除缓存 / 目录更新（全书内容缓存失效）后清空该书的净化记录，
     * 使任何重新出现的章节缓存都按常规判定（无记录 → 处理）重跑。
     */
    fun dropBookRecords(book: Book) {
        appDb.aiChapterPurifyRecordDao.deleteByBookUrl(book.bookUrl)
        AppLog.putAi(
            "CHAPTER_PURIFY DROP_RECORDS book=${book.name}\n" +
                "bookUrl=${book.bookUrl}"
        )
    }

    private fun purifyTypesCovered(record: AiChapterPurifyRecord, enabledTypes: List<String>): Boolean {
        if (enabledTypes.isEmpty()) return true
        val processed = record.processedTypes.split(',')
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .toSet()
        return enabledTypes.all { it in processed }
    }

    private fun insertNewRules(book: Book, rules: List<AiChapterPurifyRule>): Int {
        if (rules.isEmpty()) return 0
        val scope = listOf(book.name, book.origin)
            .filter { it.isNotBlank() }
            .joinToString(";")
        check(scope.isNotBlank()) { "AI 返回的净化规则无效：无法创建规则（缺少书籍作用域）" }
        var nextOrder = appDb.replaceRuleDao.maxOrder + 1
        val newRules = rules.mapNotNull { rule ->
            if (appDb.replaceRuleDao.findLiteralByScopePatternReplacement(scope, rule.old, rule.new) != null) {
                null
            } else {
                ReplaceRule(
                    name = "AI净化 ${rule.type}: ${rule.old.take(40)}",
                    group = RULE_GROUP,
                    pattern = rule.old,
                    replacement = rule.new,
                    scope = scope,
                    scopeTitle = false,
                    scopeContent = true,
                    isEnabled = true,
                    isRegex = false,
                    timeoutMillisecond = 3_000L,
                    order = nextOrder++
                )
            }
        }
        if (newRules.isNotEmpty()) {
            appDb.replaceRuleDao.insert(*newRules.toTypedArray())
        }
        return newRules.size
    }

    private fun formatRules(rules: List<AiChapterPurifyRule>): String {
        return rules.joinToString(" || ") { rule ->
            "id=${rule.id},type=${rule.type},old=${rule.old},new=${rule.new}"
        }.ifBlank { "<none>" }
    }

    private fun String.sha256(): String {
        return MessageDigest.getInstance("SHA-256")
            .digest(toByteArray(Charsets.UTF_8))
            .joinToString("") { byte -> "%02x".format(byte) }
    }
}
