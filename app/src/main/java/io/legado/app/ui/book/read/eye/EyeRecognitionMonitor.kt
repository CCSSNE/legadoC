// SPDX-License-Identifier: GPL-3.0-only
package io.legado.app.ui.book.read.eye

/** 最近数秒的识别质量快照，用于调节窗口给用户实时反馈。 */
internal data class EyeRecognitionStats(
    val frames: Int,
    val tracking: Int,
    val noFace: Int,
    val multipleFaces: Int,
    val eyesClosed: Int,
    val tooFar: Int,
    val inconsistentEyes: Int,
    val invalidLandmarks: Int,
    val eyeWidthPx: Float,
    val jitter: Float,
    val fps: Float,
    val averageFrameMs: Float,
    val lastState: GazeTrackingState
) {
    val faceDetected: Int get() = frames - noFace
}

/** Worker 线程专用：滚动窗口统计识别状态、眼部像素宽度、视线抖动与处理速度。 */
internal class EyeRecognitionMonitor {
    private data class Entry(
        val time: Long,
        val state: GazeTrackingState,
        val vertical: Float,
        val eyeWidthPx: Float,
        val frameMs: Long
    )

    private val entries = ArrayDeque<Entry>()

    fun add(now: Long, observation: GazeObservation, frameWidth: Int, frameMs: Long) {
        val sample = observation.sample
        entries.addLast(
            Entry(
                time = now,
                state = observation.state,
                vertical = sample?.vertical ?: Float.NaN,
                eyeWidthPx = (sample?.faceScale ?: 0f) * frameWidth,
                frameMs = frameMs
            )
        )
        while (entries.size > MAX_ENTRIES) entries.removeFirst()
    }

    fun snapshot(now: Long): EyeRecognitionStats {
        val windowStart = now - WINDOW_MS
        while (entries.isNotEmpty() && entries.first().time < windowStart) entries.removeFirst()
        val frames = entries.size
        if (frames == 0) {
            return EyeRecognitionStats(0, 0, 0, 0, 0, 0, 0, 0, 0f, 0f, 0f, 0f, GazeTrackingState.NO_FACE)
        }
        var tracking = 0
        var noFace = 0
        var multipleFaces = 0
        var eyesClosed = 0
        var tooFar = 0
        var inconsistent = 0
        var invalid = 0
        var verticalSum = 0.0
        var verticalSqSum = 0.0
        var verticalCount = 0
        var eyeWidthSum = 0.0
        var eyeWidthCount = 0
        var frameMsSum = 0L
        for (entry in entries) {
            frameMsSum += entry.frameMs
            when (entry.state) {
                GazeTrackingState.TRACKING -> tracking++
                GazeTrackingState.NO_FACE -> noFace++
                GazeTrackingState.MULTIPLE_FACES -> multipleFaces++
                GazeTrackingState.EYES_CLOSED -> eyesClosed++
                GazeTrackingState.TOO_FAR -> tooFar++
                GazeTrackingState.INCONSISTENT_EYES -> inconsistent++
                GazeTrackingState.INVALID_LANDMARKS -> invalid++
            }
            if (entry.state == GazeTrackingState.TRACKING && entry.vertical.isFinite()) {
                verticalSum += entry.vertical
                verticalSqSum += entry.vertical * entry.vertical
                verticalCount++
            }
            if (entry.eyeWidthPx > 0f) {
                eyeWidthSum += entry.eyeWidthPx
                eyeWidthCount++
            }
        }
        val jitter = if (verticalCount >= 2) {
            val mean = verticalSum / verticalCount
            val variance = (verticalSqSum / verticalCount - mean * mean).coerceAtLeast(0.0)
            kotlin.math.sqrt(variance).toFloat()
        } else 0f
        val spanMs = (now - entries.first().time).coerceAtLeast(1L)
        return EyeRecognitionStats(
            frames = frames,
            tracking = tracking,
            noFace = noFace,
            multipleFaces = multipleFaces,
            eyesClosed = eyesClosed,
            tooFar = tooFar,
            inconsistentEyes = inconsistent,
            invalidLandmarks = invalid,
            eyeWidthPx = if (eyeWidthCount > 0) (eyeWidthSum / eyeWidthCount).toFloat() else 0f,
            jitter = jitter,
            fps = frames * 1000f / spanMs,
            averageFrameMs = frameMsSum.toFloat() / frames,
            lastState = entries.last().state
        )
    }

    private companion object {
        const val WINDOW_MS = 3000L
        const val MAX_ENTRIES = 120
    }
}
