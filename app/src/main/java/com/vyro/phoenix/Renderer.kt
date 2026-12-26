package com.vyro.phoenix

import android.graphics.SurfaceTexture
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.opengl.Matrix
import android.view.MotionEvent
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10

class Renderer : GLSurfaceView.Renderer {

    @Volatile var sensorProvider: (() -> Sensors?)? = null
    @Volatile var surfaceTexture: SurfaceTexture? = null
    @Volatile var camTexture: Int = 0
    @Volatile var camReady: Boolean = false

    private val proj = FloatArray(16)
    private val view = FloatArray(16)
    private val model = FloatArray(16)
    private val mvp = FloatArray(16)

    private var yaw = 0f
    private var pitch = 0f
    private var roll = 0f

    private var prog = 0
    private var aPos = 0
    private var aUv = 0
    private var uMvp = 0
    private var uTex = 0
    private var dummyTex = 0

    private val quad: FloatBuffer = ByteBuffer.allocateDirect(4 * 4 * 2 * 4)
        .order(ByteOrder.nativeOrder()).asFloatBuffer().apply {
            put(floatArrayOf(
                -1f, -1f, 0f, 1f,
                 1f, -1f, 1f, 1f,
                -1f,  1f, 0f, 0f,
                 1f,  1f, 1f, 0f
            ))
            position(0)
        }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        GLES20.glClearColor(0.02f, 0.03f, 0.09f, 1f)

        // Textura externa para la cámara (se crea acá, con contexto GL)
        val t = IntArray(1)
        GLES20.glGenTextures(1, t, 0)
        camTexture = t[0]
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, camTexture)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        surfaceTexture = SurfaceTexture(camTexture).apply {
            setOnFrameAvailableListener {
                camReady = true
            }
        }

        prog = buildProgram(
            """
            attribute vec2 aPos;
            attribute vec2 aUv;
            varying vec2 vUv;
            uniform mat4 uMvp;
            void main() {
                vUv = aUv;
                gl_Position = uMvp * vec4(aPos, 0.0, 1.0);
            }
            """.trimIndent(),
            """
            #extension GL_OES_EGL_image_external : require
            precision mediump float;
            varying vec2 vUv;
            uniform samplerExternalOES uTex;
            void main() {
                gl_FragColor = texture2D(uTex, vUv);
            }
            """.trimIndent()
        )
        aPos = GLES20.glGetAttribLocation(prog, "aPos")
        aUv = GLES20.glGetAttribLocation(prog, "aUv")
        uMvp = GLES20.glGetUniformLocation(prog, "uMvp")
        uTex = GLES20.glGetUniformLocation(prog, "uTex")

        val px = ByteBuffer.allocateDirect(4 * 4).order(ByteOrder.nativeOrder())
        px.put(byteArrayOf(0, 0, 0, -1, 0, 0, 0, -1, 0, 0, 0, -1, 0, 0, 0, -1))
        px.position(0)
        val dt = IntArray(1)
        GLES20.glGenTextures(1, dt, 0)
        dummyTex = dt[0]
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, dummyTex)
        GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, 2, 2, 0,
            GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, px)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        GLES20.glViewport(0, 0, width, height)
        val aspect = width.toFloat() / height.toFloat()
        Matrix.perspectiveM(proj, 0, 75f, aspect, 0.1f, 100f)
    }

    override fun onDrawFrame(gl: GL10?) {
        val s = sensorProvider?.invoke()
        if (s != null) {
            yaw = s.yaw
            pitch = s.pitch
            roll = s.roll
        }

        // Actualizar frame de cámara en el hilo GL
        surfaceTexture?.let { st ->
            try {
                if (camReady) st.updateTexImage()
            } catch (_: Exception) { }
        }

        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT)

        Matrix.setIdentityM(model, 0)
        Matrix.multiplyMM(mvp, 0, proj, 0, model, 0)

        GLES20.glUseProgram(prog)
        GLES20.glUniformMatrix4fv(uMvp, 1, false, mvp, 0)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        if (camReady && camTexture != 0) {
            GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, camTexture)
        } else {
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, dummyTex)
        }
        GLES20.glUniform1i(uTex, 0)

        quad.position(0)
        GLES20.glEnableVertexAttribArray(aPos)
        GLES20.glVertexAttribPointer(aPos, 2, GLES20.GL_FLOAT, false, 16, quad)
        quad.position(2)
        GLES20.glEnableVertexAttribArray(aUv)
        GLES20.glVertexAttribPointer(aUv, 2, GLES20.GL_FLOAT, false, 16, quad)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)

        GLES20.glDisableVertexAttribArray(aPos)
        GLES20.glDisableVertexAttribArray(aUv)
    }

    fun onTouch(e: MotionEvent) {}

    private fun buildProgram(vs: String, fs: String): Int {
        val v = compile(GLES20.GL_VERTEX_SHADER, vs)
        val f = compile(GLES20.GL_FRAGMENT_SHADER, fs)
        val p = GLES20.glCreateProgram()
        GLES20.glAttachShader(p, v)
        GLES20.glAttachShader(p, f)
        GLES20.glLinkProgram(p)
        return p
    }

    private fun compile(type: Int, src: String): Int {
        val s = GLES20.glCreateShader(type)
        GLES20.glShaderSource(s, src)
        GLES20.glCompileShader(s)
        return s
    }
}
