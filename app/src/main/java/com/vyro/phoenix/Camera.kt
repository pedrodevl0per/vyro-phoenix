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

class Camera(private val ctx: Context, private val renderer: Renderer) {

    private var provider: ProcessCameraProvider? = null
    private val executor = Executors.newSingleThreadExecutor()
    private val flowExecutor = Executors.newSingleThreadExecutor()
    private var surface: Surface? = null
    private var started = false

    private var lastLuma: ByteArray? = null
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

        if (renderer.surfaceTexture != null) {
            bindAsync()
        } else {
            renderer.onSurfaceReady = { bindAsync() }
        }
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

        val preview = Preview.Builder().build()
        preview.setSurfaceProvider(executor) { request ->
            val s = surface
            if (s != null && s.isValid) {
                request.provideSurface(s, executor) { }
            } else {
                request.willNotProvideSurface()
            }
        }

        val analysis = ImageAnalysis.Builder()
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            .build()
        analysis.setAnalyzer(flowExecutor) { image -> analyzeFlow(image) }

        try {
            p.unbindAll()
            p.bindToLifecycle(
                ctx as LifecycleOwner,
                CameraSelector.DEFAULT_BACK_CAMERA,
                preview,
                analysis
            )
            started = true
        } catch (e: Exception) {
            android.util.Log.e("VYRO", "Camera bind failed: ${e.message}")
            try {
                p.unbindAll()
                p.bindToLifecycle(ctx as LifecycleOwner, CameraSelector.DEFAULT_BACK_CAMERA, preview)
                started = true
            } catch (e2: Exception) {
                android.util.Log.e("VYRO", "Camera preview only failed: ${e2.message}")
            }
        }
    }

    private fun analyzeFlow(image: ImageProxy) {
        try {
            val w = image.width
            val h = image.height
            val plane = image.planes[0]
            val buffer = plane.buffer
            val rowStride = plane.rowStride
            val pixelStride = plane.pixelStride
            buffer.rewind()

            val luma = ByteArray(w * h)
            var idx = 0
            for (y in 0 until h) {
                val base = y * rowStride
                for (x in 0 until w) {
                    luma[idx++] = buffer.get(base + x * pixelStride)
                }
            }

            val prev = lastLuma
            lastLuma = luma

            if (prev != null && prev.size == luma.size) {
                var dxSum = 0f
                var dySum = 0f
                var count = 0
                val step = 8

                for (y in h / 4 until h * 3 / 4 step step) {
                    for (x in w / 4 until w * 3 / 4 step step) {
                        if (x + step >= w || y + step >= h) continue
                        var bestX = 0
                        var bestY = 0
                        var bestDiff = Int.MAX_VALUE

                        for (sy in -4..4) {
                            for (sx in -4..4) {
                                val px = x + sx
                                val py = y + sy
                                if (px < 0 || py < 0 || px + step >= w || py + step >= h) continue
                                var diff = 0
                                for (by in 0 until step step 4) {
                                    for (bx in 0 until step step 4) {
                                        val a = luma[(y + by) * w + (x + bx)].toInt()
                                        val b = prev[(py + by) * w + (px + bx)].toInt()
                                        diff += abs(a - b)
                                    }
                                }
                                if (diff < bestDiff) {
                                    bestDiff = diff
                                    bestX = sx
                                    bestY = sy
                                }
                            }
                        }
                        dxSum += bestX
                        dySum += bestY
                        count++
                    }
                }

                if (count > 5) {
                    val dx = dxSum / count
                    val dy = dySum / count
                    flowYaw -= dx * 0.10f
                    flowPitch -= dy * 0.10f
                    flowPitch = flowPitch.coerceIn(-80f, 80f)
                    hasFlow = true
                }
            }
        } catch (_: Exception) {
        } finally {
            image.close()
        }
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
