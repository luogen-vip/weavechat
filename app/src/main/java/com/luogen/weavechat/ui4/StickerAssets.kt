package com.luogen.weavechat.ui4

import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import android.graphics.ImageDecoder
import java.io.File
import java.io.FileOutputStream

/** 把 assets 里的贴纸复制成可发送的缓存文件，并给面板提供真实缩略图。 */
object StickerAssets {
    fun copy(ctx: Context, asset: String): File? {
        return try {
            val name = asset.substringAfterLast('/')
            val dir = File(ctx.cacheDir, "stickers")
            if (!dir.exists()) dir.mkdirs()
            val out = File(dir, name)
            if (out.exists() && out.length() > 0) return out
            ctx.assets.open(asset).use { input ->
                FileOutputStream(out).use { o -> input.copyTo(o) }
            }
            out
        } catch (_: Exception) {
            null
        }
    }

    fun drawable(ctx: Context, asset: String): Drawable? {
        return try {
            if (Build.VERSION.SDK_INT >= 28) {
                val src = ImageDecoder.createSource(ctx.assets, asset)
                val d = ImageDecoder.decodeDrawable(src)
                if (d is AnimatedImageDrawable) {
                    d.repeatCount = AnimatedImageDrawable.REPEAT_INFINITE
                    d.start()
                }
                d
            } else {
                ctx.assets.open(asset).use { input ->
                    val bmp = BitmapFactory.decodeStream(input)
                    if (bmp == null) null else BitmapDrawable(ctx.resources, bmp)
                }
            }
        } catch (_: Exception) {
            null
        }
    }
}
