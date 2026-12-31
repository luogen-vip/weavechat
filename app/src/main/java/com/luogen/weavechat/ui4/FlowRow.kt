package com.luogen.weavechat.ui4

import android.content.Context
import android.util.AttributeSet
import android.view.View
import android.view.ViewGroup

/**
 * 自动换行的小标签容器。
 *
 * 表情回应以前用 LinearLayout，横着排不下时最后一个会被压成一条竖线。
 * 这里按可用宽度换行，并支持靠左/靠右对齐。
 */
class FlowRow @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : ViewGroup(context, attrs) {

    var alignEnd: Boolean = false

    private val lines = ArrayList<ArrayList<View>>()
    private val lineWidths = ArrayList<Int>()

    override fun generateDefaultLayoutParams(): LayoutParams =
        MarginLayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT)

    override fun generateLayoutParams(attrs: AttributeSet?): LayoutParams =
        MarginLayoutParams(context, attrs)

    override fun generateLayoutParams(p: LayoutParams?): LayoutParams =
        if (p is MarginLayoutParams) p else MarginLayoutParams(p)

    override fun checkLayoutParams(p: LayoutParams?): Boolean = p is MarginLayoutParams

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        val available = (width - paddingLeft - paddingRight).coerceAtLeast(0)
        lines.clear()
        lineWidths.clear()
        var line = ArrayList<View>()
        var used = 0
        var totalH = 0
        for (i in 0 until childCount) {
            val c = getChildAt(i)
            if (c.visibility == GONE) continue
            measureChildWithMargins(c, widthMeasureSpec, 0, heightMeasureSpec, 0)
            val lp = c.layoutParams as MarginLayoutParams
            val w = c.measuredWidth + lp.leftMargin + lp.rightMargin
            if (line.isNotEmpty() && used + w > available) {
                lines.add(line)
                lineWidths.add(used)
                totalH += lineHeight(line)
                line = ArrayList()
                used = 0
            }
            line.add(c)
            used += w
        }
        if (line.isNotEmpty()) {
            lines.add(line)
            lineWidths.add(used)
            totalH += lineHeight(line)
        }
        val h = totalH + paddingTop + paddingBottom
        setMeasuredDimension(
            width,
            resolveSize(h, heightMeasureSpec)
        )
    }

    private fun lineHeight(line: List<View>): Int {
        var h = 0
        for (c in line) {
            val lp = c.layoutParams as MarginLayoutParams
            h = maxOf(h, c.measuredHeight + lp.topMargin + lp.bottomMargin)
        }
        return h
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val available = (r - l - paddingLeft - paddingRight).coerceAtLeast(0)
        var y = paddingTop
        for (li in lines.indices) {
            val line = lines[li]
            var x = if (alignEnd) paddingLeft + (available - lineWidths[li]).coerceAtLeast(0)
                else paddingLeft
            var rowH = 0
            for (c in line) {
                val lp = c.layoutParams as MarginLayoutParams
                val cy = y + lp.topMargin
                c.layout(
                    x + lp.leftMargin,
                    cy,
                    x + lp.leftMargin + c.measuredWidth,
                    cy + c.measuredHeight
                )
                x += c.measuredWidth + lp.leftMargin + lp.rightMargin
                rowH = maxOf(rowH, c.measuredHeight + lp.topMargin + lp.bottomMargin)
            }
            y += rowH
        }
    }
}
