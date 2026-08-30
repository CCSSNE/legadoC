// 源自 Sun-QAQ/legado (28f718fa8b0dce3df3ca7210211fadbb165383b7)，按本项目阅读器适配。
// SPDX-License-Identifier: GPL-3.0-only
package io.legado.app.ui.book.read.eye

import kotlin.math.abs
import kotlin.math.max

/** Eye-relative coordinates; head pose is used only to reject movement, never to turn pages. */
internal data class GazeSample(
    val vertical: Float,
    val headPitch: Float,
    val headYaw: Float,
    val faceScale: Float
)

/** All times are monotonic milliseconds. Kept independent of Android for gesture tests. */
internal class GazeGestureDetector {
    private var top = 0f
    private var bottom = 0f
    var calibrated = false
        private set
    var bottomDwellMs = 0L
        private set
    private var previousBottom = false
    private var upperSince: Long? = null
    private var bottomPose: GazeSample? = null
    var armed = false
        private set
    var armedUntil = 0L
        private set
    var state = "waiting_bottom"
        private set
    private var blockedUntil = 0L
    private var lastFrame: Long? = null
    private var lastValid: Long? = null
    private var blinking = false
    private var bottomZoneThreshold = 0.85f
    private var bottomDwellRequiredMs = 100L
    private var upwardDwellRequiredMs = 180L
    private var readyWindowMs = 3000L
    private var cooldownMs = 3000L
    private var cameraGapMs = 350L
    private var dwellElapsedCapMs = 250L
    private var blinkToleranceMs = 500L
    private var upperZoneMin = -0.5f
    private var upperZoneMax = 0.45f
    private var headPoseLimit = 0.12f
    private var headScaleTolerance = 0.2f
    private var calibrationMinSpan = 0.008f
    private var calibrationSpanNoiseMult = 3f

    fun applySettings(
        bottomZonePercent: Int,
        bottomDwellMs: Int,
        upwardDwellMs: Int,
        readyWindowMs: Int,
        cooldownMs: Int,
        cameraGapMs: Int = 0,
        dwellElapsedCapMs: Int = 250,
        blinkToleranceMs: Int = 500,
        upperZoneMinPercent: Int = -50,
        upperZoneMaxPercent: Int = 45,
        headPoseLimitPercent: Int = 12,
        headScaleTolerancePercent: Int = 20,
        calibrationMinSpanPermille: Int = 8,
        calibrationSpanNoiseMult: Int = 3
    ) {
        bottomZoneThreshold = 1f - bottomZonePercent.coerceIn(1, 60) / 100f
        bottomDwellRequiredMs = bottomDwellMs.coerceIn(0, 2000).toLong()
        upwardDwellRequiredMs = upwardDwellMs.coerceIn(0, 1000).toLong()
        this.readyWindowMs = readyWindowMs.coerceIn(500, 10000).toLong()
        this.cooldownMs = cooldownMs.coerceIn(0, 10000).toLong()
        this.cameraGapMs = cameraGapMs.coerceIn(0, 5000).toLong()
        this.dwellElapsedCapMs = dwellElapsedCapMs.coerceIn(50, 2000).toLong()
        this.blinkToleranceMs = blinkToleranceMs.coerceIn(100, 3000).toLong()
        val upMin = upperZoneMinPercent.coerceIn(-100, 100) / 100f
        val upMax = upperZoneMaxPercent.coerceIn(-100, 100) / 100f
        this.upperZoneMin = minOf(upMin, upMax)
        this.upperZoneMax = maxOf(upMin, upMax)
        this.headPoseLimit = headPoseLimitPercent.coerceIn(1, 100) / 100f
        this.headScaleTolerance = headScaleTolerancePercent.coerceIn(1, 100) / 100f
        this.calibrationMinSpan = calibrationMinSpanPermille.coerceIn(1, 200) / 1000f
        this.calibrationSpanNoiseMult = calibrationSpanNoiseMult.coerceIn(1, 10).toFloat()
    }

    fun calibrate(top: Float, bottom: Float, noise: Float = 0f): Boolean {
        calibrated = top.isFinite() && bottom.isFinite() && noise.isFinite()
                && abs(bottom - top) >= max(calibrationMinSpan, calibrationSpanNoiseMult * noise)
        this.top = top
        this.bottom = bottom
        reset()
        return calibrated
    }

    fun reset(now: Long = 0L, cooldown: Boolean = false, reason: String = "external") {
        bottomDwellMs = 0L
        previousBottom = false
        upperSince = null
        bottomPose = null
        armed = false
        armedUntil = 0L
        lastFrame = null
        lastValid = null
        blinking = false
        state = reason
        if (cooldown) blockedUntil = now + cooldownMs
    }

    fun position(sample: GazeSample): Float = (sample.vertical - top) / (bottom - top)

    fun expireReadyWindow(now: Long): Boolean {
        if (!armed || now < armedUntil) return false
        reset(reason = "transition_timeout")
        return true
    }

    /** Keep the ready window, but require fresh upward evidence after a bad frame. */
    fun interruptTracking(reason: String) {
        if (!armed) {
            reset(reason = reason)
            return
        }
        previousBottom = false
        upperSince = null
        lastFrame = null
        lastValid = null
        blinking = false
        state = reason
    }

    fun update(sample: GazeSample?, now: Long, eyesClosed: Boolean = false): Boolean {
        if (!calibrated) return false
        if (expireReadyWindow(now)) return false
        // A missing camera frame is different from a reported blink. cameraGapMs=0 表示关闭断流重置。
        lastFrame?.let {
            if (now <= it || (cameraGapMs > 0L && now - it > cameraGapMs)) interruptTracking("camera_gap")
        }
        lastFrame = now
        if (sample == null) {
            if (eyesClosed && lastValid?.let { now - it <= blinkToleranceMs } == true) {
                blinking = true
                previousBottom = false
                upperSince = null // Reopening must provide fresh, sustained upward evidence.
                state = "blink"
            } else {
                interruptTracking(if (eyesClosed) "long_blink" else "tracking_lost")
            }
            return false
        }
        if (!sample.vertical.isFinite() || !sample.headPitch.isFinite()
            || !sample.headYaw.isFinite() || !sample.faceScale.isFinite() || sample.faceScale <= 0f) {
            interruptTracking("invalid_sample")
            return false
        }
        if (blinking && lastValid?.let { now - it > blinkToleranceMs } == true) interruptTracking("long_blink")
        val elapsed = lastValid?.let { (now - it).coerceIn(0L, dwellElapsedCapMs) } ?: 0L
        lastValid = now
        blinking = false
        if (now < blockedUntil) {
            state = "cooldown"
            return false
        }
        val position = position(sample)
        val pose = bottomPose
        if (pose != null && (abs(sample.headPitch - pose.headPitch) > headPoseLimit
                    || abs(sample.headYaw - pose.headYaw) > headPoseLimit
                    || sample.faceScale / pose.faceScale !in (1f - headScaleTolerance)..(1f + headScaleTolerance))) {
            interruptTracking("head_moved")
            return false
        }
        val bottomThreshold = bottomZoneThreshold
        if (armed) {
            if (position >= bottomThreshold) {
                armedUntil = now + readyWindowMs
                upperSince = null
                state = "armed"
            } else if (position in upperZoneMin..upperZoneMax) {
                state = "upward_dwell"
                if (upperSince == null) upperSince = now
                if (now - upperSince!! >= upwardDwellRequiredMs) {
                    reset(now, cooldown = true, reason = "turned")
                    return true
                }
            } else {
                upperSince = null
                state = "waiting_upward"
            }
            return false
        }
        // Enter at the lower part of the page; retain the dwell across small gaze jitter.
        // Looking below the calibration target is still a bottom gaze.
        if (position >= bottomThreshold) {
            if (bottomPose == null) {
                bottomPose = sample
            }
            if (previousBottom) bottomDwellMs += elapsed
            previousBottom = true
            upperSince = null
            if (bottomDwellMs >= bottomDwellRequiredMs) {
                armed = true
                armedUntil = now + readyWindowMs
            }
            state = if (armed) "armed" else "bottom_dwell"
        } else {
            reset(reason = "waiting_bottom")
        }
        return false
    }

    private companion object {
        const val READY_WINDOW_MS = 3000L // 默认值仅用于旧调用方；实际由 applySettings 下发。
    }
}

internal data class GazeCalibrationPoint(val sample: GazeSample, val noise: Float, val sampleCount: Int) {
    fun hasSimilarPose(
        other: GazeCalibrationPoint,
        headPoseLimit: Float = 0.12f,
        headScaleTolerance: Float = 0.2f
    ): Boolean =
        abs(sample.headPitch - other.sample.headPitch) <= headPoseLimit
                && abs(sample.headYaw - other.sample.headYaw) <= headPoseLimit
                && sample.faceScale / other.sample.faceScale in
                (1f - headScaleTolerance)..(1f + headScaleTolerance)
}

/** Accumulate valid observation time; a natural blink pauses rather than erases progress. */
internal class GazeCalibration {
    private val samples = ArrayList<Pair<Long, GazeSample>>()
    private var startedAt: Long? = null
    private var lastValidAt: Long? = null
    private var previousWasValid = false
    private var validTime = 0L
    private var pose: GazeSample? = null
    private var durationMs = 1500L
    private var minSamples = 12
    private var startIgnoreMs = 700L
    private var gapResetMs = 700L
    private var sampleWindowMs = 5000L
    private var noiseLimit = 0.025f
    private var elapsedCapMs = 250L
    private var headPoseLimit = 0.12f
    private var headScaleTolerance = 0.2f
    var unstable = false
        private set
    val progress: Int get() = if (minSamples <= 0) 99
    else minOf(99, (validTime * 100 / durationMs.coerceAtLeast(1L)).toInt(),
        samples.size * 100 / minSamples)

    fun applySettings(
        durationMs: Int,
        minSamples: Int,
        startIgnoreMs: Int,
        gapResetMs: Int,
        sampleWindowMs: Int,
        noiseLimitPermille: Int,
        elapsedCapMs: Int,
        headPoseLimitPercent: Int,
        headScaleTolerancePercent: Int
    ) {
        this.durationMs = durationMs.coerceIn(300, 5000).toLong()
        this.minSamples = minSamples.coerceIn(3, 60)
        this.startIgnoreMs = startIgnoreMs.coerceIn(0, 3000).toLong()
        this.gapResetMs = gapResetMs.coerceIn(100, 5000).toLong()
        this.sampleWindowMs = sampleWindowMs.coerceIn(1000, 15000).toLong()
        this.noiseLimit = noiseLimitPermille.coerceIn(5, 200) / 1000f
        this.elapsedCapMs = elapsedCapMs.coerceIn(50, 2000).toLong()
        this.headPoseLimit = headPoseLimitPercent.coerceIn(1, 100) / 100f
        this.headScaleTolerance = headScaleTolerancePercent.coerceIn(1, 100) / 100f
    }

    fun reset() {
        samples.clear()
        startedAt = null
        lastValidAt = null
        previousWasValid = false
        validTime = 0L
        pose = null
        unstable = false
    }

    fun add(sample: GazeSample?, now: Long): GazeCalibrationPoint? {
        val last = lastValidAt
        if (last != null && now - last > gapResetMs) reset()
        if (sample == null || !sample.vertical.isFinite()) {
            previousWasValid = false
            return null
        }
        val reference = pose
        if (reference != null && (abs(sample.headPitch - reference.headPitch) > headPoseLimit
                    || abs(sample.headYaw - reference.headYaw) > headPoseLimit
                    || sample.faceScale / reference.faceScale !in
                    (1f - headScaleTolerance)..(1f + headScaleTolerance))) reset()
        if (pose == null) pose = sample
        val start = startedAt ?: now.also { startedAt = it }
        if (now - start >= startIgnoreMs) {
            // Don't count blink time or a camera stall as time spent looking at a target.
            lastValidAt?.let {
                if (previousWasValid && it >= start + startIgnoreMs) {
                    validTime += (now - it).coerceIn(0L, elapsedCapMs)
                }
            }
            samples.add(now to sample)
            samples.removeAll { now - it.first > sampleWindowMs }
        }
        lastValidAt = now
        previousWasValid = true
        if (validTime < durationMs || samples.size < minSamples) return null
        fun median(values: List<Float>): Float {
            val sorted = values.sorted()
            return (sorted[(sorted.size - 1) / 2] + sorted[sorted.size / 2]) / 2
        }
        val values = samples.map { it.second.vertical }.sorted()
        val vertical = median(values)
        val noise = max(median(values.map { abs(it - vertical) }) * 1.4826f,
            (values[values.size * 9 / 10] - values[values.size / 10]) / 2.56f)
        unstable = noise > noiseLimit
        if (unstable) return null
        return GazeCalibrationPoint(GazeSample(vertical,
            median(samples.map { it.second.headPitch }), median(samples.map { it.second.headYaw }),
            median(samples.map { it.second.faceScale })), noise, samples.size)
    }
}
