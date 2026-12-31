package com.luogen.weavechat.util

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.concurrent.Executors
import kotlin.math.PI
import kotlin.math.atan
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.tan

/**
 * 不依赖商业地图 SDK 的静态地图缩略图：
 * 直接用 OpenStreetMap 标准瓦片，缓存到磁盘，合成以坐标为中心的 3×2 瓦片图。
 * 只用公开瓦片，不做离线全球包；没有网时明确画灰底，不伪装成地图。
 */
object MapTiles {
    // 单个瓦片最多等 4 秒：主站被墙/限流时不能把整张缩略图拖到几十秒。
    private val client = OkHttpClient.Builder()
        .connectTimeout(3, java.util.concurrent.TimeUnit.SECONDS)
        .readTimeout(4, java.util.concurrent.TimeUnit.SECONDS)
        .callTimeout(5, java.util.concurrent.TimeUnit.SECONDS)
        .build()
    private val pool = Executors.newFixedThreadPool(3)
    private val main = Handler(Looper.getMainLooper())
    private val memory = object : LruCache<String, Bitmap>(28 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }
    private val pending = java.util.concurrent.ConcurrentHashMap<String, MutableList<(Bitmap?) -> Unit>>()

    private const val TILE = 256

    private val HOSTS = arrayOf(
        "https://tile.openstreetmap.org",
        "https://tile.openstreetmap.jp",
        "https://tile.openstreetmap.de"
    )

    /**
     * 在 WebView 之前先探测哪一家 OSM 镜像能最快返回一张 0/0/0 瓦片。
     * WebView 自己对“连接挂起但不报错”的瓦片没有超时，会干等几分钟；先探测可以把这段等待压到 2 秒内。
     */
    fun fastestHost(cb: (String) -> Unit) {
        val done = java.util.concurrent.atomic.AtomicBoolean(false)
        val probeClient = OkHttpClient.Builder()
            .connectTimeout(1500, java.util.concurrent.TimeUnit.MILLISECONDS)
            .readTimeout(1800, java.util.concurrent.TimeUnit.MILLISECONDS)
            .callTimeout(2200, java.util.concurrent.TimeUnit.MILLISECONDS)
            .build()
        fun finish(host: String) {
            if (done.compareAndSet(false, true)) cb(host)
        }
        for (host in HOSTS) {
            pool.execute {
                try {
                    val req = Request.Builder().url("$host/0/0/0.png")
                        .header("User-Agent", "WeaveChat/2.7 (https://github.com/luogen-vip/weavechat)")
                        .build()
                    probeClient.newCall(req).execute().use { r ->
                        val ok = r.isSuccessful && (r.body?.bytes()?.isNotEmpty() == true)
                        if (ok) finish(host)
                    }
                } catch (_: Exception) {
                }
            }
        }
        // 全部失败也不能让页面永远不加载，2.4 秒后按主站兜底，页面内的 watchdog 还会继续切源。
        main.postDelayed({ finish(HOSTS[0]) }, 2400)
    }

    private fun tileUrl(host: String, z: Int, x: Int, y: Int): String = "$host/$z/$x/$y.png"

    private fun tileKey(z: Int, x: Int, y: Int) = "$z/$x/$y"

    private fun diskFile(c: Context, z: Int, x: Int, y: Int): File {
        val d = File(c.cacheDir, "map-tiles/$z/$x")
        if (!d.exists()) d.mkdirs()
        return File(d, "$y.png")
    }

    private fun loadTile(c: Context, z: Int, x: Int, y: Int, cb: (Bitmap?) -> Unit) {
        val n = 1 shl z
        val xx = ((x % n) + n) % n
        val yy = y.coerceIn(0, n - 1)
        val key = tileKey(z, xx, yy)
        memory.get(key)?.let { cb(it); return }
        val waiting = pending[key]
        if (waiting != null) {
            waiting.add(cb)
            return
        }
        pending[key] = mutableListOf(cb)
        pool.execute {
            var bmp: Bitmap? = null
            val f = diskFile(c, z, xx, yy)
            try {
                if (f.exists() && f.length() > 0) {
                    bmp = BitmapFactory.decodeFile(f.absolutePath)
                }
                if (bmp == null) {
                    // 主站限流/被墙时依次换日本/德国 OSM 镜像，都是标准 OSM 瓦片。
                    for (host in HOSTS) {
                        try {
                            val req = Request.Builder().url(tileUrl(host, z, xx, yy))
                                .header("User-Agent", "WeaveChat/2.6 (https://github.com/luogen-vip/weavechat)")
                                .build()
                            client.newCall(req).execute().use { r ->
                                if (r.isSuccessful) {
                                    val bytes = r.body?.bytes()
                                    if (bytes != null && bytes.isNotEmpty()) {
                                        val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                                        if (decoded != null) {
                                            bmp = decoded
                                            try { f.writeBytes(bytes) } catch (_: Exception) {}
                                        }
                                    }
                                }
                            }
                        } catch (_: Exception) {
                        }
                        if (bmp != null) break
                    }
                }
            } catch (_: Throwable) {
            }
            val out = bmp
            if (out != null) memory.put(key, out)
            main.post {
                val list = pending.remove(key)
                if (list != null) for (xcb in list) xcb(out)
            }
        }
    }

    /** 经纬度 -> 某缩放级别的浮点像素坐标。 */
    private fun pixel(lat: Double, lon: Double, z: Int): Pair<Double, Double> {
        val n = 256.0 * (1 shl z)
        val x = (lon + 180.0) / 360.0 * n
        val s = sin(lat.coerceIn(-85.05112878, 85.05112878) * PI / 180.0)
        val y = (0.5 - ln((1 + s) / (1 - s)) / (4 * PI)) * n
        return x to y
    }

    /**
     * 生成一张以坐标为中心的地图缩略图。
     * 3×2 瓦片拼成 768×512，再裁出目标尺寸；这样无论坐标落在瓦片哪个角，标记都在画面中心。
     */
    fun preview(c: Context, lat: Double, lon: Double, width: Int, height: Int, zoom: Int = 15,
                cb: (Bitmap?) -> Unit) {
        val z = zoom.coerceIn(2, 18)
        val (px, py) = pixel(lat, lon, z)
        val left = (px - width / 2.0).toInt()
        val top = (py - height / 2.0).toInt()
        val startX = floor(left / TILE.toDouble()).toInt()
        val startY = floor(top / TILE.toDouble()).toInt()
        val cols = 3
        val rows = 2
        val tiles = arrayOfNulls<Bitmap>(cols * rows)
        val done = java.util.concurrent.atomic.AtomicInteger(0)
        val total = cols * rows
        for (row in 0 until rows) {
            for (col in 0 until cols) {
                val idx = row * cols + col
                loadTile(c, z, startX + col, startY + row) { b ->
                    tiles[idx] = b
                    if (done.incrementAndGet() == total) {
                        val out = compose(lat, lon, width, height, z, px, py, startX, startY, tiles)
                        cb(out)
                    }
                }
            }
        }
    }

    private fun compose(
        lat: Double, lon: Double, width: Int, height: Int, z: Int,
        px: Double, py: Double, startX: Int, startY: Int, tiles: Array<Bitmap?>
    ): Bitmap {
        val cols = 3
        val rows = 2
        val mosaic = Bitmap.createBitmap(cols * TILE, rows * TILE, Bitmap.Config.ARGB_8888)
        val c = Canvas(mosaic)
        c.drawColor(0xFFE8E4DC.toInt())
        var any = false
        for (row in 0 until rows) {
            for (col in 0 until cols) {
                val b = tiles[row * cols + col]
                if (b != null) {
                    c.drawBitmap(b, (col * TILE).toFloat(), (row * TILE).toFloat(), null)
                    any = true
                } else {
                    val p = Paint()
                    p.color = 0xFFD9D4CA.toInt()
                    c.drawRect(
                        (col * TILE).toFloat(), (row * TILE).toFloat(),
                        ((col + 1) * TILE).toFloat(), ((row + 1) * TILE).toFloat(), p
                    )
                }
            }
        }
        val out = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val oc = Canvas(out)
        val srcLeft = (px - startX * TILE - width / 2.0).toInt()
        val srcTop = (py - startY * TILE - height / 2.0).toInt()
        val src = android.graphics.Rect(srcLeft, srcTop, srcLeft + width, srcTop + height)
        val dst = RectF(0f, 0f, width.toFloat(), height.toFloat())
        oc.drawBitmap(mosaic, src, dst, null)
        mosaic.recycle()

        // 中心标记：外白圈 + 主色圆点 + 小三角，和 App 的硬边视觉一致。
        val cx = width / 2f
        val cy = height / 2f
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.color = 0xFFFFFFFF.toInt()
        oc.drawCircle(cx, cy - 8f, 13f, p)
        p.color = 0xFF1B6EF3.toInt()
        oc.drawCircle(cx, cy - 8f, 9f, p)
        p.color = 0xFFFFFFFF.toInt()
        oc.drawCircle(cx, cy - 8f, 3.2f, p)
        val tri = Path()
        tri.moveTo(cx - 6f, cy + 4f)
        tri.lineTo(cx + 6f, cy + 4f)
        tri.lineTo(cx, cy + 14f)
        tri.close()
        p.color = 0xFF1B6EF3.toInt()
        oc.drawPath(tri, p)
        // 左下角比例/来源标识，避免看起来像自有地图数据。
        p.color = 0xAA000000.toInt()
        oc.drawRoundRect(RectF(6f, height - 22f, 104f, height - 6f), 5f, 5f, p)
        p.color = Color.WHITE
        p.textSize = 9f
        oc.drawText("OpenStreetMap", 11f, height - 10f, p)
        if (!any) {
            p.color = 0xCCFFFFFF.toInt()
            p.textSize = 12f
            oc.drawText("地图瓦片加载失败", 12f, 24f, p)
        }
        return out
    }

    /** 外部地图打开：优先 geo: 坐标，找不到地图应用就返回 false。 */
    fun externalIntent(lat: Double, lon: Double, label: String): android.content.Intent {
        val q = if (label.isBlank()) "$lat,$lon" else "$lat,$lon($label)"
        val uri = android.net.Uri.parse("geo:$lat,$lon?q=$lat,$lon" + if (label.isBlank()) "" else "(${android.net.Uri.encode(label)})")
        val i = android.content.Intent(android.content.Intent.ACTION_VIEW, uri)
        i.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        return i
    }
}
