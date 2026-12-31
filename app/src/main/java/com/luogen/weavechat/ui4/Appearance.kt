package com.luogen.weavechat.ui4

import android.app.Activity
import android.content.Context
import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.luogen.weavechat.core.ChatPrefs

/**
 * 外观选择：八套界面风格和二十七种真实气泡。
 *
 * 预览不是文字列表，也不是画一张示意图：界面预览用对应皮肤实际创建 Ui 控件，
 * 气泡预览用 Ui.BubbleBg 实际绘制，用户看到的就是切换后的样子。
 */
object Appearance {

    // ---------------- 界面风格 ----------------

    fun skinSection(ctx: Context, current: Skin, onPick: (Skin) -> Unit): View {
        val box = Ui.col(ctx)
        box.addView(Ui.title(ctx, "界面风格", 15f, Theme.INK))
        val sub = Ui.text(ctx, "八套完整界面：配色、圆角、字体、导航、头像形状和默认气泡都会一起变。点击立即生效。", 11f, Theme.SUB)
        sub.setLineSpacing(Ui.dp(ctx, 3f).toFloat(), 1f)
        sub.setPadding(0, Ui.dp(ctx, 4f), 0, Ui.dp(ctx, 10f))
        box.addView(sub)

        for (pair in Skin.values().toList().chunked(2)) {
            val row = Ui.row(ctx)
            row.gravity = Gravity.TOP
            box.addView(row, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ))
            for (s in pair) {
                val card = skinCard(ctx, s, s == current) { onPick(s) }
                val lp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                lp.leftMargin = if (s == pair.first()) 0 else Ui.dp(ctx, 5f)
                lp.rightMargin = if (s == pair.last()) 0 else Ui.dp(ctx, 5f)
                lp.bottomMargin = Ui.dp(ctx, 8f)
                row.addView(card, lp)
            }
        }
        return box
    }

    private fun skinCard(ctx: Context, s: Skin, selected: Boolean, click: () -> Unit): View {
        val card = Ui.col(ctx)
        card.tag = s.key
        card.setPadding(Ui.dp(ctx, 5f), Ui.dp(ctx, 5f), Ui.dp(ctx, 5f), Ui.dp(ctx, 7f))
        card.background = Theme.panel(
            ctx,
            if (selected) Theme.ACCENT_SOFT else Theme.SURF,
            if (selected) Theme.ACCENT else Theme.LINE_SOFT,
            12f, if (selected) 1.8f else 1f, if (selected) 0f else 1.2f
        )
        val preview = Theme.withSkin(s) { skinPreview(ctx, s) }
        card.addView(preview, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(ctx, 112f)))
        val nameRow = Ui.row(ctx)
        nameRow.setPadding(Ui.dp(ctx, 3f), Ui.dp(ctx, 7f), Ui.dp(ctx, 3f), 0)
        card.addView(nameRow)
        val name = Ui.title(ctx, s.label, 13f, if (selected) Theme.ACCENT else Theme.INK)
        nameRow.addView(name, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        if (selected) {
            val dot = Ui.title(ctx, "当前", 9f, Theme.ON_ACCENT)
            dot.gravity = Gravity.CENTER
            dot.background = Theme.panel(ctx, Theme.ACCENT, Theme.ACCENT, 5f, 1.2f, 0f)
            dot.setPadding(Ui.dp(ctx, 6f), Ui.dp(ctx, 2f), Ui.dp(ctx, 6f), Ui.dp(ctx, 2f))
            nameRow.addView(dot)
        }
        val tag = Ui.text(ctx, s.tagline, 9.5f, Theme.SUB)
        tag.setPadding(Ui.dp(ctx, 3f), Ui.dp(ctx, 3f), Ui.dp(ctx, 3f), 0)
        tag.maxLines = 1
        tag.ellipsize = android.text.TextUtils.TruncateAt.END
        card.addView(tag)
        Ui.tap(card) { click() }
        return card
    }

    /** 用对应皮肤实际创建一套迷你聊天界面，而不是画一张色卡。 */
    private fun skinPreview(ctx: Context, s: Skin): View {
        val frame = FrameLayout(ctx)
        frame.background = Theme.canvas()
        frame.clipToOutline = true
        val page = Ui.col(ctx)
        page.setPadding(Ui.dp(ctx, 7f), Ui.dp(ctx, 7f), Ui.dp(ctx, 7f), Ui.dp(ctx, 7f))
        frame.addView(page, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        val top = Ui.row(ctx)
        val mark = Mark(ctx)
        top.addView(mark, LinearLayout.LayoutParams(Ui.dp(ctx, 17f), Ui.dp(ctx, 17f)))
        val who = Ui.col(ctx)
        val wlp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        wlp.leftMargin = Ui.dp(ctx, 5f)
        top.addView(who, wlp)
        val n = Ui.title(ctx, "织语", 9.5f, Theme.INK)
        who.addView(n)
        who.addView(Ui.mono(ctx, s.label, 6.5f, Theme.SUB))
        val online = Ui.text(ctx, "●", 7f, Theme.ACCENT)
        top.addView(online)
        page.addView(top)
        page.addView(Ui.spacer(ctx, 6f))

        val inB = bubbleMini(ctx, "今晚见？", false, Theme.defaultBubble())
        val ilp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        ilp.gravity = Gravity.START
        page.addView(inB, ilp)
        page.addView(Ui.spacer(ctx, 4f))
        val outB = bubbleMini(ctx, "好，老地方", true, Theme.defaultBubble())
        val olp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        olp.gravity = Gravity.END
        page.addView(outB, olp)

        val bottom = Ui.row(ctx)
        val input = Ui.text(ctx, "说点什么…", 7.5f, Theme.SUB)
        input.setPadding(Ui.dp(ctx, 7f), Ui.dp(ctx, 4f), Ui.dp(ctx, 7f), Ui.dp(ctx, 4f))
        input.background = Theme.panel(ctx, Theme.SURF, Theme.LINE, 22f, 1f, 0f)
        val ib = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        ib.topMargin = Ui.dp(ctx, 5f)
        bottom.addView(input, ib)
        val send = Ui.text(ctx, "↑", 8.5f, Theme.ON_ACCENT)
        send.gravity = Gravity.CENTER
        send.background = Theme.panel(ctx, Theme.ACCENT, Theme.ACCENT, 22f, 1f, 0f)
        val sl = LinearLayout.LayoutParams(Ui.dp(ctx, 23f), Ui.dp(ctx, 23f))
        sl.leftMargin = Ui.dp(ctx, 4f)
        sl.topMargin = Ui.dp(ctx, 5f)
        bottom.addView(send, sl)
        page.addView(bottom)
        return frame
    }

    // ---------------- 气泡 ----------------

    fun bubbleSummary(prefs: ChatPrefs, accountId: String, peerId: String?): String {
        if (peerId != null) {
            val per = prefs.bubble(accountId, peerId)
            if (per == ChatPrefs.BUBBLE_FOLLOW) return "跟随界面 · " + Theme.defaultBubble().label
            if (per.isNotEmpty()) return Theme.bubbleFor(per).label + " · 仅这个聊天"
        }
        val all = prefs.globalBubble()
        if (all.isNotEmpty()) return Theme.bubbleFor(all).label + " · 全部聊天"
        return "跟随界面 · " + Theme.defaultBubble().label
    }

    fun effectiveBubble(prefs: ChatPrefs, accountId: String, peerId: String): BubbleStyle =
        Theme.bubbleFor(prefs.effectiveBubble(accountId, peerId))

    fun showBubblePicker(
        act: Activity,
        prefs: ChatPrefs,
        accountId: String,
        peerId: String?,
        onApplied: Runnable
    ) {
        val inChat = peerId != null
        // 从聊天里点进来默认只改这个聊天，避免手滑把全部会话都改掉；“全部聊天”明确点选。
        var scope = if (inChat) 0 else 1
        var refreshCards: () -> Unit = {}
        val s = Sheet.of(act).title("聊天气泡")
        s.note(
            if (inChat) "点一下立即生效。可以只改这个聊天，也可以全部聊天一起改；每套界面还有自己的默认气泡。选具体样式后不会随界面改变，选“跟随界面”才会跟着界面走。\n普通消息、图片、语音和文件会跟随；表情贴纸独立显示，不再套一层气泡，避免把完整图案压成缩略图。投票、名片、通话记录这类独立卡片保留自己的卡片边框。"
            else "点一下立即生效，作用于全部聊天。选具体样式后不会随界面改变；选“跟随界面”会跟着每套界面自己的默认气泡走。\n普通消息、图片、语音和文件会跟随；表情贴纸独立显示，不再套一层气泡。投票、名片、通话记录这类独立卡片保留自己的卡片边框。"
        )

        val seg = if (inChat) {
            Ui.Seg(act, "仅这个聊天", "全部聊天")
            .also {
                it.select(scope)
                it.onPick = Runnable { scope = it.index(); refreshCards() }
            }
        } else null
        if (seg != null) {
            s.custom(seg)
            seg.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(act, 36f))
        }

        val cards = ArrayList<BubbleCard>()
        val grid = Ui.col(act)
        for (chunk in choices().chunked(2)) {
            val row = Ui.row(act)
            row.gravity = Gravity.TOP
            grid.addView(row, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ))
            for (choice in chunk) {
                val card = BubbleCard(act, choice, scope, prefs, accountId, peerId) {
                    val kept = applyChoice(prefs, accountId, peerId, scope, choice.key)
                    onApplied.run()
                    refreshCards()
                    Ui.notice(
                        act,
                        when {
                            choice.key.isEmpty() && scope != 0 -> "已全部恢复跟随界面，单独设置已清除"
                            choice.key.isEmpty() -> "已恢复跟随界面"
                            scope != 0 && kept > 0 -> "已设为全部聊天；还有 $kept 个聊天保留单独样式"
                            else -> "气泡已切换为「${choice.style.label}」"
                        }
                    )
                }
                val lp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                lp.leftMargin = if (choice == chunk.first()) 0 else Ui.dp(act, 4f)
                lp.rightMargin = if (choice == chunk.last()) 0 else Ui.dp(act, 4f)
                lp.bottomMargin = Ui.dp(act, 7f)
                row.addView(card, lp)
                cards.add(card)
            }
        }
        s.custom(grid)
        refreshCards = {
            cards.forEach { it.sync(scope, prefs, accountId, peerId) }
        }
        refreshCards()
        s.cancelRow().show()
    }

    private class Choice(val key: String, val style: BubbleStyle, val follow: Boolean)

    private fun choices(): List<Choice> {
        val out = ArrayList<Choice>()
        out.add(Choice("", Theme.defaultBubble(), true))
        for (b in BubbleStyle.values()) out.add(Choice(b.key, b, false))
        return out
    }

    /** 返回“全部聊天”里被保留的单聊覆盖数量；只在全部设置时用到。 */
    private fun applyChoice(
        prefs: ChatPrefs, accountId: String, peerId: String?, scope: Int, key: String
    ): Int {
        if (scope == 0 && peerId != null) {
            if (key.isEmpty()) {
                // 如果设置了“全部聊天”气泡，单聊里的“跟随界面”要明确压过它，
                // 否则用户会看到“已恢复跟随界面”但聊天里仍是全局气泡。
                if (prefs.globalBubble().isNotEmpty()) {
                    prefs.setBubble(accountId, peerId, ChatPrefs.BUBBLE_FOLLOW)
                } else {
                    prefs.clearBubble(accountId, peerId)
                }
            } else {
                prefs.setBubble(accountId, peerId, key)
            }
        } else {
            if (key.isEmpty()) {
                prefs.clearAllBubbles(accountId)
            } else {
                // 不再静默清掉单聊设置：全局样式只作用于没有单独设置的会话，
                // 有覆盖的会话继续用自己的样式，并在提示里告诉用户还有几个。
                val kept = prefs.bubbleOverrideCount(accountId)
                prefs.setGlobalBubble(key)
                return kept
            }
        }
        return 0
    }

    private class BubbleCard(
        c: Context,
        private val choice: Choice,
        private var scope: Int,
        private val prefs: ChatPrefs,
        private val accountId: String,
        private val peerId: String?,
        click: () -> Unit
    ) : LinearLayout(c) {

        private val body: LinearLayout
        private val mark: TextView

        init {
            orientation = VERTICAL
            tag = if (choice.follow) "follow" else choice.key
            setPadding(Ui.dp(c, 5f), Ui.dp(c, 5f), Ui.dp(c, 5f), Ui.dp(c, 6f))
            val style = if (choice.follow) Theme.defaultBubble() else choice.style
            body = Ui.col(c)
            body.setPadding(Ui.dp(c, 5f), Ui.dp(c, 4f), Ui.dp(c, 5f), Ui.dp(c, 4f))
            body.background = Theme.round(Theme.BG, c, 9f)
            addView(body, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(c, 54f)))
            val row = Ui.row(c)
            row.background = Theme.canvas()
            body.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            val left = FrameLayout(c)
            left.addView(bubbleMini(c, "在吗", false, style), FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.START or Gravity.TOP))
            row.addView(left, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
            val right = FrameLayout(c)
            right.addView(bubbleMini(c, "在，刚看到", true, style), FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.END or Gravity.BOTTOM))
            row.addView(right, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))

            val nameRow = Ui.row(c)
            nameRow.setPadding(Ui.dp(c, 2f), Ui.dp(c, 6f), Ui.dp(c, 2f), 0)
            addView(nameRow)
            val name = Ui.title(c, if (choice.follow) "跟随界面" else style.label, 12f, Theme.INK)
            nameRow.addView(name, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            mark = Ui.title(c, "", 8.5f, Theme.ON_ACCENT)
            mark.gravity = Gravity.CENTER
            mark.background = Theme.panel(c, Theme.ACCENT, Theme.ACCENT, 4f, 1f, 0f)
            mark.setPadding(Ui.dp(c, 4f), Ui.dp(c, 1f), Ui.dp(c, 4f), Ui.dp(c, 1f))
            nameRow.addView(mark)
            val tag = Ui.text(
                c,
                if (choice.follow) "随界面自动换" else style.tagline,
                8.5f, Theme.SUB
            )
            tag.setPadding(Ui.dp(c, 2f), Ui.dp(c, 2f), 0, 0)
            tag.maxLines = 1
            tag.ellipsize = android.text.TextUtils.TruncateAt.END
            addView(tag)
            Ui.tap(this, Runnable { click() })
            sync(scope, prefs, accountId, peerId)
        }

        fun sync(scope: Int, prefs: ChatPrefs, accountId: String, peerId: String?) {
            this.scope = scope
            val key = if (scope == 0 && peerId != null) prefs.bubble(accountId, peerId)
            else prefs.globalBubble()
            val selected = if (choice.key.isEmpty()) {
                key.isEmpty() || key == ChatPrefs.BUBBLE_FOLLOW
            } else {
                key == choice.key
            }
            background = Theme.panel(
                context,
                if (selected) Theme.ACCENT_SOFT else Theme.SURF,
                if (selected) Theme.ACCENT else Theme.LINE_SOFT,
                10f, if (selected) 2f else 1f, if (selected) 0f else 1.2f
            )
            mark.visibility = if (selected) View.VISIBLE else View.GONE
            mark.text = "已选"
        }
    }

    /** 真实气泡控件，直接使用 Ui.BubbleBg 和当前皮肤的文字颜色。 */
    private fun bubbleMini(c: Context, text: String, out: Boolean, style: BubbleStyle): TextView {
        val padH = Ui.dp(c, if (style == BubbleStyle.PILL) 9f else 7f)
        val padV = Ui.dp(c, if (style == BubbleStyle.PILL) 3f else 4f)
        val t = Ui.text(c, text, 8.5f, style.textColor(out))
        t.maxLines = 1
        t.ellipsize = android.text.TextUtils.TruncateAt.END
        t.setPadding(padH, padV, padH, padV + Ui.dp(c, 1f))
        t.background = Ui.BubbleBg(c, out, style)
        return t
    }
}
