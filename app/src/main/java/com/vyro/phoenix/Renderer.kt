package com.vyro.phoenix

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.SurfaceTexture
import android.graphics.Typeface
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.opengl.GLUtils
import android.opengl.Matrix
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.MotionEvent
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.hypot
import kotlin.random.Random

/** Todo el estado del mundo se toca solo desde el hilo de OpenGL (ver GLView). */
class Renderer(private val context: android.content.Context) : GLSurfaceView.Renderer {

    @Volatile var sensorProvider: (() -> Sensors?)? = null
    @Volatile var cameraProvider: (() -> Camera?)? = null
    @Volatile var handTracker: HandTracker? = null
    @Volatile var surfaceTexture: SurfaceTexture? = null
    @Volatile var panelTexture: SurfaceTexture? = null
    @Volatile var uiTexture: SurfaceTexture? = null
    @Volatile private var uiDirty = false
    @Volatile var uiRequest = 0
    var onUiTouch: ((Int, Float, Float) -> Unit)? = null
    private var uiTex = 0
    private val uiTexMatrix = FloatArray(16).apply { Matrix.setIdentityM(this, 0) }
    private var uiVisible = false
    private var uiYaw = 0f
    private val hapticManager = HapticManager(context)
    
    @Volatile var uiDistance = 2.2f
    @Volatile var uiHeight = 0f
    @Volatile var uiScaleUser = 1f
    private val uiDist get() = uiDistance
    private var uiScale = 1f
    private var uiOff = 0f
    private val uiW get() = 1.25f * uiScale * uiScaleUser
    private val uiH get() = uiW * 0.75f
    private val uiY get() = 0.2f + uiHeight + uiOff
    private val uiBarY get() = uiY + uiH / 2f + 0.09f
    private var dockYaw = 0f
    private var dockOff = 0f
    // NUEVO: Obtener estado actual para guardar en un espacio
    fun getCurrentState(): SpaceState {
        return SpaceState(
            name = "Espacio ${System.currentTimeMillis()}",
            dockYaw = dockYaw,
            dockOff = dockOff,
            uiYaw = uiYaw,
            uiOff = uiOff,
            uiScale = uiScale,
            panelYaw = panelYaw,
            panelOff = panelOff,
            panelScale = panelScale,
            vrFov = vrFov,
            ipd = ipd,
            distortionK1 = distortionK1,
            distortionK2 = distortionK2,
            vignette = vignette
        )
    }

    // NUEVO: Aplicar estado de un espacio
    fun applyState(state: SpaceState) {
        dockYaw = state.dockYaw
        dockOff = state.dockOff
        uiYaw = state.uiYaw
        uiOff = state.uiOff
        uiScale = state.uiScale
        panelYaw = state.panelYaw
        panelOff = state.panelOff
        panelScale = state.panelScale
        vrFov = state.vrFov
        ipd = state.ipd
        distortionK1 = state.distortionK1
        distortionK2 = state.distortionK2
        vignette = state.vignette
    }
    
    // Variables de gestos avanzados
    private var dwellTarget = 0
    private var dwellSince = 0L
    private val dwellTimeMs = 1500L
    private var lastScrollY = 0f
    private val dwellTolerance = 0.08f // Tolerancia de zona para el dwell

    @Volatile var vrFov = 95f
    @Volatile var lensShift = 0f
    @Volatile var imageSize = 0.9f
    @Volatile var camZoom = 1f
    @Volatile var anchorReal = false
    @Volatile var gazeEnabled = true
    @Volatile var palmEnabled = true
    @Volatile var compass = false
    @Volatile var thermalHot = false
    private var bgScale = 1f
    private var renderScale = 1f
    private var frames = 0
    private var fpsSince = 0L
    private var lastTap = 0L
    private var lastFrameNs = 0L
    private val pitchFilter = VyroMath.OneEuro(1.2f, 0.04f)
    private val rollFilter = VyroMath.OneEuro(0.8f, 0.02f)
    private val yawFusion = VyroMath.YawFusion()
    private var tracking = ""
    private var carry = 0
    private var carryUntil = 0L
    
    @Volatile private var message = ""
    @Volatile private var messageUntil = 0L
    private var statusTex = 0
    private var statusText = ""
    private var hover = -1
    private var lastHover = -1
    private var cursorX = 0f
    private var cursorY = 0f
    private var cursorOn = false
    private var pinched = false
    private var palmSince = 0L
    @Volatile var onSurfaceReady: (() -> Unit)? = null
    @Volatile private var camDirty = false
    @Volatile private var panelDirty = false
    private var camReady = false
    private var camTex = 0
    private var panelTex = 0
    @Volatile private var camAspect = 16f / 9f
    @Volatile var adaptiveGamma = 1.0f
    @Volatile var adaptiveBrightness = 0.0f
    private var postGamma = 0
    private var postBrightness = 0

    var onDockClick: ((Int) -> Unit)? = null
    var onMessage: ((String) -> Unit)? = null
    var onScore: ((Int) -> Unit)? = null
    var onPanelTap: ((Int, Int) -> Unit)? = null
    var onPanelSwipe: ((Int, Int, Int, Int, Long) -> Unit)? = null
    var onPanelBack: (() -> Unit)? = null
    var onPanelClose: (() -> Unit)? = null
    var onUiClose: (() -> Unit)? = null
    var onPanelRecreated: (() -> Unit)? = null
    var onSaveSpace: ((Int) -> Unit)? = null
    var onLoadSpace: ((Int) -> Unit)? = null

    @Volatile var forceFlow = false
    @Volatile var stereoMode = false
    @Volatile var flipX = false
    @Volatile var displayDeg = 90
    @Volatile var camExtraDeg = 0
    @Volatile var ipd = 0.062f
    @Volatile var distortionK1 = 0.22f
    var distortionK2 = 0.08f
    @Volatile var vignette = 0.2f
    @Volatile var lockWorld = true
    @Volatile var dwellSeconds = 2.2f
    @Volatile var eyeLX = 0f
    @Volatile var eyeLY = 0f
    @Volatile var eyeLSize = 1f
    @Volatile var eyeRX = 0f
    @Volatile var eyeRY = 0f
    @Volatile var eyeRSize = 1f
    @Volatile var status = ""
    @Volatile var uiDraws = false

    private val proj = FloatArray(16)
    private val view = FloatArray(16)
    private val eyeView = FloatArray(16)
    private val model = FloatArray(16)
    private val mvp = FloatArray(16)
    private val tmp = FloatArray(16)
    private val identity = FloatArray(16).apply { Matrix.setIdentityM(this, 0) }
    private val camTexMatrix = FloatArray(16).apply { Matrix.setIdentityM(this, 0) }
    private val panelTexMatrix = FloatArray(16).apply { Matrix.setIdentityM(this, 0) }
    private var camScaleX = 1f
    private var camScaleY = 1f

    private var touchYaw = 0f
    private var touchPitch = 0f
    private var baseYaw = 0f
    private var needRecenter = true
    @Volatile var camGain = 1f
    private var camYaw = 0f
    private var shownYaw = 0f
    private var lastFlow = 0f

    private var progCam = 0
    private var camPos = 0
    private var camUv = 0
    private var camMvp = 0
    private var camSampler = 0
    private var camTexMatrixHandle = 0

    private var progColor = 0
    private var colPos = 0
    private var colMvp = 0
    private var colColor = 0

    private var progTex = 0
    private var texPos = 0
    private var texUv = 0
    private var texMvp = 0
    private var texSampler = 0
    private var dockTex = 0
    private var dockBitmap: Bitmap? = null
    private var dockTexDirty = true
    private val dockWidthWorld = 1.6f
    private val dockHeightWorld = 0.31f
    private val dockDist get() = uiDistance - 0.2f
    private val dockY get() = -0.55f + uiHeight + dockOff
    private val handleY get() = dockY - dockHeightWorld / 2f - 0.06f
    private val handleW = 0.3f
    private val handleH = 0.08f
    private var handleTex = 0
    private var uiBarTex = 0

    private val dockLabels = listOf("Apps","YouTube","Spotify","Wiki","Galería","Reloj","Pizarra","Escanear","Juego","Guardar","Cargar","Ajustes")
    private val dockIcons = listOf("▦","▶","♫","W","▣","◷","✎","⬚","🎮","💾","📂","⚙")
    private val dockRects = ArrayList<RectF>()

    private var panelVisible = false
    private var panelYaw = 0f
    private var panelScale = 1f
    private var panelOff = 0f
    private val panelDist get() = uiDistance + 0.2f
    private val panelY get() = 0.2f + uiHeight + panelOff
    private val panelW get() = 1.5f * panelScale * uiScaleUser
    private val panelH get() = panelW * 9f / 16f
    private val barW = 1.15f
    private val barH = 0.13f
    private val barY get() = panelY + panelH / 2f + 0.09f
    private val barLabels = listOf("◀ Atrás", "✥ Mover", "−", "+", "✕ Cerrar")
    private val uiBarLabels = listOf("✥ Mover", "−", "+", "✕ Cerrar")
    private var barTex = 0

    private var progPost = 0
    private var postPos = 0
    private var postUv = 0
    private var postTex = 0
    private var postK1 = 0
    private var postK2 = 0
    private var postVig = 0
    private var postCenter = 0
    private var postSize = 0
    private var postAspect = 0
    private var fboId = 0
    private var fboTex = 0
    private var fboDepth = 0
    private var fboW = 0
    private var fboH = 0

    private var floorY = -1.5f
    @Volatile var scanMode = false
        private set
    val floorScan = java.util.concurrent.atomic.AtomicReference<BooleanArray?>(null)
    private val floorCells = HashMap<Pair<Int, Int>, Int>()
    private var tiles: FloatBuffer? = null
    private var tileVerts = 0
    private var gameMode = false
    private var score = 0

    private class Trash(val x: Float, val z: Float, val vx: Float = 0f, val vz: Float = 0f, val size: Float = 1f)
    private val trash = ArrayList<Trash>()
    private var handNdc: Pair<Float, Float>? = null
    private var handStates: List<HandTracker.Hand> = emptyList()

    private var gazeTarget = -1
    private var gazeSince = 0L
    private var gazeFired = false

    private var viewW = 1
    private var viewH = 1

    // NUEVO: Buffers reutilizables para optimización de memoria
    private val lineBufferCache = HashMap<Int, FloatBuffer>()

    private fun floats(vararg v: Float): FloatBuffer = ByteBuffer.allocateDirect(v.size * 4)
        .order(ByteOrder.nativeOrder()).asFloatBuffer().apply { put(v); position(0) }

    private val bgQuad = floats(-1f,-1f, 0f,0f,  1f,-1f, 1f,0f,  -1f,1f, 0f,1f,  1f,1f, 1f,1f)
    private val panelQuad = floats(-.5f,-.5f, 0f,0f,  .5f,-.5f, 1f,0f,  -.5f,.5f, 0f,1f,  .5f,.5f, 1f,1f)
    private val postQuad = floats(-1f,-1f, 0f,0f,  1f,-1f, 1f,0f,  -1f,1f, 0f,1f,  1f,1f, 1f,1f)
    private val bmpQuad = floats(-.5f,-.5f,0f, 0f,1f,  .5f,-.5f,0f, 1f,1f,  -.5f,.5f,0f, 0f,0f,  .5f,.5f,0f, 1f,0f)
    private val floorQuad = floats(-4f,0f,-4f, 4f,0f,-4f, -4f,0f,4f, 4f,0f,4f)
    private val reticle = floats(-.012f,0f,0f, .012f,0f,0f, 0f,-.02f,0f, 0f,.02f,0f)
    private val highlight = floats(-.5f,-.5f,0f, .5f,-.5f,0f, -.5f,.5f,0f, .5f,.5f,0f)

    private val gridVerts: FloatBuffer by lazy {
        val v = ArrayList<Float>()
        var i = -4f
        while (i <= 4f) {
            v.addAll(listOf(i, 0f, -4f, i, 0f, 4f))
            v.addAll(listOf(-4f, 0f, i, 4f, 0f, i))
            i += 0.5f
        }
        floats(*v.toFloatArray())
    }

    private val cubeVerts: FloatBuffer by lazy {
        val s = 0.16f
        floats(
            -s,-s,-s, s,-s,-s, s,-s,-s, s,s,-s, s,s,-s, -s,s,-s, -s,s,-s, -s,-s,-s,
            -s,-s,s, s,-s,s, s,-s,s, s,s,s, s,s,s, -s,s,s, -s,s,s, -s,-s,s,
            -s,-s,-s, -s,-s,s, s,-s,-s, s,-s,s, -s,s,-s, -s,s,s, s,s,-s, s,s,s
        )
    }

    fun setFloorY(y: Float) { floorY = y }
    fun setStereo(v: Boolean) { stereoMode = v }
    fun setCameraSize(w: Int, h: Int) { camAspect = maxOf(w, h).toFloat() / minOf(w, h) }
    fun recenter() {
        needRecenter = true; touchYaw = 0f; touchPitch = 0f
        dockYaw = 0f; uiYaw = 0f; panelYaw = 0f
        dockOff = 0f; uiOff = 0f; panelOff = 0f
    }

    fun showMessage(m: String) {
        message = m
        messageUntil = SystemClock.uptimeMillis() + 3500
    }

    @Volatile private var panelRequest = 0
    fun requestPanel() { panelRequest = 1 }
    fun requestHide() { panelRequest = -1 }

    fun resetScan() {
        scanMode = false; gameMode = false
        floorCells.clear(); floorScan.set(null); tiles = null; tileVerts = 0
        trash.clear(); score = 0; onScore?.invoke(0)
    }

    fun toggleScan() {
        scanMode = !scanMode
        floorScan.set(null)
        onMessage?.invoke(
            if (scanMode) "Escaneando: mirá el piso y movete despacio. Tocá Escanear para terminar"
            else "Piso guardado: ${String.format("%.1f", scannedCells().size * 0.0625f)} m²"
        )
    }

    fun toggleGame() {
        gameMode = !gameMode
        trash.clear()
        score = 0; onScore?.invoke(0)
        if (gameMode) {
            spawnTrash()
            onMessage?.invoke("Juego: limpiá la basura (tocala, mirala o señalala)")
        } else onMessage?.invoke("Juego detenido")
    }

    private fun currentYaw() = VyroMath.yawOfView(view)

    private fun spawnTrash() {
        val yaw = currentYaw()
        val cells = scannedCells().filter { hypot(it.first * 0.25f, it.second * 0.25f) > 1f }
        if (cells.size >= 8) {
            cells.shuffled().take(6).forEach { 
                val vx = Random.nextFloat() * 0.02f - 0.01f // Movimiento aleatorio
                val vz = Random.nextFloat() * 0.02f - 0.01f
                val size = Random.nextFloat() * 0.5f + 0.75f // Tamaño variable
                trash.add(Trash((it.first + 0.5f) * 0.25f, (it.second + 0.5f) * 0.25f, vx, vz, size))
            }
            return
        }
        repeat(6) {
            val a = Math.toRadians((yaw + Random.nextDouble(-40.0, 40.0).toFloat()).toDouble())
            val d = Random.nextDouble(2.0, 3.4)
            val vx = Random.nextFloat() * 0.02f - 0.01f
            val vz = Random.nextFloat() * 0.02f - 0.01f
            val size = Random.nextFloat() * 0.5f + 0.75f
            trash.add(Trash((-Math.sin(a) * d).toFloat(), (-Math.cos(a) * d).toFloat(), vx, vz, size))
        }
    }

    private fun externalTexture(): Int {
        val t = IntArray(1)
        GLES20.glGenTextures(1, t, 0)
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, t[0])
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        return t[0]
    }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        fboId = 0; fboW = 0; fboH = 0; camReady = false

        camTex = externalTexture()
        surfaceTexture = SurfaceTexture(camTex).apply {
            setOnFrameAvailableListener({ camDirty = true }, Handler(Looper.getMainLooper()))
        }
        panelTex = externalTexture()
        panelTexture = SurfaceTexture(panelTex).apply {
            setDefaultBufferSize(FloatingApp.W, FloatingApp.H)
            setOnFrameAvailableListener({ panelDirty = true }, Handler(Looper.getMainLooper()))
        }

        progCam = buildProgram(
            "attribute vec2 aPos; attribute vec2 aUv; varying vec2 vUv; uniform mat4 uMvp; uniform mat4 uTexMatrix;" +
                "void main(){ vUv=(uTexMatrix*vec4(aUv,0.0,1.0)).xy; gl_Position=uMvp*vec4(aPos,0.0,1.0); }",
            "#extension GL_OES_EGL_image_external : require\n" +
                "precision mediump float; varying vec2 vUv; uniform samplerExternalOES uTex;" +
                "void main(){ gl_FragColor=texture2D(uTex,vUv); }"
        )
        camPos = GLES20.glGetAttribLocation(progCam, "aPos")
        camUv = GLES20.glGetAttribLocation(progCam, "aUv")
        camMvp = GLES20.glGetUniformLocation(progCam, "uMvp")
        camSampler = GLES20.glGetUniformLocation(progCam, "uTex")
        camTexMatrixHandle = GLES20.glGetUniformLocation(progCam, "uTexMatrix")
        
        progColor = buildProgram(
            "attribute vec3 aPos; uniform mat4 uMvp; void main(){ gl_Position = uMvp * vec4(aPos,1.0); }",
            "precision mediump float; uniform vec4 uColor; void main(){ gl_FragColor = uColor; }"
        )
        colPos = GLES20.glGetAttribLocation(progColor, "aPos")
        colMvp = GLES20.glGetUniformLocation(progColor, "uMvp")
        colColor = GLES20.glGetUniformLocation(progColor, "uColor")

        progTex = buildProgram(
            "attribute vec3 aPos; attribute vec2 aUv; varying vec2 vUv; uniform mat4 uMvp; void main(){ vUv=aUv; gl_Position=uMvp*vec4(aPos,1.0); }",
            "precision mediump float; varying vec2 vUv; uniform sampler2D uTex; void main(){ gl_FragColor=texture2D(uTex,vUv); }"
        )
        texPos = GLES20.glGetAttribLocation(progTex, "aPos")
        texUv = GLES20.glGetAttribLocation(progTex, "aUv")
        texMvp = GLES20.glGetUniformLocation(progTex, "uMvp")
        texSampler = GLES20.glGetUniformLocation(progTex, "uTex")

        progPost = buildProgram(
            "attribute vec2 aPos; attribute vec2 aUv; varying vec2 vUv; void main() { vUv=aUv; gl_Position=vec4(aPos,0.0,1.0); }",
            """
            precision highp float;
            varying vec2 vUv;
            uniform sampler2D uTex;
            uniform float uK1;
            uniform float uK2;
            uniform float uVig;
            uniform vec2 uCenter;
            uniform float uSize;
            uniform float uAspect;
            uniform float uGamma;
            uniform float uBrightness;
            
            void main() {
                vec2 p = vUv * 2.0 - 1.0 - uCenter;
                vec2 q = vec2(p.x * uAspect, p.y);
                float r2 = dot(q, q);
                float f = 1.0 + uK1 * r2 + uK2 * r2 * r2;
                vec2 uv = p * f / uSize * 0.5 + 0.5;
                
                if (uv.x < 0.0 || uv.x > 1.0 || uv.y < 0.0 || uv.y > 1.0) {
                    gl_FragColor = vec4(0.0, 0.0, 0.0, 1.0);
                } else {
                    vec4 color = texture2D(uTex, uv);
                    color.rgb = pow(color.rgb, vec3(1.0 / uGamma));
                    color.rgb += uBrightness;
                    color.rgb = clamp(color.rgb, 0.0, 1.0);
                    float vig = clamp(1.0 - uVig * r2 * 0.5, 0.0, 1.0);
                    gl_FragColor = vec4(color.rgb * vig, 1.0);
                }
            }
            """.trimIndent()
        )
        postPos = GLES20.glGetAttribLocation(progPost, "aPos")
        postUv = GLES20.glGetAttribLocation(progPost, "aUv")
        postTex = GLES20.glGetUniformLocation(progPost, "uTex")
        postK1 = GLES20.glGetUniformLocation(progPost, "uK1")
        postK2 = GLES20.glGetUniformLocation(progPost, "uK2")
        postVig = GLES20.glGetUniformLocation(progPost, "uVig")
        postCenter = GLES20.glGetUniformLocation(progPost, "uCenter")
        postSize = GLES20.glGetUniformLocation(progPost, "uSize")
        postAspect = GLES20.glGetUniformLocation(progPost, "uAspect")
        postGamma = GLES20.glGetUniformLocation(progPost, "uGamma")
        postBrightness = GLES20.glGetUniformLocation(progPost, "uBrightness")

        val dt = IntArray(4)
        GLES20.glGenTextures(4, dt, 0)
        dockTex = dt[0]
        barTex = dt[1]
        uiBarTex = dt[2]
        handleTex = dt[3]
        uploadBarTex(barTex, barLabels, 640)
        uploadBarTex(uiBarTex, uiBarLabels, 512)
        uploadBarTex(handleTex, listOf("✥"), 160)
        dockTexDirty = true

        uiTex = externalTexture()
        uiTexture = SurfaceTexture(uiTex).apply {
            setDefaultBufferSize(FloatingUi.W, FloatingUi.H)
            setOnFrameAvailableListener({ uiDirty = true }, Handler(Looper.getMainLooper()))
        }
        val st = IntArray(1)
        GLES20.glGenTextures(1, st, 0)
        statusTex = st[0]
        statusText = ""

        onSurfaceReady?.invoke()
        onPanelRecreated?.invoke()
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        viewW = width; viewH = height
    }

    private fun createFbo(w: Int, h: Int) {
        if (fboW == w && fboH == h) return
        if (fboId != 0) {
            GLES20.glDeleteFramebuffers(1, intArrayOf(fboId), 0)
            GLES20.glDeleteTextures(1, intArrayOf(fboTex), 0)
            GLES20.glDeleteRenderbuffers(1, intArrayOf(fboDepth), 0)
        }
        fboW = w; fboH = h
        val fb = IntArray(1); GLES20.glGenFramebuffers(1, fb, 0); fboId = fb[0]
        val tx = IntArray(1); GLES20.glGenTextures(1, tx, 0); fboTex = tx[0]
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, fboTex)
        GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, w, h, 0, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, null)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        val rb = IntArray(1); GLES20.glGenRenderbuffers(1, rb, 0); fboDepth = rb[0]
        GLES20.glBindRenderbuffer(GLES20.GL_RENDERBUFFER, fboDepth)
        GLES20.glRenderbufferStorage(GLES20.GL_RENDERBUFFER, GLES20.GL_DEPTH_COMPONENT16, w, h)
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fboId)
        GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0, GLES20.GL_TEXTURE_2D, fboTex, 0)
        GLES20.glFramebufferRenderbuffer(GLES20.GL_FRAMEBUFFER, GLES20.GL_DEPTH_ATTACHMENT, GLES20.GL_RENDERBUFFER, fboDepth)
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
    }

    private fun rebuildDockBitmap() {
        val w = 1024; val h = 220
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val cv = Canvas(bmp)
        cv.drawColor(Color.TRANSPARENT)
        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(220, 20, 20, 34) }
        val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeWidth = 3f; color = Color.argb(110, 255, 255, 255)
        }
        cv.drawRoundRect(RectF(4f,4f,w-4f,h-4f), 100f, 100f, bgPaint)
        cv.drawRoundRect(RectF(4f,4f,w-4f,h-4f), 100f, 100f, strokePaint)
        dockRects.clear()
        val count = dockLabels.size
        val slotW = (w - 40f) / count
        val cy = h * 0.42f
        val radius = h * 0.27f
        val circleFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(55,255,255,255) }
        val iconPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE; textAlign = Paint.Align.CENTER; typeface = Typeface.DEFAULT_BOLD; textSize = radius * 1.05f
        }
        val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(210,255,255,255); textAlign = Paint.Align.CENTER; textSize = h * 0.12f
        }
        for (i in 0 until count) {
            val cx = 20f + slotW * (i + 0.5f)
            cv.drawCircle(cx, cy, radius, circleFill)
            cv.drawCircle(cx, cy, radius, strokePaint)
            val fm = iconPaint.fontMetrics
            cv.drawText(dockIcons[i], cx, cy - (fm.ascent + fm.descent) / 2f, iconPaint)
            cv.drawText(dockLabels[i], cx, h * 0.88f, labelPaint)
            val left = (20f + slotW * i) / w
            val right = (20f + slotW * (i + 1)) / w
            dockRects.add(RectF(left, 0.2f, right, 0.95f))
        }
        dockBitmap?.recycle(); dockBitmap = bmp; dockTexDirty = false
    }

    private fun uploadDockTex() {
        val bmp = dockBitmap ?: return
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, dockTex)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bmp, 0)
    }

    private fun uploadBarTex(tex: Int, labels: List<String>, width: Int) {
        val bmp = Bitmap.createBitmap(width, 66, Bitmap.Config.ARGB_8888)
        val cv = Canvas(bmp)
        cv.drawColor(Color.argb(230, 20, 20, 34))
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE; textAlign = Paint.Align.CENTER; textSize = 28f; typeface = Typeface.DEFAULT_BOLD
        }
        val slot = width.toFloat() / labels.size
        labels.forEachIndexed { i, label -> cv.drawText(label, slot * (i + 0.5f), 44f, p) }
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bmp, 0)
        bmp.recycle()
    }

    private fun updateView() {
        val s = sensorProvider?.invoke()
        val c = cameraProvider?.invoke()
        val useFlow = forceFlow || (s != null && !s.hasGyro)
        c?.needFlow = useFlow
        val m = s?.matrix

        val now = System.nanoTime()
        val dt = ((now - lastFrameNs) / 1e9f).coerceIn(0.001f, 0.1f)
        lastFrameNs = now

        Matrix.setIdentityM(view, 0)
        Matrix.rotateM(view, 0, -touchPitch, 1f, 0f, 0f)
        
        if (!useFlow && m != null) {
            VyroMath.viewFromSensor(m, displayDeg, tmp)
            if (needRecenter) { baseYaw = VyroMath.yawOfView(tmp); needRecenter = false }
            Matrix.multiplyMM(eyeView, 0, view, 0, tmp, 0)
            System.arraycopy(eyeView, 0, view, 0, 16)
            Matrix.rotateM(view, 0, baseYaw, 0f, 1f, 0f)
            tracking = "giroscopio"
        } else {
            val flow = if (useFlow) c?.getFlowYaw() ?: 0f else 0f
            val delta = (flow - lastFlow) * camGain
            lastFlow = flow
            val heading = if (compass && useFlow) s?.heading(displayDeg) else null
            camYaw = yawFusion.update(delta, heading)
            shownYaw += (camYaw - shownYaw) * 0.45f
            
            if (needRecenter && useFlow) { 
                baseYaw = camYaw
                shownYaw = camYaw
                needRecenter = false 
            }
            
            val roll = rollFilter.filter(if (s != null) VyroMath.rollFromGravity(s.gx, s.gy, displayDeg) else 0f, dt)
            val pitch = pitchFilter.filter(s?.pitch ?: 0f, dt)
            
            if (!stereoMode) {
                Matrix.rotateM(view, 0, roll, 0f, 0f, 1f)
            }
            
            Matrix.rotateM(view, 0, -pitch, 1f, 0f, 0f)
            Matrix.rotateM(view, 0, -(shownYaw - baseYaw), 0f, 1f, 0f)
            tracking = if (c?.hasReferences() == true) "giro estimado" else "sin referencias visuales"
        }
        Matrix.rotateM(view, 0, -touchYaw, 0f, 1f, 0f)
    }

    override fun onDrawFrame(gl: GL10?) {
        if (dockTexDirty) { rebuildDockBitmap(); uploadDockTex() }

        try {
            if (camDirty) {
                camDirty = false
                surfaceTexture?.updateTexImage()
                surfaceTexture?.getTransformMatrix(camTexMatrix)
                camReady = true
            }
            if (panelDirty) {
                panelDirty = false
                panelTexture?.updateTexImage()
                panelTexture?.getTransformMatrix(panelTexMatrix)
            }
            if (uiDirty) {
                uiDirty = false
                uiTexture?.updateTexImage()
                uiTexture?.getTransformMatrix(uiTexMatrix)
            }
        } catch (e: Exception) {
            Log.e("VYRO", "updateTexImage: ${e.message}")
        }

        val stereo = stereoMode
        val eyeW = if (stereo) viewW / 2 else viewW
        val aspect = eyeW.toFloat() / viewH.toFloat()
        val fov = if (stereo) vrFov else 75f
        Matrix.perspectiveM(proj, 0, fov, aspect, 0.1f, 100f)
        updateCameraUv(aspect)
        val camTan = kotlin.math.tan(Math.toRadians((cameraProvider?.invoke()?.hfov ?: 65f) / 2.0)).toFloat() /
            camAspect * camScaleY
        bgScale = if (anchorReal) camTan / kotlin.math.tan(Math.toRadians(fov / 2.0)).toFloat() else camZoom
        adaptQuality()
        updateView()
        when (panelRequest) {
            1 -> { if (!panelVisible) { panelYaw = currentYaw(); panelOff = 0f }; panelVisible = true; panelRequest = 0 }
            -1 -> { panelVisible = false; panelRequest = 0 }
        }
        when (uiRequest) {
            1 -> { if (!uiVisible) { uiYaw = currentYaw(); uiOff = 0f }; uiVisible = true; uiRequest = 0 }
            -1 -> { uiVisible = false; uiRequest = 0 }
        }
        updateStatus()
        updateScan()
        updateHand()
        updateGame()
        updateGaze()

        if (stereo) {
            createFbo((eyeW * renderScale).toInt(), (viewH * renderScale).toInt())
            for (eye in 0..1) {
                GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fboId)
                GLES20.glViewport(0, 0, fboW, fboH)
                renderScene(if (eye == 0) ipd / 2f else -ipd / 2f)
                GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
                GLES20.glViewport(eye * viewW / 2, 0, viewW / 2, viewH)
                drawPostProcess(if (eye == 0) lensShift else -lensShift, eyeW.toFloat() / viewH)
            }
        } else {
            GLES20.glViewport(0, 0, viewW, viewH)
            renderScene(0f)
        }
    }

    private fun adaptQuality() {
        frames++
        val now = SystemClock.uptimeMillis()
        if (now - fpsSince < 2000) return
        val fps = frames * 1000f / (now - fpsSince)
        val valid = fpsSince > 0 && now - fpsSince < 4000
        frames = 0; fpsSince = now
        if (!valid) return
        
        // FIX: Solo ajustar renderScale, NO tocar handTracker.interval
        if (fps < 45f || thermalHot) {
            renderScale = (renderScale - 0.1f).coerceAtLeast(0.7f)
        } else if (fps > 56f) {
            renderScale = (renderScale + 0.05f).coerceAtMost(1.1f)
        }
        
        // NUEVO: Ajustar gamma y brillo según condiciones de luz
        val targetBrightness = cameraProvider?.invoke()?.averageBrightness ?: 0.5f
        
        if (targetBrightness < 0.3f) {
            adaptiveGamma = 1.0f + (0.3f - targetBrightness) * 2.0f
            adaptiveBrightness = (0.3f - targetBrightness) * 0.3f
        } else if (targetBrightness > 0.7f) {
            adaptiveGamma = 1.0f - (targetBrightness - 0.7f) * 0.5f
            adaptiveBrightness = 0.0f
        } else {
            adaptiveGamma = 1.0f
            adaptiveBrightness = 0.0f
        }
        
        // NUEVO: Adaptar resolución de cámara
        cameraProvider?.invoke()?.adaptResolution(fps, thermalHot)
    }

    private fun updateCameraUv(aspect: Float) {
        val cam = camAspect
        camScaleX = if (aspect > cam) 1f else aspect / cam
        camScaleY = if (aspect > cam) cam / aspect else 1f
        val deg = (displayDeg + camExtraDeg) % 360
        for (i in 0..3) {
            var x = ((i % 2) - 0.5f) * camScaleX
            val y = ((i / 2) - 0.5f) * camScaleY
            if (flipX) x = -x
            val u: Float; val v: Float
            when (deg) {
                90 -> { u = y; v = -x }
                180 -> { u = -x; v = -y }
                270 -> { u = -y; v = x }
                else -> { u = x; v = y }
            }
            bgQuad.put(i * 4 + 2, u + 0.5f)
            bgQuad.put(i * 4 + 3, v + 0.5f)
        }
    }

    private fun imageToNdc(p: Pair<Float, Float>): Pair<Float, Float> {
        val x = (p.first - 0.5f) * 2f / camScaleX
        val y = (0.5f - p.second) * 2f / camScaleY
        return Pair((if (flipX) -x else x) * bgScale, y * bgScale)
    }

    private fun rayAt(nx: Float, ny: Float) = VyroMath.ray(view, proj[0], proj[5], nx, ny)

    private fun trashAt(nx: Float, ny: Float, radius: Float): Trash? {
        val aspect = proj[5] / proj[0]
        var best: Trash? = null
        var bestD = radius
        for (t in trash) {
            val x = t.x; val y = floorY + 0.18f; val z = t.z
            val ex = view[0] * x + view[4] * y + view[8] * z
            val ey = view[1] * x + view[5] * y + view[9] * z
            val ez = view[2] * x + view[6] * y + view[10] * z
            if (ez >= -0.1f) continue
            val d = hypot((ex * proj[0] / -ez - nx) * aspect, ey * proj[5] / -ez - ny)
            if (d < bestD) { bestD = d; best = t }
        }
        return best
    }

    private fun clean(t: Trash) {
        if (!trash.remove(t)) return
        score++
        onScore?.invoke(score)
        hapticManager.activate() // Vibración al limpiar
        if (trash.isEmpty()) { spawnTrash(); onMessage?.invoke("¡Limpio! Llega más basura") }
    }

    private fun scannedCells() = floorCells.filterValues { it >= 3 }.keys

    private fun updateScan() {
        val mask = floorScan.getAndSet(null) ?: return
        if (!scanMode) return
        val seen = HashMap<Pair<Int, Int>, Int>()
        for (row in 0 until 18) for (col in 0 until 32) {
            val (nx, ny) = imageToNdc(Pair((col + 0.5f) / 32f, (row + 0.5f) / 18f))
            val d = rayAt(nx, ny)
            val len = kotlin.math.sqrt(d[0] * d[0] + d[1] * d[1] + d[2] * d[2])
            if (d[1] / len > -0.2f) continue
            val k = floorY / d[1]
            val x = d[0] * k; val z = d[2] * k
            if (hypot(x, z) > 4f) continue
            val cell = Pair(kotlin.math.floor(x * 4f).toInt(), kotlin.math.floor(z * 4f).toInt())
            seen[cell] = (seen[cell] ?: 0) + if (mask[row * 32 + col]) 1 else -1
        }
        for ((cell, vote) in seen) {
            val step = if (vote > 0) 1 else if (vote < 0) -1 else 0
            floorCells[cell] = ((floorCells[cell] ?: 0) + step).coerceIn(-5, 8)
        }
        rebuildTiles()
    }

    private fun rebuildTiles() {
        val v = ArrayList<Float>()
        for ((cx, cz) in scannedCells()) {
            val x0 = cx * 0.25f + 0.01f; val x1 = x0 + 0.23f
            val z0 = cz * 0.25f + 0.01f; val z1 = z0 + 0.23f
            for (p in arrayOf(x0 to z0, x1 to z0, x0 to z1, x1 to z0, x1 to z1, x0 to z1)) {
                v.add(p.first); v.add(0f); v.add(p.second)
            }
        }
        tileVerts = v.size / 3
        tiles = if (v.isEmpty()) null else floats(*v.toFloatArray())
    }

    private val clockFormat = java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault())

    private fun updateStatus() {
        val msg = if (SystemClock.uptimeMillis() < messageUntil) message else ""
        val head = clockFormat.format(java.util.Date()) + (if (score > 0) "  ·  Puntos: $score" else "") +
            (if (tracking == "giroscopio" || tracking.isEmpty()) "" else "  ·  $tracking")
        val text = "$head\n$msg"
        if (text == statusText) return
        statusText = text
        val bmp = Bitmap.createBitmap(1024, 128, Bitmap.Config.ARGB_8888)
        val cv = Canvas(bmp)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; textSize = 36f }
        val back = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(170, 12, 16, 36) }
        fun pill(t: String, y: Float) {
            val half = minOf(p.measureText(t) / 2f + 28f, 510f)
            cv.drawRoundRect(RectF(512f - half, y, 512f + half, y + 56f), 28f, 28f, back)
            p.color = Color.WHITE
            cv.drawText(t, 512f, y + 40f, p)
        }
        pill(head, 4f)
        if (msg.isNotEmpty()) { p.textSize = 30f; pill(msg, 68f) }
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, statusTex)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bmp, 0)
        bmp.recycle()
    }

    private fun updateHand() {
        handStates = handTracker?.hands ?: emptyList()
        
        if (handStates.isEmpty()) {
            if (pinched) pointerUp(cursorX, cursorY)
            pinched = false; cursorOn = false; handNdc = null; palmSince = 0L
            dwellTarget = -1; lastScrollY = 0f
            return
        }

        val mainHand = handStates.maxByOrNull { it.x } ?: return
        
        val (tx, ty) = imageToNdc(Pair(mainHand.x, mainHand.y))
        if (!cursorOn) { cursorX = tx; cursorY = ty; cursorOn = true }
        
        val k = (0.4f + hypot(tx - cursorX, ty - cursorY) * 5f).coerceAtMost(0.95f)
        cursorX += (tx - cursorX) * k
        cursorY += (ty - cursorY) * k
        handNdc = Pair(cursorX, cursorY)

        if (mainHand.pinch && !pinched) pointerDown(cursorX, cursorY)
        else if (mainHand.pinch) pointerMove(cursorX, cursorY)
        else if (pinched) pointerUp(cursorX, cursorY)
        pinched = mainHand.pinch

        val now = SystemClock.uptimeMillis()

        if (!palmEnabled || !mainHand.open || pinched || hypot(tx - cursorX, ty - cursorY) > 0.08f) {
            if (!mainHand.open) palmSince = 0L else if (palmSince > 0L) palmSince = now
        } else if (palmSince == 0L) {
            palmSince = now
        } else if (palmSince > 0L && now - palmSince > 1500) {
            dockYaw = currentYaw(); dockOff = 0f
            palmSince = -1L
        }

        val pointed = handNdc?.let { pick(it.first, it.second) }
        val currentTarget = pointed?.first ?: -1

        // NUEVO: Dwell con tolerancia de zona
        if (currentTarget != dwellTarget && hypot(cursorX - (dwellTarget % 10).toFloat() * 0.1f, cursorY - (dwellTarget / 10).toFloat() * 0.1f) > dwellTolerance) {
            dwellTarget = currentTarget
            dwellSince = now
        } else if (currentTarget >= 0 && !pinched) {
            if (now - dwellSince >= dwellTimeMs) {
                pointed?.let { activate(currentTarget, it.second, it.third) }
                dwellSince = now
                showMessage("Activado por gesto")
            }
        }

        // Scroll con dos dedos
        val landmarks = mainHand.landmarks
        if (landmarks != null && landmarks.size >= 13) {
            val indexTip = landmarks[8]
            val middleTip = landmarks[12]

            val dist = kotlin.math.hypot(
                (indexTip.first - middleTip.first).toDouble(),
                (indexTip.second - middleTip.second).toDouble()
            )

            if (dist < 0.15 && !mainHand.pinch) {
                val avgY = (indexTip.second + middleTip.second) / 2f
                if (lastScrollY != 0f) {
                    val delta = lastScrollY - avgY
                    if (kotlin.math.abs(delta.toDouble()) > 0.02) {
                        if (panelVisible || uiVisible) {
                            val scrollPixels = (delta * 1200f).toInt()
                            val targetY = (if (panelVisible) FloatingApp.H else FloatingUi.H) / 2
                            onPanelSwipe?.invoke(
                                500, targetY, 500, targetY + scrollPixels, 100L
                            )
                        }
                    }
                }
                lastScrollY = avgY
            } else {
                lastScrollY = 0f
            }
        }
    }
       
    private fun updateGame() {
        val ht = handTracker
        if (!gameMode || ht == null) return
        
        // NUEVO: Mover basura lentamente
        for (i in trash.indices) {
            val t = trash[i]
            trash[i] = Trash(t.x + t.vx, t.z + t.vz, t.vx, t.vz, t.size)
        }
        
        handNdc?.let { h -> trashAt(h.first, h.second, 0.18f)?.let { clean(it) } }
        for (o in ht.objects) {
            if (trash.size >= 12) break
            val (nx, ny) = imageToNdc(o)
            val d = rayAt(nx, ny)
            if (d[1] > -0.05f) continue
            val k = floorY / d[1]
            val x = d[0] * k; val z = d[2] * k
            if (hypot(x, z) < 5f && trash.none { hypot(it.x - x, it.z - z) < 0.45f }) {
                val vx = Random.nextFloat() * 0.02f - 0.01f
                val vz = Random.nextFloat() * 0.02f - 0.01f
                trash.add(Trash(x, z, vx, vz, 1f))
            }
        }
    }

    private fun pick(nx: Float, ny: Float): Triple<Int, Float, Float>? {
        val d = rayAt(nx, ny)
        if (uiVisible) {
            VyroMath.hitPanel(d, uiYaw, uiDist, uiBarY, 0.9f, barH)?.let {
                return Triple(110 + (it.first * 4).toInt().coerceIn(0, 3), it.first, it.second)
            }
            VyroMath.hitPanel(d, uiYaw, uiDist, uiY, uiW, uiH)?.let { return Triple(300, it.first, it.second) }
        }
        if (panelVisible) {
            VyroMath.hitPanel(d, panelYaw, panelDist, barY, barW, barH)?.let {
                return Triple(100 + (it.first * 5).toInt().coerceIn(0, 4), it.first, it.second)
            }
        }
        VyroMath.hitPanel(d, dockYaw, dockDist, dockY, dockWidthWorld, dockHeightWorld)?.let { (u, v) ->
            val i = dockRects.indexOfFirst { it.contains(u, v) }
            if (i >= 0) return Triple(i, u, v)
        }
        VyroMath.hitPanel(d, dockYaw, dockDist, handleY, handleW, handleH)?.let { return Triple(120, it.first, it.second) }
        if (panelVisible) {
            VyroMath.hitPanel(d, panelYaw, panelDist, panelY, panelW, panelH)?.let {
                return Triple(200, it.first, it.second)
            }
        }
        return null
    }

    private fun activate(id: Int, u: Float, v: Float) {
        when (id) {
            in 0..99 -> {
                onDockClick?.invoke(id)
                hapticManager.activate()
            }
            100 -> onPanelBack?.invoke()
            102 -> panelScale = (panelScale - 0.15f).coerceAtLeast(0.55f)
            103 -> panelScale = (panelScale + 0.15f).coerceAtMost(1.45f)
            104 -> onPanelClose?.invoke()
            111 -> uiScale = (uiScale - 0.15f).coerceAtLeast(0.55f)
            112 -> uiScale = (uiScale + 0.15f).coerceAtMost(1.45f)
            113 -> onUiClose?.invoke()
            200 -> {
                onPanelTap?.invoke((u * FloatingApp.W).toInt(), (v * FloatingApp.H).toInt())
                hapticManager.click()
            }
        }
    }

    private var downTarget = 0
    private var startX = 0f
    private var startY = 0f
    private var startTime = 0L
    private var startUv = Pair(0f, 0f)
    private var endUv = Pair(0f, 0f)
    private var dragged = false

    private fun uvOn(target: Int, nx: Float, ny: Float): Pair<Float, Float>? = when (target) {
        200 -> VyroMath.hitPanel(rayAt(nx, ny), panelYaw, panelDist, panelY, panelW, panelH)
        300 -> VyroMath.hitPanel(rayAt(nx, ny), uiYaw, uiDist, uiY, uiW, uiH)
        else -> null
    }

    private fun ui(action: Int, uv: Pair<Float, Float>) {
        onUiTouch?.invoke(action, uv.first * FloatingUi.W, uv.second * FloatingUi.H)
    }

    private fun isHandle(id: Int) = id == 101 || id == 110 || id == 120

    private fun moveWindow(id: Int, nx: Float, ny: Float) {
        val d = rayAt(nx, ny)
        val flat = hypot(d[0], d[2])
        if (flat < 0.2f) return
        val yaw = Math.toDegrees(kotlin.math.atan2(-d[0], -d[2]).toDouble()).toFloat()
        fun height(dist: Float) = dist * d[1] / flat
        when (id) {
            101 -> { panelYaw = yaw; panelOff = (panelOff + height(panelDist) - barY).coerceIn(-1f, 1f) }
            110 -> { uiYaw = yaw; uiOff = (uiOff + height(uiDist) - uiBarY).coerceIn(-1f, 1f) }
            120 -> { dockYaw = yaw; dockOff = (dockOff + height(dockDist) - handleY).coerceIn(-0.6f, 1.2f) }
        }
    }

    private fun pointerDown(nx: Float, ny: Float) {
        startX = nx; startY = ny; dragged = false
        startTime = SystemClock.uptimeMillis()
        val hit = pick(nx, ny)
        
        downTarget = hit?.first ?: 0
        
        if (hit != null) {
            startUv = Pair(hit.second, hit.third)
            endUv = startUv
            if (downTarget == 300) ui(MotionEvent.ACTION_DOWN, startUv)
        }
    }

    private fun pointerMove(nx: Float, ny: Float) {
        if (hypot(nx - startX, ny - startY) > 0.06f) dragged = true
        
        if (isHandle(downTarget)) { 
            moveWindow(downTarget, nx, ny)
            return 
        }
        
        val uv = uvOn(downTarget, nx, ny) ?: return
        endUv = uv
        
        if (downTarget == 300 && dragged) {
            ui(MotionEvent.ACTION_MOVE, uv)
        }
    }

    private fun pointerUp(nx: Float, ny: Float) {
        val target = downTarget
        downTarget = 0
        
        if (isHandle(target)) return
        
        when {
            target == 300 -> {
                ui(MotionEvent.ACTION_UP, if (dragged) endUv else startUv)
                if (!dragged) hapticManager.click()
            }
            target == 200 && dragged -> onPanelSwipe?.invoke(
                (startUv.first * FloatingApp.W).toInt(), (startUv.second * FloatingApp.H).toInt(),
                (endUv.first * FloatingApp.W).toInt(), (endUv.second * FloatingApp.H).toInt(),
                SystemClock.uptimeMillis() - startTime
            )
            target == 200 -> activate(200, startUv.first, startUv.second)
            target in 1..199 -> {
                if (!dragged) {
                    activate(target, startUv.first, startUv.second)
                }
            }
            !dragged -> {
                val t = if (gameMode) trashAt(nx, ny, 0.2f) else null
                if (t != null) {
                    clean(t)
                } else {
                    val now = SystemClock.uptimeMillis()
                    if (now - lastTap < 350) recenter()
                    lastTap = now
                }
            }
        }
    }

    private fun updateGaze() {
        val pointed = handNdc?.let { pick(it.first, it.second) }
        hover = pointed?.first?.takeIf { it < 100 } ?: -1
        
        // NUEVO: Feedback de hover con vibración
        if (hover != lastHover && hover >= 0) {
            hapticManager.hover()
        }
        lastHover = hover
        
        if (carry != 0) {
            moveWindow(carry, 0f, 0f)
            if (SystemClock.uptimeMillis() > carryUntil) carry = 0
            gazeTarget = -1
            return
        }
        if (!stereoMode || cursorOn || !gazeEnabled) { gazeTarget = -1; return }
        val t = if (gameMode) trashAt(0f, 0f, 0.15f) else null
        val hit = pick(0f, 0f)
        if (hit != null && hit.first < 100) hover = hit.first
        val target = when {
            t != null -> 100000 + System.identityHashCode(t) % 100000
            hit == null || hit.first == 200 -> -1
            hit.first == 300 -> 1000 + (hit.second * 12).toInt() * 20 + (hit.third * 9).toInt()
            else -> hit.first
        }
        val now = SystemClock.uptimeMillis()
        if (target != gazeTarget) { gazeTarget = target; gazeSince = now; gazeFired = false; return }
        if (target < 0 || gazeFired || now - gazeSince < 1500) return
        gazeFired = true
        if (t != null) clean(t)
        else if (hit != null && hit.first == 300) {
            ui(MotionEvent.ACTION_DOWN, Pair(hit.second, hit.third))
            ui(MotionEvent.ACTION_UP, Pair(hit.second, hit.third))
        } else if (hit != null && isHandle(hit.first)) {
            carry = hit.first
            carryUntil = now + 2500
        } else if (hit != null) activate(hit.first, hit.second, hit.third)
    }

    private fun drawExternal(tex: Int, texMatrix: FloatArray, quad: FloatBuffer, matrix: FloatArray) {
        GLES20.glUseProgram(progCam)
        GLES20.glUniformMatrix4fv(camMvp, 1, false, matrix, 0)
        GLES20.glUniformMatrix4fv(camTexMatrixHandle, 1, false, texMatrix, 0)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, tex)
        GLES20.glUniform1i(camSampler, 0)
        quad.position(0)
        GLES20.glEnableVertexAttribArray(camPos)
        GLES20.glVertexAttribPointer(camPos, 2, GLES20.GL_FLOAT, false, 16, quad)
        quad.position(2)
        GLES20.glEnableVertexAttribArray(camUv)
        GLES20.glVertexAttribPointer(camUv, 2, GLES20.GL_FLOAT, false, 16, quad)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        GLES20.glDisableVertexAttribArray(camPos)
        GLES20.glDisableVertexAttribArray(camUv)
    }

    private fun setModel(yaw: Float, x: Float, y: Float, z: Float, sx: Float = 1f, sy: Float = 1f) {
        Matrix.setIdentityM(model, 0)
        Matrix.rotateM(model, 0, yaw, 0f, 1f, 0f)
        Matrix.translateM(model, 0, x, y, z)
        Matrix.scaleM(model, 0, sx, sy, 1f)
        Matrix.multiplyMM(tmp, 0, eyeView, 0, model, 0)
        Matrix.multiplyMM(mvp, 0, proj, 0, tmp, 0)
    }

    private fun drawColor(verts: FloatBuffer, mode: Int, count: Int, r: Float, g: Float, b: Float, a: Float, matrix: FloatArray = mvp) {
        GLES20.glUseProgram(progColor)
        GLES20.glUniformMatrix4fv(colMvp, 1, false, matrix, 0)
        GLES20.glUniform4f(colColor, r, g, b, a)
        verts.position(0)
        GLES20.glEnableVertexAttribArray(colPos)
        GLES20.glVertexAttribPointer(colPos, 3, GLES20.GL_FLOAT, false, 12, verts)
        GLES20.glDrawArrays(mode, 0, count)
        GLES20.glDisableVertexAttribArray(colPos)
    }

    private fun drawBitmap(tex: Int) {
        GLES20.glUseProgram(progTex)
        GLES20.glUniformMatrix4fv(texMvp, 1, false, mvp, 0)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex)
        GLES20.glUniform1i(texSampler, 0)
        bmpQuad.position(0)
        GLES20.glEnableVertexAttribArray(texPos)
        GLES20.glVertexAttribPointer(texPos, 3, GLES20.GL_FLOAT, false, 20, bmpQuad)
        bmpQuad.position(3)
        GLES20.glEnableVertexAttribArray(texUv)
        GLES20.glVertexAttribPointer(texUv, 2, GLES20.GL_FLOAT, false, 20, bmpQuad)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        GLES20.glDisableVertexAttribArray(texPos)
        GLES20.glDisableVertexAttribArray(texUv)
    }

    private fun renderScene(eyeOffset: Float) {
        GLES20.glClearColor(0.02f, 0.03f, 0.09f, 1f)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT)
        GLES20.glDisable(GLES20.GL_DEPTH_TEST)
        if (camReady) {
            Matrix.setIdentityM(model, 0)
            Matrix.scaleM(model, 0, bgScale, bgScale, 1f)
            drawExternal(camTex, camTexMatrix, bgQuad, model)
        }

        Matrix.setIdentityM(model, 0)
        Matrix.translateM(model, 0, eyeOffset, 0f, 0f)
        Matrix.multiplyMM(eyeView, 0, model, 0, view, 0)

        GLES20.glEnable(GLES20.GL_BLEND)
        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)

        setModel(0f, 0f, floorY, 0f)
        drawColor(floorQuad, GLES20.GL_TRIANGLE_STRIP, 4, 0f, 0.8f, 0.4f, if (scanMode || gameMode) 0.12f else 0.04f)
        drawColor(gridVerts, GLES20.GL_LINES, gridVerts.capacity() / 3, 0.1f, 1f, 0.5f, if (scanMode) 0.85f else 0.25f)

        tiles?.let {
            setModel(0f, 0f, floorY, 0f)
            drawColor(it, GLES20.GL_TRIANGLES, tileVerts, 0.1f, 0.9f, 1f, if (scanMode) 0.45f else 0.18f)
        }

        if (gameMode) for (t in trash) {
            setModel(0f, t.x, floorY + 0.18f, t.z, t.size, t.size)
            drawColor(cubeVerts, GLES20.GL_LINES, cubeVerts.capacity() / 3, 1f, 0.35f, 0.15f, 1f)
        }

        if (panelVisible) {
            setModel(panelYaw, 0f, panelY, -panelDist, panelW, panelH)
            drawExternal(panelTex, panelTexMatrix, panelQuad, mvp)
            setModel(panelYaw, 0f, barY, -panelDist, barW, barH)
            drawBitmap(barTex)
        }

        setModel(dockYaw, 0f, dockY, -dockDist, dockWidthWorld, dockHeightWorld)
        drawBitmap(dockTex)
        if (hover in dockRects.indices) {
            val slot = dockRects[hover]
            val x = (slot.centerX() - 0.5f) * dockWidthWorld
            setModel(dockYaw, x, dockY, -dockDist + 0.01f, slot.width() * dockWidthWorld, dockHeightWorld * 0.9f)
            drawColor(highlight, GLES20.GL_TRIANGLE_STRIP, 4, 0.4f, 0.8f, 1f, 0.3f)
        }

        setModel(dockYaw, 0f, handleY, -dockDist, handleW, handleH)
        drawBitmap(handleTex)

        if (uiVisible) {
            setModel(uiYaw, 0f, uiBarY, -uiDist, 0.9f, barH)
            drawBitmap(uiBarTex)
            setModel(uiYaw, 0f, uiY, -uiDist, uiW * 1.03f, uiH * 1.04f)
            drawColor(highlight, GLES20.GL_TRIANGLE_STRIP, 4, 0.35f, 0.7f, 1f, 0.55f)
            setModel(uiYaw, 0f, uiY, -uiDist, uiW, uiH)
            drawExternal(uiTex, uiTexMatrix, panelQuad, mvp)
        }

        if (SystemClock.uptimeMillis() < messageUntil) {
            Matrix.setIdentityM(model, 0)
            Matrix.translateM(model, 0, eyeOffset, 0.75f, -1.8f)
            Matrix.scaleM(model, 0, 1.1f, 0.1375f, 1f)
            Matrix.multiplyMM(mvp, 0, proj, 0, model, 0)
        } else setModel(dockYaw, 0f, handleY - 0.1f, -dockDist, 0.8f, 0.1f)
        drawBitmap(statusTex)

        drawHandSkeleton()

        handNdc?.let { (x, y) ->
            Matrix.setIdentityM(model, 0)
            Matrix.translateM(model, 0, x, y, 0f)
            Matrix.scaleM(model, 0, 3f, 3f, 1f)
            drawColor(reticle, GLES20.GL_LINES, 4, if (pinched) 0.2f else 1f, if (pinched) 1f else 0.9f, 0.1f, 1f, model)
        }
        
        if (stereoMode) {
            val busy = gazeTarget >= 0 && !gazeFired
            val grow = if (busy) 1f + (SystemClock.uptimeMillis() - gazeSince) / 750f else 1f
            Matrix.setIdentityM(model, 0)
            Matrix.scaleM(model, 0, grow, grow, 1f)
            drawColor(reticle, GLES20.GL_LINES, 4, 1f, 1f, 1f, 0.9f, model)
        }
        GLES20.glDisable(GLES20.GL_BLEND)
    }

    private fun drawPostProcess(center: Float, aspect: Float) {
        GLES20.glDisable(GLES20.GL_DEPTH_TEST)
        GLES20.glUseProgram(progPost)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, fboTex)
        GLES20.glUniform1i(postTex, 0)
        GLES20.glUniform1f(postK1, distortionK1)
        GLES20.glUniform1f(postK2, distortionK2)
        GLES20.glUniform1f(postVig, vignette)
        GLES20.glUniform2f(postCenter, center, 0f)
        GLES20.glUniform1f(postSize, imageSize)
        GLES20.glUniform1f(postAspect, aspect)
        GLES20.glUniform1f(postGamma, adaptiveGamma) // NUEVO: Pasar gamma al shader
        GLES20.glUniform1f(postBrightness, adaptiveBrightness) // NUEVO: Pasar brillo al shader
        postQuad.position(0)
        GLES20.glEnableVertexAttribArray(postPos)
        GLES20.glVertexAttribPointer(postPos, 2, GLES20.GL_FLOAT, false, 16, postQuad)
        postQuad.position(2)
        GLES20.glEnableVertexAttribArray(postUv)
        GLES20.glVertexAttribPointer(postUv, 2, GLES20.GL_FLOAT, false, 16, postQuad)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        GLES20.glDisableVertexAttribArray(postPos)
        GLES20.glDisableVertexAttribArray(postUv)
        GLES20.glEnable(GLES20.GL_DEPTH_TEST)
    }

    private var lastX = 0f
    private var lastY = 0f
    private var downX = 0f
    private var downY = 0f
    private var moved = false

    private fun touchNdc(x: Float, y: Float): Pair<Float, Float> {
        val stereo = stereoMode
        val w = if (stereo) viewW / 2f else viewW.toFloat()
        var nx = ((if (stereo) x % w else x) / w) * 2f - 1f
        var ny = 1f - (y / viewH) * 2f
        if (!stereo) return Pair(nx, ny)
        nx -= if (x < w) lensShift else -lensShift
        val qx = nx * w / viewH
        val r2 = qx * qx + ny * ny
        val f = (1f + distortionK1 * r2 + distortionK2 * r2 * r2) / imageSize
        return Pair(nx * f, ny * f)
    }

    fun onTouch(action: Int, x: Float, y: Float) {
        val (nx, ny) = touchNdc(x, y)
        when (action) {
            MotionEvent.ACTION_DOWN -> {
                lastX = x; lastY = y; downX = x; downY = y; moved = false
                pointerDown(nx, ny)
            }
            MotionEvent.ACTION_MOVE -> {
                if (hypot(x - downX, y - downY) > 16f) moved = true
                if (downTarget != 0) pointerMove(nx, ny)
                else if (moved) {
                    dragged = true
                    touchYaw -= (x - lastX) * 0.15f
                    touchPitch = (touchPitch - (y - lastY) * 0.15f).coerceIn(-80f, 80f)
                }
                lastX = x; lastY = y
            }
            MotionEvent.ACTION_UP -> pointerUp(nx, ny)
        }
    }

    private fun drawHandSkeleton() {
        val connections = listOf(
            0 to 1, 1 to 2, 2 to 3, 3 to 4,
            0 to 5, 5 to 6, 6 to 7, 7 to 8,
            0 to 9, 9 to 10, 10 to 11, 11 to 12,
            0 to 13, 13 to 14, 14 to 15, 15 to 16,
            0 to 17, 17 to 18, 18 to 19, 19 to 20
        )

        GLES20.glEnable(GLES20.GL_BLEND)
        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)
        GLES20.glLineWidth(4f)

        for (hand in handStates) {
            val landmarks = hand.landmarks ?: continue
            if (landmarks.size < 21) continue

            for ((start, end) in connections) {
                val p1 = imageToNdc(landmarks[start])
                val p2 = imageToNdc(landmarks[end])
                val lineVerts = floats(p1.first, p1.second, 0f, p2.first, p2.second, 0f)
                
                Matrix.setIdentityM(model, 0)
                drawColor(lineVerts, GLES20.GL_LINES, 2, 0f, 0.9f, 1f, 0.7f, model)
            }
        }
        GLES20.glDisable(GLES20.GL_BLEND)
    }
    
    private fun buildProgram(vs: String, fs: String): Int {
        val v = compile(GLES20.GL_VERTEX_SHADER, vs)
        val f = compile(GLES20.GL_FRAGMENT_SHADER, fs)
        val p = GLES20.glCreateProgram()
        GLES20.glAttachShader(p, v)
        GLES20.glAttachShader(p, f)
        GLES20.glLinkProgram(p)
        val ok = IntArray(1)
        GLES20.glGetProgramiv(p, GLES20.GL_LINK_STATUS, ok, 0)
        if (ok[0] == 0) Log.e("VYRO", "Shader: ${GLES20.glGetProgramInfoLog(p)}")
        return p
    }

    private fun compile(type: Int, src: String): Int {
        val s = GLES20.glCreateShader(type)
        GLES20.glShaderSource(s, src)
        GLES20.glCompileShader(s)
        return s
    }
}
