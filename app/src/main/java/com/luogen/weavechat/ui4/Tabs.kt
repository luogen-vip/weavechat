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
        when (Theme.tabStyle) {
            0 -> {
                background = Theme.panel(c, Theme.SURF, Theme.LINE, 20f, 1.6f, 4f)
                setPadding(Ui.dp(c, 6f), Ui.dp(c, 6f), Ui.dp(c, 6f), Ui.dp(c, 6f))
            }
            1 -> {
                background = Theme.panel(c, Theme.SURF, Theme.LINE_SOFT, 26f, 1f, 1.4f)
                setPadding(Ui.dp(c, 7f), Ui.dp(c, 7f), Ui.dp(c, 7f), Ui.dp(c, 7f))
            }
            2 -> {
                background = Theme.panel(c, Theme.SURF, Theme.SURF, 40f, 1f, 3f)
                setPadding(Ui.dp(c, 8f), Ui.dp(c, 8f), Ui.dp(c, 8f), Ui.dp(c, 8f))
            }
            4 -> {
                background = Theme.panel(c, Theme.SURF, Theme.LINE_SOFT, 14f, 1.4f, 1f)
                setPadding(Ui.dp(c, 5f), Ui.dp(c, 5f), Ui.dp(c, 5f), Ui.dp(c, 5f))
            }
            5 -> {
                background = Theme.panel(c, Theme.alpha(Theme.SURF, 0.78f), Theme.ACCENT, 30f, 1f, 0f)
                setPadding(Ui.dp(c, 8f), Ui.dp(c, 8f), Ui.dp(c, 8f), Ui.dp(c, 8f))
            }
            6 -> {
                background = Theme.panel(c, Theme.SURF, Theme.LINE, 2f, 1.8f, 0f)
                setPadding(Ui.dp(c, 3f), Ui.dp(c, 3f), Ui.dp(c, 3f), Ui.dp(c, 3f))
            }
            7 -> {
                background = Theme.panel(c, Theme.SURF, Theme.SURF2, 44f, 2f, 0f)
                setPadding(Ui.dp(c, 8f), Ui.dp(c, 8f), Ui.dp(c, 8f), Ui.dp(c, 8f))
            }
            else -> {
                background = Theme.panel(c, Theme.SURF, Theme.LINE, 2f, 2f, 0f)
                setPadding(0, 0, 0, 0)
            }
        }
        for (i in 0..2) {
            val idx = i
            val cell = LinearLayout(c)
            cell.orientation = VERTICAL
            cell.gravity = Gravity.CENTER
            cell.setPadding(
                Ui.dp(c, if (Theme.tabStyle == 3) 8f else 6f),
                Ui.dp(c, if (Theme.tabStyle == 2) 9f else 7f),
                Ui.dp(c, if (Theme.tabStyle == 3) 8f else 6f),
                Ui.dp(c, if (Theme.tabStyle == 2) 9f else 6f)
            )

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
            val fg: Int
            cells[k]!!.background = if (on) {
                when (Theme.tabStyle) {
                    1 -> {
                        fg = Theme.ACCENT
                        Theme.panel(context, Theme.ACCENT_SOFT, Theme.ACCENT, 18f, 1.2f, 0f)
                    }
                    2 -> {
                        fg = Theme.ON_ACCENT
                        Theme.panel(context, Theme.ACCENT, Theme.ACCENT, 30f, 1f, 0f)
                    }
                    3 -> {
                        fg = Theme.INK
                        Theme.panel(context, Theme.SURF2, Theme.INK, 0f, 0f, 0f)
                    }
                    4 -> {
                        fg = Theme.ACCENT
                        Theme.panel(context, Theme.ACCENT_SOFT, Theme.ACCENT, 12f, 1.1f, 0f)
                    }
                    5 -> {
                        fg = Theme.ON_ACCENT
                        Theme.panel(context, Theme.ACCENT, Theme.ACCENT, 26f, 1f, 0f)
                    }
                    6 -> {
                        fg = Theme.ACCENT
                        Theme.panel(context, Theme.SURF2, Theme.ACCENT, 0f, 0f, 0f)
                    }
                    7 -> {
                        fg = Theme.ON_POP
                        Theme.panel(context, Theme.POP, Theme.POP, 40f, 1.4f, 0f)
                    }
                    else -> {
                        fg = Theme.BG
                        Theme.panel(context, Theme.INK, Theme.INK, 14f, 1.4f, 0f)
                    }
                }
            } else {
                fg = Theme.SUB
                null
            }
            iconViews[k]!!.color(fg)
            texts[k]!!.setTextColor(fg)
            texts[k]!!.typeface = if (on) {
                if (Theme.tabStyle == 0) Theme.BLACK else Theme.titleFace
            } else {
                Ui.MED
            }
            texts[k]!!.letterSpacing = when (Theme.tabStyle) {
                3, 6 -> 0.08f
                5 -> 0.04f
                else -> 0f
            }
        }
        if (notify) onPick?.onPick(i)
    }

    fun index(): Int = index
}
