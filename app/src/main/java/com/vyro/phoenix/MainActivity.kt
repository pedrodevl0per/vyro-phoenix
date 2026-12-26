package com.vyro.phoenix

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.CheckBox
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.SeekBar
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
    private lateinit var pantalla: Pantalla
    private lateinit var clock: TextView
    private lateinit var score: TextView
    private lateinit var msgOverlay: TextView
    private lateinit var overlayContainer: FrameLayout
    private var failed = false
    private var pendingPkg: String? = null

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

            pantalla = Pantalla(this, root)
            findViewById<Button>(R.id.cfgBtn).setOnClickListener { openCfg() }

            glView.renderer.onDockClick = { idx -> handleDock(idx) }
            glView.renderer.onMessage = { m -> runOnUiThread { showMsg(m) } }
            glView.renderer.onScore = { s -> runOnUiThread { score.text = if (s > 0) "Puntos: $s" else "" } }

            val prefs = getSharedPreferences("vyro", Context.MODE_PRIVATE)
            val camH = prefs.getFloat("camH", 1.5f)
            glView.renderer.setFloorY(-camH)
            glView.renderer.forceFlow = prefs.getBoolean("forceFlow", false)
            glView.renderer.stereoMode = prefs.getBoolean("stereo", false)

            sensors = Sensors(this)
            camera = Camera(this, glView.renderer)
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
            tv.setTextColor(Color.WHITE)
            tv.setBackgroundColor(0xFF500000.toInt())
            tv.setPadding(32, 32, 32, 32)
            setContentView(tv)
        }
    }

    private fun showMsg(s: String) {
        msgOverlay.text = s
        msgOverlay.visibility = View.VISIBLE
        mainHandler.postDelayed({ msgOverlay.visibility = View.GONE }, 2200)
    }

    private fun handleDock(idx: Int) {
        when (idx) {
            0 -> showApps()
            1 -> openUrlOrApp("com.google.android.youtube", "https://m.youtube.com")
            2 -> openUrlOrApp("com.spotify.music", "https://open.spotify.com")
            3 -> openUrlOrApp("org.wikipedia", "https://es.m.wikipedia.org")
            4 -> openGallery()
            5 -> showClockOverlay()
            6 -> showWhiteboardOverlay()
            7 -> glView.renderer.toggleScan()
            8 -> glView.renderer.toggleGame()
        }
    }

    private fun launchApp(pkg: String) {
        if (!ShizukuBridge.binderAlive()) {
            showMsg("Shizuku no está iniciado. Iniciá Shizuku y volvé.")
            launchNormal(pkg)
            return
        }
        if (!ShizukuBridge.hasPermission()) {
            pendingPkg = pkg
            showMsg("Aceptá el permiso de Shizuku...")
            ShizukuBridge.requestPermission {
                val p = pendingPkg
                pendingPkg = null
                if (p != null) runOnUiThread { pantalla.open(p) }
            }
            return
        }
        pantalla.open(pkg)
        showMsg("Abriendo flotante")
    }

    private fun launchNormal(pkg: String) {
        try {
            val i = packageManager.getLaunchIntentForPackage(pkg)
            if (i != null) startActivity(i) else showMsg("No se pudo abrir")
        } catch (_: Exception) {}
    }

    private fun openUrlOrApp(pkg: String, url: String) {
        try {
            val i = packageManager.getLaunchIntentForPackage(pkg)
            if (i != null) startActivity(i)
            else startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (_: Exception) {}
    }

    private fun openGallery() {
        try { startActivity(Intent(Intent.ACTION_VIEW, MediaStore.Images.Media.EXTERNAL_CONTENT_URI)) }
        catch (_: Exception) { showMsg("No se pudo abrir galería") }
    }

    private fun showOverlay(title: String, content: View) {
        overlayContainer.removeAllViews()
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#EE14142A"))
            setPadding(40, 32, 40, 32)
        }
        val tvTitle = TextView(this).apply {
            text = title; textSize = 22f; setTextColor(Color.WHITE); setPadding(0, 0, 0, 20)
        }
        val close = Button(this).apply {
            text = "Cerrar"
            setOnClickListener { overlayContainer.visibility = View.GONE }
        }
        card.addView(tvTitle)
        card.addView(content)
        card.addView(close)
        val lp = FrameLayout.LayoutParams(
            (resources.displayMetrics.widthPixels * 0.7f).toInt(),
            FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.CENTER
        )
        overlayContainer.addView(card, lp)
        overlayContainer.visibility = View.VISIBLE
    }

    private fun showApps() {
        val pm = packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val list = pm.queryIntentActivities(intent, 0)
            .map { it.loadLabel(pm).toString() to it.activityInfo.packageName }
            .distinctBy { it.second }
            .sortedBy { it.first.lowercase() }

        val ll = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        var count = 0
        for ((label, pkg) in list) {
            if (count >= 12) break
            val b = Button(this).apply {
                text = label
                setOnClickListener {
                    overlayContainer.visibility = View.GONE
                    launchApp(pkg)
                }
            }
            ll.addView(b)
            count++
        }
        showOverlay("Apps (Shizuku flotante)", ll)
    }

    private fun showClockOverlay() {
        val tv = TextView(this).apply {
            textSize = 48f; setTextColor(Color.WHITE); gravity = Gravity.CENTER
            val fmt = SimpleDateFormat("HH:mm:ss", Locale.getDefault())
            val r = object : Runnable {
                override fun run() { text = fmt.format(Date()); mainHandler.postDelayed(this, 1000) }
            }
            mainHandler.post(r)
        }
        showOverlay("Reloj", tv)
    }

    private fun showWhiteboardOverlay() {
        val wb = WhiteboardView(this)
        showOverlay("Pizarra", wb)
    }

    private fun openCfg() {
        val prefs = getSharedPreferences("vyro", Context.MODE_PRIVATE)
        val ll = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        val lbl = TextView(this).apply { text = "Altura de cámara (m)"; setTextColor(Color.WHITE) }
        val seek = SeekBar(this).apply {
            max = 20
            progress = ((prefs.getFloat("camH", 1.5f) - 0.5f) * 10f).toInt().coerceIn(0, 20)
        }
        val value = TextView(this).apply {
            text = String.format(Locale.US, "%.1f m", 0.5f + seek.progress / 10f)
            setTextColor(Color.WHITE)
        }
        seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                val h = 0.5f + p / 10f
                value.text = String.format(Locale.US, "%.1f m", h)
                glView.renderer.setFloorY(-h)
                prefs.edit().putFloat("camH", h).apply()
            }
            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {}
        })

        val cbFlow = CheckBox(this).apply {
            text = "Forzar flujo óptico (sin giroscopio)"
            setTextColor(Color.WHITE)
            isChecked = prefs.getBoolean("forceFlow", false)
            setOnCheckedChangeListener { _, c ->
                glView.renderer.forceFlow = c
                prefs.edit().putBoolean("forceFlow", c).apply()
            }
        }

        val cbStereo = CheckBox(this).apply {
            text = "Modo visor VR (estéreo + distorsión)"
            setTextColor(Color.WHITE)
            isChecked = prefs.getBoolean("stereo", false)
            setOnCheckedChangeListener { _, c ->
                glView.renderer.setStereo(c)
                prefs.edit().putBoolean("stereo", c).apply()
            }
        }

        val reset = Button(this).apply {
            text = "Reiniciar escaneo"
            setOnClickListener { glView.renderer.resetScan(); showMsg("Escaneo reiniciado") }
        }

        ll.addView(lbl); ll.addView(seek); ll.addView(value)
        ll.addView(cbFlow); ll.addView(cbStereo); ll.addView(reset)
        showOverlay("Configuración", ll)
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

    override fun onBackPressed() {
        if (overlayContainer.visibility == View.VISIBLE) {
            overlayContainer.visibility = View.GONE
        } else if (::pantalla.isInitialized && pantalla.isOpen()) {
            pantalla.close()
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
