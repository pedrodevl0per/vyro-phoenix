package com.vyro.phoenix

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.SurfaceTexture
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
    private var surfaceTexture: SurfaceTexture? = null
    private var surface: Surface? = null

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
        // La textura y el SurfaceTexture ya fueron creados por el Renderer en onSurfaceCreated
        val st = renderer.surfaceTexture ?: return
        surfaceTexture = st
        surface = Surface(st)

        val preview = Preview.Builder().build()
        preview.setSurfaceProvider { request ->
            request.provideSurface(surface!!, executor) { }
        }

        p.unbindAll()
        p.bindToLifecycle(ctx as LifecycleOwner, CameraSelector.DEFAULT_BACK_CAMERA, preview)
    }

    fun stop() {
        provider?.unbindAll()
        surface?.release()
        surface = null
        surfaceTexture = null
    }
}
