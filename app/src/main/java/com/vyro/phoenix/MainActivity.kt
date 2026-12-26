package com.vyro.phoenix

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import java.text.SimpleDateFormat
import java.util.*

class MainActivity : AppCompatActivity() {

    private lateinit var glView: GLView
    private var sensors: Sensors? = null
    private var camera: Camera? = null
    private lateinit var clock: TextView
    private lateinit var dock: LinearLayout
    private var failed = false

    private val clockFormat = SimpleDateFormat("HH:mm", Locale.getDefault())
    private val clockHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private val clockTick = object : Runnable {
        override fun run() {
            if (::clock.isInitialized) clock.text = clockFormat.format(Date())
            clockHandler.postDelayed(this, 30_000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        try {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            WindowCompat.setDecorFitsSystemWindows(window, false)
            WindowInsetsControllerCompat(window, window.decorView).apply {
                hide(WindowInsetsCompat.Type.systemBars())
                systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }

            setContentView(R.layout.activity_main)

            glView = findViewById(R.id.gl)
            clock = findViewById(R.id.clock)
            dock = findViewById(R.id.dock)
            findViewById<Button>(R.id.cfgBtn).setOnClickListener { openCfg() }

            buildDock()

            sensors = Sensors(this)
            camera = Camera(this, glView.renderer)
            glView.renderer.sensorProvider = { sensors }

            if (ActivityCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
                != PackageManager.PERMISSION_GRANTED) {
                ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.CAMERA), 1)
            }

            clockHandler.post(clockTick)
        } catch (t: Throwable) {
            failed = true
            val tv = TextView(this)
            tv.text = "ERROR AL INICIAR:\n${t.javaClass.simpleName}\n${t.message}\n\n${t.stackTrace.take(6).joinToString("\n")}"
            tv.textSize = 14f
            tv.setPadding(32, 32, 32, 32)
            tv.setBackgroundColor(0xFF500000.toInt())
            tv.setTextColor(0xFFFFFFFF.toInt())
            setContentView(tv)
        }
    }

    private fun buildDock() {
        val items = listOf("Apps", "YouTube", "Spotify", "Wiki", "Galería", "Reloj", "Pizarra", "Escanear", "Juego")
        for (t in items) {
            val b = Button(this)
            b.text = t
            b.textSize = 12f
            b.setPadding(16, 8, 16, 8)
            b.setOnClickListener {
                android.widget.Toast.makeText(this, "Próximamente: $t", android.widget.Toast.LENGTH_SHORT).show()
            }
            dock.addView(b)
        }
    }

    private fun openCfg() {
        android.app.AlertDialog.Builder(this)
            .setTitle("Configuración")
            .setMessage("Próximamente: calidad de cámara, IPD, altura de piso, Shizuku.")
            .setPositiveButton("OK", null)
            .show()
    }

    override fun onResume() {
        super.onResume()
        if (failed) return
        sensors?.start()
        camera?.start()
        glView.onResume()
    }

    override fun onPause() {
        super.onPause()
        if (failed) return
        sensors?.stop()
        camera?.stop()
        glView.onPause()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 1 && grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
            camera?.start()
        }
    }
}
