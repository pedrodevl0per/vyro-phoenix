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
import android.view.MotionEvent
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.sqrt

class Renderer : GLSurfaceView.Renderer {

    @Volatile var sensorProvider: (() -> Sensors?)? = null
    @Volatile var cameraProvider: (() -> Camera?)? = null
    @Volatile var handTracker: HandTracker? = null
    @Volatile var surfaceTexture: SurfaceTexture? = null
    @Volatile var onSurfaceReady: (() -> Unit)? = null
    @Volatile var camTexture: Int = 0
    @Volatile var camReady: Boolean = false
    @Volatile var camFrames: Int = 0

    var onDockClick: ((Int) -> Unit)? = null
    var onMessage: ((String) -> Unit)? = null
    var onScore: ((Int) -> Unit)? = null

    var forceFlow = false
    var stereoMode = false
    var flipX = true
    var ipd = 0.064f
    var distortionK1 = 0.22f
    var distortionK2 = 0.15f
    var vignette = 0.35f

    private val proj = FloatArray(16)
    private val view = FloatArray(16)
    private val model = FloatArray(16)
    private val mvp = FloatArray(16)
    private val tmp = FloatArray(16)

    private var sensorYaw = 0f
    private var sensorPitch = 0f
    private var touchYaw = 0f
    private var touchPitch = 0f

    private var progCam = 0
    private var camPos = 0
    private var camUv = 0
    private var camMvp = 0
    private var camTex = 0
    private var camTexMatrixHandle = 0
    private var camFlipHandle = 0
    private var camScaleHandle = 0
    private var camEyeShiftHandle = 0
    private val camTexMatrix = FloatArray(16).apply { Matrix.setIdentityM(this, 0) }
    private var camScaleX = 1f
    private var camScaleY = 1f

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
    private val dockHeightWorld = 0.34f
    private val dockCenter = floatArrayOf(0f, -0.30f, -1.3f)

    private val dockLabels = listOf("Apps","YouTube","Spotify","Wiki","Galería","Reloj","Pizarra","Escanear","Juego")
    private val dockIcons = listOf("▦","▶","♫","W","▣","◷","✎","⬚","🎮")
    private val dockRects = ArrayList<RectF>()

    // Post process VR
    private var progPost = 0
    private var postPos = 0
    private var postUv = 0
    private var postTex = 0
    private var postK1 = 0
    private var postK2 = 0
    private var postVig = 0
    private var fboId = 0
    private var fboTex = 0
    private var fboDepth = 0
    private var fboW = 0
    private var fboH = 0

    private var floorY = -1.5f
    private var scanMode = false
    private var hasFloor = false
    private var gameMode = false
    private var score = 0

    private data class Trash(val x: Float, val z: Float, var dirty: Boolean = true)
    private val trash = ArrayList<Trash>()

    private var broomX = 0f
    private var broomZ = 0f
    private var broomValid = false

    private val bgQuad: FloatBuffer = ByteBuffer.allocateDirect(4 * 4 * 2 * 4)
        .order(ByteOrder.nativeOrder()).asFloatBuffer().apply {
            put(floatArrayOf(
                -1f, -1f, 0f, 0f,
                 1f, -1f, 1f, 0f,
                -1f,  1f, 0f, 1f,
                 1f,  1f, 1f, 1f
            ))
            position(0)
        }

    private val postQuad: FloatBuffer = ByteBuffer.allocateDirect(4 * 2 * 2 * 4)
        .order(ByteOrder.nativeOrder()).asFloatBuffer().apply {
            put(floatArrayOf(
                -1f, -1f, 0f, 0f,
                 1f, -1f, 1f, 0f,
                -1f,  1f, 0f, 1f,
                 1f,  1f, 1f, 1f
            ))
            position(0)
        }

    private val floorQuad: FloatBuffer = ByteBuffer.allocateDirect(4 * 3 * 4)
        .order(ByteOrder.nativeOrder()).asFloatBuffer().apply {
            put(floatArrayOf(-4f,0f,-4f, 4f,0f,-4f, -4f,0f,1f, 4f,0f,1f))
            position(0)
        }

    private val gridVerts: FloatBuffer by lazy {
        val v = ArrayList<Float>()
        val size = 4.0f; val step = 0.5f
        var i = -size
        while (i <= size) {
            v.addAll(listOf(i, 0f, -4f, i, 0f, 1f))
            v.addAll(listOf(-size, 0f, i, size, 0f, i))
            i += step
        }
        val bb = ByteBuffer.allocateDirect(v.size * 4).order(ByteOrder.nativeOrder())
        bb.asFloatBuffer().apply { put(v.toFloatArray()); position(0) }
    }

    private val smallCubeVerts: FloatBuffer by lazy {
        val s = 0.16f
        val v = floatArrayOf(
            -s,-s,-s, s,-s,-s, s,-s,-s, s,s,-s, s,s,-s, -s,s,-s, -s,s,-s, -s,-s,-s,
            -s,-s,s, s,-s,s, s,-s,s, s,s,s, s,s,s, -s,s,s, -s,s,s, -s,-s,s,
            -s,-s,-s, -s,-s,s, s,-s,-s, s,-s,s, -s,s,-s, -s,s,s, s,s,-s, s,s,s
        )
        val bb = ByteBuffer.allocateDirect(v.size * 4).order(ByteOrder.nativeOrder())
        bb.asFloatBuffer().apply { put(v); position(0) }
    }

    private val dockQuad: FloatBuffer = ByteBuffer.allocateDirect(4 * 3 * 2 * 4)
        .order(ByteOrder.nativeOrder()).asFloatBuffer().apply {
            put(floatArrayOf(
                -dockWidthWorld/2, -dockHeightWorld/2, 0f, 0f, 1f,
                 dockWidthWorld/2, -dockHeightWorld/2, 0f, 1f, 1f,
                -dockWidthWorld/2,  dockHeightWorld/2, 0f, 0f, 0f,
                 dockWidthWorld/2,  dockHeightWorld/2, 0f, 1f, 0f
            ))
            position(0)
        }

    private var viewW = 1
    private var viewH = 1

    fun setFloorY(y: Float) { floorY = y }
    fun setStereo(v: Boolean) { stereoMode = v }

    fun resetScan() {
        scanMode = false; hasFloor = false; gameMode = false
        trash.clear(); score = 0; onScore?.invoke(0)
    }

    fun toggleScan() {
        scanMode = !scanMode
        if (scanMode) { hasFloor = true; onMessage?.invoke("Escaneando piso...") }
        else onMessage?.invoke("Piso guardado")
    }

    fun toggleGame() {
        if (!hasFloor) { hasFloor = true; scanMode = true }
        gameMode = !gameMode
        if (gameMode) {
            trash.clear()
            score = 0; onScore?.invoke(0)
            onMessage?.invoke("Juego: apuntá la escoba (dedo) a la basura")
        } else onMessage?.invoke("Juego detenido")
    }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        GLES20.glClearColor(0.02f, 0.03f, 0.09f, 1f)

        val t = IntArray(1)
        GLES20.glGenTextures(1, t, 0)
        camTexture = t[0]
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, camTexture)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)

        surfaceTexture = SurfaceTexture(camTexture).apply {
            setDefaultBufferSize(1280, 720)
            setOnFrameAvailableListener({
                camReady = true
                camFrames++
            }, Handler(Looper.getMainLooper()))
        }

        onSurfaceReady?.invoke()
        onSurfaceReady = null

        progCam = buildProgram(
            """
            attribute vec2 aPos;
            attribute vec2 aUv;
            varying vec2 vUv;
            uniform mat4 uMvp;
            uniform mat4 uTexMatrix;
            uniform float uFlipX;
            void main() {
                vec2 uv = aUv;
                if (uFlipX < 0.0) uv.x = 1.0 - uv.x;
                vUv = (uTexMatrix * vec4(uv, 0.0, 1.0)).xy;
                gl_Position = uMvp * vec4(aPos, 0.0, 1.0);
            }
            """.trimIndent(),
            """
            #extension GL_OES_EGL_image_external : require
            precision mediump float;
            varying vec2 vUv;
            uniform samplerExternalOES uTex;
            uniform vec2 uScale;
            void main() {
                vec2 uv = (vUv - 0.5) * uScale + 0.5;
                gl_FragColor = texture2D(uTex, uv);
            }
            """.trimIndent()
        )
        camPos = GLES20.glGetAttribLocation(progCam, "aPos")
        camUv = GLES20.glGetAttribLocation(progCam, "aUv")
        camMvp = GLES20.glGetUniformLocation(progCam, "uMvp")
        camTex = GLES20.glGetUniformLocation(progCam, "uTex")
        camTexMatrixHandle = GLES20.glGetUniformLocation(progCam, "uTexMatrix")
        camFlipHandle = GLES20.glGetUniformLocation(progCam, "uFlipX")
        camScaleHandle = GLES20.glGetUniformLocation(progCam, "uScale")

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
            "attribute vec2 aPos; attribute vec2 aUv; varying vec2 vUv; void main(){ vUv=aUv; gl_Position=vec4(aPos,0.0,1.0); }",
            """
            precision highp float;
            varying vec2 vUv;
            uniform sampler2D uTex;
            uniform float uK1;
            uniform float uK2;
            uniform float uVig;
            void main() {
                vec2 p = vUv * 2.0 - 1.0;
                float r2 = dot(p, p);
                float f = 1.0 + uK1 * r2 + uK2 * r2 * r2;
                vec2 uv = p * f * 0.5 + 0.5;
                if (uv.x < 0.0 || uv.x > 1.0 || uv.y < 0.0 || uv.y > 1.0) {
                    gl_FragColor = vec4(0.0, 0.0, 0.0, 1.0);
                } else {
                    float ca = 0.0025;
                    float r = texture2D(uTex, uv + vec2(ca, 0.0)).r;
                    float g = texture2D(uTex, uv).g;
                    float b = texture2D(uTex, uv - vec2(ca, 0.0)).b;
                    float vig = clamp(1.0 - uVig * r2, 0.0, 1.0);
                    gl_FragColor = vec4(r, g, b, 1.0) * vig;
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

        val dt = IntArray(1)
        GLES20.glGenTextures(1, dt, 0)
        dockTex = dt[0]
        dockTexDirty = true
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        viewW = width; viewH = height
        GLES20.glViewport(0, 0, width, height)
        val aspect = width.toFloat() / height.toFloat()
        Matrix.perspectiveM(proj, 0, 75f, aspect, 0.1f, 100f)

        val screenAspect = aspect
        val camAspect = 16f / 9f
        if (screenAspect > camAspect) {
            camScaleX = 1f
            camScaleY = camAspect / screenAspect
        } else {
            camScaleX = screenAspect / camAspect
            camScaleY = 1f
        }

        createFbo(width, height)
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

    override fun onDrawFrame(gl: GL10?) {
        val s = sensorProvider?.invoke()
        val c = cameraProvider?.invoke()
        val ht = handTracker

        if (s != null) { sensorYaw = s.yaw; sensorPitch = s.pitch }
        val useFlow = forceFlow || (s != null && !s.hasGyro)
        if (useFlow && c != null && c.hasFlowData()) {
            sensorYaw = c.getFlowYaw(); sensorPitch = c.getFlowPitch()
        }

        if (dockTexDirty) { rebuildDockBitmap(); uploadDockTex() }

        surfaceTexture?.let { st ->
            try {
                if (camReady) { st.updateTexImage(); st.getTransformMatrix(camTexMatrix) }
            } catch (_: Exception) {}
        }

        val totalYaw = sensorYaw + touchYaw
        val totalPitch = (sensorPitch + touchPitch).coerceIn(-80f, 80f)

        // Procesar detecciones
        if (ht != null) {
            val objs = ht.getObjectNdc()
            for ((nx, ny) in objs) {
                val hit = raycastToFloor(nx, ny, totalYaw, totalPitch)
                if (hit != null) {
                    val (hx, hz) = hit
                    if (trash.none { hypot((it.x - hx).toDouble(), (it.z - hz).toDouble()) < 0.45 }) {
                        trash.add(Trash(hx, hz))
                    }
                }
            }
            val hand = ht.getHandNdc()
            if (hand != null) {
                val hit = raycastToFloor(hand.first, hand.second, totalYaw, totalPitch)
                if (hit != null) {
                    broomX = hit.first; broomZ = hit.second; broomValid = true
                } else broomValid = false
            } else broomValid = false
        }

        // Limpiar basura con escoba
        if (gameMode && broomValid) {
            val removed = trash.filter { it.dirty && hypot((it.x - broomX).toDouble(), (it.z - broomZ).toDouble()) < 0.45 }
            if (removed.isNotEmpty()) {
                removed.forEach { it.dirty = false }
                score += removed.size
                onScore?.invoke(score)
                onMessage?.invoke("+${removed.size} basura")
            }
        }

        if (stereoMode) {
            for (eye in 0..1) {
                GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fboId)
                GLES20.glViewport(0, 0, fboW, fboH)
                GLES20.glClearColor(0.02f, 0.03f, 0.09f, 1f)
                GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT)
                val eyeOffset = if (eye == 0) -ipd / 2f else ipd / 2f
                renderScene(totalYaw, totalPitch, eyeOffset, eye)
                GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
                GLES20.glViewport(eye * viewW / 2, 0, viewW / 2, viewH)
                drawPostProcess()
            }
        } else {
            GLES20.glViewport(0, 0, viewW, viewH)
            GLES20.glClearColor(0.02f, 0.03f, 0.09f, 1f)
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT)
            renderScene(totalYaw, totalPitch, 0f, -1)
        }
    }

    private fun renderScene(totalYaw: Float, totalPitch: Float, eyeOffset: Float, eye: Int) {
        // Cámara fondo
        if (camReady && camTexture != 0) {
            GLES20.glDisable(GLES20.GL_DEPTH_TEST)
            Matrix.setIdentityM(tmp, 0)
            GLES20.glUseProgram(progCam)
            GLES20.glUniformMatrix4fv(camMvp, 1, false, tmp, 0)
            GLES20.glUniformMatrix4fv(camTexMatrixHandle, 1, false, camTexMatrix, 0)
            GLES20.glUniform1f(camFlipHandle, if (flipX) -1f else 1f)
            GLES20.glUniform2f(camScaleHandle, camScaleX, camScaleY)
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0
