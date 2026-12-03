package app.kite

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.Looper
import android.util.Size
import android.view.Surface
import android.view.TextureView
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** A preview-only Camera2 surface with the same crop and rotation used by the horizon projection. */
internal class HorizonCameraView(context: Context) : TextureView(context), TextureView.SurfaceTextureListener {
    data class Lens(val horizontalTangent: Double, val verticalTangent: Double)

    private val cameras = context.getSystemService(CameraManager::class.java)
    private val displays = context.getSystemService(DisplayManager::class.java)
    private val main = Handler(Looper.getMainLooper())
    private var active = false
    private var opening = false
    private var generation = 0
    private var camera: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    private var previewSurface: Surface? = null
    private var previewSize: Size? = null
    private var characteristics: CameraCharacteristics? = null
    var onLens: (Lens) -> Unit = {}
    var onStarted: () -> Unit = {}
    var onUnavailable: () -> Unit = {}

    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(id: Int) = Unit
        override fun onDisplayRemoved(id: Int) = Unit
        override fun onDisplayChanged(id: Int) { if (display?.displayId == id) applyTransform() }
    }

    init { surfaceTextureListener = this }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        displays?.registerDisplayListener(displayListener, main)
    }

    fun setActive(enabled: Boolean) {
        if (active == enabled) return
        active = enabled
        if (enabled) openPreview() else closePreview()
    }

    override fun onSurfaceTextureAvailable(texture: SurfaceTexture, width: Int, height: Int) { openPreview() }

    override fun onSurfaceTextureSizeChanged(texture: SurfaceTexture, width: Int, height: Int) { applyTransform() }

    override fun onSurfaceTextureDestroyed(texture: SurfaceTexture): Boolean {
        closePreview()
        return true
    }

    override fun onSurfaceTextureUpdated(texture: SurfaceTexture) = Unit

    override fun onDetachedFromWindow() {
        displays?.unregisterDisplayListener(displayListener)
        closePreview()
        super.onDetachedFromWindow()
    }

    private fun closePreview() {
        generation++
        opening = false
        session?.close()
        session = null
        camera?.close()
        camera = null
        previewSurface?.release()
        previewSurface = null
    }

    @SuppressLint("MissingPermission")
    private fun openPreview() {
        val texture = surfaceTexture ?: return
        val manager = cameras ?: return onUnavailable()
        if (!active || opening || camera != null) return
        val token = ++generation
        opening = true
        fun failed() {
            if (token != generation) return
            closePreview()
            onUnavailable()
        }
        try {
            // Prefer a regular back lens. A logical multicamera normally publishes this at its lowest ID.
            val back = manager.cameraIdList.firstOrNull {
                manager.getCameraCharacteristics(it).get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK
            } ?: return failed()
            val info = manager.getCameraCharacteristics(back)
            val sizes = info.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
                ?.getOutputSizes(SurfaceTexture::class.java).orEmpty()
            val buffer = sizes.filter { it.width <= 1920 && it.height <= 1080 }
                .minByOrNull { abs(it.width - 1280) + abs(it.height - 720) }
                ?: sizes.minByOrNull { it.width * it.height } ?: return failed()
            previewSize = buffer
            characteristics = info
            texture.setDefaultBufferSize(buffer.width, buffer.height)
            val surface = Surface(texture)
            previewSurface = surface
            applyTransform()
            manager.openCamera(back, object : CameraDevice.StateCallback() {
                override fun onOpened(device: CameraDevice) {
                    if (token != generation || !active) { device.close(); return }
                    camera = device
                    startStream(device, surface, token, ::failed)
                }

                override fun onDisconnected(device: CameraDevice) { device.close(); failed() }

                override fun onError(device: CameraDevice, error: Int) { device.close(); failed() }
            }, main)
        } catch (_: Exception) {
            failed()
        }
    }

    @Suppress("DEPRECATION")
    private fun startStream(device: CameraDevice, surface: Surface, token: Int, failed: () -> Unit) {
        try {
            val request = device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                addTarget(surface)
                set(CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_AUTO)
            }.build()
            device.createCaptureSession(listOf(surface), object : CameraCaptureSession.StateCallback() {
                override fun onConfigured(stream: CameraCaptureSession) {
                    if (token != generation || !active) { stream.close(); return }
                    session = stream
                    try {
                        stream.setRepeatingRequest(request, null, main)
                        opening = false
                        onStarted()
                    } catch (_: Exception) {
                        failed()
                    }
                }

                override fun onConfigureFailed(stream: CameraCaptureSession) { stream.close(); failed() }
            }, main)
        } catch (_: Exception) {
            failed()
        }
    }

    private fun applyTransform() {
        val buffer = previewSize ?: return
        val info = characteristics ?: return
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val screenRotation = when (display?.rotation) {
            Surface.ROTATION_90 -> 90
            Surface.ROTATION_180 -> 180
            Surface.ROTATION_270 -> 270
            else -> 0
        }
        // TextureView already applies sensor orientation. Remove its stretch, then compensate display rotation.
        val sensorOrientation = info.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90
        val naturalSwapped = sensorOrientation % 180 != 0
        val naturalWidth = (if (naturalSwapped) buffer.height else buffer.width).toFloat()
        val naturalHeight = (if (naturalSwapped) buffer.width else buffer.height).toFloat()
        val displaySwapped = screenRotation % 180 != 0
        val axesSwapped = naturalSwapped != displaySwapped
        val bw = if (displaySwapped) naturalHeight else naturalWidth
        val bh = if (displaySwapped) naturalWidth else naturalHeight
        val crop = max(w / bw, h / bh)
        setTransform(Matrix().apply {
            setTranslate(-w / 2, -h / 2)
            postScale(naturalWidth / w, naturalHeight / h)
            postRotate(-screenRotation.toFloat())
            postScale(crop, crop)
            postTranslate(w / 2, h / 2)
        })

        val physical = info.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)
        val focal = info.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.firstOrNull()
        val ratio = buffer.width.toDouble() / buffer.height
        val horizontal = if (physical != null && focal != null && focal > 0) {
            min(physical.width.toDouble(), physical.height * ratio) / (2 * focal)
        } else 0.63
        val vertical = horizontal / ratio
        onLens(Lens((if (axesSwapped) vertical else horizontal) * w / (bw * crop),
            (if (axesSwapped) horizontal else vertical) * h / (bh * crop)))
    }
}
