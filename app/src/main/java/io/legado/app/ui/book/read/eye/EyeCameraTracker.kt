// 源自 Sun-QAQ/legado (28f718fa8b0dce3df3ca7210211fadbb165383b7)，按本项目阅读器适配。
// SPDX-License-Identifier: GPL-3.0-only
package io.legado.app.ui.book.read.eye

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageFormat
import android.graphics.Matrix
import android.graphics.Rect
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import android.media.Image
import android.media.ImageReader
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.SystemClock
import android.util.Range
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.facelandmarker.FaceLandmarker
import io.legado.app.constant.AppLog
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToInt

/** Owns camera and inference on one worker. Images never leave the device or get saved. */
internal class EyeCameraTracker(
    private val context: Context,
    private val displayDegrees: Int,
    initialAdjustment: EyeImageAdjustment,
    initialPreviewConsumer: ((Bitmap) -> Unit)?,
    initialStatsConsumer: ((EyeRecognitionStats) -> Unit)?,
    private val onSample: (GazeObservation, Long) -> Unit,
    private val onCapabilities: (EyeCameraCapabilities) -> Unit,
    private val onError: (Throwable) -> Unit
) {
    private val thread = HandlerThread("EyePageTracker").apply { start() }
    private val worker = Handler(thread.looper)
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var active = true
    @Volatile private var adjustment = initialAdjustment
    @Volatile private var previewConsumer = initialPreviewConsumer
    @Volatile private var statsConsumer: ((EyeRecognitionStats) -> Unit)? = initialStatsConsumer
    @Volatile private var telemetryConsumer: ((EyeCameraTelemetry) -> Unit)? = null
    private var lastCaptureTs = 0L
    private var captureFps = 0f
    private var telemetryReportAt = 0L
    @Volatile private var takeoverActive = false
    private var takeoverExposureNs = 0L
    private var takeoverIso = 0
    private var takeoverReady = false
    private var takeoverEvalAt = 0L
    private var takeoverLogAt = 0L
    private var lastRawLuma = 0f
    private var lastActualIso = 0
    private var lastActualExposureNs = 0L
    private val captureCallback = object : CameraCaptureSession.CaptureCallback() {
        override fun onCaptureCompleted(
            session: CameraCaptureSession,
            request: CaptureRequest,
            result: TotalCaptureResult
        ) {
            val ts = result.get(CaptureResult.SENSOR_TIMESTAMP) ?: 0L
            if (ts > lastCaptureTs && lastCaptureTs > 0L) {
                val instant = 1_000_000_000f / (ts - lastCaptureTs)
                captureFps = if (captureFps <= 0f) instant else captureFps * 0.8f + instant * 0.2f
            }
            lastCaptureTs = ts
            val now = SystemClock.uptimeMillis()
            val iso = result.get(CaptureResult.SENSOR_SENSITIVITY) ?: 0
            val exposureNs = result.get(CaptureResult.SENSOR_EXPOSURE_TIME) ?: 0L
            val aeMode = result.get(CaptureResult.CONTROL_AE_MODE) ?: -1
            val range = result.get(CaptureResult.CONTROL_AE_TARGET_FPS_RANGE)
                ?.let { EyeFpsRange(it.lower, it.upper) }
            lastActualIso = iso
            lastActualExposureNs = exposureNs
            if (telemetryConsumer == null) return
            if (now - telemetryReportAt < TELEMETRY_INTERVAL_MS) return
            telemetryReportAt = now
            val telemetry = EyeCameraTelemetry(
                iso = iso,
                exposureNs = exposureNs,
                aeMode = aeMode,
                fps = captureFps,
                zoom = resultZoom(result),
                aeFpsRange = range,
                takeoverActive = takeoverActive
            )
            main.post { if (active) telemetryConsumer?.invoke(telemetry) }
        }
    }
    @Volatile private var capabilities: EyeCameraCapabilities? = null
    @Volatile private var availableCaptureSizes: List<EyeCaptureSize> = emptyList()
    @Volatile private var defaultCaptureSize = EyeCaptureSize(640, 480)
    @Volatile private var selectedSize = EyeCaptureSize(640, 480)
    private var activeArray: Rect? = null
    private var zoomRatioSupported = false
    private val enhancer = EyeFrameEnhancer()
    private val monitor = EyeRecognitionMonitor()
    private var statsReportAt = 0L
    private var camera: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    private var reader: ImageReader? = null
    private var landmarker: FaceLandmarker? = null
    private var rotation = 0
    private val cadence = GazeProcessingCadence(initialAdjustment.sampleFps)
    private val rebuildLandmarkerRunnable = Runnable {
        if (!active) return@Runnable
        try {
            landmarker?.close()
            landmarker = buildLandmarker(adjustment)
            AppLog.putDebug("眼动模型参数重建：faces=${adjustment.maxFaces} conf=${adjustment.faceDetectConfidence}/${adjustment.facePresenceConfidence}/${adjustment.faceTrackingConfidence}")
        } catch (e: Exception) {
            fail(e)
        } catch (e: LinkageError) {
            fail(e)
        }
    }
    private var reportAt = 0L
    private var frameCount = 0
    private var maxProcessingMs = 0L
    private val trackingCounts = mutableMapOf<GazeTrackingState, Int>()

    init {
        worker.post {
            try {
                if (active) open()
            } catch (e: Exception) {
                fail(e)
            } catch (e: LinkageError) {
                fail(e)
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun open() {
        val manager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        val id = manager.cameraIdList.firstOrNull {
            manager.getCameraCharacteristics(it).get(CameraCharacteristics.LENS_FACING) ==
                    CameraCharacteristics.LENS_FACING_FRONT
        } ?: error("未找到前置摄像头")
        val characteristics = manager.getCameraCharacteristics(id)
        rotation = ((characteristics.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 0)
                + displayDegrees) % 360
        val sizes = characteristics.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
            ?.getOutputSizes(ImageFormat.YUV_420_888).orEmpty()
        val captureSizes = sizes.map { EyeCaptureSize(it.width, it.height) }
            .sortedBy { it.width * it.height }
        if (captureSizes.isEmpty()) error("前置摄像头不支持图像采集")
        availableCaptureSizes = captureSizes
        defaultCaptureSize = sizes.filter { it.width <= 640 && it.height <= 640 }
            .maxByOrNull { it.width * it.height }
            ?.let { EyeCaptureSize(it.width, it.height) }
            ?: captureSizes.first()
        selectedSize = resolveCaptureSize(adjustment.captureSize) ?: defaultCaptureSize
        val size = selectedSize

        val fpsRanges = characteristics
            .get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES)
            ?.toList().orEmpty()
        val fpsMaxOptions = fpsRanges.map { it.upper }.distinct().sorted()
        val aeFpsRanges = fpsRanges
            .map { EyeFpsRange(it.lower, it.upper) }
            .distinct()
            .sortedWith(compareBy({ it.min }, { it.max }))
        activeArray = characteristics.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE)
        val zoomRatioRange = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            characteristics.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE)
        } else null
        zoomRatioSupported = zoomRatioRange != null && zoomRatioRange.upper > 1f
        val maxZoom = if (zoomRatioRange != null && zoomRatioRange.upper > 1f) {
            zoomRatioRange.upper.coerceAtLeast(1f)
        } else {
            characteristics.get(CameraCharacteristics.SCALER_AVAILABLE_MAX_DIGITAL_ZOOM)
                ?.coerceAtLeast(1f) ?: 1f
        }
        val noiseModes = characteristics
            .get(CameraCharacteristics.NOISE_REDUCTION_AVAILABLE_NOISE_REDUCTION_MODES)
            ?.toList()?.sorted().orEmpty()
        val antibandingModes = characteristics
            .get(CameraCharacteristics.CONTROL_AE_AVAILABLE_ANTIBANDING_MODES)
            ?.toList()?.sorted().orEmpty()
        val aeModes = characteristics
            .get(CameraCharacteristics.CONTROL_AE_AVAILABLE_MODES)
            ?.toList().orEmpty()
        val lowLightBoostSupported = aeModes.contains(
            CaptureRequest.CONTROL_AE_MODE_ON_LOW_LIGHT_BOOST_BRIGHTNESS_PRIORITY
        )

        AppLog.put("眼动摄像头准备：camera=$id size=${size.width}x${size.height} rotation=$rotation display=$displayDegrees sizes=${captureSizes.size} fps=${aeFpsRanges} zoom=$maxZoom ratio=$zoomRatioSupported")
        val compensationRange = characteristics.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_RANGE)
        val compensationStep = characteristics.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_STEP)
        val stepEv = compensationStep?.toFloat() ?: 0f
        val compensationSupported = compensationRange != null && stepEv > 0f
                && (compensationRange.lower < 0 || compensationRange.upper > 0)
        val exposureCapability = if (compensationSupported) {
            EyeExposureCapability(compensationRange!!.lower, compensationRange.upper, stepEv, true)
        } else {
            EyeExposureCapability(0, 0, 0f, false)
        }
        val hardwareCaps = characteristics
            .get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES)
            ?.toList().orEmpty()
        val manualSensorSupported = hardwareCaps.contains(
            CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_SENSOR
        )
        val isoRange = characteristics.get(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE)
        val exposureRange = characteristics.get(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE)
        val maxUpperFps = fpsMaxOptions.maxOrNull() ?: 30
        val minFrameDurationNs = if (maxUpperFps > 0) 1_000_000_000L / maxUpperFps else 33_333_333L
        val maxFrameDurationNs = characteristics
            .get(CameraCharacteristics.SENSOR_INFO_MAX_FRAME_DURATION)
            ?.takeIf { it > 0L } ?: 0L
        val cameraCapabilities = EyeCameraCapabilities(
            exposure = exposureCapability,
            noiseReductionModes = noiseModes,
            antibandingModes = antibandingModes,
            lowLightBoostSupported = lowLightBoostSupported,
            captureSizes = captureSizes,
            selectedSize = size,
            manualSensorSupported = manualSensorSupported && isoRange != null && exposureRange != null,
            isoMin = isoRange?.lower ?: 0,
            isoMax = isoRange?.upper ?: 0,
            exposureMinNs = exposureRange?.lower ?: 0L,
            exposureMaxNs = exposureRange?.upper ?: 0L,
            minFrameDurationNs = minFrameDurationNs,
            maxFrameDurationNs = maxFrameDurationNs,
            aeFpsRanges = aeFpsRanges,
            maxZoom = maxZoom
        )
        capabilities = cameraCapabilities
        AppLog.put("眼动摄像头能力：ev=${exposureCapability.supported}/${exposureCapability.minSteps}..${exposureCapability.maxSteps}@$stepEv fps=$fpsMaxOptions noise=$noiseModes antiband=$antibandingModes lowLightBoost=$lowLightBoostSupported manual=$manualSensorSupported iso=${isoRange?.lower}..${isoRange?.upper} exp=${exposureRange?.lower}..${exposureRange?.upper}ns maxFrame=$maxFrameDurationNs")
        main.post { if (active) onCapabilities(cameraCapabilities) }
        landmarker = buildLandmarker(adjustment)
        if (!active) return
        reader = ImageReader.newInstance(size.width, size.height, ImageFormat.YUV_420_888, 2)
            .apply { setOnImageAvailableListener({ processImage(it) }, worker) }
        manager.openCamera(id, object : CameraDevice.StateCallback() {
            override fun onOpened(device: CameraDevice) {
                if (!active) {
                    device.close()
                    return
                }
                camera = device
                createSession(device)
            }

            override fun onDisconnected(device: CameraDevice) {
                device.close()
                fail(IllegalStateException("前置摄像头已断开"))
            }

            override fun onError(device: CameraDevice, error: Int) {
                device.close()
                fail(IllegalStateException("无法打开前置摄像头 ($error)"))
            }
        }, worker)
    }

    private fun resolveCaptureSize(config: String): EyeCaptureSize? {
        val parsed = EyeCaptureSize.parse(config) ?: return null
        return availableCaptureSizes.firstOrNull { it == parsed }
    }

    private fun buildLandmarker(value: EyeImageAdjustment): FaceLandmarker =
        FaceLandmarker.createFromOptions(context,
            FaceLandmarker.FaceLandmarkerOptions.builder()
                .setBaseOptions(BaseOptions.builder()
                    .setModelAssetPath("eye_page/face_landmarker.task").build())
                .setRunningMode(RunningMode.VIDEO)
                .setNumFaces(value.maxFaces.coerceIn(1, 3))
                .setMinFaceDetectionConfidence(value.faceDetectConfidence.coerceIn(10, 90) / 100f)
                .setMinFacePresenceConfidence(value.facePresenceConfidence.coerceIn(10, 90) / 100f)
                .setMinTrackingConfidence(value.faceTrackingConfidence.coerceIn(10, 90) / 100f)
                .build())

    @Suppress("DEPRECATION")
    private fun createSession(device: CameraDevice) {
        try {
            val surface = reader?.surface ?: return
            device.createCaptureSession(listOf(surface), object : CameraCaptureSession.StateCallback() {
                override fun onConfigured(configured: CameraCaptureSession) {
                    if (!active) {
                        configured.close()
                        return
                    }
                    session = configured
                    try {
                        applyRepeatingRequest(configured)
                    } catch (e: Exception) {
                        fail(e)
                    }
                }

                override fun onConfigureFailed(configured: CameraCaptureSession) {
                    configured.close()
                    fail(IllegalStateException("无法启动前置摄像头采集"))
                }
            }, worker)
        } catch (e: Exception) {
            fail(e)
        }
    }

    private fun applyRepeatingRequest(configured: CameraCaptureSession) {
        val device = camera ?: return
        val surface = reader?.surface ?: return
        val a = adjustment
        val caps = capabilities
        val manual = a.manualExposure && caps?.manualSensorSupported == true
        val takeover = caps != null && takeoverEnabled(a, caps)
        takeoverActive = takeover
        val builder = device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
            addTarget(surface)
            if (caps != null && (manual || takeover)) {
                set(CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_AUTO)
                set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_OFF)
                val exposure: Long
                val iso: Int
                val frameDuration: Long
                if (takeover) {
                    val frameNs = takeoverFrameNs(a, caps)
                    val minExposure = caps.exposureMinNs.coerceAtLeast(1L)
                    val maxExposure = minOf(caps.exposureMaxNs, frameNs).coerceAtLeast(minExposure)
                    if (!takeoverReady) initTakeover(a, caps)
                    exposure = takeoverExposureNs.coerceIn(minExposure, maxExposure)
                    takeoverExposureNs = exposure
                    iso = takeoverIso.coerceIn(caps.isoMin, caps.isoMax)
                    takeoverIso = iso
                    // 曝光饱和后把帧时长延展到 1/下限，让实际帧率真正降到设定下限；
                    // 曝光未饱和时保持正常帧率。只在长曝光时延展，避免短曝光配长帧时长触发 HAL 卡死。
                    val baseFrame = maxOf(exposure, caps.minFrameDurationNs)
                    val targetFrame = if (exposure >= maxExposure) maxOf(baseFrame, frameNs) else baseFrame
                    // 实验：不再按 SENSOR_INFO_MAX_FRAME_DURATION 夹断，直接请求设定下限。
                    frameDuration = targetFrame
                } else {
                    exposure = a.exposureNs.coerceIn(caps.exposureMinNs, caps.exposureMaxNs)
                    iso = a.iso.coerceIn(caps.isoMin, caps.isoMax)
                    frameDuration = maxOf(exposure, caps.minFrameDurationNs).coerceAtMost(
                        caps.maxFrameDurationNs.takeIf { it > 0L } ?: Long.MAX_VALUE
                    )
                }
                set(CaptureRequest.SENSOR_EXPOSURE_TIME, exposure)
                set(CaptureRequest.SENSOR_SENSITIVITY, iso)
                set(CaptureRequest.SENSOR_FRAME_DURATION, frameDuration)
            } else {
                set(CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_AUTO)
                set(
                    CaptureRequest.CONTROL_AE_MODE,
                    if (a.lowLightBoost && caps?.lowLightBoostSupported == true) {
                        CaptureRequest.CONTROL_AE_MODE_ON_LOW_LIGHT_BOOST_BRIGHTNESS_PRIORITY
                    } else {
                        CaptureRequest.CONTROL_AE_MODE_ON
                    }
                )
                val exposure = caps?.exposure
                if (exposure?.supported == true) {
                    set(
                        CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION,
                        a.evSteps.coerceIn(exposure.minSteps, exposure.maxSteps)
                    )
                }
                if (caps != null && a.aeFpsLower > 0) {
                    val range = caps.aeFpsRanges
                        .filter { it.min == a.aeFpsLower }
                        .maxByOrNull { it.max }
                    if (range != null) {
                        set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE,
                            Range(range.min, range.max))
                    }
                }
                set(CaptureRequest.CONTROL_AE_LOCK, a.aeLock)
            }
            if (caps != null && caps.maxZoom > 1f) {
                val zoom = a.zoom.coerceIn(1f, caps.maxZoom)
                if (zoomRatioSupported && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    set(CaptureRequest.CONTROL_ZOOM_RATIO, zoom)
                } else if (zoom > 1f) {
                    cropRegionForZoom(zoom)?.let { set(CaptureRequest.SCALER_CROP_REGION, it) }
                }
            }
            if (a.noiseReduction >= 0) {
                set(CaptureRequest.NOISE_REDUCTION_MODE, a.noiseReduction)
            }
            if (a.antibanding >= 0) {
                set(CaptureRequest.CONTROL_AE_ANTIBANDING_MODE, a.antibanding)
            }
        }
        configured.setRepeatingRequest(builder.build(), captureCallback, worker)
    }

    private fun cropRegionForZoom(zoom: Float): Rect? {
        val active = activeArray ?: return null
        val width = (active.width() / zoom).roundToInt().coerceIn(1, active.width())
        val height = (active.height() / zoom).roundToInt().coerceIn(1, active.height())
        val left = active.left + (active.width() - width) / 2
        val top = active.top + (active.height() - height) / 2
        return Rect(left, top, left + width, top + height)
    }

    private fun resultZoom(result: TotalCaptureResult): Float {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            result.get(CaptureResult.CONTROL_ZOOM_RATIO)?.let { return it }
        }
        val crop = result.get(CaptureResult.SCALER_CROP_REGION) ?: return 1f
        val active = activeArray ?: return 1f
        if (crop.width() <= 0) return 1f
        return active.width().toFloat() / crop.width()
    }

    private fun requestRepeatingRefresh() {
        worker.post {
            if (!active) return@post
            try {
                session?.let { applyRepeatingRequest(it) }
            } catch (e: Exception) {
                fail(e)
            }
        }
    }

    private fun takeoverEnabled(a: EyeImageAdjustment, caps: EyeCameraCapabilities?): Boolean =
        caps != null && a.takeoverExposure && !a.manualExposure && !a.aeLock &&
                caps.manualSensorSupported && caps.isoMax > 0 &&
                caps.exposureMinNs > 0 && caps.exposureMaxNs > 0

    /** 接管帧率下限对应的帧时长，夹在传感器支持范围内。 */
    private fun takeoverFrameNs(a: EyeImageAdjustment, caps: EyeCameraCapabilities): Long {
        val raw = (1_000_000_000L / a.takeoverFpsFloor.coerceIn(1, 30)).coerceAtLeast(1L)
        val minFrame = caps.minFrameDurationNs.coerceAtLeast(1L)
        return raw.coerceAtLeast(minFrame)
    }

    /** 开关刚接管时从当前实际曝光起步，避免画面跳变；ISO 直接锁到上限。 */
    private fun initTakeover(a: EyeImageAdjustment, caps: EyeCameraCapabilities) {
        val frameNs = takeoverFrameNs(a, caps)
        val minExposure = caps.exposureMinNs.coerceAtLeast(1L)
        val maxExposure = minOf(caps.exposureMaxNs, frameNs).coerceAtLeast(minExposure)
        val start = when {
            lastActualExposureNs > 0L -> lastActualExposureNs
            else -> maxOf(minExposure, caps.minFrameDurationNs)
        }
        takeoverExposureNs = start.coerceIn(minExposure, maxExposure)
        takeoverIso = caps.isoMax
        takeoverReady = true
        takeoverEvalAt = 0L
        AppLog.put("眼动接管曝光启动：floor=${a.takeoverFpsFloor} frameNs=$frameNs exposureNs=$takeoverExposureNs iso=$takeoverIso ev=${a.evSteps}")
    }

    /**
     * 程序 AE：测光只用处理前的原始 Y 平均亮度，目标 = 100 × 2^EV。
     * ISO 默认锁上限；快门到上限仍不够才升 ISO（本来已在上限），太亮时先缩快门、再到下限后降 ISO。
     */
    private fun updateTakeoverExposure(luma: Float, now: Long) {
        val caps = capabilities ?: return
        val a = adjustment
        if (!takeoverEnabled(a, caps)) {
            takeoverReady = false
            return
        }
        if (!takeoverReady) {
            initTakeover(a, caps)
            requestRepeatingRefresh()
            return
        }
        if (now - takeoverEvalAt < a.takeoverIntervalMs.toLong()) return
        takeoverEvalAt = now
        val frameNs = takeoverFrameNs(a, caps)
        val minExposure = caps.exposureMinNs.coerceAtLeast(1L)
        val maxExposure = minOf(caps.exposureMaxNs, frameNs).coerceAtLeast(minExposure)
        val ev = if (caps.exposure.supported) a.evSteps * caps.exposure.stepEv else 0f
        val target = (a.takeoverTargetLuma * 2.0.pow(ev.toDouble()).toFloat()).coerceIn(1f, 255f)
        // 首帧或纯黑画面 luma 会是 0~1，不能跳过，否则暗处永远不调整；低亮度按 1 处理走最大提亮步进。
        val ratio = (target / luma.coerceAtLeast(1f)).coerceIn(0.05f, 20f)
        val maxStep = a.takeoverMaxStepPercent.coerceIn(105, 400) / 100f
        val scale = ratio.pow(a.takeoverGainExpPercent.coerceIn(10, 100) / 100f)
            .coerceIn(1f / maxStep, maxStep)
        val curExposure = takeoverExposureNs.coerceIn(minExposure, maxExposure)
        val curIso = takeoverIso.coerceIn(caps.isoMin, caps.isoMax)
        val want = curExposure * scale
        val newExposure: Long
        val newIso: Int
        when {
            want > maxExposure -> {
                newExposure = maxExposure
                newIso = (curIso * (want / maxExposure)).roundToInt()
                    .coerceIn(caps.isoMin, caps.isoMax)
            }
            want < minExposure -> {
                newExposure = minExposure
                newIso = (curIso * (want / minExposure)).roundToInt()
                    .coerceIn(caps.isoMin, caps.isoMax)
            }
            else -> {
                newExposure = want.toLong().coerceIn(minExposure, maxExposure)
                newIso = curIso
            }
        }
        val exposureChanged = abs(newExposure - curExposure) > maxOf(200_000L, curExposure / 100)
        val isoChanged = newIso != curIso
        if (exposureChanged || isoChanged) {
            takeoverExposureNs = newExposure
            takeoverIso = newIso
            requestRepeatingRefresh()
        }
        if (now - takeoverLogAt >= 1000L) {
            takeoverLogAt = now
            AppLog.putDebug("眼动接管曝光：luma=${"%.1f".format(luma)} target=${"%.1f".format(target)} exposureNs=$newExposure iso=$newIso ev=${"%.2f".format(ev)} floor=${a.takeoverFpsFloor}")
        }
    }

    /** 主线程调用：更新软件影调参数与相机采集参数。 */
    fun setAdjustment(value: EyeImageAdjustment) {
        val old = adjustment
        adjustment = value
        cadence.setFps(value.sampleFps)
        if (!value.takeoverExposure || value.manualExposure || value.aeLock) {
            takeoverReady = false
        }
        val cameraChanged = !value.sameCameraSetup(old)
        val visionChanged = !value.sameVisionSettings(old)
        val requestedSize = if (value.captureSize.isEmpty()) {
            defaultCaptureSize
        } else {
            resolveCaptureSize(value.captureSize)
        }
        val sizeChanged = requestedSize != null && requestedSize != selectedSize
        if (!cameraChanged && !sizeChanged && !visionChanged) return
        worker.post {
            if (!active) return@post
            try {
                if (visionChanged) {
                    worker.removeCallbacks(rebuildLandmarkerRunnable)
                    worker.postDelayed(rebuildLandmarkerRunnable, MODEL_REBUILD_DELAY_MS)
                }
                if (sizeChanged && requestedSize != null) {
                    reconfigure(requestedSize)
                } else if (cameraChanged) {
                    session?.let { applyRepeatingRequest(it) }
                }
            } catch (e: Exception) {
                fail(e)
            }
        }
    }

    private fun reconfigure(size: EyeCaptureSize) {
        val device = camera ?: return
        AppLog.put("眼动摄像头切换采集分辨率：${size.width}x${size.height}")
        val newReader = ImageReader.newInstance(size.width, size.height, ImageFormat.YUV_420_888, 2)
            .apply { setOnImageAvailableListener({ processImage(it) }, worker) }
        runCatching { session?.close() }.onFailure { AppLog.put("关闭旧眼动会话失败", it) }
        runCatching { reader?.close() }.onFailure { AppLog.put("关闭旧眼动图像采集失败", it) }
        session = null
        reader = newReader
        selectedSize = size
        createSession(device)
    }

    fun setPreviewConsumer(consumer: ((Bitmap) -> Unit)?) {
        previewConsumer = consumer
    }

    fun setStatsConsumer(consumer: ((EyeRecognitionStats) -> Unit)?) {
        statsConsumer = consumer
        if (consumer == null) statsReportAt = 0L
    }

    fun setTelemetryConsumer(consumer: ((EyeCameraTelemetry) -> Unit)?) {
        telemetryConsumer = consumer
        if (consumer == null) telemetryReportAt = 0L
    }

    private fun processImage(source: ImageReader) {
        if (!active) return
        try {
            val image = source.acquireLatestImage() ?: return
            image.use {
                val now = SystemClock.uptimeMillis()
                if (!cadence.shouldProcess(now)) return
                val bitmap = toBitmap(image)
                updateTakeoverExposure(lastRawLuma, now)
                val rotated = if (rotation == 0) bitmap else Bitmap.createBitmap(
                    bitmap, 0, 0, bitmap.width, bitmap.height,
                    Matrix().apply { postRotate(rotation.toFloat()) }, true)
                if (rotated !== bitmap) bitmap.recycle()
                publishPreview(rotated)
                val input = BitmapImageBuilder(rotated).build()
                try {
                    val result = landmarker?.detectForVideo(input, now)
                    val faces = result?.faceLandmarks().orEmpty()
                    // Conditional branches avoid an R8 8.13.19 integer-switch
                    // optimization crash while preserving the face-count cases.
                    val observation = when {
                        faces.isEmpty() -> GazeObservation(null, GazeTrackingState.NO_FACE)
                        faces.size == 1 -> GazeEstimator.estimate(
                            faces[0].map {
                                GazeLandmark(it.x() * rotated.width, it.y() * rotated.height)
                            },
                            rotated.width,
                            adjustment.toRecognitionSettings()
                        )
                        else -> GazeObservation(null, GazeTrackingState.MULTIPLE_FACES)
                    }
                    val frameMs = SystemClock.uptimeMillis() - now
                    monitor.add(now, observation, rotated.width, frameMs)
                    if (statsConsumer != null && now - statsReportAt >= STATS_INTERVAL_MS) {
                        statsReportAt = now
                        val stats = monitor.snapshot(now)
                        main.post {
                            val consumer = statsConsumer
                            if (active && consumer != null) consumer(stats)
                        }
                    }
                    frameCount++
                    trackingCounts[observation.state] = (trackingCounts[observation.state] ?: 0) + 1
                    maxProcessingMs = maxOf(maxProcessingMs, SystemClock.uptimeMillis() - now)
                    if (now - reportAt >= 5000L) {
                        reportAt = now
                        AppLog.putDebug("眼动识别统计：frames=$frameCount states=$trackingCounts maxProcessingMs=$maxProcessingMs intervalMs=${cadence.intervalMs} env=${selectedSize.width}x${selectedSize.height} adj=$adjustment")
                    }
                    main.post { if (active) onSample(observation, now) }
                } finally {
                    input.close()
                    rotated.recycle()
                }
            }
        } catch (e: Exception) {
            fail(e)
        } catch (e: LinkageError) {
            fail(e)
        }
    }

    /** 预览使用缩略副本，推理用 bitmap 的所有权仍归 worker；主线程只拿副本并自行交给 ImageView。 */
    private fun publishPreview(frame: Bitmap) {
        if (previewConsumer == null) return
        val longest = maxOf(frame.width, frame.height)
        val scale = (PREVIEW_MAX_SIDE.toFloat() / longest).coerceAtMost(1f)
        val previewWidth = (frame.width * scale).roundToInt().coerceAtLeast(1)
        val previewHeight = (frame.height * scale).roundToInt().coerceAtLeast(1)
        val copy = Bitmap.createScaledBitmap(frame, previewWidth, previewHeight, true)
        main.post {
            val consumer = previewConsumer
            if (active && consumer != null) consumer(copy)
        }
    }

    private fun toBitmap(image: Image): Bitmap {
        val planes = image.planes
        val width = image.width
        val height = image.height
        val pixels = IntArray(width * height)
        // Read each plane once. Per-pixel access to the native direct ByteBuffer is
        // expensive on some devices and can make otherwise usable samples stale.
        val bytes = planes.map { plane ->
            val buffer = plane.buffer.duplicate()
            ByteArray(buffer.remaining()).also { buffer.get(it) }
        }
        // 测光在任何图像处理之前：只看原始 Y 平面，行列各取 1/4 采样，不吃增益/Gamma/对比度。
        val yPlane = planes[0]
        val yBytes = bytes[0]
        val yRowStride = yPlane.rowStride
        val yPixelStride = yPlane.pixelStride
        var meterSum = 0L
        var meterCount = 0
        val meterStep = adjustment.meterStep.coerceIn(1, 16)
        var sampleY = 0
        while (sampleY < height) {
            val rowBase = sampleY * yRowStride
            var sampleX = 0
            while (sampleX < width) {
                meterSum += yBytes[rowBase + sampleX * yPixelStride].toInt() and 255
                meterCount++
                sampleX += meterStep
            }
            sampleY += meterStep
        }
        lastRawLuma = if (meterCount > 0) {
            (((meterSum.toFloat() / meterCount) - 16f) * 255f / 219f).coerceIn(0f, 255f)
        } else 0f
        enhancer.prepare(adjustment)
        val lumaTable = enhancer.lumaTable
        val chromaTable = enhancer.chromaTable
        fun value(plane: Int, x: Int, y: Int): Int {
            val p = planes[plane]
            return bytes[plane][y * p.rowStride + x * p.pixelStride].toInt() and 255
        }
        for (y in 0 until height) for (x in 0 until width) {
            // 中性参数下与原版系数（409/100/208/516）一致，保证有可靠的原始对照组。
            val rawY = value(0, x, y)
            val luma = lumaTable[rawY]
            val u = chromaTable[value(1, x / 2, y / 2)]
            val v = chromaTable[value(2, x / 2, y / 2)]
            val r = ((luma shl 8) + 409 * v + 128) shr 8
            val g = ((luma shl 8) - 100 * u - 208 * v + 128) shr 8
            val b = ((luma shl 8) + 516 * u + 128) shr 8
            pixels[y * width + x] = (255 shl 24) or
                    (r.coerceIn(0, 255) shl 16) or
                    (g.coerceIn(0, 255) shl 8) or
                    b.coerceIn(0, 255)
        }
        return Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)
    }

    private fun fail(error: Throwable) {
        if (!active) return
        main.post { onError(error) }
        stop()
    }

    fun stop() {
        if (!active) return
        // Invalidate queued samples synchronously before closing worker-owned resources.
        active = false
        takeoverActive = false
        takeoverReady = false
        previewConsumer = null
        statsConsumer = null
        telemetryConsumer = null
        worker.post {
            worker.removeCallbacks(rebuildLandmarkerRunnable)
            runCatching { session?.close() }.onFailure { AppLog.put("关闭眼动摄像头会话失败", it) }
            runCatching { camera?.close() }.onFailure { AppLog.put("关闭眼动摄像头失败", it) }
            runCatching { reader?.close() }.onFailure { AppLog.put("关闭眼动图像采集失败", it) }
            runCatching { landmarker?.close() }.onFailure { AppLog.put("关闭眼动识别模型失败", it) }
            session = null
            camera = null
            reader = null
            landmarker = null
            thread.quitSafely()
        }
    }

    private companion object {
        const val PREVIEW_MAX_SIDE = 320
        const val STATS_INTERVAL_MS = 500L
        const val MODEL_REBUILD_DELAY_MS = 250L
        const val TELEMETRY_INTERVAL_MS = 300L
    }
}
