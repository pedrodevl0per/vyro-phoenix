package com.vyro.phoenix

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.SurfaceTexture
import android.util.Size
import android.view.Surface
import androidx.camera.core.CameraSelector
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

        try {
            p.unbindAll()
            p.bindToLifecycle(ctx as LifecycleOwner, CameraSelector.DEFAULT_BACK_CAMERA, preview)
            started = true
        } catch (e: Exception) {
            android.util.Log.e("VYRO", "Camera bind failed: ${e.message}")
        }
    }

    fun stop() {
        try { provider?.unbindAll() } catch (_: Exception) {}
        surface?.release()
        surface = null
        started = false
    }
}
