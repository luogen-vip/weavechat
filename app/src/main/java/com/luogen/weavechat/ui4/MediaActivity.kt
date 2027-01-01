package com.luogen.weavechat.ui4

import android.app.Activity
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.luogen.weavechat.core.Account
import com.luogen.weavechat.core.Core
import com.luogen.weavechat.core.Msg
import com.luogen.weavechat.util.ImageCache
import java.io.File

/** 全部媒体：跨会话按图片/视频/音频/文件分类集中查看，点一条回到它所在的聊天。 */
class MediaActivity : Activity() {
    private lateinit var core: Core
    private var account: Account? = null
    private lateinit var grid: LinearLayout
    private lateinit var tabs: LinearLayout
    private var kind = "media"
    private var peer = ""
    private var query = ""
    private var sessionName = ""

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        Theme.load(this)
        Theme.window(this)
        core = Core.get(this)
        account = core.accounts.get(intent.getStringExtra("account") ?: "")
        peer = intent.getStringExtra("peer") ?: ""
        sessionName = intent.getStringExtra("name") ?: ""
        setContentView(build())
        load()
    }

    private fun build(): View {
        val root = FrameLayout(this)
        root.background = Theme.canvas()
        val col = Ui.col(this)
        col.setPadding(Ui.dp(this, 14f), Ui.dp(this, 26f), Ui.dp(this, 14f), Ui.dp(this, 24f))
        val head = Ui.row(this)
        head.gravity = Gravity.CENTER_VERTICAL
        val back = Ui.title(this, "←", 24f, Theme.INK)
        back.setPadding(Ui.dp(this, 2f), 0, Ui.dp(this, 12f), 0)
        back.setOnClickListener { finish() }
        head.addView(back)
        head.addView(Ui.title(this, if (peer.isEmpty()) "全部媒体" else (if (sessionName.isEmpty()) "聊天媒体" else sessionName + " · 媒体"), 22f, Theme.INK))
        val refresh = Ui.text(this, "刷新", 12f, Theme.ACCENT)
        refresh.setPadding(Ui.dp(this, 10f), Ui.dp(this, 4f), 0, Ui.dp(this, 4f))
        refresh.setOnClickListener { load() }
        head.addView(refresh, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        col.addView(head)
        col.addView(Ui.text(this,
            if (peer.isEmpty()) "这个账号所有会话里的媒体，按类型集中查看；每条都标出来自哪个聊天、哪一天几点，点一下回到原消息。"
            else "只看这个聊天里的媒体；每条都标出时间，点一下回到原消息。",
            11.5f, Theme.SUB))

        val search = Ui.field(this, "搜索媒体", "文件名、消息文字、发送者")
        search.edit.setText(query)
        search.edit.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(x: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(x: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(x: android.text.Editable?) {
                query = x?.toString()?.trim().orEmpty()
                load()
            }
        })
        col.addView(search.box)

        tabs = Ui.row(this)
        tabs.setPadding(0, Ui.dp(this, 10f), 0, Ui.dp(this, 6f))
        col.addView(tabs)
        renderTabs()

        val sc = ScrollView(this)
        grid = Ui.col(this)
        sc.addView(grid)
        col.addView(sc, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        root.addView(col, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        return root
    }

    private val tabDefs = listOf(
        "全部" to "media", "图片" to "image", "视频" to "video", "音频" to "audio",
        "文件" to "file", "链接" to "link"
    )

    private fun renderTabs() {
        tabs.removeAllViews()
        for ((label, k) in tabDefs) {
            val t = Ui.text(this, label, 11f, if (kind == k) Theme.ON_ACCENT else Theme.SUB)
            t.gravity = Gravity.CENTER
            t.background = Theme.panel(this, if (kind == k) Theme.ACCENT else Theme.BG, Theme.LINE, 9f, 1f, 0f)
            t.setPadding(Ui.dp(this, 10f), Ui.dp(this, 6f), Ui.dp(this, 10f), Ui.dp(this, 6f))
            val lp = LinearLayout.LayoutParams(0, Ui.dp(this, 30f), 1f)
            lp.rightMargin = Ui.dp(this, 4f)
            t.setOnClickListener {
                kind = k
                renderTabs()
                load()
            }
            tabs.addView(t, lp)
        }
    }

    private fun load() {
        val acc = account ?: return
        grid.removeAllViews()
        val hits = core.db.searchMessages(acc.id, peer, query, kind, 600)
        if (hits.isEmpty()) {
            val e = Ui.text(this, if (query.isEmpty()) "还没有这类媒体" else "没有匹配的媒体", 12f, Theme.SUB)
            e.gravity = Gravity.CENTER
            e.setPadding(0, Ui.dp(this, 30f), 0, Ui.dp(this, 30f))
            grid.addView(e)
            return
        }
        var row: LinearLayout? = null
        for ((i, hit) in hits.withIndex()) {
            if (i % 3 == 0) {
                row = Ui.row(this)
                row.gravity = Gravity.TOP
                grid.addView(row)
            }
            row?.addView(cell(hit.msg, hit.sessionName))
        }
    }

    private fun cell(m: Msg, sessionName: String): View {
        val cell = FrameLayout(this)
        cell.background = Theme.panel(this, Theme.SURF, Theme.LINE, 12f, 1f, 0f)
        val icon = ImageView(this)
        icon.scaleType = ImageView.ScaleType.CENTER_CROP
        icon.setPadding(Ui.dp(this, 3f), Ui.dp(this, 3f), Ui.dp(this, 3f), Ui.dp(this, 3f))
        cell.addView(icon, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        if (m.kind == "image" || m.kind == "video") {
            val local = m.localPath
            if (local.isNotEmpty() && File(local).exists()) {
                icon.setImageBitmap(BitmapFactory.decodeFile(local))
            } else if (m.mediaUrl.isNotEmpty()) {
                ImageCache.get(this).load(account!!.id, m.mediaUrl) { bmp ->
                    if (bmp != null) icon.setImageBitmap(bmp)
                }
            }
        }
        val label = when (m.kind) {
            "image" -> "图片"
            "video" -> "视频"
            "audio" -> "音频"
            else -> m.body.ifEmpty { "文件" }
        }
        val tag = Ui.mono(this, label, 9f, Theme.ON_ACCENT)
        tag.setPadding(Ui.dp(this, 4f), 0, Ui.dp(this, 4f), 0)
        tag.background = Theme.panel(this, Theme.alpha(Theme.INK, 0.72f), 0, 6f, 0f, 0f)
        val tlp = FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, Ui.dp(this, 16f), Gravity.BOTTOM or Gravity.START)
        tlp.leftMargin = Ui.dp(this, 5f)
        tlp.bottomMargin = Ui.dp(this, 5f)
        cell.addView(tag, tlp)
        val who = Ui.text(this,
            sessionName.ifEmpty { m.peerId } + "\n" + android.text.format.DateFormat.format("MM-dd HH:mm", m.ts),
            8.5f, Theme.SUB)
        who.isSingleLine = false
        who.maxLines = 2
        who.setPadding(Ui.dp(this, 5f), 0, Ui.dp(this, 5f), Ui.dp(this, 3f))
        cell.addView(who, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM))

        cell.setOnClickListener {
            val i = Intent(this, ThreadActivity::class.java)
            i.putExtra("account", account!!.id)
            i.putExtra("peer", m.peerId)
            i.putExtra("name", sessionName)
            i.putExtra("kind", "chat")
            if (m.msgId.isNotEmpty()) i.putExtra("msgId", m.msgId)
            i.putExtra("jumpTs", m.ts)
            startActivity(i)
        }
        val lp = LinearLayout.LayoutParams(0, Ui.dp(this, 102f), 1f)
        lp.leftMargin = Ui.dp(this, 2f)
        lp.rightMargin = Ui.dp(this, 2f)
        lp.bottomMargin = Ui.dp(this, 5f)
        cell.layoutParams = lp
        return cell
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        // 弹层优先：返回键先关弹层，再返回上一页。
        if (Sheet.closeTop(this)) return
        super.onBackPressed()
    }
}
