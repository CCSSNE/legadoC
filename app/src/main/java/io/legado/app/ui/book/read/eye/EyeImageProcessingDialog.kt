// SPDX-License-Identifier: GPL-3.0-only
package io.legado.app.ui.book.read.eye

import android.content.DialogInterface
import android.graphics.Bitmap
import android.os.Bundle
import android.view.View
import android.widget.SeekBar
import io.legado.app.R
import io.legado.app.base.BaseDialogFragment
import io.legado.app.databinding.DialogEyeImageProcessingBinding
import io.legado.app.help.config.ReadBookConfig
import io.legado.app.ui.book.read.ReadBookActivity
import io.legado.app.utils.setLayout
import io.legado.app.utils.viewbindingdelegate.viewBinding
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/**
 * 眼动图像处理：全部手动参数，预览就是喂给 MediaPipe 的同一处理结果。
 * 对话框只做参数读写、预览与识别质量展示，相机与识别的生命周期仍由 EyePageTurner / EyeCameraTracker 持有。
 */
class EyeImageProcessingDialog : BaseDialogFragment(R.layout.dialog_eye_image_processing) {

    private val binding by viewBinding(DialogEyeImageProcessingBinding::bind)
    private var adjustment = EyeImageAdjustment.neutral
    private var capabilities: EyeCameraCapabilities? = null
    private var applyingControls = false
    private var noiseOptions: List<Int> = listOf(-1)
    private var antibandingOptions: List<Int> = listOf(-1)
    private var aeFpsLowerOptions: List<Int> = listOf(0)
    private var shutterStops: List<Long> = emptyList()
    private var maxZoom = 1f

    override fun onStart() {
        super.onStart()
        setLayout(0.92f, 0.86f)
    }

    override fun onFragmentCreated(view: View, savedInstanceState: Bundle?) {
        val host = activity as? ReadBookActivity
        adjustment = EyeImageAdjustment.fromConfig()

        bindPercentSeek(binding.seekGain, EyeImageAdjustment.GAIN_MIN_PERCENT, EyeImageAdjustment.GAIN_MAX_PERCENT) { percent ->
            adjustment = adjustment.copy(gain = percent / 100f)
        }
        bindPercentSeek(binding.seekGamma, EyeImageAdjustment.GAMMA_MIN_PERCENT, EyeImageAdjustment.GAMMA_MAX_PERCENT) { percent ->
            adjustment = adjustment.copy(gamma = percent / 100f)
        }
        bindPercentSeek(binding.seekContrast, EyeImageAdjustment.CONTRAST_MIN_PERCENT, EyeImageAdjustment.CONTRAST_MAX_PERCENT) { percent ->
            adjustment = adjustment.copy(contrast = percent / 100f)
        }
        bindPercentSeek(binding.seekSaturation, EyeImageAdjustment.SATURATION_MIN_PERCENT, EyeImageAdjustment.SATURATION_MAX_PERCENT) { percent ->
            adjustment = adjustment.copy(saturation = percent / 100f)
        }
        bindPercentSeek(binding.seekBlack, EyeImageAdjustment.BLACK_MIN, EyeImageAdjustment.BLACK_MAX) { value ->
            adjustment = adjustment.copy(blackPoint = value).normalized()
        }
        bindPercentSeek(binding.seekWhite, EyeImageAdjustment.WHITE_MIN, EyeImageAdjustment.WHITE_MAX) { value ->
            adjustment = adjustment.copy(whitePoint = value).normalized()
        }

        bindDiscreteSeek(binding.seekNoise) { index ->
            noiseOptions.getOrNull(index)?.let { adjustment = adjustment.copy(noiseReduction = it) }
        }
        bindDiscreteSeek(binding.seekAntibanding) { index ->
            antibandingOptions.getOrNull(index)?.let { adjustment = adjustment.copy(antibanding = it) }
        }
        bindDiscreteSeek(binding.seekCaptureSize) { index ->
            capabilities?.captureSizes?.getOrNull(index)?.let {
                adjustment = adjustment.copy(captureSize = it.asConfig())
            }
        }

        binding.seekIso.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar, progress: Int, fromUser: Boolean) {
                if (!fromUser) return
                val cap = capabilities?.takeIf { it.manualSensorSupported } ?: return
                val iso = (progress + cap.isoMin).coerceIn(cap.isoMin, cap.isoMax)
                adjustment = adjustment.copy(iso = iso)
                onAdjustmentChanged()
            }

            override fun onStartTrackingTouch(seekBar: SeekBar) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar) = Unit
        })
        bindDiscreteSeek(binding.seekAeFps) { index ->
            aeFpsLowerOptions.getOrNull(index)?.let {
                adjustment = adjustment.copy(aeFpsLower = it)
            }
        }
        bindPercentSeek(binding.seekSampleFps,
            EyeImageAdjustment.SAMPLE_FPS_MIN,
            EyeImageAdjustment.SAMPLE_FPS_MAX
        ) { value ->
            adjustment = adjustment.copy(sampleFps = value)
        }
        bindPercentSeek(binding.seekBottomZone,
            EyeImageAdjustment.BOTTOM_ZONE_MIN, EyeImageAdjustment.BOTTOM_ZONE_MAX
        ) { value -> adjustment = adjustment.copy(bottomZonePercent = value) }
        bindPercentSeek(binding.seekBottomDwell,
            EyeImageAdjustment.BOTTOM_DWELL_MIN, EyeImageAdjustment.BOTTOM_DWELL_MAX
        ) { value -> adjustment = adjustment.copy(bottomDwellMs = value) }
        bindPercentSeek(binding.seekUpwardDwell,
            EyeImageAdjustment.UPWARD_DWELL_MIN, EyeImageAdjustment.UPWARD_DWELL_MAX
        ) { value -> adjustment = adjustment.copy(upwardDwellMs = value) }
        bindPercentSeek(binding.seekReadyWindow,
            EyeImageAdjustment.READY_WINDOW_MIN, EyeImageAdjustment.READY_WINDOW_MAX
        ) { value -> adjustment = adjustment.copy(readyWindowMs = value) }
        bindPercentSeek(binding.seekCooldown,
            EyeImageAdjustment.COOLDOWN_MIN, EyeImageAdjustment.COOLDOWN_MAX
        ) { value -> adjustment = adjustment.copy(cooldownMs = value) }
        bindPercentSeek(binding.seekCameraGap,
            EyeImageAdjustment.CAMERA_GAP_MS_MIN, EyeImageAdjustment.CAMERA_GAP_MS_MAX
        ) { value -> adjustment = adjustment.copy(cameraGapMs = value) }
        bindPercentSeek(binding.seekDwellCap,
            EyeImageAdjustment.DWELL_ELAPSED_CAP_MS_MIN, EyeImageAdjustment.DWELL_ELAPSED_CAP_MS_MAX
        ) { value -> adjustment = adjustment.copy(dwellElapsedCapMs = value) }
        bindPercentSeek(binding.seekBlinkTolerance,
            EyeImageAdjustment.BLINK_TOLERANCE_MS_MIN, EyeImageAdjustment.BLINK_TOLERANCE_MS_MAX
        ) { value -> adjustment = adjustment.copy(blinkToleranceMs = value) }
        bindPercentSeek(binding.seekUpperMin,
            EyeImageAdjustment.UPPER_ZONE_MIN_PERCENT_MIN, EyeImageAdjustment.UPPER_ZONE_MIN_PERCENT_MAX
        ) { value -> adjustment = adjustment.copy(upperZoneMinPercent = value) }
        bindPercentSeek(binding.seekUpperMax,
            EyeImageAdjustment.UPPER_ZONE_MAX_PERCENT_MIN, EyeImageAdjustment.UPPER_ZONE_MAX_PERCENT_MAX
        ) { value -> adjustment = adjustment.copy(upperZoneMaxPercent = value) }
        bindPercentSeek(binding.seekHeadPoseLimit,
            EyeImageAdjustment.HEAD_POSE_LIMIT_PERCENT_MIN, EyeImageAdjustment.HEAD_POSE_LIMIT_PERCENT_MAX
        ) { value -> adjustment = adjustment.copy(headPoseLimitPercent = value) }
        bindPercentSeek(binding.seekHeadScaleTol,
            EyeImageAdjustment.HEAD_SCALE_TOLERANCE_PERCENT_MIN, EyeImageAdjustment.HEAD_SCALE_TOLERANCE_PERCENT_MAX
        ) { value -> adjustment = adjustment.copy(headScaleTolerancePercent = value) }
        bindPercentSeek(binding.seekCalMinSpan,
            EyeImageAdjustment.CALIBRATION_MIN_SPAN_PERMILLE_MIN, EyeImageAdjustment.CALIBRATION_MIN_SPAN_PERMILLE_MAX
        ) { value -> adjustment = adjustment.copy(calibrationMinSpanPermille = value) }
        bindPercentSeek(binding.seekCalSpanMult,
            EyeImageAdjustment.CALIBRATION_SPAN_NOISE_MULT_MIN, EyeImageAdjustment.CALIBRATION_SPAN_NOISE_MULT_MAX
        ) { value -> adjustment = adjustment.copy(calibrationSpanNoiseMult = value) }
        bindPercentSeek(binding.seekCalDuration,
            EyeImageAdjustment.CALIBRATION_DURATION_MS_MIN, EyeImageAdjustment.CALIBRATION_DURATION_MS_MAX
        ) { value -> adjustment = adjustment.copy(calibrationDurationMs = value) }
        bindPercentSeek(binding.seekCalSamples,
            EyeImageAdjustment.CALIBRATION_SAMPLES_MIN, EyeImageAdjustment.CALIBRATION_SAMPLES_MAX
        ) { value -> adjustment = adjustment.copy(calibrationSamples = value) }
        bindPercentSeek(binding.seekCalStartIgnore,
            EyeImageAdjustment.CALIBRATION_START_IGNORE_MS_MIN, EyeImageAdjustment.CALIBRATION_START_IGNORE_MS_MAX
        ) { value -> adjustment = adjustment.copy(calibrationStartIgnoreMs = value) }
        bindPercentSeek(binding.seekCalGapReset,
            EyeImageAdjustment.CALIBRATION_GAP_RESET_MS_MIN, EyeImageAdjustment.CALIBRATION_GAP_RESET_MS_MAX
        ) { value -> adjustment = adjustment.copy(calibrationGapResetMs = value) }
        bindPercentSeek(binding.seekCalWindow,
            EyeImageAdjustment.CALIBRATION_SAMPLE_WINDOW_MS_MIN, EyeImageAdjustment.CALIBRATION_SAMPLE_WINDOW_MS_MAX
        ) { value -> adjustment = adjustment.copy(calibrationSampleWindowMs = value) }
        bindPercentSeek(binding.seekCalNoiseLimit,
            EyeImageAdjustment.CALIBRATION_NOISE_LIMIT_PERMILLE_MIN, EyeImageAdjustment.CALIBRATION_NOISE_LIMIT_PERMILLE_MAX
        ) { value -> adjustment = adjustment.copy(calibrationNoiseLimitPermille = value) }
        bindPercentSeek(binding.seekCalRetry,
            EyeImageAdjustment.CALIBRATION_RETRY_COUNT_MIN, EyeImageAdjustment.CALIBRATION_RETRY_COUNT_MAX
        ) { value -> adjustment = adjustment.copy(calibrationRetryCount = value) }
        bindPercentSeek(binding.seekCalPrepare,
            EyeImageAdjustment.CALIBRATION_PREPARE_MS_MIN, EyeImageAdjustment.CALIBRATION_PREPARE_MS_MAX
        ) { value -> adjustment = adjustment.copy(calibrationPrepareMs = value) }
        bindPercentSeek(binding.seekCalTimeout,
            EyeImageAdjustment.CALIBRATION_TIMEOUT_MS_MIN, EyeImageAdjustment.CALIBRATION_TIMEOUT_MS_MAX
        ) { value -> adjustment = adjustment.copy(calibrationTimeoutMs = value) }
        bindPercentSeek(binding.seekStaleFrame,
            EyeImageAdjustment.STALE_FRAME_MS_MIN, EyeImageAdjustment.STALE_FRAME_MS_MAX
        ) { value -> adjustment = adjustment.copy(staleFrameMs = value) }
        bindPercentSeek(binding.seekTakeoverTarget,
            EyeImageAdjustment.TAKEOVER_TARGET_LUMA_MIN, EyeImageAdjustment.TAKEOVER_TARGET_LUMA_MAX
        ) { value -> adjustment = adjustment.copy(takeoverTargetLuma = value) }
        bindPercentSeek(binding.seekTakeoverInterval,
            EyeImageAdjustment.TAKEOVER_INTERVAL_MS_MIN, EyeImageAdjustment.TAKEOVER_INTERVAL_MS_MAX
        ) { value -> adjustment = adjustment.copy(takeoverIntervalMs = value) }
        bindPercentSeek(binding.seekTakeoverGainExp,
            EyeImageAdjustment.TAKEOVER_GAIN_EXP_PERCENT_MIN, EyeImageAdjustment.TAKEOVER_GAIN_EXP_PERCENT_MAX
        ) { value -> adjustment = adjustment.copy(takeoverGainExpPercent = value) }
        bindPercentSeek(binding.seekTakeoverMaxStep,
            EyeImageAdjustment.TAKEOVER_MAX_STEP_PERCENT_MIN, EyeImageAdjustment.TAKEOVER_MAX_STEP_PERCENT_MAX
        ) { value -> adjustment = adjustment.copy(takeoverMaxStepPercent = value) }
        bindPercentSeek(binding.seekMeterStep,
            EyeImageAdjustment.METER_STEP_MIN, EyeImageAdjustment.METER_STEP_MAX
        ) { value -> adjustment = adjustment.copy(meterStep = value) }
        bindPercentSeek(binding.seekFaceDetectConf,
            EyeImageAdjustment.FACE_CONFIDENCE_MIN, EyeImageAdjustment.FACE_CONFIDENCE_MAX
        ) { value -> adjustment = adjustment.copy(faceDetectConfidence = value) }
        bindPercentSeek(binding.seekFacePresenceConf,
            EyeImageAdjustment.FACE_CONFIDENCE_MIN, EyeImageAdjustment.FACE_CONFIDENCE_MAX
        ) { value -> adjustment = adjustment.copy(facePresenceConfidence = value) }
        bindPercentSeek(binding.seekFaceTrackConf,
            EyeImageAdjustment.FACE_CONFIDENCE_MIN, EyeImageAdjustment.FACE_CONFIDENCE_MAX
        ) { value -> adjustment = adjustment.copy(faceTrackingConfidence = value) }
        bindPercentSeek(binding.seekMaxFaces,
            EyeImageAdjustment.MAX_FACES_MIN, EyeImageAdjustment.MAX_FACES_MAX
        ) { value -> adjustment = adjustment.copy(maxFaces = value) }
        bindPercentSeek(binding.seekMinEyeWidth,
            EyeImageAdjustment.MIN_EYE_WIDTH_MIN, EyeImageAdjustment.MIN_EYE_WIDTH_MAX
        ) { value -> adjustment = adjustment.copy(minEyeWidthPx = value) }
        bindPercentSeek(binding.seekMinEyeAperture,
            EyeImageAdjustment.MIN_EYE_APERTURE_MIN, EyeImageAdjustment.MIN_EYE_APERTURE_MAX
        ) { value -> adjustment = adjustment.copy(minEyeAperturePercent = value) }
        bindPercentSeek(binding.seekMaxEyeDiff,
            EyeImageAdjustment.MAX_EYE_DIFF_MIN, EyeImageAdjustment.MAX_EYE_DIFF_MAX
        ) { value -> adjustment = adjustment.copy(maxEyeDiffPercent = value) }
        bindPercentSeek(binding.seekMinInterEye,
            EyeImageAdjustment.MIN_INTER_EYE_MIN, EyeImageAdjustment.MIN_INTER_EYE_MAX
        ) { value -> adjustment = adjustment.copy(minInterEyeWidthPx = value) }
        bindPercentSeek(binding.seekExtendFpsFloor,
            EyeImageAdjustment.TAKEOVER_FPS_MIN, EyeImageAdjustment.TAKEOVER_FPS_MAX
        ) { value -> adjustment = adjustment.copy(takeoverFpsFloor = value) }
        binding.seekZoom.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar, progress: Int, fromUser: Boolean) {
                if (!fromUser) return
                adjustment = adjustment.copy(zoom = 1f + progress / 100f)
                onAdjustmentChanged()
            }

            override fun onStartTrackingTouch(seekBar: SeekBar) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar) = Unit
        })
        binding.seekExposure.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar, progress: Int, fromUser: Boolean) {
                if (!fromUser) return
                val cap = capabilities?.takeIf { it.manualSensorSupported } ?: return
                if (cap.exposureMinNs >= cap.exposureMaxNs) return
                val ns = shutterStops.getOrNull(progress) ?: return
                adjustment = adjustment.copy(exposureNs = ns)
                onAdjustmentChanged()
            }

            override fun onStartTrackingTouch(seekBar: SeekBar) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar) = Unit
        })
        binding.seekEv.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar, progress: Int, fromUser: Boolean) {
                if (!fromUser) return
                val cap = capabilities?.exposure?.takeIf { it.supported } ?: return
                adjustment = adjustment.copy(evSteps = progress + cap.minSteps)
                onAdjustmentChanged()
            }

            override fun onStartTrackingTouch(seekBar: SeekBar) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar) = Unit
        })

        binding.switchLowLightBoost.setOnCheckedChangeListener { _, checked ->
            if (applyingControls) return@setOnCheckedChangeListener
            if (checked && capabilities?.lowLightBoostSupported != true) {
                applyingControls = true
                binding.switchLowLightBoost.isChecked = false
                applyingControls = false
                return@setOnCheckedChangeListener
            }
            adjustment = adjustment.copy(lowLightBoost = checked)
            onAdjustmentChanged()
        }
        binding.switchAeLock.setOnCheckedChangeListener { _, checked ->
            if (applyingControls) return@setOnCheckedChangeListener
            if (checked && adjustment.manualExposure) {
                applyingControls = true
                binding.switchAeLock.isChecked = false
                applyingControls = false
                return@setOnCheckedChangeListener
            }
            adjustment = adjustment.copy(aeLock = checked)
            onAdjustmentChanged()
        }
        binding.switchAutoFpsExtend.setOnCheckedChangeListener { _, checked ->
            if (applyingControls) return@setOnCheckedChangeListener
            if (checked && (!takeoverSupported(capabilities) || adjustment.manualExposure)) {
                applyingControls = true
                binding.switchAutoFpsExtend.isChecked = false
                applyingControls = false
                return@setOnCheckedChangeListener
            }
            adjustment = if (checked) {
                adjustment.copy(takeoverExposure = true, aeLock = false)
            } else {
                adjustment.copy(takeoverExposure = false)
            }
            onAdjustmentChanged()
        }
        binding.switchManualExposure.setOnCheckedChangeListener { _, checked ->
            if (applyingControls) return@setOnCheckedChangeListener
            if (checked && capabilities?.manualSensorSupported != true) {
                applyingControls = true
                binding.switchManualExposure.isChecked = false
                applyingControls = false
                return@setOnCheckedChangeListener
            }
            adjustment = adjustment.copy(manualExposure = checked)
            onAdjustmentChanged()
        }
        binding.switchFloatingPreview.isChecked = ReadBookConfig.eyePageFloatingPreview
        binding.switchFloatingPreview.setOnCheckedChangeListener { _, checked ->
            if (applyingControls) return@setOnCheckedChangeListener
            val host = activity as? ReadBookActivity ?: return@setOnCheckedChangeListener
            val result = host.setEyeFloatingPreviewEnabled(checked)
            if (result != checked) {
                applyingControls = true
                binding.switchFloatingPreview.isChecked = result
                applyingControls = false
            }
        }

        binding.switchBottomGuide.isChecked = adjustment.showBottomGuide
        binding.switchBottomGuide.setOnCheckedChangeListener { _, checked ->
            if (applyingControls) return@setOnCheckedChangeListener
            adjustment = adjustment.copy(showBottomGuide = checked)
            onAdjustmentChanged()
        }
        binding.switchDwellTimer.isChecked = adjustment.showDwellTimer
        binding.switchDwellTimer.setOnCheckedChangeListener { _, checked ->
            if (applyingControls) return@setOnCheckedChangeListener
            adjustment = adjustment.copy(showDwellTimer = checked)
            onAdjustmentChanged()
        }

        binding.btnReset.setOnClickListener {
            adjustment = EyeImageAdjustment()
            onAdjustmentChanged()
        }
        binding.btnClose.setOnClickListener {
            dismissAllowingStateLoss()
        }

        host?.setPreviewConsumer { bitmap: Bitmap ->
            if (view != null) {
                binding.ivPreview.setImageBitmap(bitmap)
                binding.tvPreviewStatus.visibility = View.GONE
            }
        }
        host?.setStatsConsumer { stats ->
            if (view != null) renderStats(stats)
        }
        host?.setTelemetryConsumer { telemetry ->
            if (view != null) renderTelemetry(telemetry)
        }
        host?.setCapabilityListener { cap ->
            if (view != null) applyCapabilities(cap)
        }
        applyCapabilities(host?.eyeCameraCapabilities())
    }

    private fun bindPercentSeek(seekBar: SeekBar, min: Int, max: Int, onChange: (Int) -> Unit) {
        seekBar.max = max - min
        seekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar, progress: Int, fromUser: Boolean) {
                if (!fromUser) return
                onChange(progress + min)
                onAdjustmentChanged()
            }

            override fun onStartTrackingTouch(seekBar: SeekBar) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar) = Unit
        })
    }

    private fun bindDiscreteSeek(seekBar: SeekBar, onSelect: (Int) -> Unit) {
        seekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar, progress: Int, fromUser: Boolean) {
                if (!fromUser) return
                onSelect(progress)
                onAdjustmentChanged()
            }

            override fun onStartTrackingTouch(seekBar: SeekBar) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar) = Unit
        })
    }

    private fun configureSeek(seekBar: SeekBar, count: Int) {
        seekBar.max = (count - 1).coerceAtLeast(0)
        val enabled = count > 1
        seekBar.isEnabled = enabled
        seekBar.alpha = if (enabled) 1f else 0.4f
    }

    private fun onAdjustmentChanged() {
        saveAndApply()
        refreshControls()
    }

    private fun saveAndApply() {
        EyeImageAdjustment.saveToConfig(adjustment)
        (activity as? ReadBookActivity)?.applyEyeImageAdjustment(adjustment)
    }

    private fun refreshControls() {
        val previousApplying = applyingControls
        applyingControls = true
        binding.switchBottomGuide.isChecked = adjustment.showBottomGuide
        binding.switchDwellTimer.isChecked = adjustment.showDwellTimer
        val cap = capabilities
        val gainPercent = (adjustment.gain * 100f).roundToInt()
        binding.seekGain.progress = gainPercent - EyeImageAdjustment.GAIN_MIN_PERCENT
        binding.seekGamma.progress =
            (adjustment.gamma * 100f).roundToInt() - EyeImageAdjustment.GAMMA_MIN_PERCENT
        binding.seekContrast.progress =
            (adjustment.contrast * 100f).roundToInt() - EyeImageAdjustment.CONTRAST_MIN_PERCENT
        binding.seekSaturation.progress =
            (adjustment.saturation * 100f).roundToInt() - EyeImageAdjustment.SATURATION_MIN_PERCENT
        binding.seekBlack.progress = adjustment.blackPoint - EyeImageAdjustment.BLACK_MIN
        binding.seekWhite.progress = adjustment.whitePoint - EyeImageAdjustment.WHITE_MIN

        val zoomSupported = cap != null && cap.maxZoom > 1f
        if (zoomSupported && cap != null) {
            maxZoom = cap.maxZoom
            binding.seekZoom.max = ((maxZoom * 100f).roundToInt() - 100).coerceAtLeast(0)
            binding.seekZoom.isEnabled = true
            binding.seekZoom.alpha = 1f
            binding.seekZoom.progress =
                ((adjustment.zoom.coerceIn(1f, maxZoom) - 1f) * 100f).roundToInt()
        } else {
            maxZoom = 1f
            binding.seekZoom.max = 0
            binding.seekZoom.progress = 0
            binding.seekZoom.isEnabled = false
            binding.seekZoom.alpha = 0.4f
        }

        val manualSupported = cap?.manualSensorSupported == true
        val manualOn = manualSupported && adjustment.manualExposure
        binding.tvManualExposure.setText(
            if (cap != null && !manualSupported) R.string.eye_page_image_manual_exposure_unsupported
            else R.string.eye_page_image_manual_exposure
        )
        binding.switchManualExposure.isEnabled = manualSupported
        binding.switchManualExposure.alpha = if (manualSupported) 1f else 0.4f
        binding.switchManualExposure.isChecked = manualOn

        if (cap != null && manualSupported) {
            val iso = adjustment.iso.coerceIn(cap.isoMin, cap.isoMax)
            binding.seekIso.max = (cap.isoMax - cap.isoMin).coerceAtLeast(1)
            binding.seekIso.isEnabled = cap.isoMax > cap.isoMin
            binding.seekIso.progress = iso - cap.isoMin
            binding.seekExposure.max = (shutterStops.size - 1).coerceAtLeast(0)
            binding.seekExposure.isEnabled = cap.exposureMaxNs > cap.exposureMinNs && shutterStops.size > 1
            binding.seekExposure.progress = nearestShutterIndex(adjustment.exposureNs)
        } else {
            binding.seekIso.isEnabled = false
            binding.seekIso.alpha = 0.4f
            binding.seekExposure.max = 0
            binding.seekExposure.isEnabled = false
            binding.seekExposure.alpha = 0.4f
        }
        if (manualSupported) {
            binding.seekIso.alpha = 1f
            binding.seekExposure.alpha = 1f
        }

        val takeoverSupport = takeoverSupported(cap)
        val takeoverUsable = takeoverSupport && !manualOn
        val takeoverOn = takeoverUsable && adjustment.takeoverExposure && !adjustment.aeLock
        binding.tvAutoFpsExtend.setText(
            if (cap != null && !takeoverSupport) R.string.eye_page_auto_fps_extend_unsupported
            else R.string.eye_page_auto_fps_extend
        )
        binding.switchAutoFpsExtend.isEnabled = takeoverUsable
        binding.switchAutoFpsExtend.alpha = if (takeoverUsable) 1f else 0.4f
        binding.switchAutoFpsExtend.isChecked = takeoverOn
        binding.seekExtendFpsFloor.max =
            EyeImageAdjustment.TAKEOVER_FPS_MAX - EyeImageAdjustment.TAKEOVER_FPS_MIN
        binding.seekExtendFpsFloor.progress =
            adjustment.takeoverFpsFloor - EyeImageAdjustment.TAKEOVER_FPS_MIN
        binding.seekExtendFpsFloor.isEnabled = takeoverUsable
        binding.seekExtendFpsFloor.alpha = if (takeoverUsable) 1f else 0.4f
        binding.tvExtendFpsFloorLabel.text = getString(
            R.string.eye_page_extend_fps_floor, adjustment.takeoverFpsFloor)

        val llbSupported = cap?.lowLightBoostSupported == true
        binding.switchLowLightBoost.isEnabled = llbSupported && !manualOn
        binding.switchLowLightBoost.alpha = if (llbSupported && !manualOn) 1f else 0.4f
        binding.tvLoLightBoost.setText(
            if (cap != null && !llbSupported) R.string.eye_page_image_llb_unsupported
            else R.string.eye_page_image_llb)
        binding.switchLowLightBoost.isChecked = adjustment.lowLightBoost && llbSupported && !manualOn

        binding.switchAeLock.isEnabled = !manualOn && !takeoverOn
        binding.switchAeLock.alpha = if (manualOn || takeoverOn) 0.4f else 1f
        binding.switchAeLock.isChecked = adjustment.aeLock && !manualOn

        binding.seekNoise.progress = noiseOptions.indexOf(adjustment.noiseReduction).coerceAtLeast(0)
        binding.seekAntibanding.progress = antibandingOptions.indexOf(adjustment.antibanding).coerceAtLeast(0)

        val evSupported = cap?.exposure?.let { it.supported && it.maxSteps > it.minSteps } == true
        binding.seekEv.isEnabled = evSupported && !manualOn
        binding.seekEv.alpha = if (evSupported && !manualOn) 1f else 0.4f

        val aeFpsEnabled = cap != null && aeFpsLowerOptions.size > 1 && !manualOn
        binding.seekAeFps.isEnabled = aeFpsEnabled
        binding.seekAeFps.alpha = if (aeFpsEnabled) 1f else 0.4f
        binding.seekAeFps.progress =
            aeFpsLowerOptions.indexOf(adjustment.aeFpsLower).coerceAtLeast(0)
        binding.tvAeFpsLabel.text = aeFpsLabel(cap)

        binding.seekSampleFps.max =
            EyeImageAdjustment.SAMPLE_FPS_MAX - EyeImageAdjustment.SAMPLE_FPS_MIN
        binding.seekSampleFps.progress =
            adjustment.sampleFps - EyeImageAdjustment.SAMPLE_FPS_MIN

        binding.seekBottomZone.progress =
            adjustment.bottomZonePercent - EyeImageAdjustment.BOTTOM_ZONE_MIN
        binding.seekBottomDwell.progress =
            adjustment.bottomDwellMs - EyeImageAdjustment.BOTTOM_DWELL_MIN
        binding.seekUpwardDwell.progress =
            adjustment.upwardDwellMs - EyeImageAdjustment.UPWARD_DWELL_MIN
        binding.seekReadyWindow.progress =
            adjustment.readyWindowMs - EyeImageAdjustment.READY_WINDOW_MIN
        binding.seekCooldown.progress =
            adjustment.cooldownMs - EyeImageAdjustment.COOLDOWN_MIN
        binding.seekCameraGap.progress = adjustment.cameraGapMs - EyeImageAdjustment.CAMERA_GAP_MS_MIN
        binding.seekDwellCap.progress = adjustment.dwellElapsedCapMs - EyeImageAdjustment.DWELL_ELAPSED_CAP_MS_MIN
        binding.seekBlinkTolerance.progress = adjustment.blinkToleranceMs - EyeImageAdjustment.BLINK_TOLERANCE_MS_MIN
        binding.seekUpperMin.progress = adjustment.upperZoneMinPercent - EyeImageAdjustment.UPPER_ZONE_MIN_PERCENT_MIN
        binding.seekUpperMax.progress = adjustment.upperZoneMaxPercent - EyeImageAdjustment.UPPER_ZONE_MAX_PERCENT_MIN
        binding.seekHeadPoseLimit.progress = adjustment.headPoseLimitPercent - EyeImageAdjustment.HEAD_POSE_LIMIT_PERCENT_MIN
        binding.seekHeadScaleTol.progress = adjustment.headScaleTolerancePercent - EyeImageAdjustment.HEAD_SCALE_TOLERANCE_PERCENT_MIN
        binding.seekCalMinSpan.progress = adjustment.calibrationMinSpanPermille - EyeImageAdjustment.CALIBRATION_MIN_SPAN_PERMILLE_MIN
        binding.seekCalSpanMult.progress = adjustment.calibrationSpanNoiseMult - EyeImageAdjustment.CALIBRATION_SPAN_NOISE_MULT_MIN
        binding.seekCalDuration.progress = adjustment.calibrationDurationMs - EyeImageAdjustment.CALIBRATION_DURATION_MS_MIN
        binding.seekCalSamples.progress = adjustment.calibrationSamples - EyeImageAdjustment.CALIBRATION_SAMPLES_MIN
        binding.seekCalStartIgnore.progress = adjustment.calibrationStartIgnoreMs - EyeImageAdjustment.CALIBRATION_START_IGNORE_MS_MIN
        binding.seekCalGapReset.progress = adjustment.calibrationGapResetMs - EyeImageAdjustment.CALIBRATION_GAP_RESET_MS_MIN
        binding.seekCalWindow.progress = adjustment.calibrationSampleWindowMs - EyeImageAdjustment.CALIBRATION_SAMPLE_WINDOW_MS_MIN
        binding.seekCalNoiseLimit.progress = adjustment.calibrationNoiseLimitPermille - EyeImageAdjustment.CALIBRATION_NOISE_LIMIT_PERMILLE_MIN
        binding.seekCalRetry.progress = adjustment.calibrationRetryCount - EyeImageAdjustment.CALIBRATION_RETRY_COUNT_MIN
        binding.seekCalPrepare.progress = adjustment.calibrationPrepareMs - EyeImageAdjustment.CALIBRATION_PREPARE_MS_MIN
        binding.seekCalTimeout.progress = adjustment.calibrationTimeoutMs - EyeImageAdjustment.CALIBRATION_TIMEOUT_MS_MIN
        binding.seekStaleFrame.progress = adjustment.staleFrameMs - EyeImageAdjustment.STALE_FRAME_MS_MIN
        binding.seekTakeoverTarget.progress = adjustment.takeoverTargetLuma - EyeImageAdjustment.TAKEOVER_TARGET_LUMA_MIN
        binding.seekTakeoverInterval.progress = adjustment.takeoverIntervalMs - EyeImageAdjustment.TAKEOVER_INTERVAL_MS_MIN
        binding.seekTakeoverGainExp.progress = adjustment.takeoverGainExpPercent - EyeImageAdjustment.TAKEOVER_GAIN_EXP_PERCENT_MIN
        binding.seekTakeoverMaxStep.progress = adjustment.takeoverMaxStepPercent - EyeImageAdjustment.TAKEOVER_MAX_STEP_PERCENT_MIN
        binding.seekMeterStep.progress = adjustment.meterStep - EyeImageAdjustment.METER_STEP_MIN
        binding.seekFaceDetectConf.progress =
            adjustment.faceDetectConfidence - EyeImageAdjustment.FACE_CONFIDENCE_MIN
        binding.seekFacePresenceConf.progress =
            adjustment.facePresenceConfidence - EyeImageAdjustment.FACE_CONFIDENCE_MIN
        binding.seekFaceTrackConf.progress =
            adjustment.faceTrackingConfidence - EyeImageAdjustment.FACE_CONFIDENCE_MIN
        binding.seekMaxFaces.progress =
            adjustment.maxFaces - EyeImageAdjustment.MAX_FACES_MIN
        binding.seekMinEyeWidth.progress =
            adjustment.minEyeWidthPx - EyeImageAdjustment.MIN_EYE_WIDTH_MIN
        binding.seekMinEyeAperture.progress =
            adjustment.minEyeAperturePercent - EyeImageAdjustment.MIN_EYE_APERTURE_MIN
        binding.seekMaxEyeDiff.progress =
            adjustment.maxEyeDiffPercent - EyeImageAdjustment.MAX_EYE_DIFF_MIN
        binding.seekMinInterEye.progress =
            adjustment.minInterEyeWidthPx - EyeImageAdjustment.MIN_INTER_EYE_MIN

        val sizes = cap?.captureSizes.orEmpty()
        val effectiveSize = effectiveCaptureSize()
        if (sizes.isNotEmpty()) {
            binding.seekCaptureSize.progress = sizes.indexOfFirst { it.asConfig() == effectiveSize }.coerceAtLeast(0)
        }

        binding.tvGainLabel.text = getString(R.string.eye_page_image_gain, gainPercent)
        binding.tvGammaLabel.text = getString(
            R.string.eye_page_image_gamma, String.format(Locale.ROOT, "%.2f", adjustment.gamma))
        binding.tvContrastLabel.text = getString(
            R.string.eye_page_image_contrast, (adjustment.contrast * 100f).roundToInt())
        binding.tvSaturationLabel.text = getString(
            R.string.eye_page_image_saturation, (adjustment.saturation * 100f).roundToInt())
        binding.tvBlackLabel.text = getString(R.string.eye_page_image_black, adjustment.blackPoint)
        binding.tvWhiteLabel.text = getString(R.string.eye_page_image_white, adjustment.whitePoint)
        if (cap != null && cap.maxZoom <= 1f) {
            binding.tvZoomLabel.setText(R.string.eye_page_image_zoom_unsupported)
        } else {
            binding.tvZoomLabel.text = getString(
                R.string.eye_page_image_zoom,
                String.format(Locale.ROOT, "%.2fx", adjustment.zoom.coerceIn(1f, maxZoom))
            )
        }
        binding.tvSampleFpsLabel.text = getString(
            R.string.eye_page_image_sample_fps, adjustment.sampleFps)
        binding.tvBottomZoneLabel.text = getString(
            R.string.eye_page_bottom_zone, adjustment.bottomZonePercent)
        binding.tvBottomDwellLabel.text = getString(
            R.string.eye_page_bottom_dwell, adjustment.bottomDwellMs)
        binding.tvUpwardDwellLabel.text = getString(
            R.string.eye_page_upward_dwell, adjustment.upwardDwellMs)
        binding.tvReadyWindowLabel.text = getString(
            R.string.eye_page_ready_window, adjustment.readyWindowMs)
        binding.tvCooldownLabel.text = getString(
            R.string.eye_page_cooldown, adjustment.cooldownMs)
        binding.tvCameraGapLabel.text = getString(R.string.eye_page_camera_gap, adjustment.cameraGapMs)
        binding.tvDwellCapLabel.text = getString(R.string.eye_page_dwell_cap, adjustment.dwellElapsedCapMs)
        binding.tvBlinkToleranceLabel.text = getString(R.string.eye_page_blink_tolerance, adjustment.blinkToleranceMs)
        binding.tvUpperMinLabel.text = getString(R.string.eye_page_upper_min, adjustment.upperZoneMinPercent)
        binding.tvUpperMaxLabel.text = getString(R.string.eye_page_upper_max, adjustment.upperZoneMaxPercent)
        binding.tvHeadPoseLimitLabel.text = getString(R.string.eye_page_head_pose_limit, adjustment.headPoseLimitPercent)
        binding.tvHeadScaleTolLabel.text = getString(R.string.eye_page_head_scale_tol, adjustment.headScaleTolerancePercent)
        binding.tvCalMinSpanLabel.text = getString(
            R.string.eye_page_cal_min_span, String.format(Locale.ROOT, "%.3f", adjustment.calibrationMinSpanPermille / 1000f))
        binding.tvCalSpanMultLabel.text = getString(R.string.eye_page_cal_span_mult, adjustment.calibrationSpanNoiseMult)
        binding.tvCalDurationLabel.text = getString(R.string.eye_page_cal_duration, adjustment.calibrationDurationMs)
        binding.tvCalSamplesLabel.text = getString(R.string.eye_page_cal_samples, adjustment.calibrationSamples)
        binding.tvCalStartIgnoreLabel.text = getString(R.string.eye_page_cal_start_ignore, adjustment.calibrationStartIgnoreMs)
        binding.tvCalGapResetLabel.text = getString(R.string.eye_page_cal_gap_reset, adjustment.calibrationGapResetMs)
        binding.tvCalWindowLabel.text = getString(R.string.eye_page_cal_window, adjustment.calibrationSampleWindowMs)
        binding.tvCalNoiseLimitLabel.text = getString(
            R.string.eye_page_cal_noise_limit, String.format(Locale.ROOT, "%.3f", adjustment.calibrationNoiseLimitPermille / 1000f))
        binding.tvCalRetryLabel.text = getString(R.string.eye_page_cal_retry, adjustment.calibrationRetryCount)
        binding.tvCalPrepareLabel.text = getString(R.string.eye_page_cal_prepare, adjustment.calibrationPrepareMs)
        binding.tvCalTimeoutLabel.text = getString(R.string.eye_page_cal_timeout, adjustment.calibrationTimeoutMs)
        binding.tvStaleFrameLabel.text = getString(R.string.eye_page_stale_frame, adjustment.staleFrameMs)
        binding.tvTakeoverTargetLabel.text = getString(R.string.eye_page_takeover_target, adjustment.takeoverTargetLuma)
        binding.tvTakeoverIntervalLabel.text = getString(R.string.eye_page_takeover_interval, adjustment.takeoverIntervalMs)
        binding.tvTakeoverGainExpLabel.text = getString(R.string.eye_page_takeover_gain_exp, adjustment.takeoverGainExpPercent)
        binding.tvTakeoverMaxStepLabel.text = getString(R.string.eye_page_takeover_max_step, adjustment.takeoverMaxStepPercent)
        binding.tvMeterStepLabel.text = getString(R.string.eye_page_meter_step, adjustment.meterStep)
        binding.tvFaceDetectConfLabel.text = getString(
            R.string.eye_page_face_detect_conf, adjustment.faceDetectConfidence)
        binding.tvFacePresenceConfLabel.text = getString(
            R.string.eye_page_face_presence_conf, adjustment.facePresenceConfidence)
        binding.tvFaceTrackConfLabel.text = getString(
            R.string.eye_page_face_track_conf, adjustment.faceTrackingConfidence)
        binding.tvMaxFacesLabel.text = getString(
            R.string.eye_page_max_faces, adjustment.maxFaces)
        binding.tvMinEyeWidthLabel.text = getString(
            R.string.eye_page_min_eye_width, adjustment.minEyeWidthPx)
        binding.tvMinEyeApertureLabel.text = getString(
            R.string.eye_page_min_eye_aperture, adjustment.minEyeAperturePercent)
        binding.tvMaxEyeDiffLabel.text = getString(
            R.string.eye_page_max_eye_diff, adjustment.maxEyeDiffPercent)
        binding.tvMinInterEyeLabel.text = getString(
            R.string.eye_page_min_inter_eye, adjustment.minInterEyeWidthPx)
        binding.tvIsoLabel.text = getString(R.string.eye_page_image_iso, adjustment.iso)
        binding.tvExposureLabel.text = getString(
            R.string.eye_page_image_exposure, formatExposure(adjustment.exposureNs))
        binding.tvNoiseLabel.text = getString(
            R.string.eye_page_image_noise, noiseModeName(adjustment.noiseReduction))
        binding.tvAntibandingLabel.text = getString(
            R.string.eye_page_image_antibanding, antibandingName(adjustment.antibanding))
        binding.tvCaptureSizeLabel.text = getString(
            R.string.eye_page_image_capture_size, effectiveSize.ifEmpty { "—" })
        refreshExposureCompensation()
        applyingControls = previousApplying
    }

    private fun effectiveCaptureSize(): String {
        val sizes = capabilities?.captureSizes.orEmpty()
        if (adjustment.captureSize.isNotEmpty() && sizes.any { it.asConfig() == adjustment.captureSize }) {
            return adjustment.captureSize
        }
        return capabilities?.selectedSize?.asConfig().orEmpty()
    }

    private fun buildShutterStops(cap: EyeCameraCapabilities): List<Long> {
        if (!cap.manualSensorSupported || cap.exposureMinNs <= 0L ||
            cap.exposureMaxNs <= cap.exposureMinNs) return emptyList()
        val min = cap.exposureMinNs
        val max = cap.exposureMaxNs
        val values = mutableListOf<Long>()
        for (denom in SHUTTER_DENOMINATORS) {
            val ns = (1_000_000_000.0 / denom).roundToLong()
            if (ns in min..max) values.add(ns)
        }
        values.add(min)
        values.add(max)
        return values.distinct().sorted()
    }

    private fun nearestShutterIndex(ns: Long): Int {
        if (shutterStops.isEmpty()) return 0
        val clamped = ns.coerceIn(shutterStops.first(), shutterStops.last())
        var best = 0
        var bestDiff = Long.MAX_VALUE
        for (i in shutterStops.indices) {
            val diff = abs(shutterStops[i] - clamped)
            if (diff < bestDiff) {
                bestDiff = diff
                best = i
            }
        }
        return best
    }

    /** 摄影格式快门：不足 1 秒显示 1/x s；极慢快门才显示秒。 */
    private fun formatExposure(ns: Long): String {
        if (ns <= 0L) return "—"
        val seconds = ns / 1_000_000_000.0
        if (seconds >= 1.0) {
            val text = String.format(Locale.ROOT, "%.1f", seconds)
                .trimEnd('0').trimEnd('.')
            return "$text s"
        }
        val denom = 1.0 / seconds
        val text = if (denom >= 10.0) {
            denom.roundToInt().toString()
        } else {
            val rounded = (denom * 10.0).roundToInt() / 10.0
            if (rounded == rounded.toInt().toDouble()) rounded.toInt().toString()
            else String.format(Locale.ROOT, "%.1f", rounded)
        }
        return "1/$text s"
    }

    private fun takeoverSupported(cap: EyeCameraCapabilities?): Boolean =
        cap != null && cap.manualSensorSupported && cap.isoMax > 0 && cap.exposureMaxNs > 0

    private fun aeFpsLabel(cap: EyeCameraCapabilities?): String {
        val lower = adjustment.aeFpsLower
        if (cap == null || lower <= 0) {
            return getString(R.string.eye_page_image_ae_fps_default)
        }
        val range = cap.aeFpsRanges.filter { it.min == lower }.maxByOrNull { it.max }
        if (range == null) return getString(R.string.eye_page_image_ae_fps_default)
        return getString(R.string.eye_page_image_ae_fps, lower, range.min, range.max)
    }

    private fun noiseModeName(mode: Int): String = when (mode) {
        -1 -> getString(R.string.eye_page_image_mode_default)
        0 -> "OFF"
        1 -> "FAST"
        2 -> "HIGH_QUALITY"
        3 -> "MINIMAL"
        4 -> "ZERO_SHUTTER_LAG"
        else -> mode.toString()
    }

    private fun antibandingName(mode: Int): String = when (mode) {
        -1 -> getString(R.string.eye_page_image_mode_default)
        0 -> "OFF"
        1 -> "50Hz"
        2 -> "60Hz"
        3 -> "AUTO"
        else -> mode.toString()
    }

    private fun aeModeName(mode: Int): String = when (mode) {
        0 -> "OFF"
        1 -> "ON"
        2 -> "AUTO_FLASH"
        3 -> "ALWAYS_FLASH"
        4 -> "AUTO_FLASH_REDEYE"
        5 -> "LOW_LIGHT_BOOST"
        else -> mode.toString()
    }

    private fun renderTelemetry(telemetry: EyeCameraTelemetry) {
        val aeText = if (telemetry.takeoverActive) "接管" else aeModeName(telemetry.aeMode)
        binding.tvCameraActual.text = getString(
            R.string.eye_page_camera_actual,
            telemetry.iso,
            formatExposure(telemetry.exposureNs),
            String.format(Locale.ROOT, "%.1f", telemetry.fps),
            String.format(Locale.ROOT, "%.2fx", telemetry.zoom.coerceAtLeast(1f)),
            aeText,
            telemetry.aeFpsRange?.toString() ?: getString(R.string.eye_page_image_mode_default)
        )
    }

    private fun renderStats(stats: EyeRecognitionStats) {
        if (stats.frames == 0) {
            binding.tvQualityStats.setText(R.string.eye_page_quality_waiting)
            return
        }
        val frames = stats.frames
        val faceRate = (stats.faceDetected * 100f / frames).roundToInt()
        val trackRate = (stats.tracking * 100f / frames).roundToInt()
        val eyeWidth = String.format(Locale.ROOT, "%.1f", stats.eyeWidthPx)
        val jitter = String.format(Locale.ROOT, "%.4f", stats.jitter)
        val fps = String.format(Locale.ROOT, "%.1f", stats.fps)
        binding.tvQualityStats.text = getString(R.string.eye_page_quality_state, stateName(stats.lastState)) +
                "\n" + getString(R.string.eye_page_quality_rates, faceRate, trackRate) +
                "\n" + getString(R.string.eye_page_quality_detail, eyeWidth, jitter) +
                "\n" + getString(R.string.eye_page_quality_speed, fps, stats.averageFrameMs.roundToInt()) +
                "\n" + getString(
            R.string.eye_page_quality_failures,
            stats.noFace, stats.multipleFaces, stats.eyesClosed, stats.tooFar,
            stats.inconsistentEyes, stats.invalidLandmarks
        )
    }

    private fun stateName(state: GazeTrackingState): String = getString(
        when (state) {
            GazeTrackingState.TRACKING -> R.string.eye_page_state_tracking
            GazeTrackingState.NO_FACE -> R.string.eye_page_state_no_face
            GazeTrackingState.MULTIPLE_FACES -> R.string.eye_page_state_multiple_faces
            GazeTrackingState.EYES_CLOSED -> R.string.eye_page_state_eyes_closed
            GazeTrackingState.TOO_FAR -> R.string.eye_page_state_too_far
            GazeTrackingState.INCONSISTENT_EYES -> R.string.eye_page_state_inconsistent_eyes
            GazeTrackingState.INVALID_LANDMARKS -> R.string.eye_page_state_invalid_landmarks
        }
    )

    private fun applyCapabilities(cap: EyeCameraCapabilities?) {
        applyingControls = true
        capabilities = cap
        if (cap == null) {
            noiseOptions = listOf(-1)
            antibandingOptions = listOf(-1)
            aeFpsLowerOptions = listOf(0)
            shutterStops = emptyList()
            maxZoom = 1f
            configureSeek(binding.seekNoise, 1)
            configureSeek(binding.seekAntibanding, 1)
            configureSeek(binding.seekCaptureSize, 0)
            configureSeek(binding.seekAeFps, 1)
            binding.seekEv.max = 0
            applyingControls = false
            refreshControls()
            return
        }
        noiseOptions = listOf(-1) + cap.noiseReductionModes
        antibandingOptions = listOf(-1) + cap.antibandingModes
        aeFpsLowerOptions = listOf(0) + cap.aeFpsRanges.map { it.min }.distinct().sorted()
        shutterStops = buildShutterStops(cap)
        maxZoom = cap.maxZoom.coerceAtLeast(1f)
        configureSeek(binding.seekNoise, noiseOptions.size)
        configureSeek(binding.seekAntibanding, antibandingOptions.size)
        configureSeek(binding.seekCaptureSize, cap.captureSizes.size)
        configureSeek(binding.seekAeFps, aeFpsLowerOptions.size)

        val exposure = cap.exposure
        val evSupported = exposure.supported && exposure.maxSteps > exposure.minSteps
        if (evSupported) {
            val clamped = adjustment.evSteps.coerceIn(exposure.minSteps, exposure.maxSteps)
            if (clamped != adjustment.evSteps) {
                adjustment = adjustment.copy(evSteps = clamped)
                saveAndApply()
            }
            binding.seekEv.max = exposure.maxSteps - exposure.minSteps
        } else {
            binding.seekEv.max = 0
        }
        if (!cap.lowLightBoostSupported && adjustment.lowLightBoost) {
            adjustment = adjustment.copy(lowLightBoost = false)
            saveAndApply()
        }
        if (!takeoverSupported(cap) && adjustment.takeoverExposure) {
            adjustment = adjustment.copy(takeoverExposure = false)
            saveAndApply()
        }
        if (adjustment.aeFpsLower != 0 && adjustment.aeFpsLower !in aeFpsLowerOptions) {
            adjustment = adjustment.copy(aeFpsLower = 0)
            saveAndApply()
        }
        if (adjustment.zoom < 1f || adjustment.zoom > maxZoom) {
            adjustment = adjustment.copy(zoom = adjustment.zoom.coerceIn(1f, maxZoom))
            saveAndApply()
        }
        if (cap.manualSensorSupported) {
            var changed = false
            var next = adjustment
            if (next.iso !in cap.isoMin..cap.isoMax) {
                next = next.copy(iso = next.iso.coerceIn(cap.isoMin, cap.isoMax))
                changed = true
            }
            if (next.exposureNs !in cap.exposureMinNs..cap.exposureMaxNs) {
                next = next.copy(exposureNs = next.exposureNs.coerceIn(
                    cap.exposureMinNs, cap.exposureMaxNs))
                changed = true
            }
            if (changed) {
                adjustment = next
                saveAndApply()
            }
        } else if (adjustment.manualExposure) {
            adjustment = adjustment.copy(manualExposure = false)
            saveAndApply()
        }
        applyingControls = false
        refreshControls()
    }

    private fun refreshExposureCompensation() {
        val cap = capabilities?.exposure
        val supported = cap?.supported == true && cap.maxSteps > cap.minSteps
        if (supported && cap != null) {
            val steps = adjustment.evSteps.coerceIn(cap.minSteps, cap.maxSteps)
            binding.seekEv.progress = steps - cap.minSteps
            binding.tvEvLabel.text = getString(
                R.string.eye_page_image_ev, formatEv(steps * cap.stepEv))
        } else {
            binding.seekEv.progress = 0
            binding.tvEvLabel.setText(R.string.eye_page_image_ev_unsupported)
        }
    }

    private fun formatEv(ev: Float): String {
        if (abs(ev) < 0.001f) return "0 EV"
        val text = String.format(Locale.ROOT, "%+.2f", ev).trimEnd('0').trimEnd('.')
        return "$text EV"
    }

    override fun onDismiss(dialog: DialogInterface) {
        super.onDismiss(dialog)
        (activity as? ReadBookActivity)?.onEyeImageDialogDismissed(this)
    }

    private companion object {
        val SHUTTER_DENOMINATORS = listOf(
            40000.0, 32000.0, 25000.0, 20000.0, 16000.0, 12500.0, 10000.0,
            8000.0, 6400.0, 5000.0, 4000.0, 3200.0, 2500.0, 2000.0, 1600.0,
            1250.0, 1000.0, 800.0, 640.0, 500.0, 400.0, 320.0, 250.0, 200.0,
            160.0, 125.0, 100.0, 80.0, 64.0, 50.0, 40.0, 32.0, 25.0, 20.0,
            16.0, 13.0, 10.0, 8.0, 6.0, 5.0, 4.0, 3.0, 2.5, 2.0
        )
    }
}
