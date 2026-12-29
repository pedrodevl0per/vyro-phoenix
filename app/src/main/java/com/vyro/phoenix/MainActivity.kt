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
    private lateinit var spaceManager: SpaceManager
    private var failed = false
    private val handler = android.os.Handler(android.os.Looper.getMainLooper())

    // Control térmico: baja la calidad si el teléfono se calienta
    private val thermalCheck = object : Runnable {
        override fun run() {
            if (android.os.Build.VERSION.SDK_INT >= 29) {
                val power = getSystemService(Context.POWER_SERVICE) as android.os.PowerManager
                glView.renderer.thermalHot =
                    power.currentThermalStatus >= android.os.PowerManager.THERMAL_STATUS_SEVERE
            }
            handler.postDelayed(this, 10000)
        }
    }

    // Carga todos los settings guardados en SharedPreferences al Renderer
    private fun applySettings() {
        val prefs = getSharedPreferences("vyro", Context.MODE_PRIVATE)
        val r = glView.renderer
        r.setFloorY(-prefs.getFloat("camH", 1.5f))
        r.forceFlow = prefs.getBoolean("camGyro2", false)
        r.stereoMode = prefs.getBoolean("stereo", false)
        r.camExtraDeg = prefs.getInt("camRot", 0)
        r.camGain = prefs.getFloat("gyroGain", 1f)
        r.flipX = prefs.getBoolean("flipX", false)
        r.ipd = prefs.getFloat("ipd", 0.064f)
        r.camZoom = prefs.getFloat("camZoom", 1f)
        r.lockWorld = prefs.getBoolean("lock", true)
        r.dwellSeconds = prefs.getFloat("dwell", 2.2f)
        r.uiDistance = prefs.getFloat("uiDist", 2.2f)
        r.uiHeight = prefs.getFloat("uiH", 0f)
        r.uiScaleUser = prefs.getFloat("uiScale", 1f)
        r.vrFov = prefs.getFloat("vr_fov", 90f)
        r.imageSize = prefs.getFloat("vr_size", 0.9f)
        r.eyeLX = prefs.getFloat("eyeLX", 0f)
        r.eyeLY = prefs.getFloat("eyeLY", 0f)
        r.eyeLSize = prefs.getFloat("eyeLS", 1f)
        r.eyeRX = prefs.getFloat("eyeRX", 0f)
        r.eyeRY = prefs.getFloat("eyeRY", 0f)
        r.eyeRSize = prefs.getFloat("eyeRS", 1f)
        r.distortionK1 = prefs.getFloat("vr_k1", 0.18f)
        r.distortionK2 = prefs.getFloat("vr_k2", 0.05f)
        r.vignette = prefs.getFloat("vig2", 0.2f)
        r.compass = prefs.getBoolean("compass", false)
        r.gazeEnabled = prefs.getBoolean("gaze", true)
        r.palmEnabled = prefs.getBoolean("palm", true)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        try {
            // Inicializar Shizuku y configurar la ventana inmersiva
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
            spaceManager = SpaceManager(this)

            // Conectar los toques de la UI flotante al renderer
            glView.renderer.onUiTouch = { action, x, y ->
                runOnUiThread { floatingUi.touch(action, x, y) }
            }

            // Callbacks del renderer (todos vienen del hilo de OpenGL)
            glView.renderer.onDockClick = { idx -> runOnUiThread { handleDock(idx) } }
            glView.renderer.onPanelTap = { x, y -> floatingApp.tap(x, y) }
            glView.renderer.onPanelSwipe = { x1, y1, x2, y2, ms ->
                floatingApp.swipe(x1, y1, x2, y2, ms)
            }
            glView.renderer.onPanelBack = { floatingApp.back() }
            glView.renderer.onPanelClose = { runOnUiThread { floatingApp.close() } }
            glView.renderer.onPanelRecreated = {
                runOnUiThread { floatingApp.reattach(); floatingUi.reattach() }
            }
            glView.renderer.onMessage = { m -> runOnUiThread { showMsg(m) } }
            glView.renderer.onUiClose = { runOnUiThread { floatingUi.hide() } }

            // NUEVO: Callbacks para Espacios Persistentes
            glView.renderer.onSaveSpace = { index ->
                val state = glView.renderer.getCurrentState()
                spaceManager.saveSpace(index, state)
                showMsg("💾 Espacio $index guardado: ${state.name}")
            }
            glView.renderer.onLoadSpace = { index ->
                val state = spaceManager.loadSpace(index)
                if (state != null) {
                    glView.queueEvent { glView.renderer.applyState(state) }
                    showMsg("📂 Espacio $index cargado: ${state.name}")
                } else {
                    showMsg("⚠️ Espacio $index vacío")
                }
            }

            // Cargar settings y crear el hand tracker
            applySettings()
            val prefs = getSharedPreferences("vyro", Context.MODE_PRIVATE)

            handTracker = HandTracker(this).also {
                it.detectObjects = prefs.getBoolean("objects", false)
                it.onStatus = { s -> runOnUiThread { showMsg(s) } }
            }
            glView.renderer.handTracker = handTracker

            // Configurar sensores y cámara
            sensors = Sensors(this)
            sensors?.useFSensor = prefs.getBoolean("fsensor", true)
            sensors?.compass = prefs.getBoolean("compass", false)
            val displayRotation = windowManager.defaultDisplay.rotation
            glView.renderer.displayDeg = displayRotation * 90
            camera = Camera(this, glView.renderer, handTracker!!, displayRotation)
            glView.renderer.sensorProvider = { sensors }
            glView.renderer.cameraProvider = { camera }

            // Pedir permiso de cámara si no lo tenemos
            if (ActivityCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
                != PackageManager.PERMISSION_GRANTED) {
                ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.CAMERA), 1)
            }
        } catch (t: Throwable) {
            failed = true
            val tv = TextView(this).apply {
                text = "ERROR AL INICIAR:\n${t.javaClass.simpleName}\n${t.message}"
                setTextColor(0xFFFFFFFF.toInt())
                setBackgroundColor(0xFF500000.toInt())
                setPadding(32, 32, 32, 32)
            }
            setContentView(tv)
        }
    }

    private fun showMsg(s: String) = glView.renderer.showMessage(s)

    // Menú de configuración VR
    private fun showConfig() {
        val r = glView.renderer
        floatingUi.show { ctx, box ->
            Ui.showConfig(
                ctx, box, r, getSharedPreferences("vyro", Context.MODE_PRIVATE),
                onStereo = { r.setStereo(it) },
                onObjects = { handTracker?.detectObjects = it },
                onReset = { glView.queueEvent { r.resetScan() } },
                onRecenter = { glView.queueEvent { r.recenter() }; floatingUi.hide() },
                lensName = camera?.lensName ?: "sin cámara",
                info = (sensors?.description() ?: "") + "\n" + r.status,
                onLens = {
                    showMsg(camera?.switchLens() ?: "Sin cámara")
                    handler.post { showConfig() }
                },
                onBrightness = {
                    if (camera?.setBrightness(it) == false) {
                        showMsg("Esta cámara no permite ajustar el brillo")
                    }
                },
                onVrReset = {
                    val edit = getSharedPreferences("vyro", Context.MODE_PRIVATE).edit()
                    listOf(
                        "vr_fov", "vr_size", "eyeLX", "eyeLY", "eyeLS",
                        "eyeRX", "eyeRY", "eyeRS", "vr_k1", "vr_k2", "vig2", "ipd"
                    ).forEach { edit.remove(it) }
                    edit.apply()
                    applySettings()
                    handler.post { showConfig() }
                }
            )
        }
    }

    // Manejo del dock (12 botones: 0-11)
    private fun handleDock(idx: Int) {
        val r = glView.renderer

        // Mostrar UI solo para apps que la necesitan (Pizarra y Ajustes)
        if (idx == 0 || idx == 5 || idx == 6 || idx == 9 || idx == 10 || idx == 11) {
            r.uiDraws = idx == 6
        }

        when (idx) {
            0 -> floatingUi.show { ctx, box ->
                Ui.showApps(ctx, box, false) { pkg -> launchFloating(pkg) }
            }
            1 -> launchFloating("com.google.android.youtube")
            2 -> launchFloating("com.spotify.music")
            3 -> launchFloating("org.wikipedia")
            4 -> floatingApp.galleryPackage()?.let { launchFloating(it) }
                ?: showMsg("No encontré una galería")
            5 -> floatingUi.show { ctx, box -> Ui.showClock(ctx, box, false) }
            6 -> floatingUi.show { ctx, box -> Ui.showWhiteboard(ctx, box, false) }
            7 -> glView.queueEvent { r.toggleScan() }
            8 -> glView.queueEvent { r.toggleGame() }
            9 -> floatingUi.show { ctx, box ->
                Ui.showSpaceSlots(ctx, box, true, spaceManager) { index ->
                    glView.renderer.onSaveSpace?.invoke(index)
                    floatingUi.hide()
                }
            }
            10 -> floatingUi.show { ctx, box ->
                Ui.showSpaceSlots(ctx, box, false, spaceManager) { index ->
                    glView.renderer.onLoadSpace?.invoke(index)
                    floatingUi.hide()
                }
            }
            11 -> showConfig()
        }
    }

    // Lanza una app flotante con verificación de Shizuku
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
        handler.post(thermalCheck)
    }

    override fun onPause() {
        super.onPause()
        if (failed) return
        handler.removeCallbacks(thermalCheck)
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

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (!failed && floatingUi.isOpen) {
            floatingUi.hide()
        } else {
            @Suppress("DEPRECATION")
            super.onBackPressed()
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 1 && grantResults.isNotEmpty() &&
            grantResults[0] == PackageManager.PERMISSION_GRANTED) {
            camera?.start()
        }
    }
}
