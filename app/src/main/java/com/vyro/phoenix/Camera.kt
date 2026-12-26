package com.vyro.phoenix

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.view.Surface
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import java.util.concurrent.Executors
import kotlin.math.abs

class Camera(
    private val ctx: Context,
    private val renderer: Renderer,
    private val handTracker: HandTracker,
    private val displayRotation: Int
) {

    private var provider: ProcessCameraProvider? = null
    private val executor = Executors.newSingleThreadExecutor()
    private val flowExecutor = Executors.newSingleThreadExecutor()
    private var surface: Surface? = null
    private var started = false

    private var lastLuma: ByteArray? = null
    private var lastLumaW = 0
    private var lastLumaH = 0
    private var flowYaw = 0f
    private var flowPitch = 0f
    private var hasFlow = false

    fun isReady(): Boolean = started
    fun frames(): Int = renderer.camFrames
    fun getFlowYaw(): Float = flowYaw
    fun getFlowPitch(): Float = flowPitch
    fun hasFlowData(): Boolean = hasFlow

    fun start() {
        if (started) return
        if (ActivityCompat.checkSelfPermission(ctx, Manifest.permission.CAMERA)
            != PackageManager.PERMISSION_GRANTED) return
        if (renderer.surfaceTexture != null) bindAsync()
        else renderer.onSurfaceReady = { bindAsync() }
    }

    private fun bindAsync() {
        val future = ProcessCameraProvider.getInstance(ctx)
        future.addListener({
            provider = future.get()
            bind()
        }, ContextCompat.getMainExecutor(ctx))
    }

    private fun bind() {
        val p = provider ?: return
        val st = renderer.surfaceTexture ?: return

        try { surface?.release() } catch (_: Exception) {}
        surface = Surface(st)

        // Preview SIN targetRotation (FIX: cámara acostada por doble rotación)
        val preview = Preview.Builder().build()
        preview.setSurfaceProvider(executor) { request ->
            val s = surface
            if (s != null && s.isValid) request.provideSurface(s, executor) { }
            else request.willNotProvideSurface()
        }

        val analysis = ImageAnalysis.Builder()
            .setTargetRotation(displayRotation)
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            .build()
        analysis.setAnalyzer(flowExecutor) { image ->
            analyzeFlow(image)
            handTracker.analyze(image)
            image.close()
        }

        try {
            p.unbindAll()
            p.bindToLifecycle(ctx as LifecycleOwner, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis)
            started = true
        } catch (_: Exception) {
            try {
                p.unbindAll()
                p.bindToLifecycle(ctx as LifecycleOwner, CameraSelector.DEFAULT_BACK_CAMERA, preview)
                started = true
            } catch (_: Exception) {}
        }
    }

    private fun analyzeFlow(image: ImageProxy) {
        try {
            val w = image.width; val h = image.height
            val plane = image.planes[0]
            val buffer = plane.buffer
            val rowStride = plane.rowStride
            val pixelStride = plane.pixelStride
            buffer.rewind()

            val luma = ByteArray(w * h)
            var idx = 0
            for (y in 0 until h) {
                val base = y * rowStride
                for (x in 0 until w) luma[idx++] = buffer.get(base + x * pixelStride)
            }

            val prev = lastLuma
            val prevW = lastLumaW
            val prevH = lastLumaH
            lastLuma = luma
            lastLumaW = w; lastLumaH = h

            if (prev == null || prevW != w || prevH != h) return

            // FIX: rango de búsqueda ±20 px (antes ±4)
            var dxSum = 0f; var dySum = 0f; var count = 0
            val step = 12
            val search = 20

            for (y in h / 4 until h * 3 / 4 step step) {
                for (x in w / 4 until w * 3 / 4 step step) {
                    if (x + step >= w || y + step >= h) continue
                    var bestX = 0; var bestY = 0; var bestDiff = Int.MAX_VALUE
                    for (sy in -search..search) for (sx in -search..search) {
                        val px = x + sx; val py = y + sy
                        if (px < 0 || py < 0 || px + step >= w || py + step >= h) continue
                        var diff = 0
                        for (by in 0 until step step 4) for (bx in 0 until step step 4) {
                            diff += abs(luma[(y + by) * w + (x + bx)].toInt() - prev[(py + by) * w + (px + bx)].toInt())
                        }
                        if (diff < bestDiff) { bestDiff = diff; bestX = sx; bestY = sy }
                    }
                    dxSum += bestX; dySum += bestY; count++
                }
            }
            if (count > 5) {
                val dx = dxSum / count; val dy = dySum / count
                // Suavizado exponencial para que no tiemble
                flowYaw = flowYaw * 0.8f + (-dx * 0.10f) * 0.2f
                flowPitch = flowPitch * 0.8f + (-dy * 0.10f) * 0.2f
                flowPitch = flowPitch.coerceIn(-80f, 80f)
                hasFlow = true
            }
        } catch (_: Exception) {}
    }

    fun stop() {
        try { provider?.unbindAll() } catch (_: Exception) {}
        try { surface?.release() } catch (_: Exception) {}
        surface = null
        started = false
        lastLuma = null
        hasFlow = false
    }
}
