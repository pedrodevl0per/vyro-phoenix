package com.vyro.phoenix

import android.app.Activity
import android.app.Presentation
import android.content.Context
import android.graphics.Color
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.os.SystemClock
import android.view.MotionEvent
import android.view.Surface
import android.view.View
import android.widget.FrameLayout

/** Menús flotantes: se dibujan fuera de la pantalla y aparecen como panel 3D. No usa Shizuku. */
class FloatingUi(private val activity: Activity, private val renderer: Renderer) {

    companion object {
        const val W = 960
        const val H = 720
    }

    private var display: VirtualDisplay? = null
    private var presentation: Presentation? = null
    private var container: FrameLayout? = null
    private var surface: Surface? = null
    private var downTime = 0L

    val isOpen: Boolean get() = container?.visibility == View.VISIBLE

    /** [build] arma el menú dentro del contenedor (las funciones de Ui). */
    fun show(build: (Context, FrameLayout) -> Unit) {
        if (presentation == null && !create()) return
        val p = presentation ?: return
        val c = container ?: return
        build(p.context, c)
        renderer.uiRequest = 1
    }

    private fun create(): Boolean {
        val st = renderer.uiTexture ?: return false
        st.setDefaultBufferSize(W, H)
        val s = Surface(st)
        surface = s
        val dm = activity.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
        val d = dm.createVirtualDisplay(
            "vyro_ui", W, H, 240, s,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_PRESENTATION or
                DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY
        ) ?: return false
        display = d
        val p = Presentation(activity, d.display)
        val c = object : FrameLayout(p.context) {
            override fun setVisibility(visibility: Int) {
                super.setVisibility(visibility)
                if (visibility != View.VISIBLE) renderer.uiRequest = -1
            }
        }
        c.setBackgroundColor(Color.rgb(10, 12, 28))
        p.setContentView(c)
        p.show()
        presentation = p
        container = c
        return true
    }

    /** Toque o pellizco sobre el panel, en píxeles del panel. */
    fun touch(action: Int, x: Float, y: Float) {
        val root = presentation?.window?.decorView ?: return
        val now = SystemClock.uptimeMillis()
        if (action == MotionEvent.ACTION_DOWN) downTime = now
        val e = MotionEvent.obtain(downTime, now, action, x, y, 0)
        root.dispatchTouchEvent(e)
        e.recycle()
    }

    fun hide() {
        container?.visibility = View.GONE
    }

    fun reattach() {
        val d = display ?: return
        val st = renderer.uiTexture ?: return
        st.setDefaultBufferSize(W, H)
        val old = surface
        surface = Surface(st)
        d.surface = surface
        old?.release()
    }

    fun close() {
        try { presentation?.dismiss() } catch (_: Exception) {}
        display?.release()
        surface?.release()
        presentation = null
        display = null
        container = null
    }
}
