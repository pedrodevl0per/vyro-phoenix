package com.vyro.phoenix

import android.content.Context
import android.graphics.Canvas
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout

/** En modo visor dibuja las vistas de Android una vez por ojo y acepta toques en cualquiera. */
class StereoLayout @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) :
    FrameLayout(context, attrs) {

    var stereo = false
        set(value) { field = value; requestLayout(); invalidate() }
    private var shift = 0f

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        if (!stereo) { super.onMeasure(widthMeasureSpec, heightMeasureSpec); return }
        val w = MeasureSpec.getSize(widthMeasureSpec)
        super.onMeasure(MeasureSpec.makeMeasureSpec(w / 2, MeasureSpec.EXACTLY), heightMeasureSpec)
        setMeasuredDimension(w, measuredHeight)
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, if (stereo) left + (right - left) / 2 else right, bottom)
    }

    override fun dispatchDraw(canvas: Canvas) {
        super.dispatchDraw(canvas)
        if (!stereo) return
        canvas.save()
        canvas.translate(width / 2f, 0f)
        super.dispatchDraw(canvas)
        canvas.restore()
    }

    override fun onDescendantInvalidated(child: View, target: View) {
        super.onDescendantInvalidated(child, target)
        if (stereo) invalidate()
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (!stereo) return super.dispatchTouchEvent(ev)
        if (ev.actionMasked == MotionEvent.ACTION_DOWN) shift = if (ev.x >= width / 2f) -width / 2f else 0f
        val copy = MotionEvent.obtain(ev)
        copy.offsetLocation(shift, 0f)
        val handled = super.dispatchTouchEvent(copy)
        copy.recycle()
        return handled
    }
}
