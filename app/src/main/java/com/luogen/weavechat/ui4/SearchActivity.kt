package com.luogen.weavechat.ui4

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.luogen.weavechat.core.Account
import com.luogen.weavechat.core.Core
import com.luogen.weavechat.core.MsgStore
import com.luogen.weavechat.core.Session
import com.luogen.weavechat.core.UserInfo
import com.luogen.weavechat.proto.ChatBackend
import com.luogen.weavechat.util.Fmt
import com.luogen.weavechat.util.ImageCache

/** 聊天记录搜索：既可搜当前会话，也可从首页全局搜所有会话。 */
class SearchActivity : Activity() {
    private lateinit var core: Core
    private lateinit var account: Account
    private var peerId = ""
    private var peerName = ""
    private var kind = "all"
    private lateinit var field: Ui.Field
    private lateinit var adapter: Adapter
    private lateinit var empty: TextView
    private val chips = ArrayList<Pair<String, TextView>>()
    private val senderAvatars = HashMap<String, String>()
    private val avatarRooms = HashSet<String>()
    private val sessionCache = HashMap<String, Session>()
    private val searchedSessions = HashMap<String, Session>()

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        Theme.load(this)
        Theme.window(this)
        core = Core.get(this)
        val acc = core.accounts.get(intent.getStringExtra("account") ?: "")
        if (acc == null) { finish(); return }
        account = acc
        peerId = intent.getStringExtra("peer") ?: ""
        peerName = intent.getStringExtra("name") ?: ""
        setContentView(build())
        if (peerId.isNotEmpty()) {
            field.setText(intent.getStringExtra("q") ?: "")
            search()
        }
    }

    override fun onResume() {
        super.onResume()
        // 从其他 App 切回来，头像失败冷却要清掉；有图就重新拉，不允许一直空着。
        if (::account.isInitialized) {
            ImageCache.get(this).retryFailed()
            if (::adapter.isInitialized) adapter.notifyDataSetChanged()
        }
    }

    private val searchHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private val searchRunnable = Runnable { search() }

    private fun build(): View {
        val root = FrameLayout(this)
        root.background = Theme.canvas()
        val page = Ui.col(this)
        root.addView(page, FrameLayout.LayoutParams(-1, -1))

        val top = Ui.row(this)
        top.setPadding(Ui.dp(this, 4f), Ui.dp(this, 6f), Ui.dp(this, 10f), Ui.dp(this, 4f))
        page.addView(top)
        top.addView(Ui.iconButton(this, Glyph.BACK) { finish() })
        val title = Ui.title(this, if (peerId.isEmpty()) "搜索聊天记录" else "在「" + peerName + "」中搜索", 15.5f, Theme.INK)
        title.typeface = Theme.BLACK
        top.addView(title, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        field = Ui.field(this, "搜消息、图片、视频、文件", "输入关键词，或留空按类型筛选")
        val fp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        fp.leftMargin = Ui.dp(this, 16f); fp.rightMargin = Ui.dp(this, 16f)
        page.addView(field.box, fp)
        field.edit.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) {
                searchHandler.removeCallbacks(searchRunnable)
                searchHandler.postDelayed(searchRunnable, 250)
            }
        })

        val chipRow = Ui.row(this)
        chipRow.setPadding(Ui.dp(this, 14f), Ui.dp(this, 10f), Ui.dp(this, 14f), Ui.dp(this, 6f))
        // 六个筛选标签总宽会超过一屏；以前直接塞进 LinearLayout，最后一个会被压成
        // 一条竖排文字。这里改成横向滚动，每个标签都保留完整宽度。
        val chipScroll = android.widget.HorizontalScrollView(this)
        chipScroll.isHorizontalScrollBarEnabled = false
        chipScroll.addView(chipRow)
        page.addView(chipScroll, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ))
        addChip(chipRow, "all", "全部")
        addChip(chipRow, "text", "文字")
        addChip(chipRow, "image", "图片")
        addChip(chipRow, "video", "视频")
        addChip(chipRow, "audio", "语音")
        addChip(chipRow, "file", "文件")
        paintChips()

        empty = Ui.text(this, "输入关键词开始搜索", 12.5f, Theme.SUB)
        empty.gravity = Gravity.CENTER
        empty.setPadding(0, Ui.dp(this, 38f), 0, 0)
        page.addView(empty)

        val list = RecyclerView(this)
        list.layoutManager = LinearLayoutManager(this)
        list.clipToPadding = false
        list.setPadding(0, Ui.dp(this, 4f), 0, Ui.dp(this, 30f))
        adapter = Adapter()
        list.adapter = adapter
        page.addView(list, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        Ui.insets(root)
        return root
    }

    private fun addChip(row: LinearLayout, k: String, label: String) {
        val t = Ui.pill(this, label, false, Runnable { kind = k; paintChips(); search() })
        val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, Ui.dp(this, 32f))
        lp.rightMargin = Ui.dp(this, 7f)
        row.addView(t, lp)
        t.isSingleLine = true
        chips.add(k to t)
    }

    private fun paintChips() {
        for ((k, t) in chips) {
            t.background = Theme.panel(
                this,
                if (k == kind) Theme.INK else Theme.SURF,
                if (k == kind) Theme.INK else Theme.LINE,
                16f, 1.2f, 1f
            )
            t.setTextColor(if (k == kind) Theme.BG else Theme.INK)
        }
    }

    private fun search() {
        if (!::adapter.isInitialized) return
        val q = field.value().trim()
        if (q.isEmpty() && kind == "all") {
            adapter.set(ArrayList())
            empty.text = "输入关键词开始搜索"
            empty.visibility = View.VISIBLE
            return
        }
        val hits = core.db.searchMessages(account.id, peerId, q, kind, 200)
        sessionCache.clear()
        for (h in hits) {
            val s = core.db.session(account.id, h.msg.peerId)
            if (s != null) sessionCache[h.msg.peerId] = s
        }
        adapter.set(hits)
        empty.visibility = if (hits.isEmpty()) View.VISIBLE else View.GONE
        empty.text = if (hits.isEmpty()) "没有找到相关资料" else ""
    }

    private inner class Adapter : RecyclerView.Adapter<H>() {
        private val data = ArrayList<MsgStore.SearchHit>()
        fun set(d: List<MsgStore.SearchHit>) { data.clear(); data.addAll(d); notifyDataSetChanged() }
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = H()
        override fun onBindViewHolder(holder: H, position: Int) = holder.bind(data[position])
        override fun getItemCount() = data.size
    }

    private inner class H : RecyclerView.ViewHolder(buildRow()) {
        private val box = itemView as LinearLayout
        private val av = box.getChildAt(0) as Ui.Avatar
        private val col = box.getChildAt(1) as LinearLayout
        private val top = col.getChildAt(0) as LinearLayout
        private val name = top.getChildAt(0) as TextView
        private val kindTag = top.getChildAt(1) as TextView
        private val body = col.getChildAt(1) as TextView
        private val thumb = col.getChildAt(2) as ImageView
        private val time = col.getChildAt(3) as TextView

        fun bind(hit: MsgStore.SearchHit) {
            val m = hit.msg
            val title = if (peerId.isNotEmpty()) peerName else hit.sessionName.ifEmpty { m.peerId }
            name.text = title
            val kindLabel = when (m.kind) {
                "image" -> "图片"; "video" -> "视频"; "audio" -> "语音"; "file" -> "文件"; "poll" -> "投票"
                else -> if (m.outgoing) "我" else (if (m.senderName.isEmpty()) "文字" else m.senderName)
            }
            kindTag.text = kindLabel
            val group = hit.sessionKind == "group"
            val who = if (group && !m.outgoing && m.senderName.isNotEmpty()) m.senderName else title
            av.set(who)
            av.group(group)
            loadAvatar(hit, av, who, group)
            body.text = when (m.kind) {
                "image" -> "🖼 图片" + (if (m.body.isEmpty()) "" else " · " + m.body)
                "video" -> "🎬 视频" + (if (m.body.isEmpty()) "" else " · " + m.body)
                "audio" -> "🎙 语音" + (if (m.body.isEmpty()) "" else " · " + m.body)
                "file" -> "📄 " + m.body
                else -> m.body.replace('\n', ' ')
            }
            val thumbUrl = when (m.kind) {
                "image" -> if (!m.localPath.isNullOrEmpty()) m.localPath else m.mediaUrl
                "video" -> {
                    val ex = try { org.json.JSONObject(m.extra ?: "") } catch (_: Exception) { null }
                    ex?.optString("thumb").orEmpty()
                }
                else -> ""
            }
            if (thumbUrl.isNotEmpty()) {
                thumb.visibility = View.VISIBLE
                val key = thumbUrl
                thumb.tag = key
                val cache = ImageCache.get(this@SearchActivity)
                val mem = cache.peek(key)
                if (mem != null) thumb.setImageBitmap(mem)
                else {
                    thumb.setImageBitmap(null)
                    cache.load(account.id, key) { bmp ->
                        if (bmp != null && thumb.tag == key) {
                            runOnUiThread { thumb.setImageBitmap(bmp) }
                        }
                    }
                }
            } else {
                thumb.visibility = View.GONE
                thumb.setImageBitmap(null)
            }
            time.text = Fmt.chatTime(m.ts) + " · " + (if (m.outgoing) "我发出" else (m.senderName.ifEmpty { "对方" }))
            box.setOnClickListener {
                val i = Intent(this@SearchActivity, ThreadActivity::class.java)
                i.putExtra("account", account.id)
                i.putExtra("peer", m.peerId)
                i.putExtra("name", hit.sessionName.ifEmpty { m.peerId })
                i.putExtra("kind", hit.sessionKind.ifEmpty { "dm" })
                i.putExtra("jumpTs", m.ts)
                i.putExtra("msgId", if (m.msgId.isNotEmpty()) m.msgId else m.localId)
                startActivity(i)
            }
        }

        /** 群聊里用发送者自己的头像；一对一用会话头像。先显示首字母，真实头像到了再换。 */
        private fun loadAvatar(hit: MsgStore.SearchHit, view: Ui.Avatar, name: String, group: Boolean) {
            val m = hit.msg
            val key = m.peerId + "|" + m.senderId
            val cached = senderAvatars[key]
            if (!cached.isNullOrEmpty()) {
                applyAvatar(view, name, cached)
                return
            }
            if (!group) {
                val url = sessionCache[m.peerId]?.avatar.orEmpty()
                if (url.isNotEmpty()) {
                    senderAvatars[key] = url
                    applyAvatar(view, name, url)
                }
                return
            }
            if (m.senderId.isEmpty()) return
            val backend = core.ensureBackend(account)
            if (!avatarRooms.add(m.peerId)) return
            backend.members(m.peerId, object : ChatBackend.Callback<List<UserInfo>> {
                override fun onOk(value: List<UserInfo>) {
                    val map = HashMap<String, String>()
                    if (value != null) for (u in value) {
                        if (u != null && u.avatar.isNotEmpty()) map[u.id] = u.avatar
                    }
                    runOnUiThread {
                        for ((id, url) in map) senderAvatars[m.peerId + "|" + id] = url
                        adapter.notifyDataSetChanged()
                    }
                }

                override fun onErr(message: String) {
                    avatarRooms.remove(m.peerId)
                }
            })
        }

        private fun applyAvatar(view: Ui.Avatar, name: String, url: String) {
            val key = url + "|" + name
            view.tag = key
            val mem = ImageCache.get(this@SearchActivity).peek(url)
            if (mem != null) {
                view.bitmap(mem)
                return
            }
            view.bitmap(null)
            ImageCache.get(this@SearchActivity).load(account.id, url) { bmp ->
                if (bmp != null && key == view.tag) runOnUiThread { view.bitmap(bmp) }
            }
        }
    }

    private fun buildRow(): View {
        val row = Ui.row(this)
        row.setPadding(Ui.dp(this, 16f), Ui.dp(this, 11f), Ui.dp(this, 16f), Ui.dp(this, 11f))
        row.background = Theme.canvas()
        val av = Ui.Avatar(this)
        row.addView(av, LinearLayout.LayoutParams(Ui.dp(this, 38f), Ui.dp(this, 38f)))
        val col = Ui.col(this)
        val lp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        lp.leftMargin = Ui.dp(this, 11f)
        row.addView(col, lp)
        val top = Ui.row(this)
        col.addView(top)
        val name = Ui.title(this, "", 13.5f, Theme.INK)
        top.addView(name, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val tag = Ui.mono(this, "", 9.5f, Theme.SUB)
        tag.maxWidth = Ui.dp(this, 58f)
        tag.maxLines = 1
        tag.ellipsize = TextUtils.TruncateAt.END
        tag.gravity = Gravity.END
        top.addView(tag)
        val body = Ui.text(this, "", 12.5f, Theme.SUB)
        body.maxLines = 2
        body.setPadding(0, Ui.dp(this, 3f), 0, 0)
        col.addView(body)
        val thumb = ImageView(this)
        thumb.scaleType = ImageView.ScaleType.CENTER_CROP
        thumb.background = Theme.panel(this, Theme.BG, Theme.LINE, 8f, 1f, 0f)
        thumb.visibility = View.GONE
        val tlp = LinearLayout.LayoutParams(Ui.dp(this, 132f), Ui.dp(this, 86f))
        tlp.topMargin = Ui.dp(this, 5f)
        col.addView(thumb, tlp)
        val time = Ui.mono(this, "", 9.5f, Theme.SUB)
        time.setPadding(0, Ui.dp(this, 3f), 0, 0)
        col.addView(time)
        row.layoutParams = RecyclerView.LayoutParams(-1, -2)
        return row
    }

    override fun onDestroy() {
        searchHandler.removeCallbacks(searchRunnable)
        super.onDestroy()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        // 弹层优先：返回键先关弹层，再返回上一页。
        if (Sheet.closeTop(this)) return
        super.onBackPressed()
    }
}
