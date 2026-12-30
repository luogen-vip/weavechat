package com.luogen.weavechat.util

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.RectF
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import com.luogen.weavechat.core.Core
import com.luogen.weavechat.proto.ChatBackend
import java.io.InputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/** 头像 / 图片加载：mxc://、vcard:、http(s)、content: 统一入口，带内存缓存。 */
class ImageCache private constructor(ctx: Context) {
    fun interface Cb {
        fun onBitmap(bmp: Bitmap?)
    }

    private val app: Context = ctx.applicationContext
    private val cache: LruCache<String, Bitmap>
    private val pool = Executors.newFixedThreadPool(2)
    private val main = Handler(Looper.getMainLooper())
    private val pending = ConcurrentHashMap<String, MutableList<Cb>>()

    init {
        val max = (Runtime.getRuntime().maxMemory() / 8).toInt()
        cache = object : LruCache<String, Bitmap>(minOf(max, 64 * 1024 * 1024)) {
            override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
        }
    }

    fun peek(url: String?): Bitmap? = url?.let { cache.get(it) }

    fun load(accountId: String, url: String?, cb: Cb) {
        if (url.isNullOrEmpty()) {
            cb.onBitmap(null)
            return
        }
        val hit = cache.get(url)
        if (hit != null) {
            cb.onBitmap(hit)
            return
        }
        val existing = pending[url]
        if (existing != null) {
            existing.add(cb)
            return
        }
        val list = mutableListOf(cb)
        pending[url] = list
        pool.execute {
            var bmp: Bitmap? = null
            try {
                bmp = decode(accountId, url)
            } catch (_: Throwable) {
                // OutOfMemoryError 不是 Exception；不接住会让整个图片线程池直接挂掉。
            }
            val result = bmp
            if (result != null) cache.put(url, result)
            main.post {
                val waiters = pending.remove(url)
                if (waiters != null) for (c in waiters) c.onBitmap(result)
            }
        }
    }

    @Throws(Exception::class)
    private fun decode(accountId: String, url: String): Bitmap? {
        val bounds = BitmapFactory.Options()
        bounds.inJustDecodeBounds = true
        open(accountId, url)?.use { input ->
            BitmapFactory.decodeStream(input, null, bounds)
        }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        // 先算采样率再解码，别把整张原图读进内存再缩——大图会直接 OOM。
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 2048) sample *= 2
        val o = BitmapFactory.Options()
        o.inSampleSize = sample
        o.inPreferredConfig = Bitmap.Config.ARGB_8888
        var bmp = open(accountId, url)?.use { input ->
            BitmapFactory.decodeStream(input, null, o)
        } ?: return null
        if (maxOf(bmp.width, bmp.height) > 2048) {
            val scale = 2048f / maxOf(bmp.width, bmp.height)
            val small = Bitmap.createScaledBitmap(
                bmp,
                Math.round(bmp.width * scale),
                Math.round(bmp.height * scale),
                true
            )
            if (small !== bmp) bmp.recycle()
            bmp = small
        }
        return bmp
    }

    private fun open(accountId: String, url: String): InputStream? {
        if (url.startsWith("content:") || url.startsWith("file:")) {
            return app.contentResolver.openInputStream(Uri.parse(url))
        }
        val b: ChatBackend = Core.get(app).backend(accountId) ?: return null
        return b.openMedia(url)
    }

    companion object {
        @Volatile
        private var instance: ImageCache? = null

        @JvmStatic
        @Synchronized
        fun get(ctx: Context): ImageCache {
            var i = instance
            if (i == null) {
                i = ImageCache(ctx.applicationContext)
                instance = i
            }
            return i
        }

        @JvmStatic
        fun round(src: Bitmap?, size: Int): Bitmap? {
            if (src == null) return null
            val out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            val c = Canvas(out)
            val p = Paint(Paint.ANTI_ALIAS_FLAG)
            c.drawCircle(size / 2f, size / 2f, size / 2f, p)
            p.xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_IN)
            val dst = RectF(0f, 0f, size.toFloat(), size.toFloat())
            c.drawBitmap(src, null, dst, p)
            return out
        }

        @JvmStatic
        fun centerCrop(src: Bitmap?, w: Int, h: Int, radius: Float): Bitmap? {
            if (src == null) return null
            val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val c = Canvas(out)
            val p = Paint(Paint.ANTI_ALIAS_FLAG)
            val dst = RectF(0f, 0f, w.toFloat(), h.toFloat())
            c.drawRoundRect(dst, radius, radius, p)
            p.xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_IN)
            val scale = maxOf(w / src.width.toFloat(), h / src.height.toFloat())
            val sw = (w / scale).toInt()
            val sh = (h / scale).toInt()
            val left = maxOf(0, (src.width - sw) / 2)
            val top = maxOf(0, (src.height - sh) / 2)
            val srcRect = Rect(left, top, minOf(src.width, left + sw), minOf(src.height, top + sh))
            c.drawBitmap(src, srcRect, dst, p)
            return out
        }
    }
}
