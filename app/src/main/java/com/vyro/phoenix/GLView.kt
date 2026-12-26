package com.vyro.phoenix

import android.content.Context
import android.opengl.GLSurfaceView
import android.view.MotionEvent

class GLView(context: Context) : GLSurfaceView(context) {

    val renderer = Renderer()

    init {
        setEGLContextClientVersion(2)
        setEGLConfigChooser(8, 8, 8, 8, 16, 0)
        preserveEGLContextOnPause = true
        setRenderer(renderer)
        renderMode = RENDERMODE_CONTINUOUSLY
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        renderer.onTouch(event)
        return true
    }
}
