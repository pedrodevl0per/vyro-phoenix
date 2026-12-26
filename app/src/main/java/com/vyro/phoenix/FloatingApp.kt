package com.vyro.phoenix

import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.view.Surface
import java.util.concurrent.Executors

/** Abre una app en una pantalla virtual cuya imagen se dibuja dentro del mundo OpenGL. */
class FloatingApp(
    private val activity: Activity,
    private val renderer: Renderer,
    private val onError: (String) -> Unit
) {
    companion object {
        const val W = 1280
        const val H = 720
    }

    private var display: VirtualDisplay? = null
    private var surface: Surface? = null
    private val shell = Executors.newSingleThreadExecutor()

    private fun component(pkg: String): ComponentName? =
        activity.packageManager.getLaunchIntentForPackage(pkg)?.component

    fun galleryPackage(): String? {
        val pm = activity.packageManager
        val def = Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_GALLERY)
            .resolveActivity(pm)?.packageName
        return listOfNotNull(def, "com.sec.android.gallery3d", "com.google.android.apps.photos")
            .firstOrNull { component(it) != null }
    }

    fun open(pkg: String) {
        val comp = component(pkg)
        if (comp == null) { onError("$pkg no está instalada o no se puede abrir"); return }
        val st = renderer.panelTexture
        if (st == null) { onError("OpenGL todavía no está listo"); return }
        try {
            if (display == null) {
                st.setDefaultBufferSize(W, H)
                surface = Surface(st)
                val dm = activity.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
                display = dm.createVirtualDisplay(
                    "vyro_float", W, H, 240, surface,
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_PUBLIC or
                        DisplayManager.VIRTUAL_DISPLAY_FLAG_PRESENTATION or
                        DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY
                )
            }
        } catch (e: Exception) {
            onError("No se pudo crear la pantalla virtual: ${e.message}")
            return
        }
        val id = id() ?: return
        renderer.requestPanel()
        run("am", "start", "--display", id, "-f", "0x18000000",
            "-a", "android.intent.action.MAIN", "-c", "android.intent.category.LAUNCHER",
            "-n", comp.flattenToString())
    }

    /** Si OpenGL recrea la textura, hay que darle la superficie nueva a la pantalla virtual. */
    fun reattach() {
        val d = display ?: return
        val st = renderer.panelTexture ?: return
        st.setDefaultBufferSize(W, H)
        val old = surface
        surface = Surface(st)
        d.surface = surface
        old?.release()
    }

    fun tap(x: Int, y: Int) {
        val id = id() ?: return
        run("input", "-d", id, "tap", "$x", "$y")
    }

    fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, ms: Long) {
        val id = id() ?: return
        run("input", "-d", id, "swipe", "$x1", "$y1", "$x2", "$y2", "${ms.coerceIn(80L, 1500L)}")
    }

    fun back() {
        val id = id() ?: return
        run("input", "-d", id, "keyevent", "4")
    }

    private fun id(): String? = display?.display?.displayId?.toString()

    fun close() {
        renderer.requestHide()
        try { display?.release() } catch (_: Exception) {}
        display = null
        try { surface?.release() } catch (_: Exception) {}
        surface = null
    }

    private fun run(vararg cmd: String) {
        shell.execute {
            val err = ShizukuBridge.run(*cmd)
            if (err != null) activity.runOnUiThread { onError(err.trim().take(160)) }
        }
    }
}
