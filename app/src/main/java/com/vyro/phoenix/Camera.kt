package com.vyro.phoenix

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.SurfaceTexture
import android.media.Image
import android.util.Size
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

class Camera(private val ctx: Context, private val renderer: Renderer) {

    private var provider: ProcessCameraProvider? = null
    private val executor = Executors.newSingleThreadExecutor()
    private var surface: Surface? = null
    private var started = false

    private var flowExecutor = Executors.newSingleThreadExecutor()
    private var flowYaw = 0f
    private var flowPitch = 0f
    private var hasFlow = false
    private var lastLuma: ByteArray? = null

    fun isReady(): Boolean = started
    fun frames(): Int = renderer.camFrames

    fun start() {
        if (ActivityCompat.checkSelfPermission(ctx, Manifest.permission.CAMERA)
            != PackageManager.PERMISSION_GRANTED) return

        val future = ProcessCameraProvider.getInstance(ctx)
        future.addListener({
            provider = future.get()
            bind()
        }, ContextCompat.getMainExecutor(ctx))
    }

    private fun bind() {
        val p = provider ?: return
        val st = renderer.surfaceTexture
        if (st == null) {
            android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ bind() }, 200)
            return
        }
        surface?.release()
        surface = Surface(st)

        val preview = Preview.Builder()
            .setTargetResolution(Size(1280, 720))
            .build()

        preview.setSurfaceProvider(executor) { request ->
            val s = surface
            if (s != null && s.isValid) {
                request.provideSurface(s, executor) { }
            } else {
                request.willNotProvideSurface()
            }
        }

        val analysis = ImageAnalysis.Builder()
            .setTargetResolution(Size(160, 120))
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            .build()

        analysis.setAnalyzer(flowExecutor) { imageProxy ->
            analyzeFlow(imageProxy)
        }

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
        }
    }

    private fun analyzeFlow(image: ImageProxy) {
        try {
            val w = image.width
            val h = image.height
            val yPlane = image.planes[0]
            val buffer = yPlane.buffer
            val rowStride = yPlane.rowStride
            val pixelStride = yPlane.pixelStride

            val luma = ByteArray(w * h)
            var idx = 0
            for (y in 0 until h) {
                for (x in 0 until w) {
                    luma[idx++] = buffer.get(y * rowStride + x * pixelStride)
                }
            }

            val prev = lastLuma
            lastLuma = luma

            if (prev != null && prev.size == luma.size) {
                // Flujo simple: bloques en el centro
                var dxSum = 0f
                var dySum = 0f
                var count = 0

                val step = 8
                val startX = w / 4
                val endX = w * 3 / 4
                val startY = h / 4
                val endY = h * 3 / 4

                for (y in startY until endY step step) {
                    for (x in startX until endX step step) {
                        if (x + step < w && y + step < h) {
                            // buscar el bloque de 8x8 en el previo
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
                                            diff += kotlin.math.abs(a - b)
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
                }

                if (count > 5) {
                    val dx = dxSum / count
                    val dy = dySum / count
                    // actualizar yaw/pitch suavemente
                    flowYaw -= dx * 0.08f
                    flowPitch -= dy * 0.08f
                    flowPitch = flowPitch.coerceIn(-80f, 80f)
                    hasFlow = true
                }
            }
        } catch (_: Exception) {
        } finally {
            image.close()
        }
    }

    fun getFlowYaw(): Float = flowYaw
    fun getFlowPitch(): Float = flowPitch
    fun hasFlowData(): Boolean = hasFlow

    fun stop() {
        try { provider?.unbindAll() } catch (_: Exception) {}
        surface?.release()
        surface = null
        started = false
        lastLuma = null
        hasFlow = false
    }
}
