package com.vyro.phoenix

import android.app.Activity
import android.content.Context
import android.graphics.SurfaceTexture
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.view.Gravity
import android.view.MotionEvent
import android.view.Surface
import android.view.TextureView
import android.widget.FrameLayout
import java.util.concurrent.Executors

class Pantalla(private val activity: Activity, private val root: FrameLayout) {

    private val W = 1170
    private val H = 600
    private var view: TextureView? = null
    private var display: VirtualDisplay? = null
    private val shell = Executors.newSingleThreadExecutor()

    fun check(): String = ShizukuBridge.check()
    fun isOpen(): Boolean = view != null

    fun open(pkg: String) {
        ShizukuBridge.requestPermissionAndRun {
            activity.runOnUiThread { openInternal(pkg) }
        }
    }

    private fun openInternal(pkg: String) {
        close()
        val intent = activity.packageManager.getLaunchIntentForPackage(pkg) ?: return
        val comp = intent.component ?: return

        val tv = TextureView(activity)
        view = tv
        tv.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
            override fun onSurfaceTextureAvailable(t: SurfaceTexture, w: Int, h: Int) {
                t.setDefaultBufferSize(W, H)
                val dm = activity.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
                display = dm.createVirtualDisplay(
                    "vyro",
                    W, H, 240,
                    Surface(t),
                    2 or 8 or 256
                )
                run("am", "start", "--display", id(), "-f", "0x18000000", "-n", comp.flattenToString())
            }
            override fun onSurfaceTextureSizeChanged(t: SurfaceTexture, w: Int, h: Int) {}
            override fun onSurfaceTextureDestroyed(t: SurfaceTexture): Boolean = true
            override fun onSurfaceTextureUpdated(t: SurfaceTexture) {}
        }

        tv.setOnTouchListener { _, event ->
            if (event.action == MotionEvent.ACTION_DOWN) {
                val x = (event.x / tv.width * W).toInt()
                val y = (event.y / tv.height * H).toInt()
                run("input", "-d", id(), "tap", x.toString(), y.toString())
            }
            true
        }

        val dm = activity.resources.displayMetrics
        val w = (dm.widthPixels * 0.8f).toInt()
        val h = (dm.heightPixels * 0.6f).toInt()
        root.addView(tv, FrameLayout.LayoutParams(w, h, Gravity.CENTER))
    }

    private fun id(): String = display?.display?.displayId?.toString() ?: "0"

    fun close() {
        try { display?.release() } catch (_: Exception) {}
        display = null
        view?.let { root.removeView(it) }
        view = null
    }

    private fun run(vararg cmd: String) {
        shell.execute {
            ShizukuBridge.run(*cmd)
        }
    }
}
