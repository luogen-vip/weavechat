package com.luogen.weavechat.ui4

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import java.io.File
import java.io.FileOutputStream

/**
 * 用户自己导入的静态/动态贴纸。文件存在应用私有目录，删除只删用户导入的，
 * 内置的 assets/stickers 永远不动；面板与发送都按 custom: 前缀识别。
 */
object CustomStickers {
    private const val DIR = "custom_stickers"
    private const val MAX_BYTES = 12L * 1024 * 1024

    fun dir(ctx: Context): File = File(ctx.filesDir, DIR).also { if (!it.exists()) it.mkdirs() }

    private fun kindOf(name: String): Boolean =
        name.endsWith(".webp", true) || name.endsWith(".gif", true) || name.endsWith(".apng", true)

    fun entries(ctx: Context): List<EmojiEntry> {
        val files = dir(ctx).listFiles()?.filter { it.isFile && it.length() > 0 } ?: return emptyList()
        return files.sortedBy { it.name }.map { f ->
            val animated = kindOf(f.name)
            EmojiEntry(
                "🧩",
                f.nameWithoutExtension,
                if (animated) EmojiCatalog.STICKER_ANIMATED else EmojiCatalog.STICKER_STATIC,
                animated,
                true,
                "自定义 导入 " + f.nameWithoutExtension,
                "custom:" + f.absolutePath
            )
        }
    }

    /** 复制用户选中的图片到私有目录；格式只按扩展名区分静态/动态，内容由系统解码器校验。 */
    fun import(ctx: Context, uri: Uri, fallbackMime: String?): Result<String> {
        return try {
        val name = queryName(ctx, uri) ?: "custom"
        val ext = when {
            name.contains('.') -> name.substring(name.lastIndexOf('.')).lowercase()
            (fallbackMime ?: "").contains("gif") -> ".gif"
            (fallbackMime ?: "").contains("webp") -> ".webp"
            else -> ".png"
        }
        val allowed = setOf(".png", ".jpg", ".jpeg", ".webp", ".gif", ".apng", ".bmp", ".heic", ".heif")
        val useExt = if (ext in allowed) ext else ".png"
        val dst = File(dir(ctx), "cs_" + System.currentTimeMillis() + "_" +
            (name.substringBeforeLast('.').take(12).ifEmpty { "sticker" }) + useExt)
        ctx.contentResolver.openInputStream(uri).use { input ->
            if (input == null) return Result.failure(Exception("这个文件读不出来"))
            FileOutputStream(dst).use { out ->
                val buf = ByteArray(64 * 1024)
                var total = 0L
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    total += n
                    if (total > MAX_BYTES) {
                        dst.delete()
                        return Result.failure(Exception("贴纸文件超过 12MB，换一张小一点的"))
                    }
                    out.write(buf, 0, n)
                }
            }
        }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(dst.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            dst.delete()
            return Result.failure(Exception("这不是一张能识别的图片"))
        }
        Result.success(dst.name)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    fun delete(ctx: Context, asset: String): Boolean {
        if (!asset.startsWith("custom:")) return false
        val f = File(asset.removePrefix("custom:"))
        return f.parentFile?.absolutePath == dir(ctx).absolutePath && f.delete()
    }

    private fun queryName(ctx: Context, uri: Uri): String? = try {
        ctx.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
    } catch (_: Exception) {
        null
    }
}
