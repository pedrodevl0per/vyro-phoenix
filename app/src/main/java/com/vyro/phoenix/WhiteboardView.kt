package com.vyro.phoenix

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View

class WhiteboardView(context: Context) : View(context) {

    private val bmp = Bitmap.createBitmap(800, 500, Bitmap.Config.ARGB_8888)
    private val cv = Canvas(bmp)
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
        cv.drawColor(Color.BLACK)
        layoutParams = android.view.ViewGroup.LayoutParams(800, 500)
    }

    override fun onDraw(canvas: Canvas) {
        canvas.drawBitmap(bmp, null, RectF(0f, 0f, width.toFloat(), height.toFloat()), null)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.action) {
            MotionEvent.ACTION_DOWN -> { lastX = event.x; lastY = event.y }
            MotionEvent.ACTION_MOVE -> {
                val sx = event.x * bmp.width / width
                val sy = event.y * bmp.height / height
                cv.drawLine(lastX * bmp.width / width, lastY * bmp.height / height, sx, sy, paint)
                lastX = event.x; lastY = event.y
                invalidate()
            }
        }
        return true
    }
}
