package com.luogen.weavechat.ui4

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Matrix
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.animation.DecelerateInterpolator
import androidx.appcompat.widget.AppCompatImageView
import kotlin.math.abs
import kotlin.math.min

/**
 * 大图查看器用的缩放视图。
 *
 * 不使用 View.scaleX/scaleY：那样放大后仍被父布局裁切，也不能拖动。
 * 这里直接操作 ImageMatrix，双指缩放围绕手指焦点、放大后可拖动、双击切换倍数，
 * 内容边界会被约束在屏幕内，不会拖出黑边。
 */
class ZoomImageView(context: Context) : AppCompatImageView(context) {
    private val baseMatrix = Matrix()
    private val work = Matrix()
    private val contentRect = RectF()
    private var fitScale = 1f
    private var currentScale = 1f
    private var animator: ValueAnimator? = null

    private val scaleDetector = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(detector: ScaleGestureDetector): Boolean {
            scaleAround(detector.focusX, detector.focusY, detector.scaleFactor)
            return true
        }
    })

    private val gestureDetector = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent): Boolean = true

        override fun onScroll(e1: MotionEvent?, e2: MotionEvent, dx: Float, dy: Float): Boolean {
            if (scaleDetector.isInProgress || currentScale <= 1.01f) return false
            translateBy(-dx, -dy)
            return true
        }

        override fun onDoubleTap(e: MotionEvent): Boolean {
            val target = if (currentScale > 1.25f) 1f else 2.6f
            animateTo(target, e.x, e.y)
            return true
        }
    })

    init {
        scaleType = ScaleType.MATRIX
        isClickable = true
    }

    fun showDrawable(d: Drawable?) {
        super.setImageDrawable(d)
        post { resetToFit() }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        resetToFit()
    }

    private fun resetToFit() {
        cancelAnimation()
        val d = drawable ?: return
        val iw = d.intrinsicWidth
        val ih = d.intrinsicHeight
        if (iw <= 0 || ih <= 0 || width <= 0 || height <= 0) return
        fitScale = min(width.toFloat() / iw, height.toFloat() / ih)
        baseMatrix.reset()
        baseMatrix.setScale(fitScale, fitScale)
        baseMatrix.postTranslate((width - iw * fitScale) / 2f, (height - ih * fitScale) / 2f)
        imageMatrix = Matrix(baseMatrix)
        currentScale = 1f
    }

    private fun scaleAround(focusX: Float, focusY: Float, factor: Float) {
        if (fitScale <= 0f) return
        val target = (currentScale * factor).coerceIn(1f, 6f)
        if (abs(target - currentScale) < 0.001f) return
        val relative = target / currentScale
        val m = Matrix(imageMatrix)
        m.postScale(relative, relative, focusX, focusY)
        applyConstrained(m, target)
    }

    private fun animateTo(targetScale: Float, focusX: Float, focusY: Float) {
        cancelAnimation()
        val from = currentScale
        val to = targetScale.coerceIn(1f, 6f)
        val startValues = FloatArray(9)
        imageMatrix.getValues(startValues)
        val anim = ValueAnimator.ofFloat(from, to)
        anim.duration = 260
        anim.interpolator = DecelerateInterpolator()
        anim.addUpdateListener { a ->
            val value = a.animatedValue as Float
            val relative = value / from
            val m = Matrix()
            m.setValues(startValues)
            m.postScale(relative, relative, focusX, focusY)
            applyConstrained(m, value)
        }
        animator = anim
        anim.start()
    }

    private fun translateBy(dx: Float, dy: Float) {
        if (drawable == null) return
        val m = Matrix(imageMatrix)
        m.postTranslate(dx, dy)
        applyConstrained(m, currentScale)
    }

    private fun applyConstrained(candidate: Matrix, scale: Float) {
        val d = drawable ?: return
        val iw = d.intrinsicWidth.toFloat()
        val ih = d.intrinsicHeight.toFloat()
        if (iw <= 0f || ih <= 0f) return
        val bounds = RectF(0f, 0f, iw, ih)
        candidate.mapRect(bounds)
        var dx = 0f
        var dy = 0f
        if (bounds.width() <= width) {
            dx = (width - bounds.centerX())
        } else {
            if (bounds.left > 0f) dx = -bounds.left
            if (bounds.right < width) dx = width - bounds.right
        }
        if (bounds.height() <= height) {
            dy = (height - bounds.centerY())
        } else {
            if (bounds.top > 0f) dy = -bounds.top
            if (bounds.bottom < height) dy = height - bounds.bottom
        }
        candidate.postTranslate(dx, dy)
        imageMatrix = candidate
        currentScale = scale
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            parent?.requestDisallowInterceptTouchEvent(true)
            cancelAnimation()
        }
        val scaled = scaleDetector.onTouchEvent(event)
        val gestured = gestureDetector.onTouchEvent(event)
        if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
            parent?.requestDisallowInterceptTouchEvent(false)
        }
        return scaled || gestured || super.onTouchEvent(event)
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    private fun cancelAnimation() {
        animator?.cancel()
        animator = null
    }

    override fun onDetachedFromWindow() {
        cancelAnimation()
        super.onDetachedFromWindow()
    }
}
