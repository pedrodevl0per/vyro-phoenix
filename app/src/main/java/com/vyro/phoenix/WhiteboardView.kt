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

    init { clear() }

    fun setColor(c: Int) {
        paint.color = c
        paint.strokeWidth = 6f
    }

    fun eraser() {
        paint.color = Color.BLACK
        paint.strokeWidth = 40f
    }

    fun clear() {
        cv.drawColor(Color.BLACK)
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        canvas.drawBitmap(bmp, null, RectF(0f, 0f, width.toFloat(), height.toFloat()), null)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val x = event.x * bmp.width / width
        val y = event.y * bmp.height / height
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                cv.drawPoint(x, y, paint)
            }
            MotionEvent.ACTION_MOVE -> cv.drawLine(lastX, lastY, x, y, paint)
        }
        lastX = x
        lastY = y
        invalidate()
        return true
    }
}
