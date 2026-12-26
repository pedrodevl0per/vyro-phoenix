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
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import java.text.SimpleDateFormat
import java.util.*

class MainActivity : AppCompatActivity() {

    private lateinit var glView: GLView
    private var sensors: Sensors? = null
    private var camera: Camera? = null
    private lateinit var clock: TextView
    private lateinit var dockRv: RecyclerView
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
            dockRv = findViewById(R.id.dock)
            findViewById<Button>(R.id.cfgBtn).setOnClickListener { openCfg() }

            dockRv.layoutManager = LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false)
            dockRv.adapter = DockAdapter(
                listOf(
                    "▦" to "Apps",
                    "▶" to "YouTube",
                    "♫" to "Spotify",
                    "W" to "Wiki",
                    "▣" to "Galería",
                    "◷" to "Reloj",
                    "✎" to "Pizarra",
                    "⬚" to "Escanear",
                    "🎮" to "Juego"
                )
            ) { label ->
                android.widget.Toast.makeText(this, "Próximamente: $label", android.widget.Toast.LENGTH_SHORT).show()
            }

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

    private fun openCfg() {
        android.app.AlertDialog.Builder(this)
            .setTitle("Configuración")
            .setMessage("Cámara lista: ${camera?.isReady()}\nGiroscopio: ${sensors?.hasGyro}")
            .setPositiveButton("OK", null)
            .show()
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

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 1 && grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
            camera?.start()
        }
    }
}
