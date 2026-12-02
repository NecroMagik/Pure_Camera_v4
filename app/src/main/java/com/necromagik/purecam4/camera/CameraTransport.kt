package com.necromagik.purecam4.camera

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.ImageFormat
import android.graphics.Rect
import android.graphics.SurfaceTexture
import android.hardware.camera2.*
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.SessionConfiguration
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import android.util.Range
import android.util.Size
import android.view.Surface
import kotlin.math.abs

class CameraTransport(
    private val context: Context,
    private val onPreviewSizeSelected: (Int, Int) -> Unit,
    private val onStatusChanged: (String) -> Unit
) {
    private val cameraManager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
    private val camThread = HandlerThread("PureCamTransport").apply { start() }
    private val camHandler = Handler(camThread.looper)

    private var cameraDevice: CameraDevice? = null
    private var captureSession: CameraCaptureSession? = null
    private var previewBuilder: CaptureRequest.Builder? = null
    private var previewSurface: Surface? = null
    private var dummyJpegReader: ImageReader? = null

    private var activeCameraId: String = "5"
    private var requestedCameraId: String = "5"
    private val isSatUltraWideWorking: Boolean = true
    private var activeSurfaceTexture: SurfaceTexture? = null
    private var activeArraySize: Rect? = null
    private var zoomRange: Range<Float> = Range(0.6f, 10.0f)
    private var currentZoom: Float = 1.0f
    private var lastZoomDispatchNs: Long = 0L
    private var lastDispatchedZoom: Float = -1f

    @Suppress("UNCHECKED_CAST")
    private fun <T> newRequestKey(name: String, type: Class<T>): CaptureRequest.Key<T>? = runCatching {
        val ctor = CaptureRequest.Key::class.java.getConstructor(String::class.java, Class::class.java)
        ctor.newInstance(name, type) as CaptureRequest.Key<T>
    }.getOrNull()

    @Suppress("UNCHECKED_CAST")
    private fun <T> newCharKey(name: String, type: Class<T>): CameraCharacteristics.Key<T>? = runCatching {
        val ctor = CameraCharacteristics.Key::class.java.getConstructor(String::class.java, Class::class.java)
        ctor.newInstance(name, type) as CameraCharacteristics.Key<T>
    }.getOrNull()

    private val keyMinDigitalZoom by lazy {
        newCharKey("com.oneplus.camera2.staticMeta.availableMinDigitalZoom", Float::class.javaObjectType)
    }
    private val keyFScale by lazy {
        newRequestKey("com.oneplus.camera2.metadata.fScale", Float::class.javaObjectType)
    }
    private val keyZoomMode by lazy {
        newRequestKey("com.oneplus.camera2.metadata.ZoomMode", Int::class.javaObjectType)
    }

    fun applyZoom(targetZoom: Float, isContinuous: Boolean = false, force: Boolean = false) {
        camHandler.post {
            val clamped = targetZoom.coerceIn(0.6f, 10.0f)
            currentZoom = clamped

            val available = runCatching { cameraManager.cameraIdList.toSet() }.getOrDefault(emptySet())

            val targetCameraId = when {
                !isSatUltraWideWorking && available.contains("2") -> {
                    if (requestedCameraId == "2") {
                        if (clamped >= 1.0f) (if (available.contains("5")) "5" else "0") else "2"
                    } else {
                        if (clamped < 0.94f) "2" else requestedCameraId
                    }
                }
                else -> if (available.contains("5")) "5" else "0"
            }

            if (targetCameraId != requestedCameraId) {
                val st = activeSurfaceTexture ?: return@post
                requestedCameraId = targetCameraId
                closeInternal()
                openInternal(st, targetCameraId)
                return@post
            }
            // Если камера ещё в процессе переключения — просто копим currentZoom, не спамим запросами
            if (activeCameraId != requestedCameraId || captureSession == null) {
                return@post
            }

            val now = System.nanoTime()
            if (!force && (abs(clamped - lastDispatchedZoom) < 0.005f || (now - lastZoomDispatchNs) < 12_000_000L)) {
                return@post
            }
            lastZoomDispatchNs = now
            lastDispatchedZoom = clamped

            val session = captureSession ?: return@post
            val builder = previewBuilder ?: return@post
            try {
                applyZoomToBuilder(builder, clamped, isContinuous)
                session.setRepeatingRequest(builder.build(), null, camHandler)
            } catch (e: Exception) {
                Log.e("CameraTransport", "applyZoom failed", e)
            }
        }
    }

    private fun applyZoomToBuilder(builder: CaptureRequest.Builder, zoom: Float, isContinuous: Boolean) {
        if (activeCameraId == "5") {
            val safeZoom = zoom.coerceIn(zoomRange.lower, zoomRange.upper)
            Log.d("PureCam4Zoom", "Send ID:5 fScale=$safeZoom continuous=$isContinuous")
            keyFScale?.let { builder.set(it, safeZoom) }
            keyZoomMode?.let { builder.set(it, if (isContinuous) 1 else 0) }
            calcCropRegion(safeZoom)?.let { builder.set(CaptureRequest.SCALER_CROP_REGION, it) }
        } else if (activeCameraId == "2") {
            val localZoom = (zoom / 0.65f).coerceIn(zoomRange.lower, zoomRange.upper)
            builder.set(CaptureRequest.CONTROL_ZOOM_RATIO, localZoom)
        } else if (activeCameraId == "3") {
            val localZoom = (zoom / 2.25f).coerceIn(zoomRange.lower, zoomRange.upper)
            builder.set(CaptureRequest.CONTROL_ZOOM_RATIO, localZoom)
        } else {
            builder.set(CaptureRequest.CONTROL_ZOOM_RATIO, zoom.coerceIn(zoomRange.lower, zoomRange.upper))
        }
    }

    private fun calcCropRegion(zoom: Float): Rect? {
        val active = activeArraySize ?: return null
        val z = zoom.coerceAtLeast(1.0f)
        val cropW = (active.width() / z).toInt()
        val cropH = (active.height() / z).toInt()
        val dx = (active.width() - cropW) / 2
        val dy = (active.height() - cropH) / 2
        return Rect(dx, dy, dx + cropW, dy + cropH)
    }

    fun open(surfaceTexture: SurfaceTexture, preferredId: String = "5") {
        camHandler.post {
            activeSurfaceTexture = surfaceTexture
            closeInternal()
            val targetId = if (runCatching { cameraManager.cameraIdList.contains(preferredId) }.getOrDefault(false)) {
                preferredId
            } else {
                "0"
            }
            openInternal(surfaceTexture, targetId)
        }
    }

    fun close() {
        camHandler.post { closeInternal() }
    }

    fun release() {
        camHandler.post {
            closeInternal()
            camThread.quitSafely()
        }
    }

    @SuppressLint("MissingPermission")
    private fun openInternal(surfaceTexture: SurfaceTexture, cameraId: String) {
        activeSurfaceTexture = surfaceTexture
        onStatusChanged("Opening ID:$cameraId...")
        try {
            cameraManager.openCamera(cameraId, object : CameraDevice.StateCallback() {
                override fun onOpened(camera: CameraDevice) {
                    if (cameraId != requestedCameraId) {
                        camera.close()
                        return
                    }
                    cameraDevice = camera
                    startSession(camera, cameraId, surfaceTexture)
                }
                override fun onDisconnected(camera: CameraDevice) {
                    camera.close()
                    cameraDevice = null
                }
                override fun onError(camera: CameraDevice, error: Int) {
                    camera.close()
                    cameraDevice = null
                    onStatusChanged("ERR [$cameraId]: $error")
                }
            }, camHandler)
        } catch (e: Exception) {
            Log.e("CameraTransport", "openInternal failed", e)
            onStatusChanged("EXC [$cameraId]")
        }
    }

    @Suppress("UNCHECKED_CAST")
    @SuppressLint("SoonBlockedPrivateApi")
    private fun startSession(camera: CameraDevice, cameraId: String, surfaceTexture: SurfaceTexture) {
        try {
            val chars = cameraManager.getCameraCharacteristics(cameraId)
            activeCameraId = cameraId
            activeArraySize = chars.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE)
            val stdRange = chars.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE) ?: Range(1.0f, 10.0f)
            val vendorMin = keyMinDigitalZoom?.let { runCatching { chars.get(it) }.getOrNull() }
            Log.i("PureCam4Zoom", "ID:$cameraId stdRange=$stdRange vendorMin=$vendorMin activeArray=$activeArraySize")
            zoomRange = if (cameraId == "5") {
                Range(0.66f, stdRange.upper)
            } else {
                stdRange
            }

            val map = chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
            val previewSize = map?.getOutputSizes(SurfaceTexture::class.java)
                ?.filter { it.width <= 1920 && it.height <= 1440 }
                ?.minByOrNull { abs(it.width.toFloat() / it.height.toFloat() - 4f / 3f) * 10000f - it.width }
                ?: Size(1440, 1080)

            onPreviewSizeSelected(previewSize.width, previewSize.height)

            previewSurface?.release()
            previewSurface = Surface(surfaceTexture)

            val jpegSize = map?.getOutputSizes(ImageFormat.JPEG)
                ?.filter { it.width <= 4096 && it.height <= 3120 }
                ?.maxByOrNull { it.width * it.height }
                ?: Size(4000, 3000)

            dummyJpegReader?.close()
            dummyJpegReader = ImageReader.newInstance(jpegSize.width, jpegSize.height, ImageFormat.JPEG, 2)

            val outputs = listOf(
                OutputConfiguration(previewSurface!!),
                OutputConfiguration(dummyJpegReader!!.surface)
            )

            previewBuilder = camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                addTarget(previewSurface!!)
                set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
                set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON)
                applyZoomToBuilder(this, currentZoom, isContinuous = false)
            }

            val callback = object : CameraCaptureSession.StateCallback() {
                override fun onConfigured(session: CameraCaptureSession) {
                    if (cameraDevice != camera) {
                        runCatching { session.close() }
                        return
                    }
                    captureSession = session
                    try {
                        session.setRepeatingRequest(previewBuilder!!.build(), null, camHandler)
                        onStatusChanged("ID:$cameraId | ${previewSize.width}x${previewSize.height} | Z:${zoomRange.lower}..${zoomRange.upper} | GL 120Hz")
                    } catch (e: Exception) {
                        Log.e("CameraTransport", "setRepeatingRequest failed", e)
                    }
                }

                override fun onConfigureFailed(session: CameraCaptureSession) {
                    if (cameraId == "5") {
                        Log.w("CameraTransport", "ID 5 failed, falling back to ID 0")
                        closeInternal()
                        openInternal(surfaceTexture, "0")
                    } else {
                        onStatusChanged("CFG FAIL [$cameraId]")
                    }
                }
            }

            val config = SessionConfiguration(
                SessionConfiguration.SESSION_REGULAR,
                outputs,
                { r -> camHandler.post(r) },
                callback
            )

            if (cameraId == "5") {
                runCatching {
                    val field = config.javaClass.getDeclaredField("mSessionType")
                    field.isAccessible = true
                    field.setInt(config, 0x8001)
                }.onFailure { Log.e("CameraTransport", "Failed to set mSessionType", it) }

                runCatching {
                    val sessionReq = camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW)
                    val ctor = CaptureRequest.Key::class.java.getConstructor(String::class.java, Class::class.java)
                    val pkgBytes = "com.oneplus.camera\u0000".toByteArray(Charsets.UTF_8)

                    val candidateKeys = listOf(
                        "com.oneplus.camera2.metadata.packageName",
                        "oplus.camera.packname",
                        "org.oneplus.camera2.parameters.packageName",
                        "com.oplus.packageName",
                        "com.oplus.is.sdk.camera.package"
                    )

                    for (keyName in candidateKeys) {
                        val applied = runCatching {
                            val key = ctor.newInstance(keyName, ByteArray::class.java) as CaptureRequest.Key<ByteArray>
                            sessionReq.set(key, pkgBytes)
                            Log.i("CameraTransport", "SUCCESS set ByteArray tag: $keyName")
                        }.isSuccess

                        // Если тег зарегистрирован как String, а не ByteArray
                        if (!applied) {
                            runCatching {
                                val key = ctor.newInstance(keyName, String::class.java) as CaptureRequest.Key<String>
                                sessionReq.set(key, "com.oneplus.camera")
                                Log.i("CameraTransport", "SUCCESS set String tag: $keyName")
                            }
                        }
                    }

                    config.sessionParameters = sessionReq.build()
                }.onFailure { Log.e("CameraTransport", "Failed to build sessionParameters", it) }
            }

            camera.createCaptureSession(config)
        } catch (e: Exception) {
            Log.e("CameraTransport", "startSession failed", e)
            if (cameraId == "5") {
                closeInternal()
                openInternal(surfaceTexture, "0")
            }
        }
    }

    private fun closeInternal() {
        runCatching { captureSession?.stopRepeating() }
        runCatching { captureSession?.close() }
        captureSession = null
        runCatching { cameraDevice?.close() }
        cameraDevice = null
        previewSurface?.release()
        previewSurface = null
        dummyJpegReader?.close()
        dummyJpegReader = null
    }
}