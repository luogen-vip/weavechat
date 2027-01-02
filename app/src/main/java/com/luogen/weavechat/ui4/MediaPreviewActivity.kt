package com.luogen.weavechat.ui4

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import com.luogen.weavechat.util.ImageCache
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 图片/视频大图预览：缩放、视频直接播放、当前项勾选/取消，返回后不丢选择。 */
class MediaPreviewActivity : Activity() {
    private lateinit var uris: List<Uri>
    private lateinit var names: List<String>
    private lateinit var kinds: List<String>
    private var index = 0
    private val selected = LinkedHashSet<String>()
    private lateinit var stage: FrameLayout
    private lateinit var title: TextView
    private lateinit var selectBtn: TextView
    private lateinit var count: TextView
    private var player: ExoPlayer? = null
    private var image: ZoomImageView? = null
    private var playerView: PlayerView? = null
    private var gifAnim = false

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        Theme.load(this)
        Theme.window(this)
        val raw = intent.getStringArrayListExtra("uris").orEmpty()
        uris = raw.mapNotNull { try { Uri.parse(it) } catch (_: Exception) { null } }
        if (uris.isEmpty()) { finish(); return }
        names = intent.getStringArrayListExtra("names").orEmpty()
        kinds = intent.getStringArrayListExtra("kinds").orEmpty()
        intent.getStringArrayListExtra("selected")?.forEach { selected.add(it) }
        index = intent.getIntExtra("index", 0).coerceIn(0, uris.size - 1)
        gifAnim = intent.getBooleanExtra("gif_anim", false)
        setContentView(build())
        show(index)
    }

    private fun build(): View {
        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setBackgroundColor(0xFF07080A.toInt())
        root.setPadding(Ui.dp(this, 8f), Ui.dp(this, 18f), Ui.dp(this, 8f), Ui.dp(this, 8f))
        val top = Ui.row(this)
        top.gravity = Gravity.CENTER_VERTICAL
        val back = Ui.title(this, "←", 25f, 0xFFFFFFFF.toInt())
        back.setPadding(Ui.dp(this, 4f), 0, Ui.dp(this, 10f), 0)
        back.setOnClickListener { finishWithResult() }
        top.addView(back)
        title = Ui.text(this, "", 14f, 0xFFF2F4F8.toInt())
        title.maxLines = 1
        top.addView(title, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        top.addView(Ui.pill(this, "信息", false, Runnable { showInfo() }))
        root.addView(top)

        stage = FrameLayout(this)
        stage.setBackgroundColor(0xFF000000.toInt())
        root.addView(stage, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        val bottom = Ui.row(this)
        bottom.gravity = Gravity.CENTER_VERTICAL
        bottom.setPadding(0, Ui.dp(this, 8f), 0, 0)
        val prev = Ui.title(this, "‹", 30f, 0xFFFFFFFF.toInt())
        prev.setPadding(Ui.dp(this, 20f), 0, Ui.dp(this, 20f), 0)
        prev.setOnClickListener { show(index - 1) }
        bottom.addView(prev)
        count = Ui.mono(this, "", 10f, 0xFFB9C0CB.toInt())
        count.gravity = Gravity.CENTER
        bottom.addView(count, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        selectBtn = Ui.pill(this, "", false, Runnable { toggleCurrent() })
        bottom.addView(selectBtn)
        val next = Ui.title(this, "›", 30f, 0xFFFFFFFF.toInt())
        next.setPadding(Ui.dp(this, 20f), 0, Ui.dp(this, 20f), 0)
        next.setOnClickListener { show(index + 1) }
        bottom.addView(next)
        root.addView(bottom)
        return root
    }

    private fun show(pos: Int) {
        if (pos < 0 || pos >= uris.size) return
        index = pos
        releasePlayer()
        stage.removeAllViews()
        val uri = uris[index]
        val name = names.getOrNull(index) ?: mediaName(uri)
        title.text = name
        count.text = (index + 1).toString() + " / " + uris.size + if (selected.contains(uri.toString())) " · 已选" else ""
        selectBtn.text = if (selected.contains(uri.toString())) "取消选中" else "选中"
        selectBtn.background = Theme.round(
            if (selected.contains(uri.toString())) Theme.ACCENT else 0xCC20242C.toInt(), this, 18f
        )
        if (kinds.getOrNull(index) == "video") showVideo(uri) else showImage(uri)
    }

    private fun showImage(uri: Uri) {
        val z = ZoomImageView(this)
        z.onSwipe = { dir -> show(index + dir) }
        stage.addView(z, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        image = z
        if (gifAnim && Build.VERSION.SDK_INT >= 28) {
            try {
                val d = ImageDecoder.decodeDrawable(ImageDecoder.createSource(contentResolver, uri))
                if (d is android.graphics.drawable.AnimatedImageDrawable) {
                    d.repeatCount = android.graphics.drawable.AnimatedImageDrawable.REPEAT_INFINITE
                    d.start()
                }
                z.setImageDrawable(d)
                z.scaleType = ImageView.ScaleType.FIT_CENTER
                return
            } catch (_: Exception) {
            }
        }
        z.setImageResource(android.R.color.transparent)
        ImageCache.get(this).load("", uri.toString(), retry = true) { bmp ->
            runOnUiThread {
                if (image === z) {
                    if (bmp != null) {
                        z.setImageBitmap(bmp)
                        z.scaleType = ImageView.ScaleType.FIT_CENTER
                    } else {
                        Ui.notice(this, "这张图片打不开")
                    }
                }
            }
        }
    }

    private fun showVideo(uri: Uri) {
        try {
            val p = ExoPlayer.Builder(this).build()
            val pv = PlayerView(this)
            pv.player = p
            pv.useController = true
            pv.setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING)
            stage.addView(pv, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            p.setMediaItem(MediaItem.fromUri(uri))
            p.prepare()
            p.playWhenReady = true
            player = p
            playerView = pv
        } catch (e: Exception) {
            Ui.notice(this, "这个视频打不开：" + (e.message ?: "格式不支持"))
        }
    }

    private fun toggleCurrent() {
        val key = uris[index].toString()
        if (!selected.remove(key)) selected.add(key)
        show(index)
    }

    private fun showInfo() {
        val uri = uris[index]
        var name = names.getOrNull(index).orEmpty()
        var size = 0L
        var date = 0L
        try {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    name = c.getString(0) ?: name
                    size = c.getLong(1)
                }
            }
        } catch (_: Exception) {
        }
        try {
            contentResolver.query(uri, arrayOf(MediaStore.MediaColumns.DATE_MODIFIED), null, null, null)?.use { c ->
                if (c.moveToFirst()) date = c.getLong(0) * 1000L
            }
        } catch (_: Exception) {
        }
        var resolution = ""
        if (kinds.getOrNull(index) == "video") {
            try {
                val r = MediaMetadataRetriever()
                r.setDataSource(this, uri)
                val w = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH) ?: ""
                val h = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT) ?: ""
                val d = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION) ?: ""
                resolution = w + "×" + h + if (d.isNotEmpty()) " · " + d.toLong() / 1000 + " 秒" else ""
                r.release()
            } catch (_: Exception) {
            }
        } else {
            try {
                val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, o) }
                if (o.outWidth > 0) resolution = o.outWidth.toString() + "×" + o.outHeight
            } catch (_: Exception) {
            }
        }
        val df = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault())
        val lines = ArrayList<String>()
        lines.add("文件名：" + (name.ifEmpty { "未命名" }))
        lines.add("类型：" + if (kinds.getOrNull(index) == "video") "视频" else "图片")
        if (size > 0) lines.add("大小：" + bytes(size))
        if (date > 0) lines.add("修改时间：" + df.format(Date(date)))
        if (resolution.isNotEmpty()) lines.add("分辨率 / 时长：" + resolution)
        lines.add("地址：" + uri.toString())
        Sheet.of(this).title("媒体信息").note(lines.joinToString("\n")).cancelRow().show()
    }

    private fun mediaName(uri: Uri): String {
        try {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) return c.getString(0) ?: ""
            }
        } catch (_: Exception) {
        }
        return uri.lastPathSegment ?: "媒体"
    }

    private fun bytes(n: Long): String = when {
        n >= 1024L * 1024 * 1024 -> String.format(Locale.US, "%.1f GB", n / 1024.0 / 1024 / 1024)
        n >= 1024L * 1024 -> String.format(Locale.US, "%.1f MB", n / 1024.0 / 1024)
        n >= 1024 -> String.format(Locale.US, "%.0f KB", n / 1024.0)
        else -> n.toString() + " B"
    }

    private fun releasePlayer() {
        try { player?.release() } catch (_: Exception) {}
        player = null
        playerView = null
        image = null
    }

    private fun finishWithResult() {
        val data = Intent()
        data.putStringArrayListExtra("selected", ArrayList(selected))
        setResult(RESULT_OK, data)
        finish()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        finishWithResult()
    }

    override fun onPause() {
        super.onPause()
        try { player?.pause() } catch (_: Exception) {}
    }

    override fun onDestroy() {
        releasePlayer()
        super.onDestroy()
    }
}
