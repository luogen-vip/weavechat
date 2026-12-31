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
    private var zoomReady = false
    private var animator: ValueAnimator? = null
    /** 未放大时左右滑：-1 上一张，1 下一张。 */
    var onSwipe: ((Int) -> Unit)? = null

    private val scaleDetector = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(detector: ScaleGestureDetector): Boolean {
            // 以双指中心缩放，手指下的位置保持不动；以前强制以视口中心缩放，
            // 动态贴纸的固有尺寸晚于布局就绪时会被推到屏幕下方。
            scaleAround(detector.focusX, detector.focusY, detector.scaleFactor)
            return true
        }

        override fun onScaleEnd(detector: ScaleGestureDetector) {
            if (currentScale <= 1.02f) resetToFit()
        }
    })

    private val gestureDetector = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent): Boolean = true

        override fun onScroll(e1: MotionEvent?, e2: MotionEvent, dx: Float, dy: Float): Boolean {
            if (scaleDetector.isInProgress || currentScale <= 1.01f) return false
            translateBy(-dx, -dy)
            return true
        }

        override fun onFling(e1: MotionEvent?, e2: MotionEvent, vx: Float, vy: Float): Boolean {
            if (scaleDetector.isInProgress || currentScale > 1.01f) return false
            if (e1 == null) return false
            val dx = e2.x - e1.x
            if (abs(dx) > 90f && abs(vx) > abs(vy) * 1.4f) {
                onSwipe?.invoke(if (dx < 0) 1 else -1)
                return true
            }
            return false
        }

        override fun onDoubleTap(e: MotionEvent): Boolean {
            if (currentScale > 1.25f) {
                // 缩回原始大小时直接回到居中的 fit 矩阵，避免从旧平移量反推导致图片跑到角落。
                resetToFit()
            } else {
                // 双击位置作为锚点，图片不会跳到屏幕下方。
                animateTo(2.6f, e.x, e.y)
            }
            return true
        }
    })

    init {
        scaleType = ScaleType.MATRIX
        isClickable = true
    }

    fun showDrawable(d: Drawable?) {
        cancelAnimation()
        currentScale = 0f
        zoomReady = false
        imageMatrix.reset()
        super.setImageDrawable(d)
        // AnimatedImageDrawable 的固有尺寸要等第一帧解码后才可靠。
        // 以前只 post 两帧，布局稍慢就永远没有 fit 矩阵，双指放大后直接掉到下方。
        // 这里在 1.2 秒内逐帧重试，直到拿到有效尺寸；拿到后只重算一次，不会打断用户缩放。
        fun fitWhenReady(attempt: Int) {
            postDelayed({
                if (drawable !== d || !zoomReady && attempt > 0) {
                    if (drawable !== d) return@postDelayed
                }
                if (!zoomReady) {
                    resetToFit()
                    if (!zoomReady && attempt < 24) fitWhenReady(attempt + 1)
                }
            }, if (attempt == 0) 0L else 50L)
        }
        fitWhenReady(0)
        requestLayout()
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        // 已经放大后系统再走一次布局，不能把用户刚放大的位置重置回中间。
        if (!zoomReady || currentScale <= 1.02f) resetToFit()
    }

    private fun resetToFit() {
        cancelAnimation()
        val d = drawable ?: return
        var iw = d.intrinsicWidth
        var ih = d.intrinsicHeight
        if (iw <= 0 || ih <= 0) {
            iw = d.bounds.width()
            ih = d.bounds.height()
        }
        if (iw <= 0 || ih <= 0 || width <= 0 || height <= 0) {
            zoomReady = false
            currentScale = 0f
            return
        }
        fitScale = min(width.toFloat() / iw, height.toFloat() / ih)
        baseMatrix.reset()
        baseMatrix.setScale(fitScale, fitScale)
        baseMatrix.postTranslate((width - iw * fitScale) / 2f, (height - ih * fitScale) / 2f)
        imageMatrix = Matrix(baseMatrix)
        currentScale = 1f
        zoomReady = true
    }

    private fun scaleAround(focusX: Float, focusY: Float, factor: Float) {
        if (!zoomReady || fitScale <= 0f) {
            // 动画贴纸第一帧还没尺寸时先补一次 fit，避免第一次双指手势被吞掉。
            resetToFit()
            if (!zoomReady) return
        }
        val target = (currentScale * factor).coerceIn(1f, 6f)
        if (abs(target - currentScale) < 0.001f) return
        val relative = target / currentScale
        val m = Matrix(imageMatrix)
        m.postScale(relative, relative, focusX, focusY)
        applyConstrained(m, target)
    }

    private fun animateTo(targetScale: Float, focusX: Float, focusY: Float) {
        cancelAnimation()
        if (!zoomReady) {
            resetToFit()
            if (!zoomReady) return
        }
        val from = currentScale.coerceAtLeast(1f)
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
        var iw = d.intrinsicWidth.toFloat()
        var ih = d.intrinsicHeight.toFloat()
        if (iw <= 0f || ih <= 0f) {
            iw = d.bounds.width().toFloat()
            ih = d.bounds.height().toFloat()
        }
        if (iw <= 0f || ih <= 0f) return
        val bounds = RectF(0f, 0f, iw, ih)
        candidate.mapRect(bounds)
        var dx = 0f
        var dy = 0f
        if (bounds.width() <= width) {
            // 居中公式必须是“视口中心 - 图片中心”，不是“视口宽 - 图片中心”。
            // 旧公式把 720 宽的图在 720 宽的屏幕里硬向右推 360px，
            // 高图再向下推半屏，于是所有图片一缩放就掉到右下角。
            dx = width / 2f - bounds.centerX()
        } else {
            if (bounds.left > 0f) dx = -bounds.left
            if (bounds.right < width) dx = width - bounds.right
        }
        if (bounds.height() <= height) {
            dy = height / 2f - bounds.centerY()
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
