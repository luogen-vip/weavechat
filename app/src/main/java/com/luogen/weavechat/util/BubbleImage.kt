package com.luogen.weavechat.util

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.text.TextUtils
import android.util.TypedValue
import android.view.View
import android.widget.TextView
import com.luogen.weavechat.ui4.BubbleStyle
import com.luogen.weavechat.ui4.Theme
import com.luogen.weavechat.ui4.Ui

/**
 * 把“文字 + 当前气泡样式”真正画成一张透明 PNG。
 *
 * 这里不截屏，也不依赖某个 Activity：用同一个 Ui.BubbleBg 和同一套字体/内边距，
 * 在离屏 Canvas 上排版，所以对方收到的图片和本机看到的气泡一致，退出聊天也还能看。
 */
object BubbleImage {

    /**
     * @param maxWidthPx 气泡本体最大宽度；外面还会留一圈透明边给投影和尾巴。
     */
    fun render(
        ctx: Context,
        text: String,
        style: BubbleStyle,
        outgoing: Boolean = true,
        maxWidthPx: Int = 900
    ): Bitmap? {
        val content = text.trim()
        if (content.isEmpty()) return null

        val tv = TextView(ctx)
        tv.text = content
        tv.setTextColor(style.textColor(outgoing))
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, style.textSp())
        tv.typeface = android.graphics.Typeface.DEFAULT
        tv.includeFontPadding = false
        tv.setLineSpacing(Ui.dp(ctx, 2.5f).toFloat(), 1f)
        tv.background = Ui.BubbleBg(ctx, outgoing, style)
        val ph = Ui.dp(ctx, style.padH())
        val pv = Ui.dp(ctx, style.padV())
        tv.setPadding(ph, pv, ph, pv)
        tv.maxWidth = maxWidthPx.coerceAtLeast(Ui.dp(ctx, 160f))

        val widthSpec = View.MeasureSpec.makeMeasureSpec(tv.maxWidth, View.MeasureSpec.AT_MOST)
        val heightSpec = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        tv.measure(widthSpec, heightSpec)
        var w = tv.measuredWidth.coerceAtLeast(Ui.dp(ctx, 96f))
        var h = tv.measuredHeight.coerceAtLeast(Ui.dp(ctx, 44f))
        // 超长文本不加限制会生成一张几十 MB 的图片；限制在 2200px 内，超出按比例缩小。
        val maxH = 2200
        var scale = 1f
        if (h > maxH) {
            scale = maxH.toFloat() / h
            w = (w * scale).toInt().coerceAtLeast(Ui.dp(ctx, 96f))
            h = maxH
        }

        // 留出投影/尾巴的空间，避免被图片边界裁掉。
        val pad = Ui.dp(ctx, 14f)
        val outW = w + pad * 2
        val outH = h + pad * 2
        val bmp = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(Color.TRANSPARENT)
        canvas.save()
        canvas.translate(pad.toFloat(), pad.toFloat())
        if (scale != 1f) canvas.scale(scale, scale)
        tv.layout(0, 0, w, h)
        tv.draw(canvas)
        canvas.restore()
        return bmp
    }

    /** 发送前落盘；文件名带时间，避免同一秒内两条互相覆盖。 */
    fun savePng(ctx: Context, bmp: Bitmap, key: String): java.io.File? {
        return try {
            val dir = java.io.File(ctx.cacheDir, "bubble-images")
            if (!dir.exists()) dir.mkdirs()
            val safe = key.replace(Regex("[^a-zA-Z0-9_-]"), "_").take(40)
            val f = java.io.File(dir, "bubble-" + System.currentTimeMillis() + "-" + safe + ".png")
            java.io.FileOutputStream(f).use { out ->
                bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
            }
            f
        } catch (_: Throwable) {
            null
        }
    }

    fun label(style: BubbleStyle): String =
        if (TextUtils.isEmpty(style.label)) style.key else style.label
}
