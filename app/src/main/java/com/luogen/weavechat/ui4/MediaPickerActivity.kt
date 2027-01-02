package com.luogen.weavechat.ui4

import android.Manifest
import android.app.Activity
import android.content.ClipData
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.database.Cursor
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.text.Editable
import android.text.TextWatcher
import android.util.LruCache
import android.util.Size
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/**
 * 织语自己的图片/视频选择器。
 *
 * 不把用户丢进文件管理器式的 SAF：直接读系统媒体库，显示所有图片和视频，
 * 按拍摄时间倒序，支持全部/图片/视频、搜索、排序、多选、预览和发送前确认。
 * 需要找特殊文件时仍可切回系统 SAF，作为兜底而不是唯一入口。
 */
class MediaPickerActivity : Activity() {
    data class Item(
        val uri: Uri,
        val id: Long,
        val name: String,
        val mime: String,
        val date: Long,
        val size: Long,
        val duration: Long,
        val path: String
    ) {
        val video: Boolean get() = mime.startsWith("video/")
        val gif: Boolean get() = mime == "image/gif" || name.endsWith(".gif", true)
    }

    private enum class Tab { ALL, IMAGE, VIDEO }

    private var tab = Tab.ALL
    private var sort = "newest"
    private var query = ""
    private var gifAnim = false
    private var all: List<Item> = emptyList()
    private var shown: List<Item> = emptyList()
    private val selected = LinkedHashSet<Uri>()
    private lateinit var grid: RecyclerView
    private lateinit var adapter: Adapter
    private lateinit var countText: TextView
    private lateinit var sendBtn: TextView
    private lateinit var emptyText: TextView
    private lateinit var tabRow: LinearLayout
    private lateinit var sortText: TextView
    private lateinit var search: EditText
    private var loading = false

    private val thumbCache = object : LruCache<String, Bitmap>(48 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }
    private val pool = Executors.newFixedThreadPool(3)
    private val main = android.os.Handler(android.os.Looper.getMainLooper())

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        Theme.load(this)
        Theme.window(this)
        tab = when (intent.getStringExtra("tab")) {
            "image" -> Tab.IMAGE
            "video" -> Tab.VIDEO
            else -> Tab.ALL
        }
        gifAnim = getSharedPreferences("weavechat-media", MODE_PRIVATE).getBoolean("gif_anim", false)
        setContentView(build())
        if (hasPermission()) loadMedia() else requestPermission()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        (grid.layoutManager as? GridLayoutManager)?.spanCount = spanCount()
        adapter.notifyDataSetChanged()
    }

    private fun build(): View {
        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.background = Theme.canvas()
        root.setPadding(Ui.dp(this, 10f), Ui.dp(this, 24f), Ui.dp(this, 10f), Ui.dp(this, 8f))

        val top = Ui.row(this)
        top.gravity = Gravity.CENTER_VERTICAL
        val back = Ui.title(this, "←", 24f, Theme.INK)
        back.setPadding(Ui.dp(this, 2f), 0, Ui.dp(this, 12f), 0)
        back.setOnClickListener { finish() }
        top.addView(back)
        val title = Ui.col(this)
        title.addView(Ui.title(this, "选择图片和视频", 18f, Theme.INK))
        countText = Ui.mono(this, "", 10f, Theme.SUB)
        title.addView(countText)
        top.addView(title, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        sortText = Ui.pill(this, "最新", false, Runnable { showSort() })
        top.addView(sortText)
        root.addView(top)

        val searchBox = Ui.field(this, "搜索", "文件名、路径或日期，例如 2027-01-01")
        search = searchBox.edit
        search.setText(query)
        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) {
                query = s?.toString()?.trim().orEmpty()
                applyFilter()
            }
        })
        root.addView(searchBox.box)

        tabRow = Ui.row(this)
        tabRow.setPadding(0, Ui.dp(this, 8f), 0, Ui.dp(this, 4f))
        root.addView(tabRow)
        buildTabs()

        val actions = Ui.row(this)
        actions.gravity = Gravity.CENTER_VERTICAL
        actions.setPadding(0, Ui.dp(this, 4f), 0, Ui.dp(this, 4f))
        actions.addView(action("全选", Runnable { selectAll(true) }))
        actions.addView(action("反选", Runnable { invert() }))
        actions.addView(action("清空", Runnable { clearSelection() }))
        actions.addView(action("系统文件选择器", Runnable { pickSystem() }))
        root.addView(actions)

        val frame = FrameLayout(this)
        grid = RecyclerView(this)
        grid.layoutManager = GridLayoutManager(this, spanCount())
        grid.setPadding(0, 0, 0, Ui.dp(this, 8f))
        adapter = Adapter()
        grid.adapter = adapter
        frame.addView(grid, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        emptyText = Ui.text(this, "", 12f, Theme.SUB)
        emptyText.gravity = Gravity.CENTER
        emptyText.visibility = View.GONE
        frame.addView(emptyText, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
        root.addView(frame, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        val bottom = Ui.row(this)
        bottom.gravity = Gravity.CENTER_VERTICAL
        bottom.setPadding(Ui.dp(this, 6f), Ui.dp(this, 6f), Ui.dp(this, 6f), Ui.dp(this, 4f))
        val note = Ui.text(this, "点图片看大图；点右上角圆圈多选，长按也能快速选中。", 10.5f, Theme.SUB)
        bottom.addView(note, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        sendBtn = Ui.primary(this, "发送", Runnable { finishWithSelection() })
        bottom.addView(sendBtn)
        root.addView(bottom)
        updateCount()
        return root
    }

    private fun action(text: String, run: Runnable): TextView {
        val t = Ui.pill(this, text, false, run)
        t.setPadding(Ui.dp(this, 10f), Ui.dp(this, 6f), Ui.dp(this, 10f), Ui.dp(this, 6f))
        return t
    }

    private fun buildTabs() {
        tabRow.removeAllViews()
        for ((t, label) in listOf(Tab.ALL to "全部", Tab.IMAGE to "图片", Tab.VIDEO to "视频")) {
            val p = Ui.pill(this, label, tab == t, Runnable {
                tab = t
                buildTabs()
                applyFilter()
            })
            val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            lp.rightMargin = Ui.dp(this, 6f)
            tabRow.addView(p, lp)
        }
    }

    private fun spanCount(): Int {
        val w = resources.displayMetrics.widthPixels
        return (w / Ui.dp(this, 116f)).coerceIn(2, 6)
    }

    private fun hasPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= 34 &&
            checkSelfPermission(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED) == PackageManager.PERMISSION_GRANTED
        ) {
            // Android 14 的“仅选择部分照片”也是有效授权，列表里会只显示用户选中的媒体。
            true
        } else if (Build.VERSION.SDK_INT >= 33) {
            checkSelfPermission(Manifest.permission.READ_MEDIA_IMAGES) == PackageManager.PERMISSION_GRANTED ||
                checkSelfPermission(Manifest.permission.READ_MEDIA_VIDEO) == PackageManager.PERMISSION_GRANTED
        } else {
            checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
        }
    }

    private fun requestPermission() {
        if (Build.VERSION.SDK_INT >= 34) {
            requestPermissions(
                arrayOf(
                    Manifest.permission.READ_MEDIA_IMAGES,
                    Manifest.permission.READ_MEDIA_VIDEO,
                    Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED
                ),
                REQ_PERM
            )
        } else if (Build.VERSION.SDK_INT >= 33) {
            requestPermissions(
                arrayOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO),
                REQ_PERM
            )
        } else {
            @Suppress("DEPRECATION")
            requestPermissions(arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE), REQ_PERM)
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != REQ_PERM) return
        if (hasPermission()) loadMedia() else showPermissionBlocked()
    }

    private fun showPermissionBlocked() {
        emptyText.visibility = View.VISIBLE
        emptyText.text = "没有读取照片和视频的权限。\n可以再授权，或改用系统文件选择器挑单个文件。"
        val s = Sheet.of(this).title("需要媒体权限")
            .note("织语只读取系统媒体库里的图片和视频，用来显示缩略图；不会上传或扫描其他文件。")
        s.item(null, "重新授权", Theme.ACCENT, Runnable { s.dismiss(); requestPermission() })
        s.item(null, "使用系统文件选择器", Theme.INK, Runnable { s.dismiss(); pickSystem() })
        s.item(null, "取消", Theme.SUB, Runnable { s.dismiss(); finish() })
        s.show()
    }

    private fun pickSystem() {
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT)
        i.type = "*/*"
        i.putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("image/*", "video/*"))
        i.addCategory(Intent.CATEGORY_OPENABLE)
        i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
        startActivityForResult(i, REQ_SAF)
    }

    private fun loadMedia() {
        if (loading) return
        loading = true
        countText.text = "正在读取媒体库…"
        pool.execute {
            val list = queryMedia()
            main.post {
                loading = false
                all = list
                applyFilter()
            }
        }
    }

    private fun queryMedia(): List<Item> {
        val out = ArrayList<Item>()
        val projection = ArrayList<String>().apply {
            add(MediaStore.Files.FileColumns._ID)
            add(MediaStore.Files.FileColumns.DISPLAY_NAME)
            add(MediaStore.Files.FileColumns.MIME_TYPE)
            add(MediaStore.Files.FileColumns.DATE_TAKEN)
            add(MediaStore.Files.FileColumns.DATE_MODIFIED)
            add(MediaStore.Files.FileColumns.SIZE)
            add(MediaStore.Files.FileColumns.MEDIA_TYPE)
            if (Build.VERSION.SDK_INT >= 29) add(MediaStore.Files.FileColumns.RELATIVE_PATH)
            else @Suppress("DEPRECATION") add(MediaStore.Files.FileColumns.DATA)
        }
        val durationIndex: Int
        try {
            projection.add(MediaStore.Video.Media.DURATION)
            durationIndex = projection.size - 1
        } catch (_: Exception) {
            return queryMediaNoDuration()
        }
        try {
            val uri = MediaStore.Files.getContentUri("external")
            val selection = MediaStore.Files.FileColumns.MEDIA_TYPE + " IN (?,?)"
            val args = arrayOf(
                MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE.toString(),
                MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO.toString()
            )
            contentResolver.query(uri, projection.toTypedArray(), selection, args, null)?.use { c ->
                readCursor(c, durationIndex, out)
            }
        } catch (_: Throwable) {
            return queryMediaNoDuration()
        }
        return out
    }

    private fun queryMediaNoDuration(): List<Item> {
        val out = ArrayList<Item>()
        val projection = arrayOf(
            MediaStore.Files.FileColumns._ID,
            MediaStore.Files.FileColumns.DISPLAY_NAME,
            MediaStore.Files.FileColumns.MIME_TYPE,
            MediaStore.Files.FileColumns.DATE_TAKEN,
            MediaStore.Files.FileColumns.DATE_MODIFIED,
            MediaStore.Files.FileColumns.SIZE,
            MediaStore.Files.FileColumns.MEDIA_TYPE,
            if (Build.VERSION.SDK_INT >= 29) MediaStore.Files.FileColumns.RELATIVE_PATH
            else MediaStore.Files.FileColumns.DATA,
            "duration"
        )
        try {
            val uri = MediaStore.Files.getContentUri("external")
            val selection = MediaStore.Files.FileColumns.MEDIA_TYPE + " IN (?,?)"
            val args = arrayOf(
                MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE.toString(),
                MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO.toString()
            )
            contentResolver.query(uri, projection, selection, args, null)?.use { c ->
                readCursor(c, c.getColumnIndex("duration"), out)
            }
        } catch (_: Throwable) {
        }
        return out
    }

    private fun readCursor(c: Cursor, durationIndex: Int, out: MutableList<Item>) {
        val idCol = c.getColumnIndexOrThrow(MediaStore.Files.FileColumns._ID)
        val nameCol = c.getColumnIndexOrThrow(MediaStore.Files.FileColumns.DISPLAY_NAME)
        val mimeCol = c.getColumnIndexOrThrow(MediaStore.Files.FileColumns.MIME_TYPE)
        val takenCol = c.getColumnIndex(MediaStore.Files.FileColumns.DATE_TAKEN)
        val modCol = c.getColumnIndex(MediaStore.Files.FileColumns.DATE_MODIFIED)
        val sizeCol = c.getColumnIndex(MediaStore.Files.FileColumns.SIZE)
        val typeCol = c.getColumnIndex(MediaStore.Files.FileColumns.MEDIA_TYPE)
        val pathCol = c.getColumnIndex(
            if (Build.VERSION.SDK_INT >= 29) MediaStore.Files.FileColumns.RELATIVE_PATH
            else MediaStore.Files.FileColumns.DATA
        )
        val seen = HashSet<String>()
        while (c.moveToNext()) {
            val id = c.getLong(idCol)
            val name = c.getString(nameCol) ?: ("媒体 " + id)
            val mime = c.getString(mimeCol).orEmpty().ifEmpty {
                if (c.getInt(typeCol) == MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO) "video/mp4" else "image/jpeg"
            }
            val taken = if (takenCol >= 0 && !c.isNull(takenCol)) c.getLong(takenCol) else 0L
            val modified = if (modCol >= 0 && !c.isNull(modCol)) c.getLong(modCol) * 1000L else 0L
            val date = if (taken > 0) taken else modified
            val size = if (sizeCol >= 0 && !c.isNull(sizeCol)) c.getLong(sizeCol) else 0L
            val duration = if (durationIndex >= 0 && !c.isNull(durationIndex)) c.getLong(durationIndex) else 0L
            val path = if (pathCol >= 0) c.getString(pathCol).orEmpty() else ""
            val low = path.lowercase(Locale.ROOT)
            if (low.contains("/cache/") || low.contains(".thumbnails") ||
                low.contains(packageName.lowercase(Locale.ROOT))
            ) continue
            val uri = Uri.withAppendedPath(MediaStore.Files.getContentUri("external"), id.toString())
            val key = uri.toString()
            if (!seen.add(key)) continue
            out.add(Item(uri, id, name, mime, date, size, duration, path))
        }
        out.sortWith(compareByDescending<Item> { it.date }.thenBy { it.name.lowercase(Locale.ROOT) })
    }

    private fun applyFilter() {
        val q = query.lowercase(Locale.ROOT)
        val df = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault())
        val filtered = all.filter { it ->
            (when (tab) {
                Tab.ALL -> true
                Tab.IMAGE -> !it.video
                Tab.VIDEO -> it.video
            }) && (q.isEmpty() ||
                it.name.lowercase(Locale.ROOT).contains(q) ||
                it.path.lowercase(Locale.ROOT).contains(q) ||
                (it.date > 0 && df.format(Date(it.date)).contains(q)))
        }
        shown = when (sort) {
            "oldest" -> filtered.sortedWith(compareBy { it.date })
            "name" -> filtered.sortedBy { it.name.lowercase(Locale.ROOT) }
            "sizeDesc" -> filtered.sortedByDescending { it.size }
            "sizeAsc" -> filtered.sortedBy { it.size }
            else -> filtered.sortedByDescending { it.date }
        }
        adapter.notifyDataSetChanged()
        countText.text = when {
            loading -> "正在读取…"
            shown.isEmpty() -> "没有找到图片或视频"
            else -> "共 " + shown.size + " 个 · 已选 " + selected.size
        }
        emptyText.visibility = if (shown.isEmpty() && !loading) View.VISIBLE else View.GONE
        if (shown.isEmpty() && !loading) {
            emptyText.text = if (all.isEmpty()) "媒体库里还没有图片或视频。\n也可以改用系统文件选择器。"
            else "没有符合条件的结果。"
        }
    }

    private fun showSort() {
        val labels = arrayOf("最新优先", "最旧优先", "文件名 A→Z", "文件大小从大到小", "文件大小从小到大", "GIF 缩略图动起来")
        val current = when (sort) {
            "oldest" -> 1; "name" -> 2; "sizeDesc" -> 3; "sizeAsc" -> 4; else -> 0
        }
        val s = Sheet.of(this).title("排序与显示")
        s.note("默认按拍摄时间（EXIF/媒体库时间）倒序，没有拍摄时间才用文件修改时间。")
        for (i in 0 until 5) {
            s.item(null, (if (i == current) "✓ " else "") + labels[i], if (i == current) Theme.ACCENT else Theme.INK, Runnable {
                sort = when (i) {
                    1 -> "oldest"; 2 -> "name"; 3 -> "sizeDesc"; 4 -> "sizeAsc"; else -> "newest"
                }
                sortText.text = when (sort) {
                    "oldest" -> "最旧"; "name" -> "名称"; "sizeDesc" -> "大→小"; "sizeAsc" -> "小→大"; else -> "最新"
                }
                s.dismiss()
                applyFilter()
            })
        }
        s.item(null, (if (gifAnim) "✓ " else "") + labels[5], if (gifAnim) Theme.ACCENT else Theme.INK, Runnable {
            gifAnim = !gifAnim
            getSharedPreferences("weavechat-media", MODE_PRIVATE).edit().putBoolean("gif_anim", gifAnim).apply()
            s.dismiss()
            adapter.notifyDataSetChanged()
        })
        s.cancelRow().show()
    }

    private fun selectAll(on: Boolean) {
        if (on) for (it in shown) selected.add(it.uri) else selected.clear()
        updateCount()
        adapter.notifyDataSetChanged()
    }

    private fun invert() {
        for (it in shown) {
            if (!selected.remove(it.uri)) selected.add(it.uri)
        }
        updateCount()
        adapter.notifyDataSetChanged()
    }

    private fun clearSelection() {
        selected.clear()
        updateCount()
        adapter.notifyDataSetChanged()
    }

    private fun toggle(uri: Uri) {
        if (!selected.remove(uri)) selected.add(uri)
        updateCount()
        adapter.notifyDataSetChanged()
    }

    private fun updateCount() {
        countText.text = if (loading) "正在读取…" else "共 " + shown.size + " 个 · 已选 " + selected.size
        sendBtn.text = "发送" + if (selected.isEmpty()) "" else "（" + selected.size + "）"
        sendBtn.alpha = if (selected.isEmpty()) 0.55f else 1f
    }

    private fun finishWithSelection() {
        if (selected.isEmpty()) {
            Ui.notice(this, "先选择图片或视频")
            return
        }
        val uris = selected.toList()
        val kinds = ArrayList<String>()
        val names = ArrayList<String>()
        for (u in uris) {
            val known = all.firstOrNull { x -> x.uri == u }
            val mime = known?.mime ?: (contentResolver.getType(u).orEmpty())
            kinds.add(if (mime.startsWith("video/")) "video" else "image")
            names.add(known?.name?.takeIf { it.isNotEmpty() } ?: queryName(u))
        }
        val data = Intent()
        val clip = ClipData.newRawUri("media", uris.first())
        for (i in 1 until uris.size) clip.addItem(ClipData.Item(uris[i]))
        data.clipData = clip
        data.data = uris.first()
        data.putStringArrayListExtra("kinds", kinds)
        data.putStringArrayListExtra("names", names)
        setResult(RESULT_OK, data)
        finish()
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_SAF && resultCode == RESULT_OK && data != null) {
            val uris = ArrayList<Uri>()
            val clip = data.clipData
            if (clip != null) for (i in 0 until clip.itemCount) clip.getItemAt(i).uri?.let { uris.add(it) }
            data.data?.let { if (uris.isEmpty()) uris.add(it) }
            if (uris.isEmpty()) return
            selected.clear()
            selected.addAll(uris)
            finishWithSelection()
            return
        }
        if (requestCode == REQ_PREVIEW && resultCode == RESULT_OK && data != null) {
            val returned = data.getStringArrayListExtra("selected")
            if (returned != null) {
                selected.clear()
                for (s in returned) try { selected.add(Uri.parse(s)) } catch (_: Exception) {}
            }
            updateCount()
            adapter.notifyDataSetChanged()
        }
    }

    private fun queryName(uri: Uri): String {
        try {
            contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) return c.getString(0) ?: ""
            }
        } catch (_: Exception) {
        }
        return uri.lastPathSegment ?: "媒体"
    }

    private fun openPreview(pos: Int) {
        val it = shown.getOrNull(pos) ?: return
        val i = Intent(this, MediaPreviewActivity::class.java)
        i.putStringArrayListExtra("uris", ArrayList(shown.map { x -> x.uri.toString() }))
        i.putStringArrayListExtra("names", ArrayList(shown.map { x -> x.name }))
        i.putStringArrayListExtra("kinds", ArrayList(shown.map { x -> if (x.video) "video" else "image" }))
        i.putExtra("index", pos)
        i.putStringArrayListExtra("selected", ArrayList(selected.map { x -> x.toString() }))
        i.putExtra("gif_anim", gifAnim)
        startActivityForResult(i, REQ_PREVIEW)
    }

    private inner class Adapter : RecyclerView.Adapter<Adapter.H>() {
        inner class H(v: View) : RecyclerView.ViewHolder(v) {
            val box: FrameLayout = v as FrameLayout
            val image: ImageView
            val check: TextView
            val badge: TextView
            init {
                image = ImageView(this@MediaPickerActivity)
                image.scaleType = ImageView.ScaleType.CENTER_CROP
                image.setBackgroundColor(Theme.alpha(Theme.INK, 0.06f))
                box.addView(image, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
                badge = Ui.mono(this@MediaPickerActivity, "", 9f, 0xFFFFFFFF.toInt())
                badge.setBackgroundColor(0x99000000.toInt())
                badge.setPadding(Ui.dp(this@MediaPickerActivity, 5f), Ui.dp(this@MediaPickerActivity, 2f), Ui.dp(this@MediaPickerActivity, 5f), Ui.dp(this@MediaPickerActivity, 2f))
                val blp = FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.START)
                blp.setMargins(Ui.dp(this@MediaPickerActivity, 6f), 0, 0, Ui.dp(this@MediaPickerActivity, 6f))
                box.addView(badge, blp)
                check = Ui.text(this@MediaPickerActivity, "", 12f, 0xFFFFFFFF.toInt())
                check.gravity = Gravity.CENTER
                check.background = Theme.round(0xCC000000.toInt(), this@MediaPickerActivity, 12f)
                val clp = FrameLayout.LayoutParams(Ui.dp(this@MediaPickerActivity, 24f), Ui.dp(this@MediaPickerActivity, 24f), Gravity.TOP or Gravity.END)
                clp.setMargins(0, Ui.dp(this@MediaPickerActivity, 6f), Ui.dp(this@MediaPickerActivity, 6f), 0)
                box.addView(check, clp)
                box.setOnClickListener { openPreview(bindingAdapterPosition) }
                box.setOnLongClickListener { toggleItem(bindingAdapterPosition); true }
                check.setOnClickListener { toggleItem(bindingAdapterPosition) }
            }
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): H {
            val box = FrameLayout(this@MediaPickerActivity)
            val lp = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this@MediaPickerActivity, 116f))
            val m = Ui.dp(this@MediaPickerActivity, 3f)
            lp.setMargins(m, m, m, m)
            box.layoutParams = lp
            box.clipToOutline = true
            box.background = Theme.panel(this@MediaPickerActivity, Theme.SURF, Theme.LINE, 8f, 1f, 0f)
            return H(box)
        }

        override fun onBindViewHolder(h: H, pos: Int) {
            val it = shown[pos]
            h.badge.text = if (it.video) "▶" + dur(it.duration) else if (it.gif) "GIF" else ""
            h.badge.visibility = if (h.badge.text.isEmpty()) View.GONE else View.VISIBLE
            h.check.text = if (selected.contains(it.uri)) "✓" else ""
            h.check.background = Theme.round(
                if (selected.contains(it.uri)) Theme.ACCENT else 0x99000000.toInt(),
                this@MediaPickerActivity, 12f
            )
            h.image.setImageDrawable(null)
            h.image.tag = it.uri.toString()
            if (gifAnim && it.gif && Build.VERSION.SDK_INT >= 28) {
                try {
                    val src = ImageDecoder.createSource(contentResolver, it.uri)
                    val d = ImageDecoder.decodeDrawable(src)
                    if (d is android.graphics.drawable.AnimatedImageDrawable) {
                        d.repeatCount = android.graphics.drawable.AnimatedImageDrawable.REPEAT_INFINITE
                        d.start()
                    }
                    h.image.setImageDrawable(d)
                } catch (_: Exception) {
                    loadThumb(h, it)
                }
            } else {
                loadThumb(h, it)
            }
        }

        override fun getItemCount(): Int = shown.size
    }

    private fun toggleItem(pos: Int) {
        shown.getOrNull(pos)?.let { toggle(it.uri) }
    }

    private fun loadThumb(h: Adapter.H, it: Item) {
        val key = it.uri.toString()
        val hit = thumbCache.get(key)
        if (hit != null) {
            h.image.setImageBitmap(hit)
            return
        }
        val tag = key
        pool.execute {
            var bmp: Bitmap? = null
            try {
                bmp = if (Build.VERSION.SDK_INT >= 29) {
                    contentResolver.loadThumbnail(it.uri, Size(360, 360), null)
                } else if (it.video) {
                    @Suppress("DEPRECATION")
                    MediaStore.Video.Thumbnails.getThumbnail(
                        contentResolver, it.id, MediaStore.Video.Thumbnails.MINI_KIND, null
                    )
                } else {
                    @Suppress("DEPRECATION")
                    MediaStore.Images.Thumbnails.getThumbnail(
                        contentResolver, it.id, MediaStore.Images.Thumbnails.MINI_KIND, null
                    )
                }
            } catch (_: Throwable) {
            }
            main.post {
                if (bmp != null) thumbCache.put(key, bmp)
                if (h.image.tag == tag && bmp != null) h.image.setImageBitmap(bmp)
            }
        }
    }

    private fun dur(ms: Long): String {
        val s = (ms / 1000).coerceAtLeast(0)
        return if (s >= 3600) String.format(Locale.US, "%d:%02d:%02d", s / 3600, (s % 3600) / 60, s % 60)
        else String.format(Locale.US, "%d:%02d", s / 60, s % 60)
    }

    companion object {
        private const val REQ_PERM = 4101
        private const val REQ_SAF = 4102
        private const val REQ_PREVIEW = 4103
    }
}
