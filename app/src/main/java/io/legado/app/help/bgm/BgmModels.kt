package io.legado.app.help.bgm

import com.google.gson.annotations.SerializedName

/**
 * 一首背景音乐：本地文件或 http 地址，音量与是否单曲循环由它自己描述。
 */
data class BgmTrack(
    @SerializedName("id") val id: String = "",
    @SerializedName("name") val name: String = "",
    @SerializedName("filePath") val filePath: String = "",
    @SerializedName("volume") val volume: Float = 1f,
    @SerializedName("loop") val loop: Boolean = true
) {
    val isUsable: Boolean get() = filePath.isNotBlank()
}

/** AI 分段编排出来的一条换曲指令：第 segmentIndex 段开始切到 name。 */
data class BgmCue(
    @SerializedName("segmentIndex") val segmentIndex: Int = 0,
    @SerializedName("name") val name: String = ""
)
