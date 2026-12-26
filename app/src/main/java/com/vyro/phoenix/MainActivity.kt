package com.vyro.phoenix

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.net.Uri
import android.os.Bundle
import android.provider.AlarmClock
import android.provider.MediaStore
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.CheckBox
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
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

            root = findViewById(R.id.root)
            glView = findViewById(R.id.gl)
            clock = findViewById(R.id.clock)
            score = findViewById(R.id.score)
            msgOverlay = findViewById(R.id.msgOverlay)

            pantalla = Pantalla(this, root)
            findViewById<Button>(R.id.cfgBtn).setOnClickListener { openCfg() }

            glView.renderer.onDockClick = { idx -> handleDock(idx) }
            glView.renderer.onMessage = { msg -> runOnUiThread { showMsg(msg) } }
            glView.renderer.onScore = { s -> runOnUiThread { score.text = if (s > 0) "Puntos: $s" else "" } }

            val prefs = getSharedPreferences("vyro", Context.MODE_PRIVATE)
            val camH = prefs.getFloat("camH", 1.5f)
            glView.renderer.setFloorY(-camH)
            glView.renderer.forceFlow = prefs.getBoolean("forceFlow", false)

            sensors = Sensors(this)
            camera = Camera(this, glView.renderer)
            glView.renderer.sensorProvider = { sensors }
            glView.renderer.cameraProvider = { camera }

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

    private fun showMsg(s: String) {
        msgOverlay.text = s
        msgOverlay.visibility = View.VISIBLE
        clockHandler.postDelayed({ msgOverlay.visibility = View.GONE }, 2000)
    }

    private fun handleDock(idx: Int) {
        when (idx) {
            0 -> showApps()
            1 -> openUrlOrApp("com.google.android.youtube", "https://m.youtube.com")
            2 -> openUrlOrApp("com.spotify.music", "https://open.spotify.com")
            3 -> openUrlOrApp("org.wikipedia", "https://es.m.wikipedia.org")
            4 -> openGallery()
            5 -> showClockDialog()
            6 -> showWhiteboard()
            7 -> glView.renderer.toggleScan()
            8 -> glView.renderer.toggleGame()
        }
    }

    private fun showApps() {
        val pm = packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val list = pm.queryIntentActivities(intent, 0)
            .map { it.loadLabel(pm).toString() to it.activityInfo.packageName }
            .distinctBy { it.second }
            .sortedBy { it.first.lowercase() }

        if (list.isEmpty()) {
            showMsg("No hay apps")
            return
        }

        val labels = list.map { it.first }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Apps")
            .setItems(labels) { _, i -> launchApp(list[i].second) }
            .show()
    }

    private fun launchApp(pkg: String) {
        val why = pantalla.check()
        if (why.isEmpty()) {
            pantalla.open(pkg)
            showMsg("Abriendo flotante: $pkg")
        } else {
            showMsg(why)
            launchNormal(pkg)
        }
    }

    private fun launchNormal(pkg: String) {
        try {
            val i = packageManager.getLaunchIntentForPackage(pkg)
            if (i != null) startActivity(i) else showMsg("No se pudo abrir $pkg")
        } catch (e: Exception) {
            showMsg("Error: ${e.message}")
        }
    }

    private fun openUrlOrApp(pkg: String, url: String) {
        try {
            val i = packageManager.getLaunchIntentForPackage(pkg)
            if (i != null) startActivity(i)
            else startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (e: Exception) {
            try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
            catch (e2: Exception) { showMsg("No se pudo abrir") }
        }
    }

    private fun openGallery() {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, MediaStore.Images.Media.EXTERNAL_CONTENT_URI))
        } catch (e: Exception) {
            showMsg("No se pudo abrir galería")
        }
    }

    private fun showClockDialog() {
        val tv = TextView(this).apply {
            textSize = 48f
            setTextColor(Color.WHITE)
            setPadding(40, 40, 40, 40)
            gravity = android.view.Gravity.CENTER
            setBackgroundColor(Color.parseColor("#1A1A2E"))
        }
        val fmt = SimpleDateFormat("HH:mm:ss", Locale.getDefault())
        val handler = android.os.Handler(android.os.Looper.getMainLooper())
        val runnable = object : Runnable {
            override fun run() {
                tv.text = fmt.format(Date())
                handler.postDelayed(this, 1000)
            }
        }
        handler.post(runnable)
        AlertDialog.Builder(this)
            .setView(tv)
            .setPositiveButton("Cerrar") { _, _ -> handler.removeCallbacks(runnable) }
            .show()
    }

    private fun showWhiteboard() {
        val view = WhiteboardView(this)
        AlertDialog.Builder(this)
            .setView(view)
            .setPositiveButton("Cerrar", null)
            .show()
    }

    private fun openCfg() {
        val prefs = getSharedPreferences("vyro", Context.MODE_PRIVATE)
        val ll = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(50, 30, 50, 30)
            setBackgroundColor(Color.parseColor("#1A1A2E"))
        }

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

        val cb = CheckBox(this).apply {
            text = "Forzar movimiento por cámara (sin giroscopio)"
            setTextColor(Color.WHITE)
            isChecked = prefs.getBoolean("forceFlow", false)
            setOnCheckedChangeListener { _, checked ->
                glView.renderer.forceFlow = checked
                prefs.edit().putBoolean("forceFlow", checked).apply()
            }
        }

        val reset = Button(this).apply {
            text = "Reiniciar escaneo"
            setOnClickListener {
                glView.renderer.resetScan()
                showMsg("Escaneo reiniciado")
            }
        }

        ll.addView(lbl)
        ll.addView(seek)
        ll.addView(value)
        ll.addView(cb)
        ll.addView(reset)

        AlertDialog.Builder(this)
            .setView(ll)
            .setPositiveButton("Cerrar", null)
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

    override fun onBackPressed() {
        if (::pantalla.isInitialized && pantalla.isOpen()) {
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

class WhiteboardView(context: Context) : View(context) {

    private val bmp = Bitmap.createBitmap(800, 500, Bitmap.Config.ARGB_8888)
    private val canvas = Canvas(bmp)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        strokeWidth = 6f
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private var lastX = 0f
    private var lastY = 0f

    init {
        canvas.drawColor(Color.BLACK)
    }

    override fun onDraw(c: Canvas) {
        c.drawBitmap(bmp, null, RectF(0f, 0f, width.toFloat(), height.toFloat()), null)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.action) {
            MotionEvent.ACTION_DOWN -> {
                lastX = event.x
                lastY = event.y
            }
            MotionEvent.ACTION_MOVE -> {
                val sx = event.x * bmp.width / width
                val sy = event.y * bmp.height / height
                canvas.drawLine(
                    lastX * bmp.width / width,
                    lastY * bmp.height / height,
                    sx, sy, paint
                )
                lastX = event.x
                lastY = event.y
                invalidate()
            }
        }
        return true
    }
}
