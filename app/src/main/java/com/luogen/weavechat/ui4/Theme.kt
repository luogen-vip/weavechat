package com.luogen.weavechat.ui4

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable

/**
 * ui4 视觉规范：不靠柔和阴影和大留白，靠硬边框、硬投影、方块头像和一块荧光色。
 * 所有面板都是「贴纸」：白底 + 1.4dp 墨线 + 右下 3dp 实心投影。
 */
object Theme {
    @JvmField
    var dark: Boolean = false

    /** 画布 / 面板 / 次级面板 */
    @JvmField var BG: Int = 0
    @JvmField var SURF: Int = 0
    @JvmField var SURF2: Int = 0

    /** 硬边框 / 柔和分隔线 */
    @JvmField var LINE: Int = 0
    @JvmField var LINE_SOFT: Int = 0

    /** 主文字 / 次文字 */
    @JvmField var INK: Int = 0
    @JvmField var SUB: Int = 0

    /** 主色 / 主色淡底 / 主色上的文字 */
    @JvmField var ACCENT: Int = 0
    @JvmField var ACCENT_SOFT: Int = 0
    @JvmField var ON_ACCENT: Int = 0

    /** 荧光副色，只给「自己的消息」和强调小块 */
    @JvmField var POP: Int = 0
    @JvmField var ON_POP: Int = 0

    /** 危险 */
    @JvmField var DANGER: Int = 0
    @JvmField var DANGER_SOFT: Int = 0

    /** 气泡 */
    @JvmField var OUT_BG: Int = 0
    @JvmField var OUT_LINE: Int = 0
    @JvmField var IN_BG: Int = 0
    @JvmField var IN_LINE: Int = 0

    @JvmField val BLACK: Typeface = Typeface.create("sans-serif-black", Typeface.NORMAL)
    @JvmField val BOLD: Typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    @JvmField val MONO: Typeface = Typeface.MONOSPACE

    init {
        refresh()
    }

    @JvmStatic
    fun refresh() {
        if (dark) {
            BG = 0xFF0A0B0E.toInt()
            SURF = 0xFF15171C.toInt()
            SURF2 = 0xFF1E2128.toInt()
            LINE = 0xFFE9EBF0.toInt()
            LINE_SOFT = 0xFF2C3038.toInt()
            INK = 0xFFF3F4F7.toInt()
            SUB = 0xFF9AA1AE.toInt()
            ACCENT = 0xFF6C86FF.toInt()
            ACCENT_SOFT = 0xFF202A4D.toInt()
            ON_ACCENT = 0xFF08090C.toInt()
            POP = 0xFFD8F24E.toInt()
            ON_POP = 0xFF0B0C0F.toInt()
            DANGER = 0xFFFF7A66.toInt()
            DANGER_SOFT = 0xFF3A1B16.toInt()
            OUT_BG = 0xFFD8F24E.toInt()
            OUT_LINE = 0xFF0B0C0F.toInt()
            IN_BG = 0xFF15171C.toInt()
            IN_LINE = 0xFFE9EBF0.toInt()
        } else {
            BG = 0xFFE9ECF1.toInt()
            SURF = 0xFFFFFFFF.toInt()
            SURF2 = 0xFFDDE2E9.toInt()
            LINE = 0xFF101319.toInt()
            LINE_SOFT = 0xFFC9D0DA.toInt()
            INK = 0xFF0D1015.toInt()
            SUB = 0xFF5B6472.toInt()
            ACCENT = 0xFF2F52FF.toInt()
            ACCENT_SOFT = 0xFFDCE2FF.toInt()
            ON_ACCENT = 0xFFFFFFFF.toInt()
            POP = 0xFFD9F25A.toInt()
            ON_POP = 0xFF0B0C0F.toInt()
            DANGER = 0xFFD93A20.toInt()
            DANGER_SOFT = 0xFFFBE2DD.toInt()
            OUT_BG = 0xFFD9F25A.toInt()
            OUT_LINE = 0xFF0D1015.toInt()
            IN_BG = 0xFFFFFFFF.toInt()
            IN_LINE = 0xFF0D1015.toInt()
        }
    }

    @JvmStatic
    fun load(c: Context) {
        dark = "dark" == c.getSharedPreferences("weavechat", Context.MODE_PRIVATE)
            .getString("theme", "light")
        refresh()
    }

    @JvmStatic
    fun save(c: Context, isDark: Boolean) {
        dark = isDark
        c.getSharedPreferences("weavechat", Context.MODE_PRIVATE).edit()
            .putString("theme", if (isDark) "dark" else "light").apply()
        refresh()
    }

    @JvmStatic
    fun dp(c: Context, v: Float): Int = Math.round(v * c.resources.displayMetrics.density)

    @JvmStatic
    fun alpha(color: Int, a: Float): Int {
        val al = Math.round(Color.alpha(color) * maxOf(0f, minOf(1f, a)))
        return (color and 0x00FFFFFF) or (al shl 24)
    }

    /** 纯色圆角 */
    @JvmStatic
    fun round(color: Int, c: Context, radiusDp: Float): GradientDrawable {
        val d = GradientDrawable()
        d.setColor(color)
        d.cornerRadius = dp(c, radiusDp).toFloat()
        return d
    }

    /** 描边圆角（硬边框） */
    @JvmStatic
    fun stroke(fill: Int, c: Context, radiusDp: Float, line: Int, widthDp: Float): GradientDrawable {
        val d = round(fill, c, radiusDp)
        d.setStroke(maxOf(1, dp(c, widthDp)), line)
        return d
    }

    /** 贴纸面板：底色 + 墨线 + 右下实心投影 */
    @JvmStatic
    fun panel(c: Context, fill: Int, line: Int, radiusDp: Float, strokeDp: Float, offsetDp: Float): Drawable {
        return HardBg(c, fill, line, radiusDp, strokeDp, offsetDp)
    }

    /** 页面底色 */
    @JvmStatic
    fun canvas(): Drawable = ColorDrawable(BG)

    /** 统一窗口外观：透明状态栏 + 深色图标 + 底色铺满 */
    @JvmStatic
    fun window(a: android.app.Activity) {
        val w = a.window
        // 启动/返回时先用画布底色铺满，别露出系统默认黑底；同时关掉窗口动画，
        // 返回不再“黑一下再出来”。
        w.setBackgroundDrawable(ColorDrawable(BG))
        w.setWindowAnimations(0)
        w.statusBarColor = Color.TRANSPARENT
        w.navigationBarColor = BG
        val v = w.decorView
        var flags = android.view.View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
            android.view.View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
        if (!dark) {
            flags = flags or android.view.View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or
                android.view.View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        }
        v.systemUiVisibility = flags
    }

    /** 描边 + 实心投影的小标签 */
    @JvmStatic
    fun tag(c: Context, fill: Int, radiusDp: Float): Drawable =
        panel(c, fill, LINE, radiusDp, 1.2f, 2f)

    @JvmStatic
    fun panel(c: Context): Drawable = panel(c, SURF, LINE, 16f, 1.4f, 3f)

    class HardBg(
        c: Context,
        fillColor: Int,
        lineColor: Int,
        radiusDp: Float,
        strokeDp: Float,
        offsetDp: Float
    ) : Drawable() {
        private val shadow = Paint(Paint.ANTI_ALIAS_FLAG)
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        private val edge = Paint(Paint.ANTI_ALIAS_FLAG)
        private val r = RectF()
        private val radius: Float
        private val offset: Float

        init {
            radius = dp(c, radiusDp).toFloat()
            offset = dp(c, offsetDp).toFloat()
            shadow.color = if (Theme.dark) 0xFFE9EBF0.toInt() else 0xFF101319.toInt()
            shadow.style = Paint.Style.FILL
            fill.color = fillColor
            fill.style = Paint.Style.FILL
            edge.color = lineColor
            edge.style = Paint.Style.STROKE
            edge.strokeWidth = maxOf(1f, dp(c, strokeDp).toFloat())
        }

        override fun draw(canvas: Canvas) {
            val pad = edge.strokeWidth / 2f
            r.set(
                pad,
                pad,
                bounds.width() - pad - offset,
                bounds.height() - pad - offset
            )
            canvas.drawRoundRect(
                r.left + offset, r.top + offset, r.right + offset, r.bottom + offset,
                radius, radius, shadow
            )
            canvas.drawRoundRect(r, radius, radius, fill)
            canvas.drawRoundRect(r, radius, radius, edge)
        }

        override fun setAlpha(a: Int) {
            fill.alpha = a
            edge.alpha = a
            shadow.alpha = a
        }

        override fun setColorFilter(cf: android.graphics.ColorFilter?) {
            fill.colorFilter = cf
            edge.colorFilter = cf
            shadow.colorFilter = cf
        }

        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = android.graphics.PixelFormat.OPAQUE
    }
}
