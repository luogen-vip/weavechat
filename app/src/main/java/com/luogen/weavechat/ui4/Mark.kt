package com.luogen.weavechat.ui4

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.View

/** 品牌标记：一枚圆角方印，里面三股线交织，取“织语”的织。 */
class Mark(c: Context) : View(c) {

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    private val accent = Theme.ACCENT
    private val onAccent = Theme.ON_ACCENT
    private val radiusFactor = Theme.markRadius

    init {
        line.style = Paint.Style.STROKE
        line.strokeCap = Paint.Cap.ROUND
        line.strokeJoin = Paint.Join.ROUND
    }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val r = w * radiusFactor
        fill.color = accent
        c.drawRoundRect(RectF(0f, 0f, w, h), r, r, fill)

        line.color = onAccent
        line.strokeWidth = maxOf(2f, w * 0.055f)
        val pad = w * 0.24f
        val step = (w - pad * 2) / 3f
        for (i in 0..2) {
            val x = pad + step * i + step * 0.22f
            path.reset()
            path.moveTo(x, h * 0.30f)
            path.cubicTo(
                x + step * 0.62f, h * 0.40f,
                x - step * 0.42f, h * 0.58f,
                x + step * 0.40f, h * 0.70f
            )
            c.drawPath(path, line)
        }
    }
}
