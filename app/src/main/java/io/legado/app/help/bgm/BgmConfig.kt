package io.legado.app.help.bgm

import io.legado.app.utils.getPrefBoolean
import io.legado.app.utils.getPrefInt
import io.legado.app.utils.getPrefString
import io.legado.app.utils.putPrefBoolean
import io.legado.app.utils.putPrefInt
import io.legado.app.utils.putPrefString
import splitties.init.appCtx

/** 背景音乐相关偏好。键名集中在这里，避免散落到各处。 */
object BgmConfig {

    private const val KEY_ENABLED = "aloudBgmEnabled"
    private const val KEY_VOLUME = "aloudBgmVolume"
    private const val KEY_MIN_TRACK_MS = "aloudBgmMinSegmentMs"
    private const val KEY_AI_MATCH = "aloudBgmAiMatch"
    private const val KEY_THINKING = "aloudBgmThinking"
    private const val KEY_PROMPT_CHAPTER = "aloudBgmPromptChapter"
    private const val KEY_PROMPT_SEGMENTS = "aloudBgmPromptSegments"

    var enabled: Boolean
        get() = appCtx.getPrefBoolean(KEY_ENABLED, false)
        set(value) = appCtx.putPrefBoolean(KEY_ENABLED, value)

    /** 百分比音量（0..100） */
    var volumePercent: Int
        get() = appCtx.getPrefInt(KEY_VOLUME, 45).coerceIn(0, 100)
        set(value) = appCtx.putPrefInt(KEY_VOLUME, value.coerceIn(0, 100))

    /** 单首最少播放时长，未到不切曲 */
    var minTrackMs: Int
        get() = appCtx.getPrefInt(KEY_MIN_TRACK_MS, 60000).coerceIn(0, 600000)
        set(value) = appCtx.putPrefInt(KEY_MIN_TRACK_MS, value.coerceIn(0, 600000))

    /** 是否用 AI 分析剧情选曲；关闭后只按章轮换 */
    var aiMatch: Boolean
        get() = appCtx.getPrefBoolean(KEY_AI_MATCH, true)
        set(value) = appCtx.putPrefBoolean(KEY_AI_MATCH, value)

    /** 思考模式：推理型模型先思考再回答，慢且费 token，默认关闭 */
    var thinking: Boolean
        get() = appCtx.getPrefBoolean(KEY_THINKING, false)
        set(value) = appCtx.putPrefBoolean(KEY_THINKING, value)

    var promptChapter: String
        get() = appCtx.getPrefString(KEY_PROMPT_CHAPTER)?.takeIf { it.isNotBlank() }
            ?: DEFAULT_PROMPT_CHAPTER
        set(value) = appCtx.putPrefString(KEY_PROMPT_CHAPTER, value)

    var promptSegments: String
        get() = appCtx.getPrefString(KEY_PROMPT_SEGMENTS)?.takeIf { it.isNotBlank() }
            ?: DEFAULT_PROMPT_SEGMENTS
        set(value) = appCtx.putPrefString(KEY_PROMPT_SEGMENTS, value)

    private val DEFAULT_PROMPT_CHAPTER = """
        你是小说朗读背景音乐选择器。
        任务：根据正文，从音乐库里选 1 首最合适的，只返回文件名（不含扩展名），不要解释。

        选择顺序：题材/时代 → 场景类型 → 情绪氛围 → 用途（过场/叙事/战斗）→ 配器音色。
        信息不足时选最中性、最不冲突的叙事类。
    """.trimIndent()

    private val DEFAULT_PROMPT_SEGMENTS = """
        你是小说朗读背景音乐编排师。给定分段正文与音乐库（文件名已带题材_场景_情绪），
        指出在哪些段落切换配乐。

        规则：
        1. 只在情绪或场景明显变化处切换，整章 1~4 次，不要每段都换。
        2. 第一段必须给出一条作为开场配乐。
        3. name 必须严格取自音乐库，不得自创，不要带扩展名。

        只输出 JSON：{"bgm":[{"p":1,"name":"恐怖_地狱_压迫_001"}]}
        p 是段落序号，从 1 开始。
    """.trimIndent()
}
