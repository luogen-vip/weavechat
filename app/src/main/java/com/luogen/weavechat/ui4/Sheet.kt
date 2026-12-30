package com.luogen.weavechat.ui4

import android.app.Activity
import android.content.Context
import android.graphics.Rect
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.util.ArrayList
import java.util.WeakHashMap

/**
 * 底部弹层。这一版彻底不用 Dialog —— 直接把遮罩和面板挂在 Activity 的内容层上，
 * 因此不存在 BadTokenException / requestFeature 崩溃，也不会有窗口泄漏。
 */
class Sheet private constructor(private val act: Activity) {

    private val layer: FrameLayout
    private val panel: LinearLayout
    private val body: LinearLayout
    private val scroller: MaxScroll
    private var closed = false

    init {
        layer = FrameLayout(act)
        layer.layoutParams = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        )

        val scrim = View(act)
        scrim.setBackgroundColor(0x66000000)
        scrim.setOnClickListener { dismiss() }
        layer.addView(
            scrim,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )

        panel = Ui.col(act)
        panel.background = Theme.panel(act, Theme.SURF, Theme.LINE, 20f, 1.8f, 5f)
        panel.setPadding(0, Ui.dp(act, 10f), 0, Ui.dp(act, 12f))

        val handle = View(act)
        handle.background = Theme.round(Theme.INK, act, 3f)
        val hlp = LinearLayout.LayoutParams(Ui.dp(act, 44f), Ui.dp(act, 5f))
        hlp.gravity = Gravity.CENTER_HORIZONTAL
        hlp.topMargin = Ui.dp(act, 2f)
        hlp.bottomMargin = Ui.dp(act, 8f)
        panel.addView(handle, hlp)

        val sv = MaxScroll(act)
        scroller = sv
        sv.isVerticalScrollBarEnabled = false
        body = Ui.col(act)
        sv.addView(
            body,
            ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )
        panel.addView(
            sv,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )

        val plp = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
        plp.gravity = Gravity.BOTTOM
        plp.leftMargin = Ui.dp(act, 12f)
        plp.rightMargin = Ui.dp(act, 12f)
        plp.bottomMargin = Ui.dp(act, 14f)
        panel.layoutParams = plp
        layer.addView(panel)

        // 底部弹层是直接挂在 Activity 内容层上的自定义 View，不自动吃 adjustResize。
        // 这里统一监听可见区域：键盘一出现就把整个面板抬到键盘上方；键盘收起再落回去。
        // 编辑消息、备注、建群、成员搜索、输入框全部走同一套逻辑。
        var lastCap = -1
        layer.viewTreeObserver.addOnGlobalLayoutListener(object : ViewTreeObserver.OnGlobalLayoutListener {
            override fun onGlobalLayout() {
                if (closed) return
                val rootH = layer.height
                if (rootH <= 0) return
                val r = Rect()
                layer.getWindowVisibleDisplayFrame(r)
                val hidden = rootH - r.bottom
                val keyboard = if (hidden > rootH / 8) hidden else 0
                panel.translationY = if (keyboard > 0) -keyboard.toFloat() else 0f
                val screenH = act.resources.displayMetrics.heightPixels
                val cap = if (keyboard > 0) {
                    minOf((screenH * 0.72f).toInt(), ((rootH - keyboard) * 0.86f).toInt())
                } else {
                    minOf((screenH * 0.72f).toInt(), (rootH * 0.86f).toInt())
                }.coerceAtLeast(Ui.dp(act, 150f))
                if (cap != lastCap) {
                    lastCap = cap
                    scroller.capPx = cap
                    scroller.requestLayout()
                }
            }
        })
    }

    /** 内容再多也不超过屏幕 72%，超出部分内部滚动；键盘弹出时再按可见高度收紧。 */
    private class MaxScroll(c: Context) : ScrollView(c) {
        var capPx: Int = (resources.displayMetrics.heightPixels * 0.72f).toInt()

        override fun onMeasure(w: Int, h: Int) {
            val capped = MeasureSpec.makeMeasureSpec(capPx, MeasureSpec.AT_MOST)
            super.onMeasure(w, capped)
        }
    }

    fun title(t: String): Sheet {
        val v = Ui.text(act, t, 20f, Theme.INK)
        v.typeface = Theme.titleFace
        v.letterSpacing = -0.02f
        v.setPadding(Ui.dp(act, 18f), Ui.dp(act, 4f), Ui.dp(act, 18f), Ui.dp(act, 12f))
        body.addView(v)
        return this
    }

    fun note(t: String): Sheet {
        val v = Ui.text(act, t, 12f, Theme.SUB)
        v.typeface = Theme.MONO
        v.setLineSpacing(Ui.dp(act, 4f).toFloat(), 1f)
        v.setPadding(Ui.dp(act, 18f), 0, Ui.dp(act, 18f), Ui.dp(act, 12f))
        body.addView(v)
        return this
    }

    /** 塞入自定义内容（例如一个输入框） */
    fun custom(v: View): Sheet {
        // 弹层里的输入框、开关之间留一点呼吸，不再一块贴一块。
        // 注意不能把控件自己的高度覆盖成 WRAP_CONTENT：Ui.primary 的 54dp、
        // Ui.outline 的 50dp 会被压成一条细线，创建群和发起投票的按钮就是这样变形的。
        val vp = v.layoutParams
        val h = if (vp != null && vp.height > 0) vp.height else ViewGroup.LayoutParams.WRAP_CONTENT
        val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, h)
        if (body.childCount > 0) lp.topMargin = Ui.dp(act, 7f)
        body.addView(v, lp)
        return this
    }

    /**
     * 长表单的固定底部按钮：按钮不跟着内容滚走，也不会被挤成细线。
     * 传 primary 按钮和可选的取消文案，两个按钮并排，各占一半。
     */
    fun footer(primary: View, cancelLabel: String? = null): Sheet {
        // 底部按钮是固定层，内容最后一段要能滚到它上面，不能被按钮盖住。
        val spacer = View(act)
        body.addView(
            spacer,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(act, 64f))
        )
        val row = Ui.row(act)
        row.gravity = Gravity.CENTER_VERTICAL
        row.setPadding(Ui.dp(act, 18f), Ui.dp(act, 8f), Ui.dp(act, 18f), 0)
        val ph = primary.layoutParams?.height?.takeIf { it > 0 } ?: ViewGroup.LayoutParams.WRAP_CONTENT
        val plp = LinearLayout.LayoutParams(0, ph, 1f)
        row.addView(primary, plp)
        if (cancelLabel != null) {
            val cancel = Ui.outline(act, cancelLabel) { dismiss() }
            val ch = cancel.layoutParams?.height?.takeIf { it > 0 } ?: Ui.dp(act, 50f)
            val clp = LinearLayout.LayoutParams(0, ch, 1f)
            clp.leftMargin = Ui.dp(act, 10f)
            row.addView(cancel, clp)
        }
        panel.addView(
            row,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        )
        return this
    }

    fun group(t: String): Sheet {
        val v = Ui.label(act, t)
        v.setPadding(Ui.dp(act, 20f), Ui.dp(act, 12f), Ui.dp(act, 20f), Ui.dp(act, 6f))
        body.addView(v)
        return this
    }

    fun item(g: Glyph?, label: String, color: Int, action: Runnable?): Sheet {
        val row = Ui.row(act)
        row.setPadding(Ui.dp(act, 20f), Ui.dp(act, 13f), Ui.dp(act, 20f), Ui.dp(act, 13f))
        if (g != null) {
            row.addView(Ui.icon(act, g, color, 20f))
            val gap = View(act)
            gap.layoutParams = LinearLayout.LayoutParams(Ui.dp(act, 14f), 1)
            row.addView(gap)
        }
        row.addView(
            Ui.title(act, label, 14.5f, color),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        )
        Ui.tap(row, Runnable {
            dismiss()
            if (action != null) Ui.guard(act, action)
        })
        body.addView(row)
        return this
    }

    fun item(label: String, action: Runnable?): Sheet = item(null, label, Theme.INK, action)
    /** 和 item 一样，但点击后不自动关闭；由调用方在校验通过后自己 dismiss。 */
    fun itemKeepOpen(g: Glyph?, label: String, color: Int, action: Runnable?): Sheet {
        val row = Ui.row(act)
        row.setPadding(Ui.dp(act, 20f), Ui.dp(act, 13f), Ui.dp(act, 20f), Ui.dp(act, 13f))
        if (g != null) {
            row.addView(Ui.icon(act, g, color, 20f))
            val gap = View(act)
            gap.layoutParams = LinearLayout.LayoutParams(Ui.dp(act, 14f), 1)
            row.addView(gap)
        }
        row.addView(
            Ui.title(act, label, 14.5f, color),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        )
        Ui.tap(row, Runnable { if (action != null) Ui.guard(act, action) })
        body.addView(row)
        return this
    }


    fun danger(g: Glyph?, label: String, action: Runnable?): Sheet =
        item(g, label, Theme.DANGER, action)

    fun cancelRow(): Sheet {
        val gap = View(act)
        gap.setBackgroundColor(Theme.alpha(Theme.LINE, 0.8f))
        val glp = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            maxOf(1, Ui.dp(act, 0.7f))
        )
        glp.topMargin = Ui.dp(act, 8f)
        body.addView(gap, glp)
        val t = Ui.title(act, "取消", 14.5f, Theme.SUB)
        t.gravity = Gravity.CENTER
        t.setPadding(0, Ui.dp(act, 16f), 0, Ui.dp(act, 12f))
        Ui.tap(t, Runnable { dismiss() })
        body.addView(t)
        return this
    }

    fun show() {
        val root = act.findViewById<ViewGroup>(android.R.id.content) ?: return
        if (act.isFinishing) return
        root.addView(layer)
        val stack = OPEN.getOrPut(act) { ArrayList() }
        if (!stack.contains(this)) stack.add(this)
        layer.alpha = 0f
        panel.translationY = Ui.dp(act, 48f).toFloat()
        layer.animate().alpha(1f).setDuration(180).start()
        panel.animate().translationY(0f).setDuration(220)
            .setInterpolator(DecelerateInterpolator()).start()
    }

    fun dismiss() {
        if (closed) return
        closed = true
        val stack = OPEN[act]
        if (stack != null) {
            stack.remove(this)
            if (stack.isEmpty()) OPEN.remove(act)
        }
        val parent = layer.parent as? ViewGroup ?: return
        panel.animate().translationY(Ui.dp(act, 40f).toFloat()).setDuration(150).start()
        layer.animate().alpha(0f).setDuration(160).withEndAction {
            (layer.parent as? ViewGroup)?.removeView(layer)
        }.start()
    }

    companion object {
        private val OPEN = WeakHashMap<Activity, ArrayList<Sheet>>()

        /** 开始编辑一个弹层（还没显示） */
        @JvmStatic
        fun of(a: Activity): Sheet = Sheet(a)

        /** 返回键先关弹层；返回 true 表示这次返回被弹层吃掉了 */
        @JvmStatic
        fun closeTop(a: Activity): Boolean {
            val stack = OPEN[a] ?: return false
            while (stack.isNotEmpty()) {
                val s = stack.removeAt(stack.size - 1)
                if (!s.closed) {
                    s.dismiss()
                    if (stack.isEmpty()) OPEN.remove(a)
                    return true
                }
            }
            OPEN.remove(a)
            return false
        }
    }
}
