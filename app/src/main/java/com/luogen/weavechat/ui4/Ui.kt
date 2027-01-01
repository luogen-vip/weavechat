package com.luogen.weavechat.ui4

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.text.InputType
import android.text.Spannable
import android.text.Spanned
import android.text.TextPaint
import android.text.TextUtils
import android.text.method.LinkMovementMethod
import android.text.style.ClickableSpan
import android.text.style.URLSpan
import android.text.util.Linkify
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import java.lang.ref.WeakReference
import java.util.regex.Pattern

/**
 * ui4 构件工厂：硬边框、实心投影、方块头像、荧光强调。
 * 所有控件自绘，不套任何系统控件外观。
 */
object Ui {

    val MED: Typeface get() = Theme.BOLD
    val REG: Typeface get() = Theme.bodyFace

    /**
     * 长按气泡弹出菜单时，手指抬起仍会触发 ClickableSpan.onClick。
     * 记录一个短期抑制窗口：长按菜单里的“回复/撤回/删除”只出菜单，不再同时打开链接。
     */
    @JvmField @Volatile var linkSuppressedUntil: Long = 0L

    @JvmStatic
    fun suppressLinks(ms: Long = 1500L) {
        linkSuppressedUntil = System.currentTimeMillis() + ms
    }

    @JvmStatic
    fun dp(c: Context, v: Float): Int = Theme.dp(c, v)

    /**
     * 链接识别用 IANA 全量 TLD 清单，不再手写十几个后缀。
     * 之前只认 com/org/cn 等，.ai/.gg/.so/.sh/.ly 这类真实域名全都不会高亮。
     */
    @Volatile private var LINK_PATTERN: Pattern? = null
    @Volatile private var LINK_TLDS = 0

    private fun linkPattern(ctx: Context): Pattern {
        LINK_PATTERN?.let { return it }
        synchronized(this) {
            LINK_PATTERN?.let { return it }
            val tlds = try {
                ctx.assets.open("tlds.txt").bufferedReader().useLines { lines ->
                    lines.map { it.trim().lowercase() }
                        .filter { it.isNotEmpty() && !it.startsWith("#") }
                        .filter { it.matches(Regex("[a-z0-9-]+")) }
                        .sortedByDescending { it.length }
                        .toList()
                }
            } catch (_: Exception) { emptyList() }
            LINK_TLDS = tlds.size
            val alt = if (tlds.isEmpty()) "com|org|net|cn|io|me|dev|app|ai|co" else tlds.joinToString("|")
            val p = Pattern.compile(
                "(?i)(?:(?:https?://|www\\.)[^\\s<>\"']+|" +
                    "(?<![\\w@.-])(?:[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\\.)+(?:" + alt + ")(?![\\w-])" +
                    "(?:/[^\\s<>\"']*)?)"
            )
            LINK_PATTERN = p
            return p
        }
    }

    private fun trimLinkEnd(sp: CharSequence, start: Int, endIn: Int): Int {
        var end = endIn
        val plain = ".,;:!?，。；：！？、"
        while (end > start && plain.indexOf(sp[end - 1]) >= 0) end--
        // 只去掉不配对的右括号；维基百科那种成对括号要保留。
        while (end > start) {
            val ch = sp[end - 1]
            if (ch == ')' || ch == ']' || ch == '}' || ch == '）' || ch == '】') {
                val open = when (ch) { ')' -> '('; ']' -> '['; '}' -> '{'; '）' -> '（'; else -> '【' }
                var balance = 0
                for (i in start until end) {
                    if (sp[i] == open) balance++
                    if (sp[i] == ch) balance--
                }
                if (balance < 0) { end--; continue }
            }
            break
        }
        return end
    }

    /**
     * 取出一段文字里的链接，供“复制链接”使用。
     * 和气泡高亮共用同一套 TLD 规则，避免出现“有蓝色高亮但复制不到链接”。
     */
    fun findLinks(ctx: Context, text: CharSequence?): List<String> {
        if (text.isNullOrEmpty()) return emptyList()
        val out = ArrayList<String>()
        val matcher = linkPattern(ctx).matcher(text)
        while (matcher.find()) {
            val a = matcher.start()
            val b = trimLinkEnd(text, a, matcher.end())
            if (b <= a) continue
            val raw = text.subSequence(a, b).toString()
            if (!raw.contains("://") && !raw.contains("/") && !raw.startsWith("www.", true)) {
                val ext = raw.substringAfterLast('.', "").lowercase()
                if (ext in setOf(
                        "zip", "apk", "jpg", "jpeg", "png", "gif", "webp", "pdf",
                        "docx", "xlsx", "pptx", "mp3", "mp4", "txt", "heic", "mov"
                    )
                ) continue
            }
            val url = if (raw.startsWith("www.", true)) "https://$raw" else raw
            if (!out.contains(url)) out.add(url)
        }
        return out
    }

    private fun addWebSpan(sp: Spannable, start: Int, end: Int, rawUrl: String, ctx: Context) {
        if (start >= end) return
        // 邮箱已经由 Linkify 处理，别在邮箱域名上再叠一层链接。
        val existing = sp.getSpans(start, end, URLSpan::class.java)
        for (e in existing) {
            val a = sp.getSpanStart(e)
            val b = sp.getSpanEnd(e)
            if (a < end && b > start) return
        }
        val url = if (rawUrl.startsWith("http://", true) || rawUrl.startsWith("https://", true)) {
            rawUrl
        } else "https://" + rawUrl
        sp.setSpan(object : ClickableSpan() {
            override fun onClick(widget: View) {
                if (System.currentTimeMillis() < linkSuppressedUntil) return
                try {
                    val i = Intent(ctx, WebActivity::class.java)
                    i.putExtra("url", url)
                    ctx.startActivity(i)
                } catch (_: Exception) {
                }
            }

            override fun updateDrawState(ds: TextPaint) {
                ds.color = Theme.ACCENT
                ds.isUnderlineText = true
            }
        }, start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    }

    /** 把任意 http/https/裸域名变成高亮链接，点击走内置 WebActivity，而不是跳出 App。 */
    @JvmStatic
    fun linkify(tv: TextView, ctx: Context) {
        // TextView.setText(String) 的 getText() 是 String，不是 Spannable；
        // 之前这里直接 return，导致所有链接都只是普通文字。
        val raw = tv.text ?: return
        if (raw.isEmpty()) return
        val sp: Spannable = if (raw is Spannable) raw else android.text.SpannableStringBuilder(raw)
        // 先把 span 全部加完再写回 TextView：部分 ROM/Robolectric 会在 setText 时复制一份
        // Spannable，提前写回会让后加的链接 span 留在旧对象上，界面看不到高亮。
        Linkify.addLinks(sp, Linkify.EMAIL_ADDRESSES)
        val matcher = linkPattern(ctx).matcher(sp)
        val hits = ArrayList<IntArray>()
        while (matcher.find()) {
            val a = matcher.start()
            val b = trimLinkEnd(sp, a, matcher.end())
            if (b <= a) continue
            val text = sp.subSequence(a, b).toString()
            // “报告.zip / 照片.jpg”更像文件名，不强行当域名；带路径的仍按链接处理。
            if (!text.contains("://") && !text.contains("/") && !text.startsWith("www.", true)) {
                val ext = text.substringAfterLast('.', "").lowercase()
                if (ext in setOf("zip", "apk", "jpg", "jpeg", "png", "gif", "webp", "pdf", "docx", "xlsx", "pptx", "mp3", "mp4", "txt", "heic", "mov")) continue
            }
            hits.add(intArrayOf(a, b))
        }
        for (h in hits) addWebSpan(sp, h[0], h[1], sp.subSequence(h[0], h[1]).toString(), ctx)
        if (raw !is Spannable) tv.text = sp
        tv.movementMethod = LinkMovementMethod.getInstance()
        tv.highlightColor = Color.TRANSPARENT
    }

    /** 让内容避开状态栏、导航栏与刘海 */
    @JvmStatic
    fun insets(root: View) {
        root.setOnApplyWindowInsetsListener { v, ins ->
            val top = ins.systemWindowInsetTop
            val bottom = ins.systemWindowInsetBottom
            v.setPadding(0, top, 0, bottom)
            ins
        }
        root.requestApplyInsets()
    }

    // ---------------- 文字 ----------------

    @JvmStatic
    fun text(c: Context, s: String, sp: Float, color: Int): TextView {
        val t = TextView(c)
        t.text = s
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
        t.setTextColor(color)
        t.typeface = Theme.bodyFace
        t.includeFontPadding = false
        return t
    }

    @JvmStatic
    fun title(c: Context, s: String, sp: Float, color: Int): TextView {
        val t = text(c, s, sp, color)
        t.typeface = Theme.titleFace
        return t
    }

    /** 小节标签：等宽、全大写、加字距，像机器打出来的编号 */
    @JvmStatic
    fun label(c: Context, s: String): TextView {
        val t = text(c, s, 9.5f, Theme.SUB)
        t.typeface = Theme.labelFace
        t.isAllCaps = true
        t.letterSpacing = 0.14f
        return t
    }

    /** 页面大标题：最重的一档字重 */
    @JvmStatic
    fun display(c: Context, s: String): TextView {
        val t = text(c, s, 30f, Theme.INK)
        t.typeface = Theme.displayFace
        t.letterSpacing = when (Theme.skin) {
            Skin.INK -> 0f
            Skin.MINT -> -0.012f
            Skin.SUNSET -> -0.02f
            Skin.PAPER -> -0.035f
            Skin.FOREST -> -0.012f
            Skin.OCEAN -> 0.02f
            Skin.PLUM -> 0.01f
            Skin.CANDY -> -0.025f
        }
        return t
    }

    /** 等宽小字，用于时间、ID、状态 */
    @JvmStatic
    fun mono(c: Context, s: String, sp: Float, color: Int): TextView {
        val t = text(c, s, sp, color)
        t.typeface = Theme.monoFace
        return t
    }

    // ---------------- 容器 ----------------

    @JvmStatic
    fun col(c: Context): LinearLayout {
        val l = LinearLayout(c)
        l.orientation = LinearLayout.VERTICAL
        return l
    }

    @JvmStatic
    fun row(c: Context): LinearLayout {
        val l = LinearLayout(c)
        l.orientation = LinearLayout.HORIZONTAL
        l.gravity = Gravity.CENTER_VERTICAL
        return l
    }

    @JvmStatic
    fun spacer(c: Context, h: Float): View {
        val v = View(c)
        v.layoutParams = LinearLayout.LayoutParams(1, dp(c, h))
        return v
    }

    /** 柔和分隔线（贴在面板内部，不用硬黑） */
    @JvmStatic
    fun hair(c: Context): View = hair(c, 0f)

    @JvmStatic
    fun hair(c: Context, insetDp: Float): View {
        val v = View(c)
        v.setBackgroundColor(Theme.LINE_SOFT)
        val lp = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            maxOf(1, dp(c, 0.8f))
        )
        lp.leftMargin = dp(c, insetDp)
        v.layoutParams = lp
        return v
    }

    /** 贴纸卡片：白底 + 墨线 + 右下实心投影 */
    @JvmStatic
    fun card(c: Context): LinearLayout {
        val l = col(c)
        l.background = Theme.panel(c)
        l.clipToOutline = false
        l.setPadding(dp(c, 16f), dp(c, 14f), dp(c, 16f), dp(c, 14f))
        return l
    }

    // ---------------- 动效 ----------------

    /** 按钮按下去：轻轻缩一下，像真的被按进纸面 */
    @JvmStatic
    fun tap(v: View, onClick: Runnable?) {
        v.setOnTouchListener { view, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> view.animate().scaleX(0.97f).scaleY(0.97f)
                    .setDuration(70).setInterpolator(DecelerateInterpolator()).start()
                MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_UP -> view.animate().scaleX(1f).scaleY(1f)
                    .setDuration(130).setInterpolator(DecelerateInterpolator()).start()
            }
            false
        }
        if (onClick != null) v.setOnClickListener { runSafely(v, onClick) }
    }

    /** 列表行：换成次级底色，不缩放；点击交给系统 OnClickListener，慢一点也不会被当成“长按”丢掉 */
    @JvmStatic
    fun press(v: View, onClick: Runnable?) {
        val origin = v.background
        v.setOnTouchListener { view, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> view.setBackgroundColor(Theme.alpha(Theme.SURF2, 0.75f))
                MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_UP -> view.background = origin
            }
            false
        }
        if (onClick != null) v.setOnClickListener { runSafely(v, onClick) }
    }

    /** 点任何按钮都不许把整个界面带走：出错只弹一句提示并写日志 */
    @JvmStatic
    fun runSafely(v: View, r: Runnable?) {
        if (r == null) return
        try {
            r.run()
        } catch (e: RuntimeException) {
            android.util.Log.e("weavechat", "操作失败", e)
            val a = activityOf(v.context)
            if (a != null && !a.isFinishing) {
                val msg = e.message
                notice(a, "这一步没成功：" + (if (TextUtils.isEmpty(msg)) e.javaClass.simpleName else msg!!))
            }
        }
    }

    @JvmStatic
    fun activityOf(c: Context?): Activity? {
        var cur = c
        while (cur is ContextWrapper) {
            if (cur is Activity) return cur
            cur = cur.baseContext
        }
        return null
    }

    // ---------------- 图标 / 按钮 ----------------

    @JvmStatic
    fun icon(c: Context, g: Glyph, color: Int, sizeDp: Float): IconView {
        val v = IconView(c)
        v.glyph(g).color(color)
        v.layoutParams = LinearLayout.LayoutParams(dp(c, sizeDp), dp(c, sizeDp))
        return v
    }

    @JvmStatic
    fun iconButton(c: Context, g: Glyph, onClick: Runnable?): LinearLayout =
        iconButton(c, g, Theme.INK, onClick)

    @JvmStatic
    fun iconButton(c: Context, g: Glyph, color: Int, onClick: Runnable?): LinearLayout {
        val box = LinearLayout(c)
        box.gravity = Gravity.CENTER
        val ic = IconView(c)
        ic.glyph(g).color(color).stroke(2.2f)
        box.addView(ic, LinearLayout.LayoutParams(dp(c, 21f), dp(c, 21f)))
        box.layoutParams = LinearLayout.LayoutParams(dp(c, 42f), dp(c, 42f))
        tap(box, onClick)
        return box
    }

    /** 实心主按钮：墨边 + 右下实心投影，按下去会缩 */
    @JvmStatic
    fun primary(c: Context, s: String, onClick: Runnable?): TextView {
        val t = title(c, s, 15.5f, Theme.ON_ACCENT)
        t.gravity = Gravity.CENTER
        t.typeface = Theme.BLACK
        t.letterSpacing = 0.04f
        t.background = Theme.panel(c, Theme.ACCENT, Theme.LINE, 13f, 1.5f, 4f)
        t.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(c, 54f))
        tap(t, onClick)
        return t
    }

    /** 次按钮：白底 + 墨线 + 实心投影 */
    @JvmStatic
    fun outline(c: Context, s: String, onClick: Runnable?): TextView {
        val t = title(c, s, 15f, Theme.INK)
        t.gravity = Gravity.CENTER
        t.typeface = Theme.BOLD
        t.background = Theme.panel(c, Theme.SURF, Theme.LINE, 13f, 1.5f, 3f)
        t.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(c, 50f))
        tap(t, onClick)
        return t
    }

    /** 小方块按钮（列表右侧的“私聊 / 加入”） */
    @JvmStatic
    fun pill(c: Context, s: String, filled: Boolean, onClick: Runnable?): TextView {
        val t = title(c, s, 12f, if (filled) Theme.ON_ACCENT else Theme.INK)
        t.typeface = Theme.BOLD
        t.gravity = Gravity.CENTER
        t.letterSpacing = 0.03f
        t.setPadding(dp(c, 13f), 0, dp(c, 13f), 0)
        t.background = if (filled) {
            Theme.panel(c, Theme.ACCENT, Theme.LINE, 9f, 1.4f, 2.5f)
        } else {
            Theme.panel(c, Theme.SURF, Theme.LINE, 9f, 1.4f, 2.5f)
        }
        t.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(c, 32f))
        tap(t, onClick)
        return t
    }

    /** 输入框：整块带墨边的方盒，标签在上，聚焦时边框变主色 */
    class Field internal constructor(ctx: Context, label: String, hintText: String) {
        @JvmField val box: LinearLayout
        @JvmField val edit: EditText
        private val c: Context
        private val hint: String

        init {
            c = ctx
            hint = hintText
            box = col(ctx)
            box.background = Theme.panel(ctx, Theme.SURF, Theme.LINE, 10f, 1.2f, 2f)
            box.setPadding(dp(ctx, 12f), dp(ctx, 9f), dp(ctx, 12f), dp(ctx, 9f))
            val lab = label(ctx, label)
            box.addView(lab)
            edit = EditText(ctx)
            edit.hint = hintText
            edit.setTextColor(Theme.INK)
            edit.setHintTextColor(Theme.alpha(Theme.SUB, 0.75f))
            edit.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f)
            edit.typeface = REG
            edit.background = null
            edit.setPadding(0, dp(ctx, 6f), 0, dp(ctx, 4f))
            edit.isSingleLine = true
            edit.inputType = InputType.TYPE_CLASS_TEXT
            box.addView(edit)
            edit.setOnFocusChangeListener { _, has ->
                box.background = Theme.panel(
                    ctx, Theme.SURF, if (has) Theme.ACCENT else Theme.LINE,
                    10f, if (has) 1.6f else 1.2f, 2f
                )
            }
        }

        fun value(): String = edit.text.toString().trim()

        fun setText(s: String) {
            edit.setText(s)
        }

        fun error() {
            box.background = Theme.panel(c, Theme.SURF, Theme.DANGER, 12f, 2f, 3f)
        }

        fun normal() {
            val f = edit.hasFocus()
            box.background = Theme.panel(
                c, Theme.SURF, if (f) Theme.ACCENT else Theme.LINE, 12f,
                if (f) 2f else 1.5f, 3f
            )
        }

        fun password(): Field {
            edit.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            edit.hint = hint
            return this
        }
    }

    @JvmStatic
    fun field(c: Context, label: String, hint: String): Field = Field(c, label, hint)

    // ---------------- 自绘开关 ----------------

    class SwitchRow @JvmOverloads constructor(
        c: Context,
        title: String,
        sub: String?,
        checked: Boolean,
        holder: BooleanArray?
    ) : LinearLayout(c) {
        fun interface OnChange {
            fun onChanged(value: Boolean)
        }

        private val sw: SwitchView
        private var onChange: OnChange? = null

        init {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(c, 16f), dp(c, 13f), dp(c, 14f), dp(c, 13f))
            val mid = col(c)
            addView(mid, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            mid.addView(title(c, title, 14.5f, Theme.INK))
            if (!TextUtils.isEmpty(sub)) {
                val s = text(c, sub!!, 11f, Theme.SUB)
                s.setPadding(0, dp(c, 4f), dp(c, 12f), 0)
                mid.addView(s)
            }
            sw = SwitchView(c)
            sw.checked = checked
            addView(sw, LinearLayout.LayoutParams(dp(c, 48f), dp(c, 28f)))
            setOnClickListener {
                sw.checked = !sw.checked
                sw.invalidate()
                holder?.set(0, sw.checked)
                onChange?.onChanged(sw.checked)
            }
        }

        fun onChange(cb: OnChange): SwitchRow {
            onChange = cb
            return this
        }

        fun value(): Boolean = sw.checked
    }

    /** 方块开关：方轨道 + 方块滑块，选中是荧光色 */
    class SwitchView(c: Context) : View(c) {
        @JvmField var checked: Boolean = false
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        private val edge = Paint(Paint.ANTI_ALIAS_FLAG)
        private val knob = Paint(Paint.ANTI_ALIAS_FLAG)

        init {
            edge.style = Paint.Style.STROKE
            edge.strokeWidth = Theme.dp(c, 1.6f * Theme.borderScale).toFloat()
            edge.color = Theme.LINE
            knob.color = Theme.INK
        }

        override fun onDraw(c: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            val r = Theme.dp(context, 7f * Theme.radiusScale).toFloat()
            val box = RectF(1f, 1f, w - 1f, h - 1f)
            fill.color = if (checked) Theme.POP else (if (Theme.dark) Theme.SURF2 else Theme.SURF)
            c.drawRoundRect(box, r, r, fill)
            c.drawRoundRect(box, r, r, edge)

            val ks = h - Theme.dp(context, 10f)
            val ky = (h - ks) / 2f
            val kx = if (checked) w - ks - Theme.dp(context, 5f) else Theme.dp(context, 5f).toFloat()
            knob.color = if (checked) Theme.ON_POP else Theme.alpha(Theme.SUB, 0.6f)
            val kr = Theme.dp(context, 4f * Theme.radiusScale).toFloat()
            c.drawRoundRect(RectF(kx, ky, kx + ks, ky + ks), kr, kr, knob)
        }
    }

    // ---------------- 分段控件 ----------------

    /** 分段控件：整块墨边盒子，选中的那格反白成墨色块 */
    class Seg(c: Context, vararg items: String) : View(c) {
        private val items: Array<out String> = items
        private var index = 0
        private val bg = Paint(Paint.ANTI_ALIAS_FLAG)
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        private val tx = Paint(Paint.ANTI_ALIAS_FLAG)
        private val edge = Paint(Paint.ANTI_ALIAS_FLAG)

        @JvmField var onPick: Runnable? = null

        init {
            tx.typeface = Theme.BOLD
            tx.textAlign = Paint.Align.CENTER
            edge.style = Paint.Style.STROKE
            edge.strokeWidth = Theme.dp(c, 1.5f).toFloat()
            // 这是纯 Canvas 控件，没有 background，默认 onMeasure 会按 0 高处理。
            // 放进 Sheet.custom 的 WRAP_CONTENT 后整条分段开关会直接消失，
            // “加密设置”里就只剩一句说明，看起来像没有开关。
            minimumHeight = Theme.dp(c, 44f)
        }

        fun select(i: Int) {
            index = i
            invalidate()
        }

        fun index(): Int = index

        private fun itemW(): Float = width / items.size.toFloat()

        override fun onDraw(c: Canvas) {
            val h = height.toFloat()
            val w = width.toFloat()
            val rad = Theme.dp(context, 12f * Theme.radiusScale).toFloat()
            bg.color = Theme.SURF
            c.drawRoundRect(RectF(0f, 0f, w, h), rad, rad, bg)
            val x0 = index * itemW()
            fill.color = Theme.INK
            c.drawRoundRect(RectF(x0 + 2, 2f, x0 + itemW() - 2, h - 2), rad - 2, rad - 2, fill)
            edge.color = Theme.LINE
            c.drawRoundRect(RectF(0f, 0f, w, h), rad, rad, edge)

            tx.textSize = Theme.dp(context, 13.5f).toFloat()
            for (i in items.indices) {
                tx.color = if (i == index) Theme.BG else Theme.SUB
                val fm = tx.fontMetrics
                val by = h / 2f - (fm.ascent + fm.descent) / 2f
                c.drawText(items[i], i * itemW() + itemW() / 2f, by, tx)
            }
        }

        override fun onTouchEvent(e: MotionEvent): Boolean {
            if (e.actionMasked == MotionEvent.ACTION_UP) {
                var i = Math.floor((e.x / itemW()).toDouble()).toInt()
                if (i < 0) i = 0
                if (i >= items.size) i = items.size - 1
                if (i != index) {
                    index = i
                    invalidate()
                    onPick?.run()
                }
            }
            return true
        }
    }

    // ---------------- 头像 ----------------

    /** 方块头像：硬边框 + 实心投影 + 强色块，首字母压在中间 */
    class Avatar(c: Context) : View(c) {
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        private val shadow = Paint(Paint.ANTI_ALIAS_FLAG)
        private val edge = Paint(Paint.ANTI_ALIAS_FLAG)
        private val txt = Paint(Paint.ANTI_ALIAS_FLAG)
        private val dot = Paint(Paint.ANTI_ALIAS_FLAG)
        private val dotEdge = Paint(Paint.ANTI_ALIAS_FLAG)
        private var name = ""
        private var group = false
        private var online = false
        private var showDot = false
        private var dotColor = 0
        private var bmp: Bitmap? = null
        private val box = RectF()
        private val shadowBox = RectF()
        private val dotBox = RectF()
        private val clip = Path()
        private val bmpPaint = Paint(Paint.FILTER_BITMAP_FLAG)

        init {
            txt.textAlign = Paint.Align.CENTER
            txt.typeface = Theme.displayFace
            shadow.color = Theme.SHADOW
            edge.style = Paint.Style.STROKE
            edge.strokeWidth = Theme.dp(c, 1.6f * Theme.borderScale).toFloat()
            edge.color = Theme.LINE
            dotEdge.style = Paint.Style.STROKE
            dotEdge.strokeWidth = Theme.dp(c, 1.6f * Theme.borderScale).toFloat()
            dotEdge.color = Theme.LINE
        }

        fun set(name: String?): Avatar {
            this.name = name ?: ""
            bmp = null
            invalidate()
            return this
        }

        fun bitmap(b: Bitmap?): Avatar {
            bmp = b
            invalidate()
            return this
        }

        fun group(g: Boolean): Avatar {
            group = g
            invalidate()
            return this
        }

        fun online(on: Boolean): Avatar {
            online = on
            showDot = on
            dotColor = 0
            invalidate()
            return this
        }

        /** 在线绿点、离开黄点、忙碌红点；离线不画点，和首页列表的语义一致。 */
        fun state(presence: String?): Avatar {
            val p = (presence ?: "").lowercase()
            online = p == "online"
            showDot = p == "online" || p == "away" || p == "busy" || p == "dnd"
            dotColor = when (p) {
                "away" -> 0xFFE8A33D.toInt()
                "busy", "dnd" -> Theme.DANGER
                else -> 0
            }
            invalidate()
            return this
        }

        fun dot(show: Boolean): Avatar {
            showDot = show
            invalidate()
            return this
        }

        private fun indexFor(s: String): Int {
            var h = 0
            for (ch in s) h = h * 31 + ch.code
            return Math.abs(h) % PALETTE.size
        }

        override fun onDraw(c: Canvas) {
            val off = Theme.dp(context, 2.4f * Theme.shadowScale).toFloat()
            val w = width - off
            val h = height - off
            val rad = minOf(w, h) * Theme.avatarRound
            box.set(0f, 0f, w, h)
            shadowBox.set(off, off, w + off, h + off)

            c.drawRoundRect(shadowBox, rad, rad, shadow)
            val b = bmp
            if (b != null) {
                clip.reset()
                clip.addRoundRect(box, rad, rad, Path.Direction.CW)
                c.save()
                c.clipPath(clip)
                c.drawBitmap(b, null, box, bmpPaint)
                c.restore()
            } else {
                val idx = indexFor(name)
                fill.color = if (group) Theme.INK else if (idx == 0) Theme.ACCENT else PALETTE[idx]
                c.drawRoundRect(box, rad, rad, fill)
                val s = if (group) "#" else (if (name.isEmpty()) "?" else name.substring(0, 1).uppercase())
                txt.color = if (group) Theme.BG else 0xFFFFFFFF.toInt()
                txt.textSize = minOf(w, h) * (if (group) 0.54f else 0.46f)
                val fm = txt.fontMetrics
                c.drawText(s, w / 2f, h / 2f - (fm.ascent + fm.descent) / 2f, txt)
            }
            c.drawRoundRect(box, rad, rad, edge)

            if (showDot && !group) {
                val d = maxOf(w * 0.26f, Theme.dp(context, 8f).toFloat())
                val dx = w - d * 0.55f
                val dy = h - d * 0.55f
                dot.color = when {
                    dotColor != 0 -> dotColor
                    online -> Theme.POP
                    else -> Theme.SURF2
                }
                dotBox.set(dx - d / 2, dy - d / 2, dx + d / 2, dy + d / 2)
                c.drawRoundRect(dotBox, d * 0.3f, d * 0.3f, dot)
                c.drawRoundRect(dotBox, d * 0.3f, d * 0.3f, dotEdge)
            }
        }

        companion object {
            private val PALETTE = intArrayOf(
                0xFF2F52FF.toInt(), 0xFFE8452B.toInt(), 0xFF0E9F6E.toInt(),
                0xFFB14BFF.toInt(), 0xFF0E8FA3.toInt(), 0xFFD98A00.toInt()
            )
        }
    }

    // ---------------- 气泡 ----------------

    /** 硬边气泡：墨线 + 右下实心投影，自己发的是荧光绿 */
    class BubbleBg(
        c: Context,
        private val out: Boolean,
        val style: BubbleStyle,
        radiusOverrideDp: Float = 0f
    ) : Drawable() {
        private val ctx = c
        private val radiusPx: Float = Theme.dp(
            c,
            if (radiusOverrideDp > 0f) radiusOverrideDp * Theme.radiusScale else style.radiusDp()
        ).toFloat()
        private val off: Float = if (style == BubbleStyle.MONO) 0f else Theme.dp(ctx, style.shadowDp()).toFloat()
        private val strokePx: Float = Theme.dp(ctx, style.strokeDp()).toFloat()
        private val tailA = Theme.dp(ctx, 24f).toFloat()
        private val tailB = Theme.dp(ctx, 12f).toFloat()
        private val tailC = Theme.dp(ctx, 7f).toFloat()
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        private val edge = Paint(Paint.ANTI_ALIAS_FLAG)
        private val glow = Paint(Paint.ANTI_ALIAS_FLAG)
        private val shadow = Paint(Paint.ANTI_ALIAS_FLAG)
        private val deco = Paint(Paint.ANTI_ALIAS_FLAG)
        private val path = Path()
        private val tail = Path()
        private val rect = RectF()

        init {
            fill.color = style.fill(out)
            edge.style = Paint.Style.STROKE
            edge.strokeWidth = maxOf(1f, strokePx)
            edge.color = style.line(out)
            shadow.color = Theme.SHADOW
            shadow.style = Paint.Style.FILL
            glow.style = Paint.Style.STROKE
            glow.strokeWidth = maxOf(1f, Theme.dp(ctx, 6f).toFloat())
            glow.color = Theme.alpha(Theme.ACCENT, 0.22f)
            if (style == BubbleStyle.MINIMAL) edge.alpha = 0
            if (style == BubbleStyle.MONO) {
                // 线稿气泡是半透明纸 + 墨线；不能再投影，否则透明处会露出整块黑阴影。
                fill.color = Theme.alpha(Theme.SURF, 0.62f)
                shadow.color = Color.TRANSPARENT
            }
        }

        fun outgoing(): Boolean = out

        fun styleKey(): String = style.key

        override fun draw(cv: Canvas) {
            rect.set(bounds)
            rect.right -= off
            rect.bottom -= off
            val inset = edge.strokeWidth / 2f
            rect.inset(inset, inset)
            path.reset()
            when (style) {
                BubbleStyle.ZIGZAG -> buildZigzag()
                BubbleStyle.NOTCH -> buildNotch()
                BubbleStyle.CLOUD -> buildCloud()
                BubbleStyle.ARCH -> buildArch()
                BubbleStyle.WAVE -> buildWave()
                BubbleStyle.SCALLOP -> buildScallop()
                BubbleStyle.OCTAGON -> buildOctagon()
                BubbleStyle.HEX -> buildHex()
                BubbleStyle.PIXEL -> buildPixel()
                else -> path.addRoundRect(rect, radiusPx, radiusPx, Path.Direction.CW)
            }
            if (style.hasTail()) {
                tail.reset()
                if (out) {
                    val x = rect.right - tailA
                    tail.moveTo(x, rect.bottom - 1f)
                    tail.lineTo(x + tailB, rect.bottom - 1f)
                    tail.lineTo(rect.right, rect.bottom + tailC)
                } else {
                    val x = rect.left + tailA
                    tail.moveTo(x, rect.bottom - 1f)
                    tail.lineTo(x - tailB, rect.bottom - 1f)
                    tail.lineTo(rect.left, rect.bottom + tailC)
                }
                tail.close()
                path.addPath(tail)
            }

            if (style == BubbleStyle.HOLO) {
                fill.shader = LinearGradient(
                    rect.left, rect.top, rect.right, rect.bottom,
                    intArrayOf(
                        0x66FFD1F0, 0x66B8F0FF, 0x66FFF3B0, 0x66D8C4FF
                    ),
                    null, Shader.TileMode.CLAMP
                )
            } else {
                fill.shader = null
            }
            if (style == BubbleStyle.GLASS) {
                fill.alpha = 205
                edge.pathEffect = null
            }
            if (style == BubbleStyle.STITCH) {
                edge.pathEffect = DashPathEffect(floatArrayOf(Theme.dp(ctx, 5f).toFloat(), Theme.dp(ctx, 4f).toFloat()), 0f)
            } else if (style == BubbleStyle.STAMP) {
                edge.pathEffect = DashPathEffect(floatArrayOf(Theme.dp(ctx, 2f).toFloat(), Theme.dp(ctx, 5f).toFloat()), 0f)
            } else if (style == BubbleStyle.CHALK) {
                edge.pathEffect = DashPathEffect(floatArrayOf(Theme.dp(ctx, 8f).toFloat(), Theme.dp(ctx, 5f).toFloat()), 0f)
            } else if (style != BubbleStyle.DOUBLE) {
                edge.pathEffect = null
            }

            if (style == BubbleStyle.NEON) {
                cv.save()
                cv.drawPath(path, glow)
                cv.restore()
            }
            if (off > 0.3f) {
                cv.save()
                cv.translate(off, off)
                cv.drawPath(path, shadow)
                cv.restore()
            }
            cv.drawPath(path, fill)
            if (style == BubbleStyle.RIBBON) drawRibbon(cv)
            if (style == BubbleStyle.TAPE) drawTape(cv)
            if (style == BubbleStyle.STAMP) drawStamp(cv)
            if (style == BubbleStyle.GLASS) drawGlass(cv)
            if (style == BubbleStyle.HOLO) drawHolo(cv)
            if (style == BubbleStyle.ZIGZAG) drawZigzagInk(cv)
            if (edge.alpha > 0) cv.drawPath(path, edge)
            if (style == BubbleStyle.DOUBLE) drawDouble(cv)
            if (style == BubbleStyle.FRAME) drawFrame(cv)
            if (style == BubbleStyle.LABEL) drawLabel(cv)
            if (style == BubbleStyle.NOTE) drawNote(cv)
            if (style == BubbleStyle.GRID) drawGrid(cv)
            if (style == BubbleStyle.CONFETTI) drawConfetti(cv)
            if (style == BubbleStyle.TICKET) drawTicket(cv)
            if (style == BubbleStyle.QUOTE) drawQuote(cv)
            if (style == BubbleStyle.PIXEL) drawPixel(cv)
            if (style == BubbleStyle.OCTAGON) drawOctagon(cv)
            if (style == BubbleStyle.CASSETTE) drawCassette(cv)
            if (style == BubbleStyle.CLIP) drawClip(cv)
            if (style == BubbleStyle.HEX) drawHex(cv)
            if (style == BubbleStyle.ORIGAMI) drawOrigami(cv)
            if (style == BubbleStyle.CHALK) drawChalk(cv)
            if (style == BubbleStyle.FROST) drawFrost(cv)
            if (style == BubbleStyle.RADIO) drawRadio(cv)
        }

        private fun buildNotch() {
            path.addRoundRect(rect, radiusPx, radiusPx, Path.Direction.CW)
            val cut = Path()
            val cutSize = Theme.dp(ctx, 18f).toFloat()
            cut.moveTo(rect.right - cutSize, rect.top - 1f)
            cut.lineTo(rect.right + 1f, rect.top - 1f)
            cut.lineTo(rect.right + 1f, rect.top + cutSize)
            cut.close()
            path.op(cut, Path.Op.DIFFERENCE)
        }

        private fun buildZigzag() {
            val step = Theme.dp(ctx, 9f).toFloat()
            val amp = Theme.dp(ctx, 4f).toFloat()
            path.moveTo(rect.left, rect.top)
            path.lineTo(rect.right, rect.top)
            path.lineTo(rect.right, rect.bottom - amp)
            var x = rect.right
            var down = true
            while (x > rect.left) {
                val next = (x - step).coerceAtLeast(rect.left)
                path.lineTo(next, rect.bottom - if (down) amp else 0f)
                x = next
                down = !down
            }
            path.close()
        }

        private fun buildCloud() {
            // 不依赖 Path.op：在自身边界内做连续的云朵弧，避免不同 ROM 对布尔路径处理不一致。
            val lobe = rect.width() / 4f
            val topY = rect.top + Theme.dp(ctx, 5f).toFloat()
            val bottomY = rect.bottom - Theme.dp(ctx, 5f).toFloat()
            val side = (radiusPx * 0.45f).coerceAtMost(rect.height() * 0.35f)
            path.moveTo(rect.left + side, topY)
            var x = rect.left + side
            var i = 0
            while (x < rect.right - side - 1f) {
                val nx = (x + lobe).coerceAtMost(rect.right - side)
                path.quadTo((x + nx) / 2f, rect.top, nx, topY)
                x = nx
                i++
            }
            path.lineTo(rect.right - side, topY)
            path.quadTo(rect.right, topY, rect.right, topY + side)
            path.lineTo(rect.right, bottomY - side)
            path.quadTo(rect.right, bottomY, rect.right - side, bottomY)
            // 底部两个向下的圆弧，和顶部错开，云朵轮廓才不是一条直线。
            val bStep = (rect.width() - side * 2f) / 3f
            var bx = rect.right - side
            var j = 0
            while (bx > rect.left + side + 1f) {
                val nx = (bx - bStep).coerceAtLeast(rect.left + side)
                path.quadTo((bx + nx) / 2f, rect.bottom, nx, bottomY)
                bx = nx
                j++
            }
            path.lineTo(rect.left + side, bottomY)
            path.quadTo(rect.left, bottomY, rect.left, bottomY - side)
            path.lineTo(rect.left, topY + side)
            path.quadTo(rect.left, topY, rect.left + side, topY)
            path.close()
        }

        private fun buildArch() {
            val r = minOf(radiusPx, rect.width() / 2f, rect.height() / 2f)
            path.moveTo(rect.left, rect.bottom)
            path.lineTo(rect.left, rect.top + r)
            path.addArc(RectF(rect.left, rect.top, rect.right, rect.top + r * 2f), 180f, 180f)
            path.lineTo(rect.right, rect.bottom)
            path.close()
        }

        private fun buildWave() {
            val amp = Theme.dp(ctx, 2.6f).toFloat()
            val step = rect.width() / 6f
            path.moveTo(rect.left, rect.top + amp)
            var x = rect.left
            repeat(6) {
                val nx = (x + step).coerceAtMost(rect.right)
                path.quadTo((x + nx) / 2f, rect.top - amp, nx, rect.top + amp)
                x = nx
            }
            path.lineTo(rect.right, rect.bottom - amp)
            x = rect.right
            repeat(6) {
                val nx = (x - step).coerceAtLeast(rect.left)
                path.quadTo((x + nx) / 2f, rect.bottom + amp, nx, rect.bottom - amp)
                x = nx
            }
            path.close()
        }

        private fun buildScallop() {
            val amp = Theme.dp(ctx, 3f).toFloat()
            val step = rect.width() / 10f
            path.moveTo(rect.left, rect.top + amp)
            var x = rect.left
            repeat(10) {
                val nx = (x + step).coerceAtMost(rect.right)
                path.quadTo((x + nx) / 2f, rect.top - amp, nx, rect.top + amp)
                x = nx
            }
            path.lineTo(rect.right, rect.bottom - amp)
            x = rect.right
            repeat(10) {
                val nx = (x - step).coerceAtLeast(rect.left)
                path.quadTo((x + nx) / 2f, rect.bottom + amp, nx, rect.bottom - amp)
                x = nx
            }
            path.close()
        }


        private fun buildOctagon() {
            val c = minOf(Theme.dp(ctx, 14f).toFloat(), rect.width() / 3f, rect.height() / 3f)
            path.moveTo(rect.left + c, rect.top)
            path.lineTo(rect.right - c, rect.top)
            path.lineTo(rect.right, rect.top + c)
            path.lineTo(rect.right, rect.bottom - c)
            path.lineTo(rect.right - c, rect.bottom)
            path.lineTo(rect.left + c, rect.bottom)
            path.lineTo(rect.left, rect.bottom - c)
            path.lineTo(rect.left, rect.top + c)
            path.close()
        }

        private fun buildHex() {
            val c = minOf(rect.width() * 0.16f, Theme.dp(ctx, 22f).toFloat(), rect.height() / 2f)
            val mid = rect.centerY()
            path.moveTo(rect.left + c, rect.top)
            path.lineTo(rect.right - c, rect.top)
            path.lineTo(rect.right, mid)
            path.lineTo(rect.right - c, rect.bottom)
            path.lineTo(rect.left + c, rect.bottom)
            path.lineTo(rect.left, mid)
            path.close()
        }

        private fun buildPixel() {
            // 8-bit 阶梯边：用像素格拼出直角，而不是普通圆角矩形。
            val u = Theme.dp(ctx, 5f).toFloat()
            path.moveTo(rect.left, rect.top + u)
            path.lineTo(rect.left + u, rect.top + u)
            path.lineTo(rect.left + u, rect.top)
            path.lineTo(rect.right - u, rect.top)
            path.lineTo(rect.right - u, rect.top + u)
            path.lineTo(rect.right, rect.top + u)
            path.lineTo(rect.right, rect.bottom - u)
            path.lineTo(rect.right - u, rect.bottom - u)
            path.lineTo(rect.right - u, rect.bottom)
            path.lineTo(rect.left + u, rect.bottom)
            path.lineTo(rect.left + u, rect.bottom - u)
            path.lineTo(rect.left, rect.bottom - u)
            path.close()
        }

        private fun drawQuote(cv: Canvas) {
            val qp = Paint(Paint.ANTI_ALIAS_FLAG)
            qp.typeface = Theme.displayFace
            qp.textSize = Theme.dp(ctx, 26f).toFloat()
            qp.color = Theme.alpha(Theme.ACCENT, 0.26f)
            val x = if (out) rect.right - Theme.dp(ctx, 30f).toFloat() else rect.left + Theme.dp(ctx, 3f).toFloat()
            cv.drawText("“", x, rect.top + Theme.dp(ctx, 26f).toFloat(), qp)
        }

        private fun drawPixel(cv: Canvas) {
            val u = Theme.dp(ctx, 5f).toFloat()
            deco.color = Theme.alpha(Theme.INK, 0.55f)
            deco.style = Paint.Style.FILL
            val step = u * 3f
            var x = rect.left + u * 2f
            while (x < rect.right - u * 2f) {
                cv.drawRect(x, rect.top + u * 0.7f, x + u * 0.9f, rect.top + u * 1.6f, deco)
                cv.drawRect(x, rect.bottom - u * 1.6f, x + u * 0.9f, rect.bottom - u * 0.7f, deco)
                x += step
            }
            deco.color = Theme.alpha(Theme.ACCENT, 0.85f)
            cv.drawRect(rect.left + u, rect.top + u, rect.left + u * 2f, rect.top + u * 2f, deco)
            cv.drawRect(rect.right - u * 2f, rect.bottom - u * 2f, rect.right - u, rect.bottom - u, deco)
        }

        private fun drawOctagon(cv: Canvas) {
            val c = minOf(Theme.dp(ctx, 14f).toFloat(), rect.width() / 3f, rect.height() / 3f)
            val r = Theme.dp(ctx, 2.4f).toFloat()
            deco.color = Theme.alpha(Theme.ACCENT, 0.9f)
            deco.style = Paint.Style.FILL
            for ((px, py) in listOf(
                rect.left + c to rect.top + c * 0.45f,
                rect.right - c to rect.top + c * 0.45f,
                rect.left + c to rect.bottom - c * 0.45f,
                rect.right - c to rect.bottom - c * 0.45f
            )) {
                cv.drawCircle(px, py, r, deco)
            }
        }

        private fun drawCassette(cv: Canvas) {
            // 磁带元素只放在底边一条很淡的窗口里，不能盖住正文。
            val p = Paint(Paint.ANTI_ALIAS_FLAG)
            p.style = Paint.Style.STROKE
            p.strokeWidth = Theme.dp(ctx, 1.0f).toFloat()
            p.color = Theme.alpha(0xFFFFFFFF.toInt(), 0.26f)
            val h = Theme.dp(ctx, 11f).toFloat()
            val l = rect.left + Theme.dp(ctx, 12f).toFloat()
            val r = rect.right - Theme.dp(ctx, 12f).toFloat()
            val t = rect.bottom - h - Theme.dp(ctx, 4f).toFloat()
            cv.drawRoundRect(l, t, r, t + h, h / 2f, h / 2f, p)
            val cy = t + h / 2f
            val rr = h * 0.32f
            cv.drawCircle(l + Theme.dp(ctx, 14f).toFloat(), cy, rr, p)
            cv.drawCircle(r - Theme.dp(ctx, 14f).toFloat(), cy, rr, p)
            p.color = Theme.alpha(0xFFFFFFFF.toInt(), 0.16f)
            cv.drawLine(l + Theme.dp(ctx, 26f).toFloat(), cy, r - Theme.dp(ctx, 26f).toFloat(), cy, p)
        }

        private fun drawClip(cv: Canvas) {
            val p = Paint(Paint.ANTI_ALIAS_FLAG)
            p.style = Paint.Style.STROKE
            p.strokeWidth = Theme.dp(ctx, 2.2f).toFloat()
            p.strokeCap = Paint.Cap.ROUND
            p.color = Theme.alpha(Theme.INK, 0.55f)
            val cx = rect.centerX()
            val w = Theme.dp(ctx, 15f).toFloat()
            val h = Theme.dp(ctx, 24f).toFloat()
            val top = rect.top - h * 0.58f
            val body = Path()
            body.moveTo(cx - w / 2f, top + h)
            body.lineTo(cx - w / 2f, top + h * 0.34f)
            body.quadTo(cx - w / 2f, top, cx, top)
            body.quadTo(cx + w / 2f, top, cx + w / 2f, top + h * 0.34f)
            body.lineTo(cx + w / 2f, top + h * 0.82f)
            body.quadTo(cx + w / 2f, top + h, cx, top + h)
            body.quadTo(cx - w / 2f, top + h, cx - w / 2f, top + h * 0.82f)
            body.lineTo(cx - w / 2f, top + h * 0.38f)
            body.quadTo(cx - w / 2f, top + h * 0.18f, cx, top + h * 0.18f)
            body.quadTo(cx + w / 2f, top + h * 0.18f, cx + w / 2f, top + h * 0.38f)
            body.lineTo(cx + w / 2f, top + h * 0.7f)
            cv.drawPath(body, p)
        }

        private fun drawHex(cv: Canvas) {
            val p = Paint(Paint.ANTI_ALIAS_FLAG)
            p.style = Paint.Style.FILL
            p.color = Theme.alpha(Theme.ACCENT, 0.85f)
            val w = Theme.dp(ctx, 12f).toFloat()
            val h = Theme.dp(ctx, 10f).toFloat()
            val tail = Path()
            tail.moveTo(rect.left + rect.width() * 0.26f, rect.bottom - 1f)
            tail.lineTo(rect.left + rect.width() * 0.26f + w, rect.bottom - 1f)
            tail.lineTo(rect.left + rect.width() * 0.26f + w * 0.4f, rect.bottom + h)
            tail.close()
            cv.drawPath(tail, p)
            tail.reset()
            tail.moveTo(rect.right - rect.width() * 0.26f - w, rect.bottom - 1f)
            tail.lineTo(rect.right - rect.width() * 0.26f, rect.bottom - 1f)
            tail.lineTo(rect.right - rect.width() * 0.26f - w * 0.6f, rect.bottom + h)
            tail.close()
            cv.drawPath(tail, p)
        }

        private fun drawOrigami(cv: Canvas) {
            val fold = Path()
            fold.moveTo(rect.right, rect.top)
            fold.lineTo(rect.right, rect.top + rect.height() * 0.55f)
            fold.close()
            deco.color = Theme.alpha(Theme.INK, 0.10f)
            deco.style = Paint.Style.FILL
            cv.drawPath(fold, deco)
            val p = Paint(Paint.ANTI_ALIAS_FLAG)
            p.style = Paint.Style.STROKE
            p.strokeWidth = Theme.dp(ctx, 1.4f).toFloat()
            p.color = Theme.alpha(Theme.INK, 0.35f)
            cv.drawLine(rect.right, rect.top, rect.right - rect.height() * 0.55f, rect.top + rect.height() * 0.55f, p)
            cv.drawLine(rect.right - rect.height() * 0.55f, rect.top + rect.height() * 0.55f, rect.right, rect.top + rect.height() * 0.55f, p)
        }

        private fun drawChalk(cv: Canvas) {
            deco.style = Paint.Style.FILL
            deco.color = Theme.alpha(0xFFFFFFFF.toInt(), 0.10f)
            var seed = 17
            repeat(26) {
                seed = (seed * 1103515245 + 12345) and 0x7fffffff
                val x = rect.left + (seed % 97) / 97f * rect.width()
                seed = (seed * 1103515245 + 12345) and 0x7fffffff
                val y = rect.top + (seed % 89) / 89f * rect.height()
                cv.drawCircle(x, y, Theme.dp(ctx, 0.8f).toFloat(), deco)
            }
            val p = Paint(Paint.ANTI_ALIAS_FLAG)
            p.style = Paint.Style.STROKE
            p.strokeWidth = Theme.dp(ctx, 1.0f).toFloat()
            p.color = Theme.alpha(0xFFFFFFFF.toInt(), 0.22f)
            val inset = Theme.dp(ctx, 5f).toFloat()
            cv.drawRoundRect(rect.left + inset, rect.top + inset, rect.right - inset, rect.bottom - inset,
                Theme.dp(ctx, 4f).toFloat(), Theme.dp(ctx, 4f).toFloat(), p)
        }

        private fun drawFrost(cv: Canvas) {
            val p = Paint(Paint.ANTI_ALIAS_FLAG)
            p.style = Paint.Style.STROKE
            p.strokeWidth = Theme.dp(ctx, 1.2f).toFloat()
            p.color = Theme.alpha(0xFFFFFFFF.toInt(), 0.65f)
            fun flake(cx: Float, cy: Float, r: Float) {
                for (i in 0 until 3) {
                    val a = Math.toRadians(i * 60.0)
                    val dx = (Math.cos(a) * r).toFloat()
                    val dy = (Math.sin(a) * r).toFloat()
                    cv.drawLine(cx - dx, cy - dy, cx + dx, cy + dy, p)
                }
                cv.drawCircle(cx, cy, r * 0.22f, p)
            }
            flake(rect.right - Theme.dp(ctx, 9f).toFloat(), rect.top + Theme.dp(ctx, 9f).toFloat(), Theme.dp(ctx, 5f).toFloat())
            flake(rect.left + Theme.dp(ctx, 9f).toFloat(), rect.bottom - Theme.dp(ctx, 9f).toFloat(), Theme.dp(ctx, 4f).toFloat())
        }

        private fun drawRadio(cv: Canvas) {
            val p = Paint(Paint.ANTI_ALIAS_FLAG)
            p.style = Paint.Style.STROKE
            p.strokeCap = Paint.Cap.ROUND
            p.color = Theme.alpha(Theme.ACCENT, 0.55f)
            val cx = rect.right - Theme.dp(ctx, 18f).toFloat()
            val cy = rect.top + Theme.dp(ctx, 16f).toFloat()
            for (i in 1..3) {
                p.strokeWidth = Theme.dp(ctx, 1.0f + i * 0.5f).toFloat()
                val r = Theme.dp(ctx, 3f + i * 4f).toFloat()
                cv.drawArc(cx - r, cy - r, cx + r, cy + r, -60f, 120f, false, p)
            }
            val dot = Paint(p)
            dot.style = Paint.Style.FILL
            dot.color = Theme.alpha(Theme.ACCENT, 0.85f)
            cv.drawCircle(cx, cy, Theme.dp(ctx, 1.8f).toFloat(), dot)
        }

        private fun drawFrame(cv: Canvas) {
            val inset = Theme.dp(ctx, 5f).toFloat()
            val inner = RectF(rect)
            inner.inset(inset, inset)
            deco.style = Paint.Style.STROKE
            deco.strokeWidth = Theme.dp(ctx, 0.9f).toFloat()
            deco.color = Theme.alpha(Theme.INK, 0.34f)
            cv.drawRect(inner, deco)
            val len = Theme.dp(ctx, 13f).toFloat()
            deco.strokeWidth = Theme.dp(ctx, 2.2f).toFloat()
            deco.color = Theme.INK
            for (x in listOf(rect.left, rect.right)) {
                for (y in listOf(rect.top, rect.bottom)) {
                    cv.drawLine(x, y, if (x == rect.left) x + len else x - len, y, deco)
                    cv.drawLine(x, y, x, if (y == rect.top) y + len else y - len, deco)
                }
            }
            deco.style = Paint.Style.FILL
        }

        private fun drawLabel(cv: Canvas) {
            val holeX = rect.left + Theme.dp(ctx, 13f).toFloat()
            val holeY = rect.top + rect.height() / 2f
            val r = Theme.dp(ctx, 2.8f).toFloat()
            deco.style = Paint.Style.STROKE
            deco.strokeWidth = Theme.dp(ctx, 1.4f).toFloat()
            deco.color = Theme.alpha(Theme.INK, 0.72f)
            cv.drawCircle(holeX, holeY, r, deco)
            val string = Path()
            string.moveTo(holeX, holeY - r)
            string.quadTo(holeX - Theme.dp(ctx, 5f).toFloat(), rect.top + Theme.dp(ctx, 8f).toFloat(), rect.left + Theme.dp(ctx, 2f).toFloat(), rect.top + Theme.dp(ctx, 3f).toFloat())
            cv.drawPath(string, deco)
            deco.style = Paint.Style.FILL
        }

        private fun drawNote(cv: Canvas) {
            val cut = Theme.dp(ctx, 18f).toFloat()
            val fold = Path()
            fold.moveTo(rect.right - cut, rect.bottom)
            fold.lineTo(rect.right, rect.bottom - cut)
            fold.lineTo(rect.right, rect.bottom)
            fold.close()
            deco.color = Theme.alpha(Theme.INK, 0.14f)
            cv.drawPath(fold, deco)
            deco.style = Paint.Style.STROKE
            deco.strokeWidth = Theme.dp(ctx, 1f).toFloat()
            deco.color = Theme.alpha(Theme.INK, 0.45f)
            cv.drawLine(rect.right - cut, rect.bottom, rect.right, rect.bottom - cut, deco)
            deco.style = Paint.Style.FILL
            val tapeW = Theme.dp(ctx, 34f).toFloat()
            val tapeH = Theme.dp(ctx, 7f).toFloat()
            deco.color = Theme.alpha(Theme.POP, 0.55f)
            cv.save()
            cv.rotate(-4f, rect.centerX(), rect.top)
            cv.drawRoundRect(
                RectF(rect.centerX() - tapeW / 2f, rect.top - tapeH / 2f, rect.centerX() + tapeW / 2f, rect.top + tapeH / 2f),
                2f, 2f, deco
            )
            cv.restore()
        }

        private fun drawGrid(cv: Canvas) {
            val step = Theme.dp(ctx, 12f).toFloat()
            deco.strokeWidth = Theme.dp(ctx, 0.7f).toFloat()
            deco.style = Paint.Style.STROKE
            deco.color = Theme.alpha(Theme.INK, 0.13f)
            cv.save()
            cv.clipPath(path)
            var x = rect.left + step
            while (x < rect.right) { cv.drawLine(x, rect.top, x, rect.bottom, deco); x += step }
            var y = rect.top + step
            while (y < rect.bottom) { cv.drawLine(rect.left, y, rect.right, y, deco); y += step }
            cv.restore()
            deco.style = Paint.Style.FILL
        }

        private fun drawConfetti(cv: Canvas) {
            val spots = floatArrayOf(
                0.10f, 0.22f, 0.86f, 0.18f, 0.72f, 0.78f, 0.18f, 0.74f,
                0.48f, 0.14f, 0.92f, 0.55f, 0.33f, 0.88f, 0.64f, 0.36f
            )
            val colors = intArrayOf(Theme.ACCENT, Theme.POP, Theme.INK, Theme.ACCENT)
            for (i in spots.indices step 2) {
                deco.color = Theme.alpha(colors[(i / 2) % colors.size], 0.55f)
                val x = rect.left + rect.width() * spots[i]
                val y = rect.top + rect.height() * spots[i + 1]
                if ((i / 2) % 2 == 0) cv.drawCircle(x, y, Theme.dp(ctx, 1.8f).toFloat(), deco)
                else cv.drawRect(x, y, x + Theme.dp(ctx, 5f).toFloat(), y + Theme.dp(ctx, 1.6f).toFloat(), deco)
            }
        }

        private fun drawTicket(cv: Canvas) {
            val x1 = rect.left + Theme.dp(ctx, 9f).toFloat()
            val x2 = rect.right - Theme.dp(ctx, 9f).toFloat()
            deco.style = Paint.Style.STROKE
            deco.strokeWidth = Theme.dp(ctx, 0.9f).toFloat()
            deco.color = Theme.alpha(Theme.INK, 0.38f)
            deco.pathEffect = DashPathEffect(floatArrayOf(Theme.dp(ctx, 3f).toFloat(), Theme.dp(ctx, 4f).toFloat()), 0f)
            cv.drawLine(x1, rect.top + 4f, x1, rect.bottom - 4f, deco)
            cv.drawLine(x2, rect.top + 4f, x2, rect.bottom - 4f, deco)
            deco.pathEffect = null
            deco.style = Paint.Style.FILL
            deco.color = Theme.alpha(Theme.SURF, 0.95f)
            val r = Theme.dp(ctx, 2.4f).toFloat()
            var y = rect.top + Theme.dp(ctx, 7f).toFloat()
            while (y < rect.bottom - 3f) {
                cv.drawCircle(rect.left, y, r, deco)
                cv.drawCircle(rect.right, y, r, deco)
                y += Theme.dp(ctx, 10f).toFloat()
            }
        }

        private fun drawRibbon(cv: Canvas) {
            val w = Theme.dp(ctx, 6f).toFloat()
            val p = Path()
            val x = if (out) rect.right - w else rect.left
            p.addRect(x, rect.top + radiusPx * 0.4f, x + w, rect.bottom - radiusPx * 0.4f, Path.Direction.CW)
            val cut = Path()
            cut.moveTo(x, rect.bottom - radiusPx * 0.4f)
            cut.lineTo(x + w / 2f, rect.bottom - radiusPx * 0.4f + Theme.dp(ctx, 5f).toFloat())
            cut.lineTo(x + w, rect.bottom - radiusPx * 0.4f)
            cut.close()
            p.op(cut, Path.Op.UNION)
            deco.color = Theme.alpha(Theme.ACCENT, 0.78f)
            cv.drawPath(p, deco)
        }

        private fun drawTape(cv: Canvas) {
            val w = Theme.dp(ctx, 28f).toFloat()
            val h = Theme.dp(ctx, 8f).toFloat()
            deco.color = Theme.alpha(Theme.POP, 0.58f)
            cv.save()
            cv.rotate(-9f, rect.left + w / 2f, rect.top)
            cv.drawRoundRect(RectF(rect.left + 4f, rect.top + 3f, rect.left + 4f + w, rect.top + 3f + h), 3f, 3f, deco)
            cv.restore()
            cv.save()
            cv.rotate(8f, rect.right - w / 2f, rect.bottom)
            cv.drawRoundRect(RectF(rect.right - 4f - w, rect.bottom - 3f - h, rect.right - 4f, rect.bottom - 3f), 3f, 3f, deco)
            cv.restore()
        }

        private fun drawStamp(cv: Canvas) {
            deco.color = Theme.alpha(Theme.SURF, 0.92f)
            val r = Theme.dp(ctx, 2.2f).toFloat()
            var x = rect.left + Theme.dp(ctx, 8f).toFloat()
            while (x < rect.right - Theme.dp(ctx, 6f).toFloat()) {
                cv.drawCircle(x, rect.top, r, deco)
                cv.drawCircle(x, rect.bottom, r, deco)
                x += Theme.dp(ctx, 9f).toFloat()
            }
        }

        private fun drawGlass(cv: Canvas) {
            deco.color = Theme.alpha(Color.WHITE, 0.6f)
            deco.strokeWidth = Theme.dp(ctx, 1.2f).toFloat()
            deco.style = Paint.Style.STROKE
            val p = Path()
            p.moveTo(rect.left + radiusPx, rect.top + Theme.dp(ctx, 4f).toFloat())
            p.quadTo(rect.left + rect.width() * 0.45f, rect.top, rect.right - radiusPx, rect.top + Theme.dp(ctx, 5f).toFloat())
            cv.drawPath(p, deco)
            // 斜向高光，让“玻璃”不只是换了一个描边色。
            val shine = Path()
            shine.moveTo(rect.left + rect.width() * 0.58f, rect.top)
            shine.lineTo(rect.left + rect.width() * 0.78f, rect.top)
            shine.lineTo(rect.left + rect.width() * 0.42f, rect.bottom)
            shine.lineTo(rect.left + rect.width() * 0.24f, rect.bottom)
            shine.close()
            deco.style = Paint.Style.FILL
            deco.color = Theme.alpha(Color.WHITE, 0.16f)
            cv.drawPath(shine, deco)
        }

        private fun drawHolo(cv: Canvas) {
            deco.color = Theme.alpha(Color.WHITE, 0.55f)
            val r = Theme.dp(ctx, 2f).toFloat()
            cv.drawCircle(rect.right - Theme.dp(ctx, 14f).toFloat(), rect.top + Theme.dp(ctx, 13f).toFloat(), r, deco)
            cv.drawCircle(rect.left + Theme.dp(ctx, 12f).toFloat(), rect.bottom - Theme.dp(ctx, 12f).toFloat(), r * 0.7f, deco)
        }

        private fun drawZigzagInk(cv: Canvas) {
            deco.color = Theme.alpha(Theme.INK, 0.22f)
            deco.strokeWidth = Theme.dp(ctx, 1f).toFloat()
            deco.style = Paint.Style.STROKE
            val step = Theme.dp(ctx, 9f).toFloat()
            val amp = Theme.dp(ctx, 4f).toFloat()
            val p = Path()
            p.moveTo(rect.left, rect.bottom - amp)
            var x = rect.left
            var up = true
            while (x < rect.right) {
                val nx = (x + step).coerceAtMost(rect.right)
                p.lineTo(nx, rect.bottom - if (up) amp else 0f)
                x = nx
                up = !up
            }
            cv.drawPath(p, deco)
            deco.style = Paint.Style.FILL
        }

        private fun drawDouble(cv: Canvas) {
            val inner = RectF(rect)
            inner.inset(Theme.dp(ctx, 4f).toFloat(), Theme.dp(ctx, 4f).toFloat())
            val p = Path()
            p.addRoundRect(inner, (radiusPx - Theme.dp(ctx, 3f)).coerceAtLeast(0f), (radiusPx - Theme.dp(ctx, 3f)).coerceAtLeast(0f), Path.Direction.CW)
            edge.strokeWidth = maxOf(1f, strokePx * 0.7f)
            edge.pathEffect = null
            edge.color = Theme.alpha(Theme.INK, 0.42f)
            cv.drawPath(p, edge)
            edge.strokeWidth = maxOf(1f, strokePx)
            edge.color = style.line(out)
        }

        override fun setAlpha(alpha: Int) {
            fill.alpha = alpha
            edge.alpha = if (style == BubbleStyle.MINIMAL) 0 else alpha
            shadow.alpha = alpha
            glow.alpha = (alpha * 0.22f).toInt()
        }

        override fun setColorFilter(colorFilter: android.graphics.ColorFilter?) {
        }

        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = android.graphics.PixelFormat.TRANSLUCENT
    }

    // ---------------- 轻提示 ----------------

    private var noticeView: WeakReference<View>? = null

    @JvmStatic
    fun notice(a: Activity?, msg: String) {
        if (a == null || a.isFinishing || a.isDestroyed) return
        val root = a.findViewById<ViewGroup>(android.R.id.content) ?: return
        val old = noticeView?.get()
        if (old != null && old.parent === root) root.removeView(old)
        val t = text(a, msg, 13f, Theme.BG)
        t.typeface = Theme.BOLD
        t.gravity = Gravity.CENTER
        t.maxLines = 3
        t.setPadding(dp(a, 18f), dp(a, 12f), dp(a, 18f), dp(a, 12f))
        t.background = Theme.panel(a, Theme.INK, Theme.INK, 12f, 1.4f, 3f)
        val lp = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
        lp.gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
        lp.bottomMargin = dp(a, 96f)
        lp.leftMargin = dp(a, 24f)
        lp.rightMargin = dp(a, 24f)
        root.addView(t, lp)
        noticeView = WeakReference(t)
        t.alpha = 0f
        t.translationY = dp(a, 10f).toFloat()
        t.animate().alpha(1f).translationY(0f).setDuration(160).start()
        t.postDelayed({
            if (t.parent == null) return@postDelayed
            t.animate().alpha(0f).translationY(dp(a, 8f).toFloat()).setDuration(180)
                .withEndAction {
                    (t.parent as? ViewGroup)?.removeView(t)
                }.start()
        }, 1500)
    }

    /** 让一段可能抛错的动作不至于把 Activity 拖崩 */
    @JvmStatic
    fun guard(a: Activity, r: Runnable) {
        try {
            r.run()
        } catch (e: RuntimeException) {
            android.util.Log.e("weavechat", "ui action failed", e)
            notice(a, "这个操作没成功：" + (e.message ?: e.javaClass.simpleName))
        }
    }

    @JvmStatic
    fun softTag(c: Context, color: Int): Drawable =
        Theme.panel(c, Theme.alpha(color, 0.16f), Theme.LINE, 8f, 1.2f, 2f)
}
