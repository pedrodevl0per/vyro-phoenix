package com.vyro.phoenix

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Bundle
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import java.text.SimpleDateFormat
import java.util.*

class MainActivity : AppCompatActivity() {

    private lateinit var root: FrameLayout
    private lateinit var glView: GLView
    private var sensors: Sensors? = null
    private var camera: Camera? = null
    private var handTracker: HandTracker? = null
    private lateinit var floatingApp: FloatingApp
    private lateinit var clock: TextView
    private lateinit var score: TextView
    private lateinit var msgOverlay: TextView
    private lateinit var overlayContainer: FrameLayout
    private var failed = false

    private val clockFormat = SimpleDateFormat("HH:mm", Locale.getDefault())
    private val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private val clockTick = object : Runnable {
        override fun run() {
            if (::clock.isInitialized) clock.text = clockFormat.format(Date())
            mainHandler.postDelayed(this, 30_000)
        }
    }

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

            root = findViewById(R.id.root)
            glView = findViewById(R.id.gl)
            clock = findViewById(R.id.clock)
            score = findViewById(R.id.score)
            msgOverlay = findViewById(R.id.msgOverlay)
            overlayContainer = findViewById(R.id.overlayContainer)

            floatingApp = FloatingApp(this)
            findViewById<Button>(R.id.cfgBtn).setOnClickListener {
                Ui.showConfig(this, overlayContainer, glView.renderer, getSharedPreferences("vyro", Context.MODE_PRIVATE))
            }

            glView.renderer.onDockClick = { idx -> handleDock(idx) }
            glView.renderer.onMessage = { m -> runOnUiThread { showMsg(m) } }
            glView.renderer.onScore = { s -> runOnUiThread { score.text = if (s > 0) "Puntos: $s" else "" } }

            val prefs = getSharedPreferences("vyro", Context.MODE_PRIVATE)
            glView.renderer.setFloorY(-prefs.getFloat("camH", 1.5f))
            glView.renderer.forceFlow = prefs.getBoolean("forceFlow", false)
            glView.renderer.stereoMode = prefs.getBoolean("stereo", false)
            glView.renderer.flipX = prefs.getBoolean("flipX", false)   // FIX: false para cámara trasera
            glView.renderer.ipd = prefs.getFloat("ipd", 0.064f)
            glView.renderer.distortionK1 = prefs.getFloat("k1", 0.22f)
            glView.renderer.vignette = prefs.getFloat("vig", 0.35f)

            handTracker = HandTracker(this).also { it.init() }
            glView.renderer.handTracker = handTracker

            sensors = Sensors(this)
            val displayRotation = windowManager.defaultDisplay.rotation
            camera = Camera(this, glView.renderer, handTracker!!, displayRotation)
            glView.renderer.sensorProvider = { sensors }
            glView.renderer.cameraProvider = { camera }

            if (ActivityCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
                != PackageManager.PERMISSION_GRANTED) {
                ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.CAMERA), 1)
            }

            mainHandler.post(clockTick)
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

    private fun showMsg(s: String) {
        msgOverlay.text = s
        msgOverlay.visibility = View.VISIBLE
        mainHandler.postDelayed({ msgOverlay.visibility = View.GONE }, 2400)
    }

    private fun handleDock(idx: Int) {
        when (idx) {
            0 -> Ui.showApps(this, overlayContainer) { pkg -> launchFloating(pkg) }
            1 -> launchFloating("com.google.android.youtube")
            2 -> launchFloating("com.spotify.music")
            3 -> launchFloating("org.wikipedia")
            4 -> launchFloating("com.sec.android.gallery3d")
            5 -> Ui.showClock(this, overlayContainer)
            6 -> Ui.showWhiteboard(this, overlayContainer)
            7 -> glView.renderer.toggleScan()
            8 -> glView.renderer.toggleGame()
        }
    }

    private fun launchFloating(pkg: String) {
        if (!ShizukuBridge.binderAlive()) {
            showMsg("Shizuku no está iniciado")
            return
        }
        if (!ShizukuBridge.hasPermission()) {
            showMsg("Aceptá el permiso de Shizuku...")
            ShizukuBridge.requestPermission {
                runOnUiThread {
                    if (!floatingApp.open(pkg)) {
                        showMsg("No se pudo abrir flotante (revisá permiso superposición)")
                    }
                }
            }
            return
        }
        if (!floatingApp.open(pkg)) {
            showMsg("No se pudo abrir flotante (revisá permiso superposición)")
        }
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
        handTracker?.close()
        floatingApp.close()
    }

    override fun onBackPressed() {
        if (overlayContainer.visibility == View.VISIBLE) {
            overlayContainer.visibility = View.GONE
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
