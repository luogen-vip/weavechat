package com.luogen.weavechat.ui4

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import android.util.LruCache
import android.graphics.ImageDecoder
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/** 把 assets 里的贴纸复制成可发送的缓存文件，并给面板提供真实缩略图。 */
object StickerAssets {
    /** 贴纸面板只解码首帧缩略图；187 个动态 WebP 各自建 AnimatedImageDrawable 会卡近 1 秒。 */
    private val thumbs = object : LruCache<String, Bitmap>(36 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    private val warmer = Executors.newSingleThreadExecutor { r ->
        Thread(r, "sticker-thumbs").also { it.isDaemon = true; it.priority = Thread.MIN_PRIORITY }
    }
    private val warming = AtomicBoolean(false)

    /** 面板打开时后台预热所有贴纸首帧；用户切到静态/动态贴纸页时不再同步解码一排。 */
    fun warm(ctx: Context, assets: List<String>) {
        if (!warming.compareAndSet(false, true)) return
        val app = ctx.applicationContext
        warmer.execute {
            try {
                for (a in assets) {
                    if (Thread.currentThread().isInterrupted) break
                    thumb(app, a)
                }
            } finally {
                warming.set(false)
            }
        }
    }

    fun thumb(ctx: Context, asset: String, edgePx: Int = 150): Bitmap? {
        val key = asset + "@" + edgePx
        thumbs.get(key)?.let { return it }
        if (asset.startsWith("custom:")) {
            val bmp = decodeFile(File(asset.removePrefix("custom:")), edgePx)
            if (bmp != null) thumbs.put(key, bmp)
            return bmp
        }
        val bmp = try {
            if (Build.VERSION.SDK_INT >= 28) {
                ImageDecoder.decodeBitmap(ImageDecoder.createSource(ctx.assets, asset)) { decoder, info, _ ->
                    val w = info.size.width
                    val h = info.size.height
                    val max = maxOf(w, h).coerceAtLeast(1)
                    val scale = (edgePx.toFloat() / max).coerceAtMost(1f)
                    decoder.setTargetSize(
                        (w * scale).toInt().coerceAtLeast(1),
                        (h * scale).toInt().coerceAtLeast(1)
                    )
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                }
            } else {
                ctx.assets.open(asset).use { input ->
                    val o = BitmapFactory.Options()
                    o.inSampleSize = 2
                    BitmapFactory.decodeStream(input, null, o)
                }
            }
        } catch (_: Throwable) {
            null
        }
        if (bmp != null) thumbs.put(key, bmp)
        return bmp
    }
    private fun decodeFile(f: File, edgePx: Int): Bitmap? {
        if (!f.exists() || f.length() <= 0) return null
        return try {
            val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(f.absolutePath, o)
            var sample = 1
            while (maxOf(o.outWidth, o.outHeight) / (sample * 2) >= edgePx) sample *= 2
            val real = BitmapFactory.Options().apply { inSampleSize = sample }
            BitmapFactory.decodeFile(f.absolutePath, real)
        } catch (_: Throwable) {
            null
        }
    }

    fun copy(ctx: Context, asset: String): File? {
        if (asset.startsWith("custom:")) {
            val f = File(asset.removePrefix("custom:"))
            return if (f.exists() && f.length() > 0) f else null
        }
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
