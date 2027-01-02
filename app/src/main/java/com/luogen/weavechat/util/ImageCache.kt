package com.luogen.weavechat.util

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.drawable.Drawable
import android.graphics.ImageDecoder
import android.os.Build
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
    private val pool = Executors.newFixedThreadPool(4)
    private val main = Handler(Looper.getMainLooper())
    private val pending = ConcurrentHashMap<String, MutableList<Cb>>()
    /** 最近解码失败的地址：失败不要每次滑动都重新下载，否则列表会被拖卡。 */
    private val failed = ConcurrentHashMap<String, Long>()
    /** 动态 WebP 原始字节，避免每次复用行都重新走网络。 */
    private val animBytes = object : LruCache<String, ByteArray>(48 * 1024 * 1024) {
        override fun sizeOf(key: String, value: ByteArray): Int = value.size
    }
    /** 解码过的原图写进磁盘；进程重启/内存回收后仍能先显示旧图，不再空白。 */
    private val mediaDir = java.io.File(app.cacheDir, "media-cache")
    private val diskWrites = java.util.concurrent.atomic.AtomicInteger(0)

    init {
        val max = (Runtime.getRuntime().maxMemory() / 8).toInt()
        cache = object : LruCache<String, Bitmap>(minOf(max, 64 * 1024 * 1024)) {
            override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
        }
    }

    fun peek(url: String?): Bitmap? = url?.let { cache.get(it) }

    /** 头像重新上传后，旧的内存缓存必须清掉，否则“我”的页面会一直显示旧图。 */
    /** 回到前台/重新进会话时清掉失败冷却，头像有就重新加载，不被 30 秒冷却挡住。 */
    fun retryFailed() {
        failed.clear()
    }

    /** 清理存储后不能还留着已解码的位图，否则界面看起来“没清干净”。磁盘文件由清理器删除。 */
    fun clearMemory() {
        cache.evictAll()
        croppedCache.evictAll()
        animBytes.evictAll()
        failed.clear()
    }

    fun invalidate(url: String?) {
        if (!url.isNullOrEmpty()) {
            cache.remove(url)
            failed.remove(url)
            try { mediaDisk(url).delete() } catch (_: Exception) {}
            // 裁剪结果也按这个 URL 缓存，头像换了以后不能继续贴旧脸。
            val snap = croppedCache.snapshot()
            for ((k, _) in snap) {
                if (k.startsWith(url + "|")) croppedCache.remove(k)
            }
        }
    }

    /**
     * [fallbackUrl] 只在主地址打不开时使用。自己发的图片/贴纸本地 content:// 权限过期、
     * 文件被清理后，主地址会一直失败；以前这里不回落，消息就永久空白。
     */
    fun load(accountId: String, url: String?, fallbackUrl: String? = null, retry: Boolean = false, cb: Cb) {
        if (url.isNullOrEmpty()) {
            cb.onBitmap(null)
            return
        }
        val hit = cache.get(url)
        if (hit != null) {
            cb.onBitmap(hit)
            return
        }
        val fAt = failed[url]
        if (!retry && fAt != null && System.currentTimeMillis() - fAt < 8_000L) {
            cb.onBitmap(null)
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
                // 本地文件失效时用同一张图片的远端地址兜底；成功结果同时记到主地址，
                // 下一次滑动/重进会话不用再试一次坏路径。
                if (bmp == null && !fallbackUrl.isNullOrEmpty() && fallbackUrl != url) {
                    bmp = decode(accountId, fallbackUrl)
                    if (bmp != null) cache.put(fallbackUrl, bmp)
                }
            } catch (_: Throwable) {
                // OutOfMemoryError 不是 Exception；不接住会让整个图片线程池直接挂掉。
            }
            val result = bmp
            if (result != null) {
                cache.put(url, result)
                failed.remove(url)
            } else {
                failed[url] = System.currentTimeMillis()
            }
            main.post {
                val waiters = pending.remove(url)
                if (waiters != null) for (c in waiters) c.onBitmap(result)
            }
        }
    }

    /**
     * 收到别人发来的动态贴纸时，ImageCache.load() 只会返回第一帧 Bitmap。
     * 这里保留原始 WebP 字节并按系统能力解码成 AnimatedImageDrawable，聊天列表里也继续动。
     */
    fun animatedDrawable(accountId: String, url: String?, fallbackUrl: String? = null, cb: (Drawable?) -> Unit) {
        if (url.isNullOrEmpty()) {
            cb(null)
            return
        }
        if (Build.VERSION.SDK_INT < 28) {
            cb(null)
            return
        }
        val ready = animBytes.get(url)
        if (ready != null) {
            decodeAnimated(ready, cb)
            return
        }
        pool.execute {
            var raw: ByteArray? = null
            // 动态贴纸回落不能每次都重新下载：原始 WebP 同时写进磁盘，
            // 上滑再回来时先从本地取，避免 RecyclerView 复用后出现空白。
            val disk = animDisk(url)
            if (disk.exists() && disk.length() > 0) {
                try { raw = disk.readBytes() } catch (_: Throwable) {}
            }
            if (raw == null) {
                try {
                    raw = open(accountId, url)?.use { it.readBytes() }
                } catch (_: Throwable) {
                }
                // 本地动态贴纸文件丢失时，远端同一张 WebP 还能继续动。
                if ((raw == null || raw.isEmpty()) && !fallbackUrl.isNullOrEmpty() && fallbackUrl != url) {
                    try {
                        raw = open(accountId, fallbackUrl)?.use { it.readBytes() }
                    } catch (_: Throwable) {
                    }
                }
                if (raw != null && raw.isNotEmpty()) {
                    try { disk.parentFile?.mkdirs(); disk.writeBytes(raw) } catch (_: Throwable) {}
                }
            }
            val bytes = raw
            if (bytes != null && bytes.isNotEmpty()) animBytes.put(url, bytes)
            if (bytes == null) {
                main.post { cb(null) }
                return@execute
            }
            var d: Drawable? = null
            if (Build.VERSION.SDK_INT >= 28) {
                try {
                    d = ImageDecoder.decodeDrawable(ImageDecoder.createSource(java.nio.ByteBuffer.wrap(bytes)))
                } catch (_: Throwable) {
                }
            }
            val out = d
            main.post { cb(out) }
        }
    }

    private fun animDisk(url: String): java.io.File {
        val name = "anim-" + Integer.toHexString(url.hashCode()) + ".webp"
        return java.io.File(java.io.File(app.cacheDir, "anim-stickers"), name)
    }

    private fun decodeAnimated(bytes: ByteArray, cb: (Drawable?) -> Unit) {
        pool.execute {
            var d: Drawable? = null
            if (Build.VERSION.SDK_INT >= 28) {
                try {
                    d = ImageDecoder.decodeDrawable(ImageDecoder.createSource(java.nio.ByteBuffer.wrap(bytes)))
                } catch (_: Throwable) {
                }
            }
            val out = d
            main.post { cb(out) }
        }
    }

    /** 查看器要原始字节解码动态图，不能只拿 Bitmap；失败返回 null。 */
    fun bytes(accountId: String, url: String): ByteArray? {
        return try {
            open(accountId, url)?.use { it.readBytes() }
        } catch (_: Throwable) {
            null
        }
    }

    @Throws(Exception::class)
    private fun decode(accountId: String, url: String): Bitmap? {
        // 先读磁盘缓存：同一张头像/图片只要成功解码过一次，重启 App、内存被系统
        // 回收、列表来回滑动都不该退回 # / 空白。网络只在磁盘没有时才走。
        var raw: ByteArray? = null
        val disk = if (url.startsWith("content:") || url.startsWith("file:") ||
            url.startsWith("/")) null else mediaDisk(url)
        if (disk != null && disk.exists() && disk.length() > 0) {
            try { raw = disk.readBytes() } catch (_: Throwable) {}
        }
        if (raw == null || raw.isEmpty()) {
            // 只打开一次、只读一次：以前先读一遍算尺寸，再打开读一遍解码，网络图片要下两次。
            raw = open(accountId, url)?.use { it.readBytes() }
            if (raw != null && raw.isNotEmpty() && disk != null) {
                try {
                    disk.parentFile?.mkdirs()
                    disk.writeBytes(raw)
                    if (diskWrites.incrementAndGet() % 40 == 0) trimDisk()
                } catch (_: Throwable) {}
            }
        }
        val bytes = raw ?: return null
        if (bytes.isEmpty()) return null
        val bounds = BitmapFactory.Options()
        bounds.inJustDecodeBounds = true
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / sample > MAX_EDGE) sample *= 2
        val o = BitmapFactory.Options()
        o.inSampleSize = sample
        o.inPreferredConfig = Bitmap.Config.ARGB_8888
        var bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o) ?: return null
        val edge = maxOf(bmp.width, bmp.height)
        if (edge > MAX_EDGE) {
            val scale = MAX_EDGE.toFloat() / edge
            val small = Bitmap.createScaledBitmap(
                bmp,
                maxOf(1, Math.round(bmp.width * scale)),
                maxOf(1, Math.round(bmp.height * scale)),
                true
            )
            if (small !== bmp) bmp.recycle()
            bmp = small
        }
        return bmp
    }

    private fun mediaDisk(url: String): java.io.File {
        val name = "img-" + Integer.toHexString(url.hashCode()) + "-" + url.length + ".bin"
        return java.io.File(mediaDir, name)
    }

    /** 磁盘缓存按 512MB 上限粗清理：只删最旧文件，不碰用户真正保存的附件。 */
    private fun trimDisk() {
        try {
            val files = mediaDir.listFiles()?.filter { it.isFile } ?: return
            var total = files.sumOf { it.length() }
            if (total <= MAX_DISK) return
            files.sortedBy { it.lastModified() }.forEach { f ->
                if (total <= MAX_DISK * 3 / 4) return@forEach
                total -= f.length()
                f.delete()
            }
        } catch (_: Throwable) {
        }
    }

    private fun open(accountId: String, url: String): InputStream? {
        if (url.startsWith("content:") || url.startsWith("file:")) {
            return app.contentResolver.openInputStream(Uri.parse(url))
        }
        if (url.startsWith("/")) {
            val f = java.io.File(url)
            return if (f.exists()) java.io.FileInputStream(f) else null
        }
        val b: ChatBackend = Core.get(app).backend(accountId) ?: return null
        return b.openMedia(url)
    }

    companion object {
        /** 聊天/头像里能显示的最大边长；再大的图先缩小再解码，避免几十兆的位图把界面拖死。 */
        private const val MAX_EDGE = 1280
        private const val MAX_DISK = 512L * 1024 * 1024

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

        private val croppedCache = LruCache<String, Bitmap>(128)

        /** 会话列表头像裁剪结果按“地址+尺寸”缓存，不要每次刷新列表都重新裁一张。 */
        @JvmStatic
        fun cropped(key: String?, src: Bitmap, w: Int, radius: Float): Bitmap? {
            val k = "$key|$w"
            croppedCache.get(k)?.let { return it }
            val out = centerCrop(src, w, w, radius) ?: return null
            croppedCache.put(k, out)
            return out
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
