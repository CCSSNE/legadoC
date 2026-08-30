// 源自 Sun-QAQ/legado (28f718fa8b0dce3df3ca7210211fadbb165383b7)，按本项目阅读器适配。
// SPDX-License-Identifier: GPL-3.0-only
package io.legado.app.ui.book.read.eye

/** Worker-only inference pacing. 采样率完全由用户设定，不做自动降频。 */
internal class GazeProcessingCadence(initialFps: Int = EyeImageAdjustment.DEFAULT_SAMPLE_FPS) {
    @Volatile
    var intervalMs: Long = intervalFor(initialFps)
        private set
    private var lastFrame: Long? = null

    fun setFps(fps: Int) {
        intervalMs = intervalFor(fps)
    }

    fun shouldProcess(now: Long): Boolean {
        if (lastFrame?.let { now - it < intervalMs } == true) return false
        lastFrame = now
        return true
    }

    companion object {
        fun intervalFor(fps: Int): Long {
            val clamped = fps.coerceIn(
                EyeImageAdjustment.SAMPLE_FPS_MIN, EyeImageAdjustment.SAMPLE_FPS_MAX)
            return (1000L / clamped).coerceAtLeast(1L)
        }
    }
}
