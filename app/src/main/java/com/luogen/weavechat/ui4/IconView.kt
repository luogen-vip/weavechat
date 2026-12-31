package com.luogen.weavechat.ui4

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.View
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/** 自绘矢量图标视图：24×24 坐标系，按目标尺寸缩放。 */
class IconView(c: Context) : View(c) {

    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    private val oval = RectF()
    private var glyph: Glyph = Glyph.INFO
    private var color: Int = Theme.INK
    private var stroke: Float = 1.9f

    init {
        p.strokeCap = Paint.Cap.ROUND
        p.strokeJoin = Paint.Join.ROUND
    }

    fun glyph(g: Glyph): IconView {
        glyph = g
        invalidate()
        return this
    }

    fun color(c: Int): IconView {
        color = c
        invalidate()
        return this
    }

    fun stroke(s: Float): IconView {
        stroke = s
        invalidate()
        return this
    }

    fun glyph(): Glyph = glyph

    override fun onDraw(c: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val size = min(w, h)
        val sc = size / 24f
        c.save()
        c.translate((w - size) / 2f, (h - size) / 2f)
        c.scale(sc, sc)
        p.color = color
        p.style = Paint.Style.STROKE
        p.strokeWidth = stroke
        p.alpha = 255
        path.reset()
        when (glyph) {
            Glyph.BACK -> {
                path.moveTo(15.5f, 4.5f)
                path.lineTo(8f, 12f)
                path.lineTo(15.5f, 19.5f)
                c.drawPath(path, p)
            }
            Glyph.CHEVRON -> {
                path.moveTo(9f, 5.5f)
                path.lineTo(15.5f, 12f)
                path.lineTo(9f, 18.5f)
                c.drawPath(path, p)
            }
            Glyph.PLUS -> {
                path.moveTo(12f, 5f)
                path.lineTo(12f, 19f)
                path.moveTo(5f, 12f)
                path.lineTo(19f, 12f)
                c.drawPath(path, p)
            }
            Glyph.CLOSE -> {
                path.moveTo(6f, 6f)
                path.lineTo(18f, 18f)
                path.moveTo(18f, 6f)
                path.lineTo(6f, 18f)
                c.drawPath(path, p)
            }
            Glyph.SEARCH -> {
                oval.set(4.5f, 4.5f, 15f, 15f)
                c.drawOval(oval, p)
                path.moveTo(14.6f, 14.6f)
                path.lineTo(19.5f, 19.5f)
                c.drawPath(path, p)
            }
            Glyph.SEND -> {
                p.style = Paint.Style.FILL
                path.moveTo(3.6f, 11.2f)
                path.lineTo(20.4f, 3.8f)
                path.lineTo(14.2f, 20.6f)
                path.lineTo(11.2f, 13.2f)
                path.close()
                c.drawPath(path, p)
            }
            Glyph.IMAGE -> {
                oval.set(3.5f, 4.5f, 20.5f, 19.5f)
                c.drawRoundRect(oval, 3.4f, 3.4f, p)
                p.style = Paint.Style.FILL
                c.drawCircle(8.6f, 9.6f, 1.5f, p)
                p.style = Paint.Style.STROKE
                path.moveTo(4.6f, 17.4f)
                path.lineTo(9.4f, 12.4f)
                path.lineTo(13.4f, 16.2f)
                path.lineTo(16.2f, 13.4f)
                path.lineTo(19.6f, 17f)
                c.drawPath(path, p)
            }
            Glyph.MORE -> {
                p.style = Paint.Style.FILL
                c.drawCircle(5.2f, 12f, 1.75f, p)
                c.drawCircle(12f, 12f, 1.75f, p)
                c.drawCircle(18.8f, 12f, 1.75f, p)
            }
            Glyph.MAP -> {
                path.addCircle(12f, 9f, 5.8f, Path.Direction.CW)
                path.moveTo(7.7f, 12.7f)
                path.lineTo(12f, 21f)
                path.lineTo(16.3f, 12.7f)
                c.drawPath(path, p)
                p.style = Paint.Style.FILL
                c.drawCircle(12f, 9f, 1.8f, p)
            }
            Glyph.CHECK -> {
                path.moveTo(4.5f, 12.6f)
                path.lineTo(9.6f, 17.6f)
                path.lineTo(19.5f, 6.4f)
                c.drawPath(path, p)
            }
            Glyph.USERS -> {
                c.drawCircle(9f, 9f, 3.3f, p)
                path.moveTo(3.2f, 19.4f)
                path.addArc(RectF(3.2f, 13.4f, 14.8f, 25f), 180f, 180f)
                c.drawPath(path, p)
                c.drawCircle(17.2f, 8.2f, 2.3f, p)
                path.reset()
                path.moveTo(15.6f, 14.6f)
                path.quadTo(20.6f, 15.2f, 20.8f, 19.4f)
                c.drawPath(path, p)
            }
            Glyph.HASH -> {
                path.moveTo(9.6f, 4f)
                path.lineTo(7.6f, 20f)
                path.moveTo(16.4f, 4f)
                path.lineTo(14.4f, 20f)
                path.moveTo(4f, 9.2f)
                path.lineTo(20f, 9.2f)
                path.moveTo(4f, 14.8f)
                path.lineTo(20f, 14.8f)
                c.drawPath(path, p)
            }
            Glyph.MOON -> {
                p.style = Paint.Style.FILL
                path.reset()
                path.addArc(RectF(2.4f, 2.4f, 21.6f, 21.6f), 300f, 300f)
                path.close()
                path.reset()
                path.moveTo(15.8f, 3.4f)
                path.quadTo(9f, 6.4f, 10.6f, 13.2f)
                path.quadTo(12f, 18.4f, 18.6f, 19.8f)
                path.quadTo(11f, 22.4f, 9.2f, 15.6f)
                path.quadTo(7.4f, 8.2f, 15.8f, 3.4f)
                path.close()
                c.drawPath(path, p)
            }
            Glyph.SUN -> {
                c.drawCircle(12f, 12f, 4.2f, p)
                for (i in 0 until 8) {
                    val a = Math.PI * i / 4.0
                    val x1 = (12 + cos(a) * 6.6).toFloat()
                    val y1 = (12 + sin(a) * 6.6).toFloat()
                    val x2 = (12 + cos(a) * 9.2).toFloat()
                    val y2 = (12 + sin(a) * 9.2).toFloat()
                    path.reset()
                    path.moveTo(x1, y1)
                    path.lineTo(x2, y2)
                    c.drawPath(path, p)
                }
            }
            Glyph.EDIT -> {
                path.moveTo(4f, 20f)
                path.lineTo(4.9f, 15.8f)
                path.lineTo(15.9f, 4.8f)
                path.lineTo(19.2f, 8.1f)
                path.lineTo(8.2f, 19.1f)
                path.close()
                c.drawPath(path, p)
            }
            Glyph.COPY -> {
                oval.set(8.5f, 3.5f, 20.5f, 15.5f)
                c.drawRoundRect(oval, 2.6f, 2.6f, p)
                path.reset()
                path.moveTo(15.6f, 17.6f)
                path.lineTo(15.6f, 19f)
                path.quadTo(15.6f, 20.5f, 14.1f, 20.5f)
                path.lineTo(5f, 20.5f)
                path.quadTo(3.5f, 20.5f, 3.5f, 19f)
                path.lineTo(3.5f, 9.9f)
                path.quadTo(3.5f, 8.4f, 5f, 8.4f)
                path.lineTo(6.4f, 8.4f)
                c.drawPath(path, p)
            }
            Glyph.TRASH -> {
                path.moveTo(4.5f, 6.5f)
                path.lineTo(19.5f, 6.5f)
                path.moveTo(9.5f, 6.5f)
                path.lineTo(9.5f, 4.2f)
                path.lineTo(14.5f, 4.2f)
                path.lineTo(14.5f, 6.5f)
                path.moveTo(6.2f, 6.5f)
                path.lineTo(7.3f, 20f)
                path.lineTo(16.7f, 20f)
                path.lineTo(17.8f, 6.5f)
                path.moveTo(10.4f, 10f)
                path.lineTo(10.9f, 16.6f)
                path.moveTo(13.6f, 10f)
                path.lineTo(13.1f, 16.6f)
                c.drawPath(path, p)
            }
            Glyph.BELL -> {
                path.moveTo(12f, 3.4f)
                path.quadTo(6.6f, 3.4f, 6.6f, 9.4f)
                path.lineTo(6.6f, 13f)
                path.lineTo(4.8f, 16.4f)
                path.lineTo(19.2f, 16.4f)
                path.lineTo(17.4f, 13f)
                path.lineTo(17.4f, 9.4f)
                path.quadTo(17.4f, 3.4f, 12f, 3.4f)
                path.close()
                c.drawPath(path, p)
                path.reset()
                path.moveTo(9.8f, 19.2f)
                path.quadTo(12f, 21.4f, 14.2f, 19.2f)
                c.drawPath(path, p)
            }
            Glyph.EXIT -> {
                path.moveTo(14f, 4.4f)
                path.lineTo(5.6f, 4.4f)
                path.lineTo(5.6f, 19.6f)
                path.lineTo(14f, 19.6f)
                path.moveTo(11.4f, 12f)
                path.lineTo(20.2f, 12f)
                path.moveTo(17.2f, 8.8f)
                path.lineTo(20.4f, 12f)
                path.lineTo(17.2f, 15.2f)
                c.drawPath(path, p)
            }
            Glyph.INFO -> {
                c.drawCircle(12f, 12f, 8.6f, p)
                p.style = Paint.Style.FILL
                c.drawCircle(12f, 7.6f, 1.2f, p)
                p.style = Paint.Style.STROKE
                path.moveTo(12f, 11f)
                path.lineTo(12f, 16.6f)
                c.drawPath(path, p)
            }
            Glyph.AT -> {
                c.drawCircle(12f, 12f, 4f, p)
                path.moveTo(16f, 12f)
                path.lineTo(16f, 14.4f)
                path.quadTo(16f, 16.4f, 18.2f, 16.4f)
                path.quadTo(20.4f, 16.4f, 20.4f, 12f)
                path.quadTo(20.4f, 3.6f, 12f, 3.6f)
                path.quadTo(3.6f, 3.6f, 3.6f, 12f)
                path.quadTo(3.6f, 20.4f, 12f, 20.4f)
                path.quadTo(15.2f, 20.4f, 17.4f, 18.6f)
                c.drawPath(path, p)
            }
            Glyph.LOCK -> {
                oval.set(3.6f, 10.4f, 20.4f, 20.6f)
                c.drawRoundRect(oval, 3f, 3f, p)
                path.moveTo(7.6f, 10.4f)
                path.lineTo(7.6f, 7.8f)
                path.quadTo(7.6f, 3.8f, 12f, 3.8f)
                path.quadTo(16.4f, 3.8f, 16.4f, 7.8f)
                path.lineTo(16.4f, 10.4f)
                c.drawPath(path, p)
            }
            Glyph.INBOX -> {
                path.moveTo(3.4f, 13.6f)
                path.lineTo(3.4f, 19.2f)
                path.quadTo(3.4f, 20.6f, 4.8f, 20.6f)
                path.lineTo(19.2f, 20.6f)
                path.quadTo(20.6f, 20.6f, 20.6f, 19.2f)
                path.lineTo(20.6f, 13.6f)
                c.drawPath(path, p)
                path.reset()
                path.moveTo(3.4f, 13.6f)
                path.lineTo(8.4f, 13.6f)
                path.lineTo(9.8f, 16.2f)
                path.lineTo(14.2f, 16.2f)
                path.lineTo(15.6f, 13.6f)
                path.lineTo(20.6f, 13.6f)
                path.moveTo(6.6f, 13.6f)
                path.lineTo(8.4f, 5.2f)
                path.lineTo(15.6f, 5.2f)
                path.lineTo(17.4f, 13.6f)
                c.drawPath(path, p)
            }
            Glyph.MIC -> {
                oval.set(8.6f, 3.2f, 15.4f, 14.2f)
                c.drawRoundRect(oval, 3.4f, 3.4f, p)
                path.moveTo(5.6f, 11.4f)
                path.quadTo(5.6f, 17.2f, 12f, 17.2f)
                path.quadTo(18.4f, 17.2f, 18.4f, 11.4f)
                path.moveTo(12f, 17.2f)
                path.lineTo(12f, 20.6f)
                path.moveTo(8.8f, 20.6f)
                path.lineTo(15.2f, 20.6f)
                c.drawPath(path, p)
            }
            Glyph.PHONE -> {
                path.moveTo(5.4f, 3.8f)
                path.lineTo(8.8f, 3.8f)
                path.lineTo(10.2f, 8.2f)
                path.lineTo(8.1f, 10.1f)
                path.quadTo(9.2f, 13.4f, 11.9f, 15.9f)
                path.quadTo(13.8f, 17.4f, 15.2f, 17.9f)
                path.lineTo(17.1f, 15.8f)
                path.lineTo(20.8f, 17.2f)
                path.lineTo(20.8f, 20.2f)
                path.quadTo(20.8f, 21.2f, 19.8f, 21.2f)
                path.quadTo(10.4f, 21.2f, 4.1f, 14.2f)
                path.quadTo(2.8f, 12.7f, 2.8f, 4.8f)
                path.quadTo(2.8f, 3.8f, 3.8f, 3.8f)
                path.close()
                c.drawPath(path, p)
            }
            Glyph.VIDEO -> {
                oval.set(2.8f, 6.2f, 15.4f, 17.8f)
                c.drawRoundRect(oval, 3f, 3f, p)
                path.moveTo(15.4f, 10.2f)
                path.lineTo(21.2f, 7.4f)
                path.lineTo(21.2f, 16.6f)
                path.lineTo(15.4f, 13.8f)
                c.drawPath(path, p)
            }
            Glyph.SPEAKER -> {
                path.moveTo(3.2f, 9.2f)
                path.lineTo(6.2f, 9.2f)
                path.lineTo(11.2f, 4.8f)
                path.lineTo(11.2f, 19.2f)
                path.lineTo(6.2f, 14.8f)
                path.lineTo(3.2f, 14.8f)
                path.close()
                c.drawPath(path, p)
                path.moveTo(14.6f, 9f)
                path.quadTo(16.2f, 12f, 14.6f, 15f)
                path.moveTo(17.6f, 6.6f)
                path.quadTo(20.6f, 12f, 17.6f, 17.4f)
                c.drawPath(path, p)
            }
            Glyph.CAMERA -> {
                oval.set(3.2f, 7.2f, 18.2f, 18.2f)
                c.drawRoundRect(oval, 3f, 3f, p)
                path.moveTo(18.2f, 10.6f)
                path.lineTo(21.2f, 8.4f)
                path.lineTo(21.2f, 17f)
                path.lineTo(18.2f, 14.8f)
                c.drawPath(path, p)
                c.drawCircle(15.6f, 8.2f, 1.5f, p)
            }
            Glyph.SWITCH -> {
                path.moveTo(3.6f, 8.2f)
                path.lineTo(18.2f, 8.2f)
                path.moveTo(15.2f, 5.2f)
                path.lineTo(18.4f, 8.2f)
                path.lineTo(15.2f, 11.2f)
                path.moveTo(20.4f, 16.2f)
                path.lineTo(5.8f, 16.2f)
                path.moveTo(8.8f, 13.2f)
                path.lineTo(5.6f, 16.2f)
                path.lineTo(8.8f, 19.2f)
                c.drawPath(path, p)
            }
            Glyph.CHAT -> {
                oval.set(3.2f, 4.2f, 20.8f, 17.6f)
                c.drawRoundRect(oval, 4f, 4f, p)
                path.moveTo(7.2f, 17.4f)
                path.lineTo(6.2f, 21f)
                path.lineTo(11f, 17.6f)
                c.drawPath(path, p)
                p.style = Paint.Style.FILL
                c.drawCircle(8.4f, 11f, 1.2f, p)
                c.drawCircle(12f, 11f, 1.2f, p)
                c.drawCircle(15.6f, 11f, 1.2f, p)
            }
            Glyph.SMILE -> {
                oval.set(3.2f, 3.2f, 20.8f, 20.8f)
                c.drawOval(oval, p)
                p.style = Paint.Style.FILL
                c.drawCircle(8.7f, 9.7f, 1.25f, p)
                c.drawCircle(15.3f, 9.7f, 1.25f, p)
                p.style = Paint.Style.STROKE
                path.reset()
                path.moveTo(7.7f, 13.8f)
                path.quadTo(12f, 17.6f, 16.3f, 13.8f)
                c.drawPath(path, p)
            }

            Glyph.STAR -> {
                path.reset()
                for (i in 0 until 10) {
                    val a = -Math.PI / 2 + Math.PI * i / 5.0
                    val r = if (i % 2 == 0) 8.6f else 3.8f
                    val x = (12 + cos(a) * r).toFloat()
                    val y = (12 + sin(a) * r).toFloat()
                    if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
                }
                path.close()
                c.drawPath(path, p)
            }
        }
        c.restore()
    }
}
