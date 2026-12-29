package com.luogen.weavechat.ui4

import android.content.Context
import android.view.Gravity
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView

/** 悬浮控制台：一整块贴纸浮在页面底部，选中的格子直接反白成墨块。 */
class Tabs(c: Context) : LinearLayout(c) {

    fun interface OnPick {
        fun onPick(index: Int)
    }

    private val labels = arrayOf("消息", "发现", "我")
    private val icons = arrayOf(Glyph.INBOX, Glyph.SEARCH, Glyph.USERS)
    private val cells = arrayOfNulls<LinearLayout>(3)
    private val iconViews = arrayOfNulls<IconView>(3)
    private val texts = arrayOfNulls<TextView>(3)
    private var index = 0

    @JvmField
    var onPick: OnPick? = null

    init {
        orientation = HORIZONTAL
        background = Theme.panel(c, Theme.SURF, Theme.LINE, 20f, 1.6f, 4f)
        setPadding(Ui.dp(c, 6f), Ui.dp(c, 6f), Ui.dp(c, 6f), Ui.dp(c, 6f))
        for (i in 0..2) {
            val idx = i
            val cell = LinearLayout(c)
            cell.orientation = VERTICAL
            cell.gravity = Gravity.CENTER
            cell.setPadding(Ui.dp(c, 6f), Ui.dp(c, 7f), Ui.dp(c, 6f), Ui.dp(c, 6f))

            val iv = IconView(c)
            iv.glyph(icons[i]).stroke(2f)
            cell.addView(iv, LinearLayout.LayoutParams(Ui.dp(c, 20f), Ui.dp(c, 20f)))

            val t = Ui.title(c, labels[i], 10f, Theme.SUB)
            t.gravity = Gravity.CENTER
            t.isSingleLine = true
            val tlp = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            tlp.topMargin = Ui.dp(c, 3f)
            cell.addView(t, tlp)

            cell.setOnClickListener { select(idx, true) }
            cells[i] = cell
            iconViews[i] = iv
            texts[i] = t
            val lp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            lp.setMargins(Ui.dp(c, 2f), 0, Ui.dp(c, 2f), 0)
            addView(cell, lp)
        }
        select(0, false)
    }

    fun select(i: Int) {
        select(i, false)
    }

    private fun select(i: Int, notify: Boolean) {
        index = i
        for (k in 0..2) {
            val on = k == i
            cells[k]!!.background = if (on) {
                Theme.panel(context, Theme.INK, Theme.INK, 14f, 1.4f, 0f)
            } else {
                null
            }
            iconViews[k]!!.color(if (on) Theme.BG else Theme.SUB)
            texts[k]!!.setTextColor(if (on) Theme.BG else Theme.SUB)
            texts[k]!!.typeface = if (on) Theme.BLACK else Ui.MED
        }
        if (notify) onPick?.onPick(i)
    }

    fun index(): Int = index
}
