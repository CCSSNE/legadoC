package io.legado.app.help.ai

import io.legado.app.constant.PreferKey
import io.legado.app.help.config.AppConfig
import io.legado.app.ui.main.ai.AiModelConfig
import io.legado.app.ui.main.ai.AiProviderConfig
import io.legado.app.utils.GSON
import io.legado.app.utils.fromJsonArray
import io.legado.app.utils.getPrefBoolean
import io.legado.app.utils.getPrefInt
import io.legado.app.utils.getPrefString
import io.legado.app.utils.putPrefBoolean
import io.legado.app.utils.putPrefInt
import io.legado.app.utils.putPrefString
import splitties.init.appCtx

data class AiChapterPurifyModelTarget(
    val provider: AiProviderConfig,
    val modelId: String
)

object AiChapterPurifyConfig {

    val supportedTypes = listOf("ad", "typo", "noise", "dialogue")

    const val DEFAULT_CHAPTER_COUNT = 2
    const val DEFAULT_SEGMENT_LIMIT = 10_000
    const val DEFAULT_RETRY_COUNT = 3
    const val DEFAULT_CONCURRENCY = 1

    const val MIN_CHAPTER_COUNT = 1
    const val MAX_CHAPTER_COUNT = 200
    const val MIN_SEGMENT_LIMIT = 1_000
    const val MAX_SEGMENT_LIMIT = 50_000
    const val MIN_RETRY_COUNT = 0
    const val MAX_RETRY_COUNT = 10
    const val MIN_CONCURRENCY = 1
    const val MAX_CONCURRENCY = 8

    private val defaultPreprocessRules = listOf(
        AiChapterPurifyPreprocessRule(
            name = "移除图片和展示标签",
            pattern = "<img\\b[^>]*>|<svg\\b[^>]*>[\\s\\S]*?</svg>",
            replacement = "",
            enabled = true,
            order = 10,
            scopes = supportedTypes
        )
    )

    val defaultPreprocessJson: String by lazy {
        GSON.toJson(defaultPreprocessRules)
    }

    val defaultPrompt = """
        你是中文网文章节净化器。请逐段返回修正后的完整正文，不要返回替换规则或修改说明。

        只执行用户已启用的处理：
        - typo：修正非常明确的错别字、OCR 错字或异体字，不改写文风。
        - noise：清理正文中的异常字符、乱码、无意义编号和站点污染。
        - ad：完整且明确与作品正文无关的广告、引流、群号、网址推广或盗版说明，整段清空。
        - dialogue：给所有人物实际说话内容准确加上中文双引号“”；去掉叙述、心理、标题等非对话内容里误用的双引号；不改动文字本身、语序和其他标点，已有正确双引号不要重复添加。

        必须保留原文的段落划分和顺序，不得合并、拆分、增写或删除普通正文。
        返回的每个段落都必须带原段落编号；无法确定的段落原样返回。
    """.trimIndent()

    var reuseCurrentModel: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.aiChapterPurifyReuseCurrentModel, true)
        set(value) = appCtx.putPrefBoolean(PreferKey.aiChapterPurifyReuseCurrentModel, value)

    /** 章节净化所选供应商的全局配置 id（引用，不保存快照） */
    var independentProviderId: String
        get() {
            val raw = appCtx.getPrefString(PreferKey.aiChapterPurifyProvider).orEmpty()
            if (raw.isBlank()) return ""
            // 旧版本存的是 AiProviderConfig 完整 JSON 快照，取其 id 作为引用
            return runCatching {
                GSON.fromJson(raw, AiProviderConfig::class.java)?.id.orEmpty()
            }.getOrElse { raw.trim() }
        }
        set(value) = appCtx.putPrefString(PreferKey.aiChapterPurifyProvider, value.trim())

    /** 解析章节净化所选供应商：从全局列表按 id 现查 */
    val independentProvider: AiProviderConfig?
        get() = AppConfig.aiProviderList.firstOrNull { it.id == independentProviderId }

    /** 章节净化所选模型的全局配置 id（引用，不保存快照） */
    var independentModelId: String
        get() = appCtx.getPrefString(PreferKey.aiChapterPurifyModel).orEmpty()
        set(value) = appCtx.putPrefString(PreferKey.aiChapterPurifyModel, value.trim())

    /** 解析章节净化所选模型：从全局列表按 id 现查；旧版本手填的模型 ID 字符串按同名匹配并一次性迁移 */
    val independentModel: AiModelConfig?
        get() {
            val ref = independentModelId
            if (ref.isBlank()) return null
            AppConfig.aiModelConfigList.firstOrNull { it.id == ref }?.let { return it }
            val legacy = AppConfig.aiModelConfigList.firstOrNull {
                it.modelId == ref && it.providerId == independentProviderId
            }
            if (legacy != null) {
                independentModelId = legacy.id
                return legacy
            }
            return null
        }

    var prompt: String
        get() = appCtx.getPrefString(PreferKey.aiChapterPurifyPrompt)
            ?.takeIf { it.isNotBlank() }
            ?: defaultPrompt
        set(value) {
            val normalized = value.trim()
            appCtx.putPrefString(
                PreferKey.aiChapterPurifyPrompt,
                if (normalized == defaultPrompt) "" else normalized
            )
        }

    /**
     * 章节净化专用请求模板：净化是唯一需要 response_format=json_object 的消费者，
     * 不再继承全局通用模板；出厂即 structuredDefault。
     */
    var requestTemplate: String
        get() = appCtx.getPrefString(PreferKey.aiChapterPurifyRequestTemplate)
            ?.takeIf { it.isNotBlank() }
            ?: AiStructuredRequestTemplate.structuredDefault
        set(value) = appCtx.putPrefString(PreferKey.aiChapterPurifyRequestTemplate, value.trim())

    var preprocessJson: String
        get() = GSON.toJson(preprocessRules)
        set(value) {
            val normalized = value.trim()
            val rules = parsePreprocessJson(normalized).map {
                it.copy(scopes = it.effectiveScopes())
            }
            val normalizedJson = GSON.toJson(rules)
            appCtx.putPrefString(
                PreferKey.aiChapterPurifyPreprocess,
                if (normalizedJson == defaultPreprocessJson) "" else normalizedJson
            )
        }

    val preprocessRules: List<AiChapterPurifyPreprocessRule>
        get() = parsePreprocessJson(
            appCtx.getPrefString(PreferKey.aiChapterPurifyPreprocess)
                ?.takeIf { it.isNotBlank() }
                ?: defaultPreprocessJson
        ).map {
            it.copy(scopes = it.effectiveScopes())
        }

    fun enabledTypes(): List<String> = supportedTypes.filter { isTypeEnabled(it) }

    private fun parsePreprocessJson(json: String): List<AiChapterPurifyPreprocessRule> {
        val rules = GSON.fromJsonArray<AiChapterPurifyPreprocessRule>(json).getOrElse {
            throw AiChapterPurifyException(
                "AI 输入预处理规则无效：规则数据解析失败：${it.message ?: it.javaClass.simpleName}",
                it
            )
        }
        AiChapterPurifyPreprocessor.validateRules(rules)
        return rules
    }

    var summaryEnabled: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.aiChapterPurifySummaryEnabled, false)
        set(value) = appCtx.putPrefBoolean(PreferKey.aiChapterPurifySummaryEnabled, value)

    var chapterCount: Int
        get() = appCtx.getPrefInt(
            PreferKey.aiChapterPurifyChapterCount,
            DEFAULT_CHAPTER_COUNT
        ).coerceIn(MIN_CHAPTER_COUNT, MAX_CHAPTER_COUNT)
        set(value) = appCtx.putPrefInt(
            PreferKey.aiChapterPurifyChapterCount,
            value.coerceIn(MIN_CHAPTER_COUNT, MAX_CHAPTER_COUNT)
        )

    var segmentLimit: Int
        get() = appCtx.getPrefInt(
            PreferKey.aiChapterPurifySegmentLimit,
            DEFAULT_SEGMENT_LIMIT
        ).coerceIn(MIN_SEGMENT_LIMIT, MAX_SEGMENT_LIMIT)
        set(value) = appCtx.putPrefInt(
            PreferKey.aiChapterPurifySegmentLimit,
            value.coerceIn(MIN_SEGMENT_LIMIT, MAX_SEGMENT_LIMIT)
        )

    var retryCount: Int
        get() = appCtx.getPrefInt(
            PreferKey.aiChapterPurifyRetryCount,
            DEFAULT_RETRY_COUNT
        ).coerceIn(MIN_RETRY_COUNT, MAX_RETRY_COUNT)
        set(value) = appCtx.putPrefInt(
            PreferKey.aiChapterPurifyRetryCount,
            value.coerceIn(MIN_RETRY_COUNT, MAX_RETRY_COUNT)
        )

    var concurrency: Int
        get() = appCtx.getPrefInt(
            PreferKey.aiChapterPurifyConcurrency,
            DEFAULT_CONCURRENCY
        ).coerceIn(MIN_CONCURRENCY, MAX_CONCURRENCY)
        set(value) = appCtx.putPrefInt(
            PreferKey.aiChapterPurifyConcurrency,
            value.coerceIn(MIN_CONCURRENCY, MAX_CONCURRENCY)
        )

    var typoEnabled: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.aiChapterPurifyTypoEnabled, true)
        set(value) = appCtx.putPrefBoolean(PreferKey.aiChapterPurifyTypoEnabled, value)

    var noiseEnabled: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.aiChapterPurifyNoiseEnabled, true)
        set(value) = appCtx.putPrefBoolean(PreferKey.aiChapterPurifyNoiseEnabled, value)

    var adEnabled: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.aiChapterPurifyAdEnabled, true)
        set(value) = appCtx.putPrefBoolean(PreferKey.aiChapterPurifyAdEnabled, value)

    var dialogueEnabled: Boolean
        get() = appCtx.getPrefBoolean(PreferKey.aiChapterPurifyDialogueEnabled, true)
        set(value) = appCtx.putPrefBoolean(PreferKey.aiChapterPurifyDialogueEnabled, value)

    fun isTypeEnabled(type: String): Boolean = when (type.lowercase()) {
        "typo" -> typoEnabled
        "noise" -> noiseEnabled
        "ad" -> adEnabled
        "dialogue" -> dialogueEnabled
        else -> false
    }

    fun requireModelTarget(): AiChapterPurifyModelTarget {
        if (reuseCurrentModel) {
            val provider = AppConfig.aiCurrentProvider
                ?: error("请先配置当前 AI 提供商，或关闭“复用当前 AI 模型”后选择章节净化模型")
            val model = AppConfig.aiCurrentModelConfig?.modelId.orEmpty()
            check(model.isNotBlank()) {
                "请先配置当前 AI 模型，或关闭“复用当前 AI 模型”后选择章节净化模型"
            }
            return AiChapterPurifyModelTarget(provider, model)
        }
        val provider = independentProvider
            ?: error("请先在 AI 设置中选择章节净化供应商（或开启“复用当前 AI 模型”）")
        check(provider.baseUrl.isNotBlank()) { "章节净化所选供应商的 API 地址不能为空" }
        val model = independentModel
            ?.takeIf { it.providerId == provider.id }
            ?: error("请先在 AI 设置中选择章节净化模型（或开启“复用当前 AI 模型”）")
        return AiChapterPurifyModelTarget(provider, model.modelId)
    }
}
