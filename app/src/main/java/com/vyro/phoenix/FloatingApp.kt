package com.vyro.phoenix

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.graphics.SurfaceTexture
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.Surface
import android.view.TextureView
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageButton
import java.util.concurrent.Executors

class FloatingApp(private val activity: Activity) {

    private val wm = activity.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private var overlayView: FrameLayout? = null
    private var textureView: TextureView? = null
    private var display: VirtualDisplay? = null
    private var surface: Surface? = null
    private val shell = Executors.newSingleThreadExecutor()

    fun canDrawOverlay(): Boolean = Settings.canDrawOverlays(activity)

    fun requestOverlayPermission() {
        if (!canDrawOverlay()) {
            val intent = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${activity.packageName}"))
            activity.startActivity(intent)
        }
    }

    /** Devuelve true si logró crear la ventana flotante. */
    fun open(pkg: String): Boolean {
        if (!canDrawOverlay()) {
            if (ShizukuBridge.hasPermission()) {
                ShizukuBridge.run("appops", "set", activity.packageName, "SYSTEM_ALERT_WINDOW", "allow")
            }
            if (!canDrawOverlay()) {
                requestOverlayPermission()
                return false
            }
        }
        close()
        val intent = activity.packageManager.getLaunchIntentForPackage(pkg) ?: return false
        val comp = intent.component ?: return false

        val container = FrameLayout(activity)
        val tv = TextureView(activity)
        textureView = tv
        container.addView(tv, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT
        ))
        val closeBtn = ImageButton(activity).apply {
            setImageResource(android.R.drawable.ic_menu_close_clear_cancel)
            setBackgroundColor(0x88000000.toInt())
            setOnClickListener { close() }
        }
        container.addView(closeBtn, FrameLayout.LayoutParams(80, 80, Gravity.TOP or Gravity.END))

        tv.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
            override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) {
                val W = 960; val H = 540
                st.setDefaultBufferSize(W, H)
                val dm = activity.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
                surface = Surface(st)
                display = dm.createVirtualDisplay("vyro_float", W, H, 240, surface, 2 or 8 or 256)
                run("am", "start", "--display", id(), "-f", "0x18000000", "-n", comp.flattenToString())
            }
            override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) {}
            override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean = true
            override fun onSurfaceTextureUpdated(st: SurfaceTexture) {}
        }

        tv.setOnTouchListener { v, event ->
            if (event.action == MotionEvent.ACTION_DOWN) {
                val x = (event.x / v.width * 960).toInt()
                val y = (event.y / v.height * 540).toInt()
                run("input", "-d", id(), "tap", x.toString(), y.toString())
            }
            true
        }

        val p = WindowManager.LayoutParams(
            640, 360,
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            else
                WindowManager.LayoutParams.TYPE_PHONE,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 100; y = 100
        }

        overlayView = container
        try {
            wm.addView(container, p)
        } catch (_: Exception) {
            return false
        }
        return true
    }

    private fun id(): String = display?.display?.displayId?.toString() ?: "0"

    fun close() {
        overlayView?.let { try { wm.removeView(it) } catch (_: Exception) {} }
        overlayView = null
        textureView = null
        try { display?.release() } catch (_: Exception) {}
        display = null
        try { surface?.release() } catch (_: Exception) {}
        surface = null
    }

    private fun run(vararg cmd: String) {
        shell.execute { ShizukuBridge.run(*cmd) }
    }
}
