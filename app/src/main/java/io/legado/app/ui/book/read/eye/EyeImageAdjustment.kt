// SPDX-License-Identifier: GPL-3.0-only
package io.legado.app.ui.book.read.eye

import io.legado.app.help.config.ReadBookConfig
import kotlin.math.pow
import kotlin.math.roundToInt

/** 前置摄像头硬件曝光补偿能力，来自 CONTROL_AE_COMPENSATION_RANGE / STEP。 */
internal data class EyeExposureCapability(
    val minSteps: Int,
    val maxSteps: Int,
    val stepEv: Float,
    val supported: Boolean
)

internal data class EyeCaptureSize(val width: Int, val height: Int) {
    fun asConfig(): String = "${width}x${height}"

    override fun toString(): String = "${width}×${height}"

    companion object {
        fun parse(value: String): EyeCaptureSize? {
            val parts = value.split('x')
            if (parts.size != 2) return null
            val width = parts[0].toIntOrNull() ?: return null
            val height = parts[1].toIntOrNull() ?: return null
            if (width <= 0 || height <= 0) return null
            return EyeCaptureSize(width, height)
        }
    }
}

internal data class EyeFpsRange(val min: Int, val max: Int) {
    override fun toString(): String = "$min–$max"
}

/** 前置摄像头当前设备支持的可调能力，用于在界面上只列出真实可选项。 */
internal data class EyeCameraCapabilities(
    val exposure: EyeExposureCapability,
    val noiseReductionModes: List<Int>,
    val antibandingModes: List<Int>,
    val lowLightBoostSupported: Boolean,
    val captureSizes: List<EyeCaptureSize>,
    val selectedSize: EyeCaptureSize,
    val manualSensorSupported: Boolean = false,
    val isoMin: Int = 0,
    val isoMax: Int = 0,
    val exposureMinNs: Long = 0L,
    val exposureMaxNs: Long = 0L,
    val minFrameDurationNs: Long = 33_333_333L,
    /** 传感器声明的最大帧时长；0 表示未声明，不应用曝光上限代替。 */
    val maxFrameDurationNs: Long = 0L,
    val aeFpsRanges: List<EyeFpsRange> = emptyList(),
    val maxZoom: Float = 1f
)

/** 相机实际生效的参数（来自 CaptureResult），用于验证手动设置是否被 HAL 采纳。 */
internal data class EyeCameraTelemetry(
    val iso: Int,
    val exposureNs: Long,
    val aeMode: Int,
    val fps: Float,
    val zoom: Float,
    val aeFpsRange: EyeFpsRange?,
    val takeoverActive: Boolean = false
)

/**
 * 眼动图像处理参数。界面显示值与实际处理值都由 [fromConfig] 产出，避免两处各写一份默认值。
 * 全部为手动参数，不做任何自动检测或自动曲线。
 */
internal data class EyeImageAdjustment(
    val gain: Float = 1f,
    val gamma: Float = 1f,
    val contrast: Float = 1f,
    val saturation: Float = 1f,
    val evSteps: Int = 0,
    val noiseReduction: Int = -1,
    val antibanding: Int = -1,
    val lowLightBoost: Boolean = false,
    val aeLock: Boolean = false,
    val captureSize: String = "",
    val blackPoint: Int = DEFAULT_BLACK_POINT,
    val whitePoint: Int = DEFAULT_WHITE_POINT,
    val manualExposure: Boolean = false,
    val iso: Int = DEFAULT_ISO,
    val exposureNs: Long = DEFAULT_EXPOSURE_NS,
    val aeFpsLower: Int = 0,
    val zoom: Float = 1f,
    val sampleFps: Int = DEFAULT_SAMPLE_FPS,
    val bottomZonePercent: Int = DEFAULT_BOTTOM_ZONE_PERCENT,
    val bottomDwellMs: Int = DEFAULT_BOTTOM_DWELL_MS,
    val upwardDwellMs: Int = DEFAULT_UPWARD_DWELL_MS,
    val readyWindowMs: Int = DEFAULT_READY_WINDOW_MS,
    val cooldownMs: Int = DEFAULT_COOLDOWN_MS,
    val faceDetectConfidence: Int = DEFAULT_FACE_CONFIDENCE,
    val facePresenceConfidence: Int = DEFAULT_FACE_CONFIDENCE,
    val faceTrackingConfidence: Int = DEFAULT_FACE_CONFIDENCE,
    val maxFaces: Int = DEFAULT_MAX_FACES,
    val minEyeWidthPx: Int = DEFAULT_MIN_EYE_WIDTH_PX,
    val minEyeAperturePercent: Int = DEFAULT_MIN_EYE_APERTURE_PERCENT,
    val maxEyeDiffPercent: Int = DEFAULT_MAX_EYE_DIFF_PERCENT,
    val minInterEyeWidthPx: Int = DEFAULT_MIN_INTER_EYE_WIDTH_PX,
    val cameraGapMs: Int = DEFAULT_CAMERA_GAP_MS,
    val dwellElapsedCapMs: Int = DEFAULT_DWELL_ELAPSED_CAP_MS,
    val blinkToleranceMs: Int = DEFAULT_BLINK_TOLERANCE_MS,
    val upperZoneMinPercent: Int = DEFAULT_UPPER_ZONE_MIN_PERCENT,
    val upperZoneMaxPercent: Int = DEFAULT_UPPER_ZONE_MAX_PERCENT,
    val headPoseLimitPercent: Int = DEFAULT_HEAD_POSE_LIMIT_PERCENT,
    val headScaleTolerancePercent: Int = DEFAULT_HEAD_SCALE_TOLERANCE_PERCENT,
    val calibrationMinSpanPermille: Int = DEFAULT_CALIBRATION_MIN_SPAN_PERMILLE,
    val calibrationSpanNoiseMult: Int = DEFAULT_CALIBRATION_SPAN_NOISE_MULT,
    val calibrationDurationMs: Int = DEFAULT_CALIBRATION_DURATION_MS,
    val calibrationSamples: Int = DEFAULT_CALIBRATION_SAMPLES,
    val calibrationStartIgnoreMs: Int = DEFAULT_CALIBRATION_START_IGNORE_MS,
    val calibrationGapResetMs: Int = DEFAULT_CALIBRATION_GAP_RESET_MS,
    val calibrationSampleWindowMs: Int = DEFAULT_CALIBRATION_SAMPLE_WINDOW_MS,
    val calibrationNoiseLimitPermille: Int = DEFAULT_CALIBRATION_NOISE_LIMIT_PERMILLE,
    val calibrationRetryCount: Int = DEFAULT_CALIBRATION_RETRY_COUNT,
    val calibrationPrepareMs: Int = DEFAULT_CALIBRATION_PREPARE_MS,
    val calibrationTimeoutMs: Int = DEFAULT_CALIBRATION_TIMEOUT_MS,
    val staleFrameMs: Int = DEFAULT_STALE_FRAME_MS,
    val takeoverTargetLuma: Int = DEFAULT_TAKEOVER_TARGET_LUMA,
    val takeoverIntervalMs: Int = DEFAULT_TAKEOVER_INTERVAL_MS,
    val takeoverGainExpPercent: Int = DEFAULT_TAKEOVER_GAIN_EXP_PERCENT,
    val takeoverMaxStepPercent: Int = DEFAULT_TAKEOVER_MAX_STEP_PERCENT,
    val meterStep: Int = DEFAULT_METER_STEP,
    val takeoverExposure: Boolean = false,
    val takeoverFpsFloor: Int = DEFAULT_TAKEOVER_FPS_FLOOR,
    val showBottomGuide: Boolean = false,
    val showDwellTimer: Boolean = false
) {
    fun sameCameraSetup(other: EyeImageAdjustment): Boolean =
        evSteps == other.evSteps &&
                noiseReduction == other.noiseReduction && antibanding == other.antibanding &&
                lowLightBoost == other.lowLightBoost && aeLock == other.aeLock &&
                captureSize == other.captureSize &&
                manualExposure == other.manualExposure && iso == other.iso &&
                exposureNs == other.exposureNs && aeFpsLower == other.aeFpsLower &&
                zoom == other.zoom && takeoverExposure == other.takeoverExposure &&
                takeoverFpsFloor == other.takeoverFpsFloor

    fun sameVisionSettings(other: EyeImageAdjustment): Boolean =
        faceDetectConfidence == other.faceDetectConfidence &&
                facePresenceConfidence == other.facePresenceConfidence &&
                faceTrackingConfidence == other.faceTrackingConfidence &&
                maxFaces == other.maxFaces

    companion object {
        val neutral = EyeImageAdjustment()

        const val GAIN_MIN_PERCENT = 100
        const val GAIN_MAX_PERCENT = 400
        const val GAMMA_MIN_PERCENT = 50
        const val GAMMA_MAX_PERCENT = 300
        const val CONTRAST_MIN_PERCENT = 50
        const val CONTRAST_MAX_PERCENT = 300
        const val SATURATION_MIN_PERCENT = 0
        const val SATURATION_MAX_PERCENT = 200
        const val BLACK_MIN = 0
        const val BLACK_MAX = 200
        const val WHITE_MIN = 32
        const val WHITE_MAX = 255
        const val DEFAULT_BLACK_POINT = 16
        const val DEFAULT_WHITE_POINT = 235
        const val DEFAULT_ISO = 400
        const val DEFAULT_EXPOSURE_NS = 33_333_333L
        const val DEFAULT_SAMPLE_FPS = 10
        const val SAMPLE_FPS_MIN = 1
        const val SAMPLE_FPS_MAX = 30
        const val ZOOM_MIN = 1f

        const val BOTTOM_ZONE_MIN = 1
        const val BOTTOM_ZONE_MAX = 60
        const val DEFAULT_BOTTOM_ZONE_PERCENT = 15
        const val BOTTOM_DWELL_MIN = 0
        const val BOTTOM_DWELL_MAX = 2000
        const val DEFAULT_BOTTOM_DWELL_MS = 100
        const val UPWARD_DWELL_MIN = 0
        const val UPWARD_DWELL_MAX = 1000
        const val DEFAULT_UPWARD_DWELL_MS = 180
        const val READY_WINDOW_MIN = 500
        const val READY_WINDOW_MAX = 10000
        const val DEFAULT_READY_WINDOW_MS = 3000
        const val COOLDOWN_MIN = 0
        const val COOLDOWN_MAX = 10000
        const val DEFAULT_COOLDOWN_MS = 3000
        const val FACE_CONFIDENCE_MIN = 10
        const val FACE_CONFIDENCE_MAX = 90
        const val DEFAULT_FACE_CONFIDENCE = 50
        const val MAX_FACES_MIN = 1
        const val MAX_FACES_MAX = 3
        const val DEFAULT_MAX_FACES = 2
        const val MIN_EYE_WIDTH_MIN = 2
        const val MIN_EYE_WIDTH_MAX = 40
        const val DEFAULT_MIN_EYE_WIDTH_PX = 8
        const val MIN_EYE_APERTURE_MIN = 1
        const val MIN_EYE_APERTURE_MAX = 50
        const val DEFAULT_MIN_EYE_APERTURE_PERCENT = 12
        const val MAX_EYE_DIFF_MIN = 1
        const val MAX_EYE_DIFF_MAX = 30
        const val DEFAULT_MAX_EYE_DIFF_PERCENT = 8
        const val MIN_INTER_EYE_MIN = 10
        const val MIN_INTER_EYE_MAX = 120
        const val DEFAULT_MIN_INTER_EYE_WIDTH_PX = 30
        const val CAMERA_GAP_MS_MIN = 0
        const val CAMERA_GAP_MS_MAX = 5000
        const val DEFAULT_CAMERA_GAP_MS = 0
        const val DWELL_ELAPSED_CAP_MS_MIN = 50
        const val DWELL_ELAPSED_CAP_MS_MAX = 2000
        const val DEFAULT_DWELL_ELAPSED_CAP_MS = 250
        const val BLINK_TOLERANCE_MS_MIN = 100
        const val BLINK_TOLERANCE_MS_MAX = 3000
        const val DEFAULT_BLINK_TOLERANCE_MS = 500
        const val UPPER_ZONE_MIN_PERCENT_MIN = -100
        const val UPPER_ZONE_MIN_PERCENT_MAX = 100
        const val DEFAULT_UPPER_ZONE_MIN_PERCENT = -50
        const val UPPER_ZONE_MAX_PERCENT_MIN = -100
        const val UPPER_ZONE_MAX_PERCENT_MAX = 100
        const val DEFAULT_UPPER_ZONE_MAX_PERCENT = 45
        const val HEAD_POSE_LIMIT_PERCENT_MIN = 1
        const val HEAD_POSE_LIMIT_PERCENT_MAX = 100
        const val DEFAULT_HEAD_POSE_LIMIT_PERCENT = 12
        const val HEAD_SCALE_TOLERANCE_PERCENT_MIN = 1
        const val HEAD_SCALE_TOLERANCE_PERCENT_MAX = 100
        const val DEFAULT_HEAD_SCALE_TOLERANCE_PERCENT = 20
        const val CALIBRATION_MIN_SPAN_PERMILLE_MIN = 1
        const val CALIBRATION_MIN_SPAN_PERMILLE_MAX = 200
        const val DEFAULT_CALIBRATION_MIN_SPAN_PERMILLE = 8
        const val CALIBRATION_SPAN_NOISE_MULT_MIN = 1
        const val CALIBRATION_SPAN_NOISE_MULT_MAX = 10
        const val DEFAULT_CALIBRATION_SPAN_NOISE_MULT = 3
        const val CALIBRATION_DURATION_MS_MIN = 300
        const val CALIBRATION_DURATION_MS_MAX = 5000
        const val DEFAULT_CALIBRATION_DURATION_MS = 1500
        const val CALIBRATION_SAMPLES_MIN = 3
        const val CALIBRATION_SAMPLES_MAX = 60
        const val DEFAULT_CALIBRATION_SAMPLES = 12
        const val CALIBRATION_START_IGNORE_MS_MIN = 0
        const val CALIBRATION_START_IGNORE_MS_MAX = 3000
        const val DEFAULT_CALIBRATION_START_IGNORE_MS = 700
        const val CALIBRATION_GAP_RESET_MS_MIN = 100
        const val CALIBRATION_GAP_RESET_MS_MAX = 5000
        const val DEFAULT_CALIBRATION_GAP_RESET_MS = 700
        const val CALIBRATION_SAMPLE_WINDOW_MS_MIN = 1000
        const val CALIBRATION_SAMPLE_WINDOW_MS_MAX = 15000
        const val DEFAULT_CALIBRATION_SAMPLE_WINDOW_MS = 5000
        const val CALIBRATION_NOISE_LIMIT_PERMILLE_MIN = 5
        const val CALIBRATION_NOISE_LIMIT_PERMILLE_MAX = 200
        const val DEFAULT_CALIBRATION_NOISE_LIMIT_PERMILLE = 25
        const val CALIBRATION_RETRY_COUNT_MIN = 0
        const val CALIBRATION_RETRY_COUNT_MAX = 5
        const val DEFAULT_CALIBRATION_RETRY_COUNT = 1
        const val CALIBRATION_PREPARE_MS_MIN = 0
        const val CALIBRATION_PREPARE_MS_MAX = 10000
        const val DEFAULT_CALIBRATION_PREPARE_MS = 3000
        const val CALIBRATION_TIMEOUT_MS_MIN = 2000
        const val CALIBRATION_TIMEOUT_MS_MAX = 60000
        const val DEFAULT_CALIBRATION_TIMEOUT_MS = 20000
        const val STALE_FRAME_MS_MIN = 50
        const val STALE_FRAME_MS_MAX = 2000
        const val DEFAULT_STALE_FRAME_MS = 350
        const val TAKEOVER_TARGET_LUMA_MIN = 20
        const val TAKEOVER_TARGET_LUMA_MAX = 220
        const val DEFAULT_TAKEOVER_TARGET_LUMA = 100
        const val TAKEOVER_INTERVAL_MS_MIN = 100
        const val TAKEOVER_INTERVAL_MS_MAX = 2000
        const val DEFAULT_TAKEOVER_INTERVAL_MS = 250
        const val TAKEOVER_GAIN_EXP_PERCENT_MIN = 10
        const val TAKEOVER_GAIN_EXP_PERCENT_MAX = 100
        const val DEFAULT_TAKEOVER_GAIN_EXP_PERCENT = 40
        const val TAKEOVER_MAX_STEP_PERCENT_MIN = 105
        const val TAKEOVER_MAX_STEP_PERCENT_MAX = 400
        const val DEFAULT_TAKEOVER_MAX_STEP_PERCENT = 190
        const val METER_STEP_MIN = 1
        const val METER_STEP_MAX = 16
        const val DEFAULT_METER_STEP = 4
        const val TAKEOVER_FPS_MIN = 1
        const val TAKEOVER_FPS_MAX = 30
        const val DEFAULT_TAKEOVER_FPS_FLOOR = 10

        fun fromConfig(): EyeImageAdjustment = EyeImageAdjustment(
            gain = ReadBookConfig.eyePageImageGain
                .coerceIn(GAIN_MIN_PERCENT, GAIN_MAX_PERCENT) / 100f,
            gamma = ReadBookConfig.eyePageImageGamma
                .coerceIn(GAMMA_MIN_PERCENT, GAMMA_MAX_PERCENT) / 100f,
            contrast = ReadBookConfig.eyePageImageContrast
                .coerceIn(CONTRAST_MIN_PERCENT, CONTRAST_MAX_PERCENT) / 100f,
            saturation = ReadBookConfig.eyePageImageSaturation
                .coerceIn(SATURATION_MIN_PERCENT, SATURATION_MAX_PERCENT) / 100f,
            evSteps = ReadBookConfig.eyePageImageEv,
            noiseReduction = ReadBookConfig.eyePageImageNoiseReduction,
            antibanding = ReadBookConfig.eyePageImageAntibanding,
            lowLightBoost = ReadBookConfig.eyePageImageLowLightBoost,
            aeLock = ReadBookConfig.eyePageImageAeLock,
            captureSize = ReadBookConfig.eyePageImageCaptureSize,
            blackPoint = ReadBookConfig.eyePageImageBlack.coerceIn(BLACK_MIN, BLACK_MAX),
            whitePoint = ReadBookConfig.eyePageImageWhite.coerceIn(WHITE_MIN, WHITE_MAX),
            manualExposure = ReadBookConfig.eyePageImageManualExposure,
            iso = ReadBookConfig.eyePageImageIso,
            exposureNs = ReadBookConfig.eyePageImageExposureNs,
            aeFpsLower = ReadBookConfig.eyePageImageAeFpsLower,
            zoom = ReadBookConfig.eyePageImageZoomPercent / 100f,
            sampleFps = ReadBookConfig.eyePageSampleFps
                .coerceIn(SAMPLE_FPS_MIN, SAMPLE_FPS_MAX),
            bottomZonePercent = ReadBookConfig.eyePageBottomZonePercent
                .coerceIn(BOTTOM_ZONE_MIN, BOTTOM_ZONE_MAX),
            bottomDwellMs = ReadBookConfig.eyePageBottomDwellMs
                .coerceIn(BOTTOM_DWELL_MIN, BOTTOM_DWELL_MAX),
            upwardDwellMs = ReadBookConfig.eyePageUpwardDwellMs
                .coerceIn(UPWARD_DWELL_MIN, UPWARD_DWELL_MAX),
            readyWindowMs = ReadBookConfig.eyePageReadyWindowMs
                .coerceIn(READY_WINDOW_MIN, READY_WINDOW_MAX),
            cooldownMs = ReadBookConfig.eyePageCooldownMs
                .coerceIn(COOLDOWN_MIN, COOLDOWN_MAX),
            faceDetectConfidence = ReadBookConfig.eyePageFaceDetectConfidence
                .coerceIn(FACE_CONFIDENCE_MIN, FACE_CONFIDENCE_MAX),
            facePresenceConfidence = ReadBookConfig.eyePageFacePresenceConfidence
                .coerceIn(FACE_CONFIDENCE_MIN, FACE_CONFIDENCE_MAX),
            faceTrackingConfidence = ReadBookConfig.eyePageFaceTrackingConfidence
                .coerceIn(FACE_CONFIDENCE_MIN, FACE_CONFIDENCE_MAX),
            maxFaces = ReadBookConfig.eyePageMaxFaces
                .coerceIn(MAX_FACES_MIN, MAX_FACES_MAX),
            minEyeWidthPx = ReadBookConfig.eyePageMinEyeWidthPx
                .coerceIn(MIN_EYE_WIDTH_MIN, MIN_EYE_WIDTH_MAX),
            minEyeAperturePercent = ReadBookConfig.eyePageMinEyeAperturePercent
                .coerceIn(MIN_EYE_APERTURE_MIN, MIN_EYE_APERTURE_MAX),
            maxEyeDiffPercent = ReadBookConfig.eyePageMaxEyeDiffPercent
                .coerceIn(MAX_EYE_DIFF_MIN, MAX_EYE_DIFF_MAX),
            minInterEyeWidthPx = ReadBookConfig.eyePageMinInterEyeWidthPx
                .coerceIn(MIN_INTER_EYE_MIN, MIN_INTER_EYE_MAX),
            cameraGapMs = ReadBookConfig.eyePageCameraGapMs.coerceIn(CAMERA_GAP_MS_MIN, CAMERA_GAP_MS_MAX),
            dwellElapsedCapMs = ReadBookConfig.eyePageDwellElapsedCapMs.coerceIn(DWELL_ELAPSED_CAP_MS_MIN, DWELL_ELAPSED_CAP_MS_MAX),
            blinkToleranceMs = ReadBookConfig.eyePageBlinkToleranceMs.coerceIn(BLINK_TOLERANCE_MS_MIN, BLINK_TOLERANCE_MS_MAX),
            upperZoneMinPercent = ReadBookConfig.eyePageUpperZoneMinPercent.coerceIn(UPPER_ZONE_MIN_PERCENT_MIN, UPPER_ZONE_MIN_PERCENT_MAX),
            upperZoneMaxPercent = ReadBookConfig.eyePageUpperZoneMaxPercent.coerceIn(UPPER_ZONE_MAX_PERCENT_MIN, UPPER_ZONE_MAX_PERCENT_MAX),
            headPoseLimitPercent = ReadBookConfig.eyePageHeadPoseLimitPercent.coerceIn(HEAD_POSE_LIMIT_PERCENT_MIN, HEAD_POSE_LIMIT_PERCENT_MAX),
            headScaleTolerancePercent = ReadBookConfig.eyePageHeadScaleTolerancePercent.coerceIn(HEAD_SCALE_TOLERANCE_PERCENT_MIN, HEAD_SCALE_TOLERANCE_PERCENT_MAX),
            calibrationMinSpanPermille = ReadBookConfig.eyePageCalibrationMinSpanPermille.coerceIn(CALIBRATION_MIN_SPAN_PERMILLE_MIN, CALIBRATION_MIN_SPAN_PERMILLE_MAX),
            calibrationSpanNoiseMult = ReadBookConfig.eyePageCalibrationSpanNoiseMult.coerceIn(CALIBRATION_SPAN_NOISE_MULT_MIN, CALIBRATION_SPAN_NOISE_MULT_MAX),
            calibrationDurationMs = ReadBookConfig.eyePageCalibrationDurationMs.coerceIn(CALIBRATION_DURATION_MS_MIN, CALIBRATION_DURATION_MS_MAX),
            calibrationSamples = ReadBookConfig.eyePageCalibrationSamples.coerceIn(CALIBRATION_SAMPLES_MIN, CALIBRATION_SAMPLES_MAX),
            calibrationStartIgnoreMs = ReadBookConfig.eyePageCalibrationStartIgnoreMs.coerceIn(CALIBRATION_START_IGNORE_MS_MIN, CALIBRATION_START_IGNORE_MS_MAX),
            calibrationGapResetMs = ReadBookConfig.eyePageCalibrationGapResetMs.coerceIn(CALIBRATION_GAP_RESET_MS_MIN, CALIBRATION_GAP_RESET_MS_MAX),
            calibrationSampleWindowMs = ReadBookConfig.eyePageCalibrationSampleWindowMs.coerceIn(CALIBRATION_SAMPLE_WINDOW_MS_MIN, CALIBRATION_SAMPLE_WINDOW_MS_MAX),
            calibrationNoiseLimitPermille = ReadBookConfig.eyePageCalibrationNoiseLimitPermille.coerceIn(CALIBRATION_NOISE_LIMIT_PERMILLE_MIN, CALIBRATION_NOISE_LIMIT_PERMILLE_MAX),
            calibrationRetryCount = ReadBookConfig.eyePageCalibrationRetryCount.coerceIn(CALIBRATION_RETRY_COUNT_MIN, CALIBRATION_RETRY_COUNT_MAX),
            calibrationPrepareMs = ReadBookConfig.eyePageCalibrationPrepareMs.coerceIn(CALIBRATION_PREPARE_MS_MIN, CALIBRATION_PREPARE_MS_MAX),
            calibrationTimeoutMs = ReadBookConfig.eyePageCalibrationTimeoutMs.coerceIn(CALIBRATION_TIMEOUT_MS_MIN, CALIBRATION_TIMEOUT_MS_MAX),
            staleFrameMs = ReadBookConfig.eyePageStaleFrameMs.coerceIn(STALE_FRAME_MS_MIN, STALE_FRAME_MS_MAX),
            takeoverTargetLuma = ReadBookConfig.eyePageTakeoverTargetLuma.coerceIn(TAKEOVER_TARGET_LUMA_MIN, TAKEOVER_TARGET_LUMA_MAX),
            takeoverIntervalMs = ReadBookConfig.eyePageTakeoverIntervalMs.coerceIn(TAKEOVER_INTERVAL_MS_MIN, TAKEOVER_INTERVAL_MS_MAX),
            takeoverGainExpPercent = ReadBookConfig.eyePageTakeoverGainExpPercent.coerceIn(TAKEOVER_GAIN_EXP_PERCENT_MIN, TAKEOVER_GAIN_EXP_PERCENT_MAX),
            takeoverMaxStepPercent = ReadBookConfig.eyePageTakeoverMaxStepPercent.coerceIn(TAKEOVER_MAX_STEP_PERCENT_MIN, TAKEOVER_MAX_STEP_PERCENT_MAX),
            meterStep = ReadBookConfig.eyePageMeterStep.coerceIn(METER_STEP_MIN, METER_STEP_MAX),
            takeoverExposure = ReadBookConfig.eyePageAutoFpsExtension,
            takeoverFpsFloor = ReadBookConfig.eyePageExtensionFpsFloor
                .coerceIn(TAKEOVER_FPS_MIN, TAKEOVER_FPS_MAX),
            showBottomGuide = ReadBookConfig.eyePageBottomGuideEnabled,
            showDwellTimer = ReadBookConfig.eyePageDwellTimerEnabled
        ).normalized()

        fun saveToConfig(adjustment: EyeImageAdjustment) {
            val a = adjustment.normalized()
            ReadBookConfig.eyePageImageGain = (a.gain * 100f).roundToInt()
                .coerceIn(GAIN_MIN_PERCENT, GAIN_MAX_PERCENT)
            ReadBookConfig.eyePageImageGamma = (a.gamma * 100f).roundToInt()
                .coerceIn(GAMMA_MIN_PERCENT, GAMMA_MAX_PERCENT)
            ReadBookConfig.eyePageImageContrast = (a.contrast * 100f).roundToInt()
                .coerceIn(CONTRAST_MIN_PERCENT, CONTRAST_MAX_PERCENT)
            ReadBookConfig.eyePageImageSaturation = (a.saturation * 100f).roundToInt()
                .coerceIn(SATURATION_MIN_PERCENT, SATURATION_MAX_PERCENT)
            ReadBookConfig.eyePageImageEv = a.evSteps
            ReadBookConfig.eyePageImageNoiseReduction = a.noiseReduction
            ReadBookConfig.eyePageImageAntibanding = a.antibanding
            ReadBookConfig.eyePageImageLowLightBoost = a.lowLightBoost
            ReadBookConfig.eyePageImageAeLock = a.aeLock
            ReadBookConfig.eyePageImageCaptureSize = a.captureSize
            ReadBookConfig.eyePageImageBlack = a.blackPoint
            ReadBookConfig.eyePageImageWhite = a.whitePoint
            ReadBookConfig.eyePageImageManualExposure = a.manualExposure
            ReadBookConfig.eyePageImageIso = a.iso
            ReadBookConfig.eyePageImageExposureNs = a.exposureNs
            ReadBookConfig.eyePageImageAeFpsLower = a.aeFpsLower
            ReadBookConfig.eyePageImageZoomPercent = (a.zoom * 100f).roundToInt().coerceAtLeast(100)
            ReadBookConfig.eyePageSampleFps = a.sampleFps.coerceIn(SAMPLE_FPS_MIN, SAMPLE_FPS_MAX)
            ReadBookConfig.eyePageBottomZonePercent =
                a.bottomZonePercent.coerceIn(BOTTOM_ZONE_MIN, BOTTOM_ZONE_MAX)
            ReadBookConfig.eyePageBottomDwellMs =
                a.bottomDwellMs.coerceIn(BOTTOM_DWELL_MIN, BOTTOM_DWELL_MAX)
            ReadBookConfig.eyePageUpwardDwellMs =
                a.upwardDwellMs.coerceIn(UPWARD_DWELL_MIN, UPWARD_DWELL_MAX)
            ReadBookConfig.eyePageReadyWindowMs =
                a.readyWindowMs.coerceIn(READY_WINDOW_MIN, READY_WINDOW_MAX)
            ReadBookConfig.eyePageCooldownMs =
                a.cooldownMs.coerceIn(COOLDOWN_MIN, COOLDOWN_MAX)
            ReadBookConfig.eyePageFaceDetectConfidence =
                a.faceDetectConfidence.coerceIn(FACE_CONFIDENCE_MIN, FACE_CONFIDENCE_MAX)
            ReadBookConfig.eyePageFacePresenceConfidence =
                a.facePresenceConfidence.coerceIn(FACE_CONFIDENCE_MIN, FACE_CONFIDENCE_MAX)
            ReadBookConfig.eyePageFaceTrackingConfidence =
                a.faceTrackingConfidence.coerceIn(FACE_CONFIDENCE_MIN, FACE_CONFIDENCE_MAX)
            ReadBookConfig.eyePageMaxFaces = a.maxFaces.coerceIn(MAX_FACES_MIN, MAX_FACES_MAX)
            ReadBookConfig.eyePageMinEyeWidthPx =
                a.minEyeWidthPx.coerceIn(MIN_EYE_WIDTH_MIN, MIN_EYE_WIDTH_MAX)
            ReadBookConfig.eyePageMinEyeAperturePercent =
                a.minEyeAperturePercent.coerceIn(MIN_EYE_APERTURE_MIN, MIN_EYE_APERTURE_MAX)
            ReadBookConfig.eyePageMaxEyeDiffPercent =
                a.maxEyeDiffPercent.coerceIn(MAX_EYE_DIFF_MIN, MAX_EYE_DIFF_MAX)
            ReadBookConfig.eyePageMinInterEyeWidthPx =
                a.minInterEyeWidthPx.coerceIn(MIN_INTER_EYE_MIN, MIN_INTER_EYE_MAX)
            ReadBookConfig.eyePageCameraGapMs = a.cameraGapMs.coerceIn(CAMERA_GAP_MS_MIN, CAMERA_GAP_MS_MAX)
            ReadBookConfig.eyePageDwellElapsedCapMs = a.dwellElapsedCapMs.coerceIn(DWELL_ELAPSED_CAP_MS_MIN, DWELL_ELAPSED_CAP_MS_MAX)
            ReadBookConfig.eyePageBlinkToleranceMs = a.blinkToleranceMs.coerceIn(BLINK_TOLERANCE_MS_MIN, BLINK_TOLERANCE_MS_MAX)
            ReadBookConfig.eyePageUpperZoneMinPercent = a.upperZoneMinPercent.coerceIn(UPPER_ZONE_MIN_PERCENT_MIN, UPPER_ZONE_MIN_PERCENT_MAX)
            ReadBookConfig.eyePageUpperZoneMaxPercent = a.upperZoneMaxPercent.coerceIn(UPPER_ZONE_MAX_PERCENT_MIN, UPPER_ZONE_MAX_PERCENT_MAX)
            ReadBookConfig.eyePageHeadPoseLimitPercent = a.headPoseLimitPercent.coerceIn(HEAD_POSE_LIMIT_PERCENT_MIN, HEAD_POSE_LIMIT_PERCENT_MAX)
            ReadBookConfig.eyePageHeadScaleTolerancePercent = a.headScaleTolerancePercent.coerceIn(HEAD_SCALE_TOLERANCE_PERCENT_MIN, HEAD_SCALE_TOLERANCE_PERCENT_MAX)
            ReadBookConfig.eyePageCalibrationMinSpanPermille = a.calibrationMinSpanPermille.coerceIn(CALIBRATION_MIN_SPAN_PERMILLE_MIN, CALIBRATION_MIN_SPAN_PERMILLE_MAX)
            ReadBookConfig.eyePageCalibrationSpanNoiseMult = a.calibrationSpanNoiseMult.coerceIn(CALIBRATION_SPAN_NOISE_MULT_MIN, CALIBRATION_SPAN_NOISE_MULT_MAX)
            ReadBookConfig.eyePageCalibrationDurationMs = a.calibrationDurationMs.coerceIn(CALIBRATION_DURATION_MS_MIN, CALIBRATION_DURATION_MS_MAX)
            ReadBookConfig.eyePageCalibrationSamples = a.calibrationSamples.coerceIn(CALIBRATION_SAMPLES_MIN, CALIBRATION_SAMPLES_MAX)
            ReadBookConfig.eyePageCalibrationStartIgnoreMs = a.calibrationStartIgnoreMs.coerceIn(CALIBRATION_START_IGNORE_MS_MIN, CALIBRATION_START_IGNORE_MS_MAX)
            ReadBookConfig.eyePageCalibrationGapResetMs = a.calibrationGapResetMs.coerceIn(CALIBRATION_GAP_RESET_MS_MIN, CALIBRATION_GAP_RESET_MS_MAX)
            ReadBookConfig.eyePageCalibrationSampleWindowMs = a.calibrationSampleWindowMs.coerceIn(CALIBRATION_SAMPLE_WINDOW_MS_MIN, CALIBRATION_SAMPLE_WINDOW_MS_MAX)
            ReadBookConfig.eyePageCalibrationNoiseLimitPermille = a.calibrationNoiseLimitPermille.coerceIn(CALIBRATION_NOISE_LIMIT_PERMILLE_MIN, CALIBRATION_NOISE_LIMIT_PERMILLE_MAX)
            ReadBookConfig.eyePageCalibrationRetryCount = a.calibrationRetryCount.coerceIn(CALIBRATION_RETRY_COUNT_MIN, CALIBRATION_RETRY_COUNT_MAX)
            ReadBookConfig.eyePageCalibrationPrepareMs = a.calibrationPrepareMs.coerceIn(CALIBRATION_PREPARE_MS_MIN, CALIBRATION_PREPARE_MS_MAX)
            ReadBookConfig.eyePageCalibrationTimeoutMs = a.calibrationTimeoutMs.coerceIn(CALIBRATION_TIMEOUT_MS_MIN, CALIBRATION_TIMEOUT_MS_MAX)
            ReadBookConfig.eyePageStaleFrameMs = a.staleFrameMs.coerceIn(STALE_FRAME_MS_MIN, STALE_FRAME_MS_MAX)
            ReadBookConfig.eyePageTakeoverTargetLuma = a.takeoverTargetLuma.coerceIn(TAKEOVER_TARGET_LUMA_MIN, TAKEOVER_TARGET_LUMA_MAX)
            ReadBookConfig.eyePageTakeoverIntervalMs = a.takeoverIntervalMs.coerceIn(TAKEOVER_INTERVAL_MS_MIN, TAKEOVER_INTERVAL_MS_MAX)
            ReadBookConfig.eyePageTakeoverGainExpPercent = a.takeoverGainExpPercent.coerceIn(TAKEOVER_GAIN_EXP_PERCENT_MIN, TAKEOVER_GAIN_EXP_PERCENT_MAX)
            ReadBookConfig.eyePageTakeoverMaxStepPercent = a.takeoverMaxStepPercent.coerceIn(TAKEOVER_MAX_STEP_PERCENT_MIN, TAKEOVER_MAX_STEP_PERCENT_MAX)
            ReadBookConfig.eyePageMeterStep = a.meterStep.coerceIn(METER_STEP_MIN, METER_STEP_MAX)
            ReadBookConfig.eyePageAutoFpsExtension = a.takeoverExposure
            ReadBookConfig.eyePageExtensionFpsFloor =
                a.takeoverFpsFloor.coerceIn(TAKEOVER_FPS_MIN, TAKEOVER_FPS_MAX)
            ReadBookConfig.eyePageBottomGuideEnabled = a.showBottomGuide
            ReadBookConfig.eyePageDwellTimerEnabled = a.showDwellTimer
        }
    }

    fun toRecognitionSettings(): GazeRecognitionSettings = GazeRecognitionSettings(
        minEyeWidthPx = minEyeWidthPx.toFloat(),
        minEyeAperture = minEyeAperturePercent / 100f,
        maxEyeDifference = maxEyeDiffPercent / 100f,
        minInterEyeWidthPx = minInterEyeWidthPx.toFloat()
    )

    /** 保证黑白场合法：white 至少比 black 大 1。 */
    fun normalized(): EyeImageAdjustment {
        var black = blackPoint.coerceIn(BLACK_MIN, BLACK_MAX)
        var white = whitePoint.coerceIn(WHITE_MIN, WHITE_MAX)
        if (white <= black) {
            if (black < BLACK_MAX) {
                white = (black + 1).coerceAtMost(WHITE_MAX)
            } else {
                black = (white - 1).coerceAtLeast(BLACK_MIN)
            }
        }
        return if (black == blackPoint && white == whitePoint) this
        else copy(blackPoint = black, whitePoint = white)
    }
}

/**
 * Worker 线程专用：把手动参数编译成 Y 的 256 项色调 LUT 和 U/V 的 256 项色度表。
 * 顺序固定：limited Y → 数字增益 → Gamma → 对比度 → 饱和度。YUV→RGB 循环只查表。
 */
internal class EyeFrameEnhancer {
    var lumaTable: IntArray = IntArray(256) { ((it - 16) / 219f).coerceIn(0f, 1f).times(255f).roundToInt() }
        private set
    var chromaTable: IntArray = IntArray(256) { it - 128 }
        private set

    private var preparedAdjustment: EyeImageAdjustment? = null

    fun prepare(adjustment: EyeImageAdjustment) {
        if (adjustment == preparedAdjustment) return
        preparedAdjustment = adjustment
        buildLut(adjustment)
        buildChroma(adjustment.saturation)
    }

    private fun buildLut(adjustment: EyeImageAdjustment) {
        val exponent = 1f / adjustment.gamma
        val span = (adjustment.whitePoint - adjustment.blackPoint).coerceAtLeast(1).toFloat()
        for (raw in 0..255) {
            var v = ((raw - adjustment.blackPoint) / span).coerceIn(0f, 1f) * adjustment.gain
            v = v.pow(exponent)
            v = ((v - 0.5f) * adjustment.contrast + 0.5f).coerceIn(0f, 1f)
            lumaTable[raw] = (v * 255f + 0.5f).toInt()
        }
    }

    private fun buildChroma(saturation: Float) {
        for (value in 0..255) {
            chromaTable[value] = ((value - 128) * saturation).roundToInt()
        }
    }
}
