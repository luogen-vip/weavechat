package com.luogen.weavechat.ui4

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import java.util.concurrent.Executors

/**
 * 内置聊天背景：60 张真实照片，竖屏裁切，随安装包一起提供。
 *
 * 和用户自己选的图片共用同一套 ChatPrefs，只是路径写成 builtin:bg-01，
 * 这样单聊、全部聊天、恢复默认、历史记录都不需要另开一套状态。
 */
object BuiltinBackgrounds {
    class Item(val id: String, val label: String)

    private val thumbs = object : LruCache<String, Bitmap>(8 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount / 1024
    }
    private val exec = Executors.newFixedThreadPool(2)
    private val main = Handler(Looper.getMainLooper())

    private val items = listOf(
        Item("bg-01", "云海晨山"),
        Item("bg-02", "云端绿脊"),
        Item("bg-03", "浅滩日出"),
        Item("bg-04", "林间小径"),
        Item("bg-05", "星河雪山"),
        Item("bg-06", "翡翠湖"),
        Item("bg-07", "落日牧场"),
        Item("bg-08", "远海"),
        Item("bg-09", "森林木桥"),
        Item("bg-10", "雪岭云杉"),
        Item("bg-11", "山巅日光"),
        Item("bg-12", "幽谷瀑布"),
        Item("bg-13", "峭壁松林"),
        Item("bg-14", "雾蓝群山"),
        Item("bg-15", "镜湖雪峰"),
        Item("bg-16", "荒原晚云"),
        Item("bg-17", "红岩荒原"),
        Item("bg-18", "高山冷杉"),
        Item("bg-19", "绿浪丘陵"),
        Item("bg-20", "雪屋湖畔"),
        Item("bg-21", "晨曦河谷"),
        Item("bg-22", "绿岭远山"),
        Item("bg-23", "湖畔木屋"),
        Item("bg-24", "红岩公路"),
        Item("bg-25", "鹿野松林"),
        Item("bg-26", "峡谷镜湖"),
        Item("bg-27", "雪峰孤岭"),
        Item("bg-28", "镜面山湖"),
        Item("bg-29", "赤壁林海"),
        Item("bg-30", "野花微光"),
        Item("bg-31", "草原孤树"),
        Item("bg-32", "巨树根系"),
        Item("bg-33", "蕨叶森林"),
        Item("bg-34", "林间金雾"),
        Item("bg-35", "海上暮云"),
        Item("bg-36", "云中雪岭"),
        Item("bg-37", "林冠漩涡"),
        Item("bg-38", "蓝湖群岛"),
        Item("bg-39", "远山淡影"),
        Item("bg-40", "绿浪山脊"),
        Item("bg-61", "峡湾碧水"),
        Item("bg-62", "赤岩峡谷"),
        Item("bg-63", "绿丘公路"),
        Item("bg-64", "海上风暴"),
        Item("bg-65", "悬崖瀑布"),
        Item("bg-66", "雪岭营地"),
        Item("bg-67", "林间飞瀑"),
        Item("bg-68", "古堡森林"),
        Item("bg-69", "山谷公路"),
        Item("bg-70", "雾林溪流"),
        Item("bg-71", "云海山脊"),
        Item("bg-72", "海上孤岛"),
        Item("bg-73", "海岸礁石"),
        Item("bg-74", "林海山脊"),
        Item("bg-75", "碧海白浪"),
        Item("bg-76", "湖上暮色"),
        Item("bg-77", "长滩薄雾"),
        Item("bg-78", "海巷石阶"),
        Item("bg-79", "城市天际"),
        Item("bg-80", "高塔暮光")
    )

    fun all(): List<Item> = items

    fun key(id: String): String = "builtin:" + id

    fun isBuiltin(path: String): Boolean = path.startsWith("builtin:")

    fun idOf(path: String): String = path.substringAfter("builtin:", "")

    fun labelOf(path: String): String {
        val id = idOf(path)
        items.firstOrNull { it.id == id }?.let { return it.label }
        return "内置背景"
    }

    /** 缩略图后台解码；网格打开时不阻塞主线程。 */
    fun thumb(ctx: Context, path: String, maxSide: Int, cb: (Bitmap?) -> Unit) {
        val key = path + "@" + maxSide
        thumbs.get(key)?.let { cb(it); return }
        val app = ctx.applicationContext
        exec.execute {
            val bmp = decode(app, path, maxSide)
            if (bmp != null) thumbs.put(key, bmp)
            main.post { cb(bmp) }
        }
    }

    private fun assetPath(id: String): String = "backgrounds/" + id + ".jpg"

    /** 按长边限制采样解码，避免在背景选择网格里一次把 20 张 1080×1920 全解成原图。 */
    fun decode(ctx: Context, path: String, maxSide: Int): Bitmap? {
        val id = idOf(path)
        if (id.isEmpty()) return null
        val name = assetPath(id)
        return try {
            val bounds = BitmapFactory.Options()
            bounds.inJustDecodeBounds = true
            ctx.assets.open(name).use { BitmapFactory.decodeStream(it, null, bounds) }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            var sample = 1
            while (maxOf(bounds.outWidth, bounds.outHeight) / sample > maxSide * 2) sample *= 2
            val opts = BitmapFactory.Options()
            opts.inSampleSize = sample
            val bmp = ctx.assets.open(name).use { BitmapFactory.decodeStream(it, null, opts) } ?: return null
            val longSide = maxOf(bmp.width, bmp.height)
            if (longSide <= maxSide) return bmp
            val scale = maxSide.toFloat() / longSide
            val out = Bitmap.createScaledBitmap(
                bmp,
                (bmp.width * scale).toInt().coerceAtLeast(1),
                (bmp.height * scale).toInt().coerceAtLeast(1),
                true
            )
            if (out !== bmp) bmp.recycle()
            out
        } catch (_: Exception) {
            null
        } catch (_: OutOfMemoryError) {
            null
        }
    }
}
