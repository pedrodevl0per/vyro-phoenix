package com.vyro.phoenix

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Bundle
import android.view.WindowManager
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat

class MainActivity : AppCompatActivity() {

    private lateinit var glView: GLView
    private var sensors: Sensors? = null
    private var camera: Camera? = null
    private var handTracker: HandTracker? = null
    private lateinit var floatingApp: FloatingApp
    private lateinit var floatingUi: FloatingUi
    private var failed = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        try {
            ShizukuBridge.ensureListener()
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            WindowCompat.setDecorFitsSystemWindows(window, false)
            WindowInsetsControllerCompat(window, window.decorView).apply {
                hide(WindowInsetsCompat.Type.systemBars())
                systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }

            setContentView(R.layout.activity_main)

            glView = findViewById(R.id.gl)
            floatingApp = FloatingApp(this, glView.renderer) { showMsg(it) }
            floatingUi = FloatingUi(this, glView.renderer)
            glView.renderer.onUiTouch = { action, x, y -> runOnUiThread { floatingUi.touch(action, x, y) } }

            // El renderer avisa desde el hilo de OpenGL: todo pasa al hilo principal
            glView.renderer.onDockClick = { idx -> runOnUiThread { handleDock(idx) } }
            glView.renderer.onPanelTap = { x, y -> floatingApp.tap(x, y) }
            glView.renderer.onPanelSwipe = { x1, y1, x2, y2, ms -> floatingApp.swipe(x1, y1, x2, y2, ms) }
            glView.renderer.onPanelBack = { floatingApp.back() }
            glView.renderer.onPanelClose = { runOnUiThread { floatingApp.close() } }
            glView.renderer.onPanelRecreated = { runOnUiThread { floatingApp.reattach(); floatingUi.reattach() } }
            glView.renderer.onMessage = { m -> runOnUiThread { showMsg(m) } }

            val prefs = getSharedPreferences("vyro", Context.MODE_PRIVATE)
            glView.renderer.setFloorY(-prefs.getFloat("camH", 1.5f))
            glView.renderer.forceFlow = prefs.getBoolean("camGyro", true)
            glView.renderer.stereoMode = prefs.getBoolean("stereo", false)
            glView.renderer.camExtraDeg = prefs.getInt("camRot", 0)
            glView.renderer.camGain = prefs.getFloat("gyroGain", 1f)
            glView.renderer.flipX = prefs.getBoolean("flipX", false)   // FIX: false para cámara trasera
            glView.renderer.ipd = prefs.getFloat("ipd", 0.064f)
            glView.renderer.distortionK1 = prefs.getFloat("k1", 0.22f)
            glView.renderer.vignette = prefs.getFloat("vig", 0.35f)

            handTracker = HandTracker(this).also {
                it.detectObjects = prefs.getBoolean("objects", false)
                it.onStatus = { s -> runOnUiThread { showMsg(s) } }
            }
            glView.renderer.handTracker = handTracker

            sensors = Sensors(this)
            val displayRotation = windowManager.defaultDisplay.rotation
            glView.renderer.displayDeg = displayRotation * 90
            camera = Camera(this, glView.renderer, handTracker!!, displayRotation)
            glView.renderer.sensorProvider = { sensors }
            glView.renderer.cameraProvider = { camera }

            if (ActivityCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
                != PackageManager.PERMISSION_GRANTED) {
                ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.CAMERA), 1)
            }
        } catch (t: Throwable) {
            failed = true
            val tv = TextView(this)
            tv.text = "ERROR AL INICIAR:\n${t.javaClass.simpleName}\n${t.message}"
            tv.setTextColor(0xFFFFFFFF.toInt())
            tv.setBackgroundColor(0xFF500000.toInt())
            tv.setPadding(32, 32, 32, 32)
            setContentView(tv)
        }
    }

    private fun showMsg(s: String) = glView.renderer.showMessage(s)

    private fun showConfig() {
        val r = glView.renderer
        floatingUi.show { ctx, box ->
            Ui.showConfig(
                ctx, box, r, getSharedPreferences("vyro", Context.MODE_PRIVATE),
                onStereo = { r.setStereo(it) },
                onObjects = { handTracker?.detectObjects = it },
                onReset = { glView.queueEvent { r.resetScan() } },
                onRecenter = { glView.queueEvent { r.recenter() }; floatingUi.hide() }
            )
        }
    }

    private fun handleDock(idx: Int) {
        val r = glView.renderer
        when (idx) {
            0 -> floatingUi.show { ctx, box -> Ui.showApps(ctx, box, false) { pkg -> launchFloating(pkg) } }
            1 -> launchFloating("com.google.android.youtube")
            2 -> launchFloating("com.spotify.music")
            3 -> launchFloating("org.wikipedia")
            4 -> floatingApp.galleryPackage()?.let { launchFloating(it) } ?: showMsg("No encontré una galería")
            5 -> floatingUi.show { ctx, box -> Ui.showClock(ctx, box, false) }
            6 -> floatingUi.show { ctx, box -> Ui.showWhiteboard(ctx, box, false) }
            7 -> glView.queueEvent { r.toggleScan() }
            8 -> glView.queueEvent { r.toggleGame() }
            9 -> showConfig()
        }
    }

    private fun launchFloating(pkg: String) {
        if (!ShizukuBridge.binderAlive()) {
            showMsg("Shizuku no está iniciado")
            return
        }
        if (!ShizukuBridge.hasPermission()) {
            showMsg("Aceptá el permiso de Shizuku...")
            ShizukuBridge.requestPermission { runOnUiThread { openPanel(pkg) } }
            return
        }
        openPanel(pkg)
    }

    private fun openPanel(pkg: String) {
        floatingApp.open(pkg)
    }

    override fun onResume() {
        super.onResume()
        if (failed) return
        glView.onResume()
        sensors?.start()
        camera?.start()
    }

    override fun onPause() {
        super.onPause()
        if (failed) return
        sensors?.stop()
        camera?.stop()
        glView.onPause()
    }

    override fun onDestroy() {
        super.onDestroy()
        if (failed) return
        camera?.close()
        floatingUi.close()
        floatingApp.close()
    }

    override fun onBackPressed() {
        if (!failed && floatingUi.isOpen) {
            floatingUi.hide()
        } else {
            super.onBackPressed()
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 1 && grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
            camera?.start()
        }
    }
}
