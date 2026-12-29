package com.vyro.phoenix

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Color
import android.hardware.camera2.CameraCharacteristics
import android.os.SystemClock
import android.util.Log
import android.view.Surface
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.AspectRatio
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import java.util.concurrent.Executors

@androidx.annotation.OptIn(markerClass = [ExperimentalCamera2Interop::class])
class Camera(
    private val ctx: Context,
    private val renderer: Renderer,
    private val handTracker: HandTracker,
    private val displayRotation: Int
) {

    private var provider: ProcessCameraProvider? = null
    private val analysisExecutor = Executors.newSingleThreadExecutor()
    private var active = false

    private var lastFrame: IntArray? = null
    @Volatile private var flowYaw = 0f
    private var held = 0
    @Volatile var needFlow = false

    fun getFlowYaw(): Float = flowYaw
    @Volatile private var lastReference = 0L
    fun hasReferences() = SystemClock.uptimeMillis() - lastReference < 1500

    // NUEVO: Autoexposición inteligente
    @Volatile var averageBrightness = 0.5f
        private set
    private var autoExposureEnabled = true
    private var currentExposureIndex = 0
    private val prefs = ctx.getSharedPreferences("vyro", Context.MODE_PRIVATE)
    private var manualBrightness = prefs.getFloat("bright", 0f)
    private var exposureRange: Pair<Int, Int> = -3 to 3

    private class Lens(val id: String, val zoom: Float, val name: String, val hfov: Float, val back: Boolean) {
        val key = "$id@$zoom"
    }
    private val lenses = ArrayList<Lens>()
    private var current: Lens? = null
    private var bound: androidx.camera.core.Camera? = null

    /** Campo de visión horizontal de la cámara elegida, en grados. */
    @Volatile var hfov = 65f
        private set
    val lensName: String get() = current?.name ?: "buscando..."

    // NUEVO: Resolución adaptativa
    enum class Resolution(val width: Int, val height: Int) {
        HD_720P(1280, 720),
        HD_1080P(1920, 1080)
    }
    @Volatile var currentResolution = Resolution.HD_1080P
        private set

    private fun wider(h: Float, zoom: Float) =
        Math.toDegrees(2.0 * kotlin.math.atan(kotlin.math.tan(Math.toRadians(h / 2.0)) / zoom)).toFloat()

    private fun findLenses() {
        val p = provider ?: return
        lenses.clear()
        for (info in p.availableCameraInfos) {
            try {
                val c2 = Camera2CameraInfo.from(info)
                val back = c2.getCameraCharacteristic(CameraCharacteristics.LENS_FACING) != CameraCharacteristics.LENS_FACING_FRONT
                val focal = c2.getCameraCharacteristic(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.minOrNull()
                val size = c2.getCameraCharacteristic(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)
                val h = if (focal != null && size != null)
                    Math.toDegrees(2.0 * kotlin.math.atan(size.width / (2.0 * focal))).toFloat() else 65f
                val kind = if (!back) "Frontal" else if (h > 88f) "Ultra gran angular" else "Trasera"
                lenses.add(Lens(c2.cameraId, 1f, "$kind (id ${c2.cameraId}, ${h.toInt()}°)", h, back))
                val min = info.zoomState.value?.minZoomRatio ?: 1f
                if (back && min < 0.95f) {
                    val wide = wider(h, min)
                    lenses.add(Lens(c2.cameraId, min, "Gran angular ${String.format("%.1f", min)}x (${wide.toInt()}°)", wide, true))
                }
            } catch (e: Exception) {
                Log.e("VYRO", "Lente: ${e.message}")
            }
        }
    }

    private fun chooseLens(): Lens? {
        val saved = prefs.getString("lens", null)
        return lenses.find { it.key == saved }
            ?: lenses.filter { it.back }.maxByOrNull { it.hfov }
            ?: lenses.firstOrNull()
    }

    fun switchLens(): String {
        if (lenses.size < 2) return "Este teléfono solo ofrece una cámara utilizable (no hay ultra gran angular)"
        val next = lenses[(lenses.indexOf(current) + 1) % lenses.size]
        prefs.edit().putString("lens", next.key).apply()
        lastFrame = null
        bind()
        return "Cámara: $lensName"
    }

    /** -1 a 1 sobre la exposición automática. Devuelve false si la cámara no lo permite. */
    fun setBrightness(v: Float): Boolean {
        manualBrightness = v
        prefs.edit().putFloat("bright", v).apply()
        autoExposureEnabled = false // Desactivar autoexposición si el usuario ajusta manualmente
        val cam = bound ?: return false
        val state = cam.cameraInfo.exposureState
        if (!state.isExposureCompensationSupported) return false
        val range = state.exposureCompensationRange
        exposureRange = range.lower to range.upper
        val index = if (v >= 0) v * range.upper else -v * range.lower
        cam.cameraControl.setExposureCompensationIndex(Math.round(index))
        currentExposureIndex = Math.round(index)
        return true
    }

    // NUEVO: Toggle de autoexposición
    fun setAutoExposure(enabled: Boolean) {
        autoExposureEnabled = enabled
        if (!enabled) {
            setBrightness(manualBrightness) // Restaurar valor manual
        }
    }

    // NUEVO: Ajustar exposición automáticamente basado en brillo promedio
    private fun adjustAutoExposure(brightness: Float) {
        if (!autoExposureEnabled || bound == null) return
        
        val targetBrightness = 0.4f // Brillo objetivo
        val threshold = 0.08f // Margen de tolerancia
        val error = targetBrightness - brightness
        
        if (kotlin.math.abs(error) < threshold) return
        
        // Calcular ajuste proporcional al error
        val adjustment = (error * 2.0f).toInt().coerceIn(exposureRange.first, exposureRange.second)
        val newIndex = (currentExposureIndex + adjustment).coerceIn(exposureRange.first, exposureRange.second)
        
        if (newIndex != currentExposureIndex) {
            currentExposureIndex = newIndex
            bound?.cameraControl?.setExposureCompensationIndex(newIndex)
            Log.d("VYRO", "Autoexposure: $newIndex (brillo: $brightness)")
        }
    }

    // NUEVO: Cambiar resolución dinámicamente
    fun setResolution(resolution: Resolution) {
        if (currentResolution == resolution) return
        currentResolution = resolution
        Log.d("VYRO", "Resolution changed to: ${resolution.width}x${resolution.height}")
        // Reiniciar el binding para aplicar la nueva resolución
        if (active) {
            lastFrame = null
            bind()
        }
    }

    // NUEVO: Adaptar resolución según FPS y temperatura
    fun adaptResolution(fps: Float, thermalHot: Boolean) {
        if (thermalHot && currentResolution == Resolution.HD_1080P) {
            setResolution(Resolution.HD_720P)
        } else if (!thermalHot && fps > 55f && currentResolution == Resolution.HD_720P) {
            setResolution(Resolution.HD_1080P)
        }
    }

    fun start() {
        active = true
        if (ActivityCompat.checkSelfPermission(ctx, Manifest.permission.CAMERA)
            != PackageManager.PERMISSION_GRANTED) return
        renderer.onSurfaceReady = { ContextCompat.getMainExecutor(ctx).execute { bindAsync() } }
        if (renderer.surfaceTexture != null) bindAsync()
    }

    private fun bindAsync() {
        val future = ProcessCameraProvider.getInstance(ctx)
        future.addListener({
            try {
                provider = future.get()
                if (lenses.isEmpty()) findLenses()
                if (active) bind()
            } catch (e: Exception) {
                fail(e)
            }
        }, ContextCompat.getMainExecutor(ctx))
    }

    @Suppress("DEPRECATION")
    private fun bind() {
        val p = provider ?: return
        val st = renderer.surfaceTexture ?: return

        val preview = Preview.Builder()
            .setTargetAspectRatio(AspectRatio.RATIO_16_9)
            .setTargetRotation(displayRotation)
            .build()
        preview.setSurfaceProvider(ContextCompat.getMainExecutor(ctx)) { request ->
            val size = request.resolution
            st.setDefaultBufferSize(size.width, size.height)
            renderer.setCameraSize(size.width, size.height)
            val surface = Surface(st)
            request.provideSurface(surface, ContextCompat.getMainExecutor(ctx)) { surface.release() }
        }

        // NUEVO: Usar resolución adaptativa
        val analysis = ImageAnalysis.Builder()
            .setTargetAspectRatio(AspectRatio.RATIO_16_9)
            .setTargetRotation(displayRotation)
            .setTargetResolution(android.util.Size(currentResolution.width, currentResolution.height))
            .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            .build()
        
        analysis.setAnalyzer(analysisExecutor) { image ->
            try {
                // NUEVO: Calcular brillo promedio para autoexposición
                val brightness = calculateAverageBrightness(image)
                averageBrightness = brightness
                
                // NUEVO: Ajustar exposición automáticamente
                adjustAutoExposure(brightness)
                
                if (needFlow) analyzeFlow(image) else lastFrame = null
                if (renderer.scanMode) analyzeFloor(image)
                handTracker.analyze(image)
            } catch (e: Throwable) {
                Log.e("VYRO", "Análisis: ${e.message}")
            } finally {
                image.close()
            }
        }

        val owner = ctx as LifecycleOwner
        val lens = chooseLens()
        val selector = if (lens == null) CameraSelector.DEFAULT_BACK_CAMERA
        else CameraSelector.Builder().addCameraFilter { list ->
            list.filter { Camera2CameraInfo.from(it).cameraId == lens.id }
        }.build()
        try {
            p.unbindAll()
            val cam = try {
                p.bindToLifecycle(owner, selector, preview, analysis)
            } catch (e: Exception) {
                Log.e("VYRO", "Preview+análisis falló: ${e.message}")
                p.unbindAll()
                p.bindToLifecycle(owner, selector, preview)
            }
            bound = cam
            current = lens
            hfov = lens?.hfov ?: 65f
            
            // Guardar rango de exposición
            val state = cam.cameraInfo.exposureState
            if (state.isExposureCompensationSupported) {
                exposureRange = state.exposureCompensationRange.lower to state.exposureCompensationRange.upper
            }
            
            if (lens != null) cam.cameraControl.setZoomRatio(lens.zoom)
            
            // Restaurar brillo manual o activar autoexposición
            if (autoExposureEnabled) {
                cam.cameraControl.setExposureCompensationIndex(0)
                currentExposureIndex = 0
            } else {
                setBrightness(manualBrightness)
            }
        } catch (e: Exception) {
            if (lens != null && lenses.size > 1) {
                lenses.remove(lens)
                prefs.edit().remove("lens").apply()
                renderer.onMessage?.invoke("La cámara ${lens.name} no está disponible")
                bind()
            } else fail(e)
        }
    }

    // NUEVO: Calcular brillo promedio de forma eficiente
    private fun calculateAverageBrightness(image: ImageProxy): Float {
        val w = image.width
        val h = image.height
        val plane = image.planes[0]
        val buf = plane.buffer
        val rot = image.imageInfo.rotationDegrees
        val sideways = rot == 90 || rot == 270
        val outW = if (sideways) h else w
        val outH = if (sideways) w else h
        
        // Muestrear cada 8 píxeles para rendimiento (64 muestras totales en 32x18)
        val cols = 32
        val rows = 18
        var totalBrightness = 0f
        var sampleCount = 0
        
        for (row in 0 until rows) {
            for (col in 0 until cols) {
                val ux = col * outW / cols
                val uy = row * outH / rows
                val x: Int
                val y: Int
                when (rot) {
                    90 -> { x = uy; y = outW - 1 - ux }
                    180 -> { x = outW - 1 - ux; y = outH - 1 - uy }
                    270 -> { x = outH - 1 - uy; y = ux }
                    else -> { x = ux; y = uy }
                }
                val o = y * plane.rowStride + x * plane.pixelStride
                val r = buf.get(o).toInt() and 0xFF
                val g = buf.get(o + 1).toInt() and 0xFF
                val b = buf.get(o + 2).toInt() and 0xFF
                // Fórmula de luminancia perceptual
                val brightness = (0.299f * r + 0.587f * g + 0.114f * b) / 255f
                totalBrightness += brightness
                sampleCount++
            }
        }
        
        return if (sampleCount > 0) totalBrightness / sampleCount else 0.5f
    }

    private fun fail(e: Exception) {
        Log.e("VYRO", "Cámara: ${e.message}")
        renderer.onMessage?.invoke("Cámara: ${e.message}")
    }

    private fun analyzeFlow(image: ImageProxy) {
        val w = image.width; val h = image.height
        val plane = image.planes[0]
        val buf = plane.buffer
        val rot = image.imageInfo.rotationDegrees
        val sideways = rot == 90 || rot == 270
        val outW = if (sideways) h else w
        val outH = if (sideways) w else h
        val sw = 160; val sh = 90
        val small = IntArray(sw * sh)
        for (j in 0 until sh) for (i in 0 until sw) {
            var sum = 0
            for (k in 0 until 4) {
                val ux = (i * 2 + (k and 1)) * outW / (sw * 2)
                val uy = (j * 2 + (k shr 1)) * outH / (sh * 2)
                val x: Int; val y: Int
                when (rot) {
                    90 -> { x = uy; y = h - 1 - ux }
                    180 -> { x = w - 1 - ux; y = h - 1 - uy }
                    270 -> { x = w - 1 - uy; y = ux }
                    else -> { x = ux; y = uy }
                }
                sum += buf.get(y * plane.rowStride + x * plane.pixelStride + 1).toInt() and 0xFF
            }
            small[j * sw + i] = sum / 4
        }
        val prev = lastFrame
        if (prev == null) { lastFrame = small; held = 0; return }
        val shift = VyroMath.blockShift(prev, small, sw, sh)
        if (shift == null) { lastFrame = small; held = 0; return }
        lastReference = SystemClock.uptimeMillis()
        val moved = kotlin.math.abs(shift.first) >= 0.35f
        if (!moved && ++held < 8) return
        lastFrame = small; held = 0
        if (moved) flowYaw -= shift.first * (hfov / sw)
    }

    private var lastScan = 0L

    private fun analyzeFloor(image: ImageProxy) {
        val now = SystemClock.uptimeMillis()
        if (now - lastScan < 200) return
        lastScan = now
        val w = image.width; val h = image.height
        val plane = image.planes[0]
        val buf = plane.buffer
        val rot = image.imageInfo.rotationDegrees
        val sideways = rot == 90 || rot == 270
        val outW = if (sideways) h else w
        val outH = if (sideways) w else h
        val cols = 32; val rows = 18
        val rgb = FloatArray(cols * rows * 3)
        for (row in 0 until rows) for (col in 0 until cols) {
            var r = 0; var g = 0; var b = 0
            for (j in 0 until 4) for (i in 0 until 4) {
                val ux = (col * 4 + i) * outW / (cols * 4)
                val uy = (row * 4 + j) * outH / (rows * 4)
                val x: Int; val y: Int
                when (rot) {
                    90 -> { x = uy; y = h - 1 - ux }
                    180 -> { x = w - 1 - ux; y = h - 1 - uy }
                    270 -> { x = w - 1 - uy; y = ux }
                    else -> { x = ux; y = uy }
                }
                val o = y * plane.rowStride + x * plane.pixelStride
                r += buf.get(o).toInt() and 0xFF
                g += buf.get(o + 1).toInt() and 0xFF
                b += buf.get(o + 2).toInt() and 0xFF
            }
            val k = (row * cols + col) * 3
            rgb[k] = r / 16f; rgb[k + 1] = g / 16f; rgb[k + 2] = b / 16f
        }
        renderer.floorScan.set(VyroMath.floorMask(rgb, cols, rows))
    }

    fun stop() {
        active = false
        renderer.onSurfaceReady = null
        try { provider?.unbindAll() } catch (_: Exception) {}
        lastFrame = null
    }

    fun close() {
        stop()
        analysisExecutor.execute { handTracker.close() }
        analysisExecutor.shutdown()
    }
}
