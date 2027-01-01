package com.luogen.weavechat.ui4

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.content.FileProvider
import com.luogen.weavechat.lan.LanChat
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 单台附近设备的点对点聊天：文字 / 图片 / 视频 / 文件。 */
class NearbyThreadActivity : Activity(), LanChat.Listener {
    private lateinit var peer: LanChat.Peer
    private lateinit var messages: LinearLayout
    private lateinit var scroll: ScrollView
    private lateinit var input: EditText

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        Theme.load(this)
        Theme.window(this)
        val id = intent.getStringExtra("id") ?: run { finish(); return }
        peer = LanChat.Peer(
            id,
            intent.getStringExtra("name") ?: "附近设备",
            intent.getStringExtra("host") ?: "",
            intent.getIntExtra("port", 0),
            intent.getBooleanExtra("direct", false),
            intent.getStringExtra("pin") ?: "",
            System.currentTimeMillis()
        )
        LanChat.start(this)
        LanChat.addListener(this)
        setContentView(build())
        render()
    }

    private fun build(): View {
        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.background = Theme.canvas()

        val head = Ui.row(this)
        head.gravity = Gravity.CENTER_VERTICAL
        head.setPadding(Ui.dp(this, 12f), Ui.dp(this, 12f), Ui.dp(this, 14f), Ui.dp(this, 10f))
        val back = Ui.title(this, "←", 24f, Theme.INK)
        back.setPadding(Ui.dp(this, 4f), 0, Ui.dp(this, 10f), 0)
        Ui.tap(back) { finish() }
        head.addView(back)
        val av = Ui.Avatar(this).set(peer.name.take(1).ifEmpty { "近" })
        head.addView(av, LinearLayout.LayoutParams(Ui.dp(this, 38f), Ui.dp(this, 38f)))
        val mid = Ui.col(this)
        mid.setPadding(Ui.dp(this, 10f), 0, 0, 0)
        val n = Ui.title(this, peer.name, 15f, Theme.INK)
        n.typeface = Theme.BOLD
        mid.addView(n)
        mid.addView(Ui.mono(
            this,
            (if (peer.direct) "设备直连" else "局域网") + " · " + peer.host + ":" + peer.port,
            9f, Theme.SUB
        ))
        head.addView(mid, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        root.addView(head, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        scroll = ScrollView(this)
        scroll.isFillViewport = true
        messages = Ui.col(this)
        messages.setPadding(Ui.dp(this, 14f), Ui.dp(this, 8f), Ui.dp(this, 14f), Ui.dp(this, 16f))
        scroll.addView(messages, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        root.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        val bar = Ui.row(this)
        bar.gravity = Gravity.BOTTOM
        bar.setPadding(Ui.dp(this, 10f), Ui.dp(this, 8f), Ui.dp(this, 10f), Ui.dp(this, 12f))
        bar.background = Theme.panel(this, Theme.SURF, Theme.LINE, 0f, 0f, 0f)
        val plus = Ui.title(this, "＋", 24f, Theme.ACCENT)
        plus.setGravity(Gravity.CENTER)
        Ui.tap(plus) { pickFile() }
        bar.addView(plus, LinearLayout.LayoutParams(Ui.dp(this, 40f), Ui.dp(this, 42f)))
        val box = LinearLayout(this)
        box.orientation = LinearLayout.HORIZONTAL
        box.gravity = Gravity.CENTER_VERTICAL
        box.background = Theme.panel(this, Theme.SURF, Theme.LINE, 10f, 1.2f, 2f)
        box.setPadding(Ui.dp(this, 12f), 0, Ui.dp(this, 6f), 0)
        input = EditText(this)
        input.hint = "发消息给附近的设备"
        input.setTextColor(Theme.INK)
        input.setHintTextColor(Theme.SUB)
        input.background = null
        input.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 15f)
        input.maxLines = 4
        box.addView(input, LinearLayout.LayoutParams(0, Ui.dp(this, 42f), 1f))
        val send = Ui.text(this, "发送", 12f, Theme.ACCENT)
        send.typeface = Theme.BOLD
        send.setPadding(Ui.dp(this, 9f), Ui.dp(this, 8f), Ui.dp(this, 4f), Ui.dp(this, 8f))
        Ui.tap(send) { sendText() }
        box.addView(send)
        bar.addView(box, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        root.addView(bar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        return root
    }

    private fun pickFile() {
        try {
            val i = Intent(Intent.ACTION_GET_CONTENT)
            i.type = "*/*"
            i.addCategory(Intent.CATEGORY_OPENABLE)
            startActivityForResult(i, PICK_FILE)
        } catch (_: Exception) {
            Ui.notice(this, "系统文件选择器打不开")
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == PICK_FILE && resultCode == RESULT_OK && data?.data != null) {
            LanChat.sendFile(peer, data.data!!)
            Ui.notice(this, "正在发送文件…")
        }
    }

    private fun sendText() {
        val t = input.text.toString().trim()
        if (t.isEmpty()) return
        input.setText("")
        LanChat.sendText(peer, t)
    }

    private fun render() {
        if (!::messages.isInitialized) return
        messages.removeAllViews()
        val list = LanChat.history(peer.id)
        if (list.isEmpty()) {
            val e = Ui.text(
                this,
                "这里还没有消息。\n两台设备在同一网络时，发文字、图片、视频或文件都会直接走这台设备。",
                12f, Theme.SUB
            )
            e.gravity = Gravity.CENTER
            e.setPadding(0, Ui.dp(this, 40f), 0, 0)
            messages.addView(e)
        }
        for (m in list) addBubble(m)
        scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
    }

    private fun addBubble(m: LanChat.Message) {
        val line = Ui.row(this)
        line.gravity = if (m.outgoing) Gravity.END else Gravity.START
        val wrap = LinearLayout(this)
        wrap.orientation = LinearLayout.VERTICAL
        wrap.setPadding(Ui.dp(this, 11f), Ui.dp(this, 9f), Ui.dp(this, 11f), Ui.dp(this, 7f))
        wrap.background = Theme.panel(
            this,
            if (m.outgoing) Theme.ACCENT_SOFT else Theme.SURF,
            if (m.outgoing) Theme.ACCENT else Theme.LINE,
            13f, 1.2f, 2f
        )
        if (m.kind == "text") {
            val t = Ui.text(this, m.body, 14.5f, Theme.INK)
            t.setTextIsSelectable(true)
            wrap.addView(t)
        } else {
            addFileCard(wrap, m)
        }
        val time = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(m.ts))
        val meta = Ui.mono(this, time + if (m.outgoing) " · 已发送" else "", 8.5f, Theme.SUB)
        meta.setPadding(0, Ui.dp(this, 4f), 0, 0)
        wrap.addView(meta)
        val wlp = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
        )
        wlp.gravity = if (m.outgoing) Gravity.END else Gravity.START
        val max = (resources.displayMetrics.widthPixels * 0.78f).toInt()
        wrap.minimumWidth = 0
        line.addView(wrap, wlp)
        wrap.post {
            if (wrap.width > max) {
                val lp = wrap.layoutParams as LinearLayout.LayoutParams
                lp.width = max
                wrap.layoutParams = lp
            }
        }
        val llp = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        )
        llp.topMargin = Ui.dp(this, 7f)
        messages.addView(line, llp)
    }

    private fun addFileCard(parent: LinearLayout, m: LanChat.Message) {
        val f = File(m.path)
        val isImage = m.mime.startsWith("image/") && f.exists()
        val isVideo = m.mime.startsWith("video/")
        if (isImage) {
            val iv = ImageView(this)
            iv.scaleType = ImageView.ScaleType.FIT_CENTER
            iv.adjustViewBounds = true
            iv.setImageBitmap(decode(f))
            iv.setOnClickListener { openFile(m) }
            parent.addView(iv, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ))
        }
        val title = Ui.text(
            this,
            when {
                isImage -> "图片 · " + m.fileName
                isVideo -> "视频 · " + m.fileName
                else -> "文件 · " + m.fileName
            },
            13f, Theme.INK
        )
        title.typeface = Theme.BOLD
        title.setPadding(0, if (isImage) Ui.dp(this, 6f) else 0, 0, 0)
        parent.addView(title)
        parent.addView(Ui.mono(this, sizeText(m.size) + " · 点击打开", 9f, Theme.SUB))
        parent.setOnClickListener { openFile(m) }
    }

    private fun decode(f: File): Bitmap? {
        return try {
            val o = BitmapFactory.Options()
            o.inJustDecodeBounds = true
            BitmapFactory.decodeFile(f.absolutePath, o)
            var sample = 1
            while (o.outWidth / sample > 1400 || o.outHeight / sample > 1400) sample *= 2
            val o2 = BitmapFactory.Options()
            o2.inSampleSize = sample
            BitmapFactory.decodeFile(f.absolutePath, o2)
        } catch (_: Exception) {
            null
        }
    }

    private fun openFile(m: LanChat.Message) {
        val f = File(m.path)
        if (!f.exists()) {
            Ui.notice(this, "文件不存在或已被清理")
            return
        }
        try {
            val uri = FileProvider.getUriForFile(this, packageName + ".files", f)
            val i = Intent(Intent.ACTION_VIEW)
            i.setDataAndType(uri, m.mime.ifEmpty { "*/*" })
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            startActivity(Intent.createChooser(i, "打开文件"))
        } catch (_: Exception) {
            Ui.notice(this, "系统里没有能打开这个文件的应用")
        }
    }

    private fun sizeText(n: Long): String = when {
        n >= 1024L * 1024L -> String.format(Locale.US, "%.1f MB", n / 1024.0 / 1024.0)
        n >= 1024L -> String.format(Locale.US, "%.1f KB", n / 1024.0)
        else -> n.toString() + " B"
    }

    override fun onPeersChanged() {
    }

    override fun onLanMessage(m: LanChat.Message) {
        if (m.peerId != peer.id) return
        runOnUiThread { render() }
    }

    override fun onDestroy() {
        LanChat.removeListener(this)
        super.onDestroy()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (Sheet.closeTop(this)) return
        val im = getSystemService(INPUT_METHOD_SERVICE) as? InputMethodManager
        if (im?.isActive == true) {
            im.hideSoftInputFromWindow(input.windowToken, 0)
        }
        super.onBackPressed()
    }

    companion object {
        private const val PICK_FILE = 9001
    }
}
