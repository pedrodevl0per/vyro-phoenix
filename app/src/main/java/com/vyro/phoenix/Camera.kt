package com.vyro.phoenix

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.util.Log
import android.view.Surface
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

class Camera(
    private val ctx: Context,
    private val renderer: Renderer,
    private val handTracker: HandTracker,
    private val displayRotation: Int
) {

    private var provider: ProcessCameraProvider? = null
    private val analysisExecutor = Executors.newSingleThreadExecutor()
    private var active = false

    private var lastProfile: FloatArray? = null
    @Volatile private var flowYaw = 0f
    @Volatile private var flowPitch = 0f
    private var lastRows: FloatArray? = null
    private var held = 0
    @Volatile var needFlow = false

    fun getFlowYaw(): Float = flowYaw
    fun getFlowPitch(): Float = flowPitch

    fun start() {
        active = true
        if (ActivityCompat.checkSelfPermission(ctx, Manifest.permission.CAMERA)
            != PackageManager.PERMISSION_GRANTED) return
        // Se vuelve a enlazar cada vez que OpenGL crea una textura nueva
        renderer.onSurfaceReady = { ContextCompat.getMainExecutor(ctx).execute { bindAsync() } }
        if (renderer.surfaceTexture != null) bindAsync()
    }

    private fun bindAsync() {
        val future = ProcessCameraProvider.getInstance(ctx)
        future.addListener({
            try {
                provider = future.get()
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
            // El buffer tiene que medir lo que pide la cámara, si no sale negro o deformado
            st.setDefaultBufferSize(size.width, size.height)
            renderer.setCameraSize(size.width, size.height)
            val surface = Surface(st)
            request.provideSurface(surface, ContextCompat.getMainExecutor(ctx)) { surface.release() }
        }

        val analysis = ImageAnalysis.Builder()
            .setTargetAspectRatio(AspectRatio.RATIO_16_9)
            .setTargetRotation(displayRotation)
            .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            .build()
        analysis.setAnalyzer(analysisExecutor) { image ->
            try {
                if (needFlow) analyzeFlow(image) else lastProfile = null
                if (renderer.scanMode) analyzeFloor(image)
                handTracker.analyze(image)
            } catch (e: Throwable) {
                Log.e("VYRO", "Análisis: ${e.message}")
            } finally {
                image.close()
            }
        }

        val owner = ctx as LifecycleOwner
        try {
            p.unbindAll()
            p.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis)
        } catch (e: Exception) {
            Log.e("VYRO", "Preview+análisis falló: ${e.message}")
            try {
                p.unbindAll()
                p.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, preview)
            } catch (e2: Exception) {
                fail(e2)
            }
        }
    }

    private fun fail(e: Exception) {
        Log.e("VYRO", "Cámara: ${e.message}")
        renderer.onMessage?.invoke("Cámara: ${e.message}")
    }

    /** Giroscopio por cámara: mide cuánto se corrió la imagen y acumula el ángulo. */
    private fun analyzeFlow(image: ImageProxy) {
        val w = image.width; val h = image.height
        val plane = image.planes[0]
        val buf = plane.buffer
        val rot = image.imageInfo.rotationDegrees
        val sideways = rot == 90 || rot == 270
        val outW = if (sideways) h else w
        val outH = if (sideways) w else h

        // canal verde como luminancia, en coordenadas de la imagen ya derecha
        fun luma(ux: Int, uy: Int): Int {
            val x: Int; val y: Int
            when (rot) {
                90 -> { x = uy; y = h - 1 - ux }
                180 -> { x = w - 1 - ux; y = h - 1 - uy }
                270 -> { x = w - 1 - uy; y = ux }
                else -> { x = ux; y = uy }
            }
            return buf.get(y * plane.rowStride + x * plane.pixelStride + 1).toInt() and 0xFF
        }

        // Perfil de columnas (giro a los lados) y de filas (arriba/abajo)
        val cols = FloatArray(160) { i ->
            var sum = 0; var count = 0
            for (uy in outH / 6 until outH * 5 / 6 step 4) { sum += luma(i * outW / 160, uy); count++ }
            sum.toFloat() / count
        }
        val rows = FloatArray(90) { i ->
            var sum = 0; var count = 0
            for (ux in outW / 6 until outW * 5 / 6 step 4) { sum += luma(ux, i * outH / 90); count++ }
            sum.toFloat() / count
        }

        val prevCols = lastProfile
        val prevRows = lastRows
        if (prevCols == null || prevRows == null) {
            lastProfile = cols; lastRows = rows; held = 0
            return
        }
        val dx = VyroMath.profileShift(prevCols, cols, 30)
        val dy = VyroMath.profileShift(prevRows, rows, 20)
        // Los movimientos lentos se juntan contra la misma imagen de referencia, así no se pierden
        if (kotlin.math.abs(dx) < 0.3f && kotlin.math.abs(dy) < 0.3f && ++held < 10) return
        lastProfile = cols; lastRows = rows; held = 0
        // ~65° de campo horizontal y ~39° vertical en una cámara trasera común
        if (kotlin.math.abs(dx) >= 0.3f) flowYaw -= dx * (65f / 160f)
        if (kotlin.math.abs(dy) >= 0.3f) flowPitch -= dy * (39f / 90f)
    }

    private var lastScan = 0L

    /** Reduce la imagen (ya derecha) a 32x18 colores y marca cuáles son piso. */
    private fun analyzeFloor(image: ImageProxy) {
        val now = android.os.SystemClock.uptimeMillis()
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
        lastProfile = null
    }

    fun close() {
        stop()
        analysisExecutor.execute { handTracker.close() }
        analysisExecutor.shutdown()
    }
}
