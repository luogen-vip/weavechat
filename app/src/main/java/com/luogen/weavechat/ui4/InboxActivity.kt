package com.luogen.weavechat.ui4

import android.Manifest
import android.app.Activity
import android.os.MessageQueue
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.luogen.weavechat.call.CallCenter
import com.luogen.weavechat.core.Account
import com.luogen.weavechat.core.Core
import com.luogen.weavechat.core.Session
import com.luogen.weavechat.proto.Addr
import com.luogen.weavechat.proto.ChatBackend
import com.luogen.weavechat.proto.MatrixBackend
import com.luogen.weavechat.util.Err
import com.luogen.weavechat.util.Fmt
import com.luogen.weavechat.util.ImageCache
import com.luogen.weavechat.util.Perf
import java.util.ArrayList
import java.util.HashSet

/** 主界面：会话列表 / 发现 / 我。三页共用一套外壳，切换不销毁 Activity。 */
class InboxActivity : Activity(), Core.Listener, DiscoverPane.Host, ProfilePane.Host {

    private lateinit var core: Core
    private lateinit var account: Account

    private lateinit var root: FrameLayout
    private lateinit var page: LinearLayout
    private lateinit var content: LinearLayout
    private lateinit var tabs: Tabs
    private lateinit var headTop: LinearLayout
    private lateinit var titleRow: LinearLayout
    private lateinit var fab: View
    private lateinit var list: RecyclerView
    private lateinit var adapter: Adapter
    private lateinit var searchBar: LinearLayout
    private lateinit var searchEdit: EditText
    private lateinit var nameView: TextView
    private lateinit var statusView: TextView
    private lateinit var titleView: TextView
    private lateinit var countView: TextView
    private var emptyView: LinearLayout? = null
    private lateinit var avatar: Ui.Avatar
    private var tab = 0
    private var filter = ""
    private var discover: DiscoverPane? = null
    private var profile: ProfilePane? = null
    private var listening = false
    private var callBanner: View? = null
    private var callBannerText: TextView? = null
    private val callTick = object : Runnable {
        override fun run() {
            refreshCallBanner()
            val b = callBanner
            if (b != null && b.visibility == View.VISIBLE && !isFinishing) {
                b.postDelayed(this, 1000)
            }
        }
    }
    private val avatarTried = HashSet<String>()
    private val searchSnippets = HashMap<String, String>()
    /** 首页搜索命中的最近一条消息：点结果时直接跳到它，而不是只打开会话顶部。 */
    private val searchHits = HashMap<String, com.luogen.weavechat.core.Msg>()
    private val listHandler = Handler(Looper.getMainLooper())
    private val refreshRunnable = Runnable {
        if (!isFinishing) refreshList()
    }
    private val searchRunnable = Runnable {
        if (!isFinishing) refreshList()
    }

    override fun onCreate(b: Bundle?) {
        val t0 = android.os.SystemClock.uptimeMillis()
        super.onCreate(b)
        Perf.mark("收件箱.super", android.os.SystemClock.uptimeMillis() - t0)
        overridePendingTransition(0, 0)
        Theme.load(this)
        Theme.window(this)
        Perf.mark("收件箱.主题", android.os.SystemClock.uptimeMillis() - t0)
        core = Core.get(this)
        val cur = core.accounts.current()
        if (cur == null) {
            startActivity(Intent(this, SignInActivity::class.java))
            finish()
            return
        }
        account = cur
        setContentView(build())
        Perf.mark("收件箱.建视图", android.os.SystemClock.uptimeMillis() - t0)
        askNotificationPermission()
        Perf.mark("收件箱.权限", android.os.SystemClock.uptimeMillis() - t0)
        core.addListener(this)
        listening = true
        if (core.ensureBackend(account).isConnected() != true) core.connect(account)
        refreshHeader()
        Perf.mark("收件箱.头像", android.os.SystemClock.uptimeMillis() - t0)
        refreshList()
        val start = if (b != null) b.getInt("tab", 0) else intent.getIntExtra(EXTRA_TAB, 0)
        if (start != 0) switchTab(start)
        refreshCallBanner()
        Perf.mark("收件箱创建", android.os.SystemClock.uptimeMillis() - t0)
        // 等主线程彻底空闲（首屏画完、没有待处理的点击和消息刷新）再预建另外两页。
        // 以前固定 1.2 秒后在主线程现建两页，正好撞上用户刚开始点的时候，表现为无故卡一下。
        Looper.myQueue().addIdleHandler(object : MessageQueue.IdleHandler {
            private var done = false
            override fun queueIdle(): Boolean {
                if (done || isFinishing) return false
                done = true
                prebuildPanes()
                return false
            }
        })
    }

    private fun prebuildPanes() {
        if (isFinishing) return
        if (discover == null) discover = DiscoverPane(this, core, account, this)
        if (profile == null) profile = ProfilePane(this, core, account, this)
    }

    override fun onSaveInstanceState(out: Bundle) {
        super.onSaveInstanceState(out)
        out.putInt("tab", tab)
    }

    /** 发现页：给当前账号加一个别的协议的账号 */
    override fun pickRoomAvatar() {
        val i = Intent(Intent.ACTION_GET_CONTENT)
        i.type = "image/*"
        startActivityForResult(i, 2010)
    }

    override fun addAccount(protocol: String) {
        val i = Intent(this, SignInActivity::class.java)
        i.putExtra("add", true)
        i.putExtra("protocol", protocol)
        startActivity(i)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (::account.isInitialized) {
            refreshHeader()
            refreshList()
        }
        if (openLinkIntent(intent)) return
        val t = intent.getIntExtra(EXTRA_TAB, -1)
        if (t in 0..2) switchTab(t)
    }

    /** 从浏览器/其他 App 点织语链接时，首页自己也要能精准跳到会话或那条消息。 */
    private fun openLinkIntent(intent: Intent?): Boolean {
        if (!::core.isInitialized) return false
        val d = intent?.data ?: return false
        var peer: String? = null
        var event: String? = null
        var accId: String? = null
        when (d.scheme?.lowercase()) {
            "weavechat" -> {
                if (!"chat".equals(d.host, true)) return false
                peer = d.getQueryParameter("peer")?.trim()?.takeIf { it.isNotEmpty() }
                event = d.getQueryParameter("msgId")?.trim()?.takeIf { it.isNotEmpty() }
                accId = d.getQueryParameter("account")?.trim()?.takeIf { it.isNotEmpty() }
            }
            "https" -> {
                if (!"matrix.to".equals(d.host, true)) return false
                val frag = java.net.URLDecoder.decode(d.fragment.orEmpty().removePrefix("/"), "UTF-8")
                val target = frag.substringBefore('?')
                if (target.startsWith("!") || target.startsWith("#")) {
                    peer = target.substringBefore("/")
                    event = target.substringAfter("/", "").takeIf { it.isNotEmpty() }
                }
            }
            else -> return false
        }
        val room = peer ?: return false
        val acc = if (!accId.isNullOrEmpty()) core.accounts.get(accId)
        else if (room.startsWith("!") || room.startsWith("#"))
            core.accounts.accounts().firstOrNull { it.isMatrix() } ?: core.accounts.current()
        else core.accounts.current()
        if (acc == null) {
            Ui.notice(this, "这个链接需要先登录对应账号")
            return false
        }
        val s = core.db.session(acc.id, room)
        if (s != null) {
            startThread(acc, room, s.name, s.kind, event)
            return true
        }
        if (acc.isMatrix()) {
            Ui.notice(this, "正在打开这个房间…")
            core.ensureBackend(acc).joinRoom(room, object : ChatBackend.Callback<String> {
                override fun onOk(value: String) {
                    runOnUiThread {
                        val id = value.ifEmpty { room }
                        val ns = core.db.session(acc.id, id)
                        startThread(acc, id, ns?.name ?: id, ns?.kind ?: "group", event)
                    }
                }
                override fun onErr(message: String) {
                    runOnUiThread { Ui.notice(this@InboxActivity, "这个房间打不开：" + Err.friendly(message)) }
                }
            })
            return true
        }
        Ui.notice(this, "这个会话不在本机记录里，链接无法定位")
        return true
    }

    private fun startThread(acc: Account, peer: String, name: String, kind: String, event: String?) {
        val i = Intent(this, ThreadActivity::class.java)
        i.putExtra("account", acc.id)
        i.putExtra("peer", peer)
        i.putExtra("name", name)
        i.putExtra("kind", kind)
        event?.let { i.putExtra("msgId", it) }
        startActivity(i)
    }

    // ---------------- 结构 ----------------

    private fun build(): View {
        root = FrameLayout(this)
        root.background = Theme.canvas()

        page = Ui.col(this)
        root.addView(
            page,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )

        page.addView(buildHeader())
        page.addView(buildSearch())
        callBanner = buildCallBanner()
        page.addView(callBanner)

        content = LinearLayout(this)
        content.orientation = LinearLayout.VERTICAL
        page.addView(
            content,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        )

        list = RecyclerView(this)
        list.layoutManager = LinearLayoutManager(this)
        list.clipToPadding = false
        list.setPadding(0, Ui.dp(this, 2f), 0, Ui.dp(this, 96f))
        list.overScrollMode = View.OVER_SCROLL_NEVER
        adapter = Adapter()
        list.adapter = adapter
        content.addView(
            list,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )

        tabs = Tabs(this)
        tabs.onPick = Tabs.OnPick { switchTab(it) }
        val tlp = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
        tlp.leftMargin = Ui.dp(this, 10f)
        tlp.rightMargin = Ui.dp(this, 10f)
        tlp.bottomMargin = Ui.dp(this, 10f)
        page.addView(tabs, tlp)

        fab = buildFab()
        val flp = FrameLayout.LayoutParams(Ui.dp(this, 56f), Ui.dp(this, 56f))
        flp.gravity = Gravity.BOTTOM or Gravity.END
        flp.rightMargin = Ui.dp(this, 18f)
        flp.bottomMargin = Ui.dp(this, 84f)
        root.addView(fab, flp)
        Ui.insets(root)
        return root
    }

    private fun buildHeader(): View {
        val head = Ui.col(this)
        head.setPadding(Ui.dp(this, 16f), Ui.dp(this, 8f), Ui.dp(this, 8f), Ui.dp(this, 0f))

        val top = Ui.row(this)
        headTop = top
        head.addView(top)

        avatar = Ui.Avatar(this)
        top.addView(avatar, LinearLayout.LayoutParams(Ui.dp(this, 34f), Ui.dp(this, 34f)))
        Ui.tap(avatar) { accountMenu() }

        val who = Ui.col(this)
        val wlp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        wlp.leftMargin = Ui.dp(this, 10f)
        top.addView(who, wlp)
        nameView = Ui.title(this, "", 14f, Theme.INK)
        nameView.typeface = Theme.BLACK
        who.addView(nameView)
        statusView = Ui.mono(this, "", 9.5f, Theme.SUB)
        statusView.setPadding(0, Ui.dp(this, 3f), 0, 0)
        statusView.isSingleLine = true
        who.addView(statusView)

        top.addView(Ui.iconButton(this, Glyph.SEARCH, Theme.SUB) { toggleSearch() })
        top.addView(Ui.iconButton(this, Glyph.MORE, Theme.SUB) { mainMenu() })

        val tr = Ui.row(this)
        titleRow = tr
        val tlp = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
        tlp.topMargin = Ui.dp(this, 14f)
        head.addView(tr, tlp)
        titleView = Ui.display(this, "消息")
        tr.addView(titleView)
        countView = Ui.title(this, "", 10f, Theme.BG)
        countView.typeface = Theme.BLACK
        countView.gravity = Gravity.CENTER
        countView.background = Theme.panel(this, Theme.INK, Theme.INK, 6f, 1.2f, 0f)
        countView.setPadding(Ui.dp(this, 7f), Ui.dp(this, 3f), Ui.dp(this, 7f), Ui.dp(this, 3f))
        val clp = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
        clp.leftMargin = Ui.dp(this, 10f)
        clp.topMargin = Ui.dp(this, 6f)
        tr.addView(countView, clp)
        head.addView(Ui.spacer(this, 10f))
        return head
    }

    /** 返回首页后仍能看到正在进行的通话，点一下就能回到通话页，不会被锁在通话页里。 */
    private fun buildCallBanner(): View {
        val row = Ui.row(this)
        row.tag = "callBanner"
        row.background = Theme.panel(this, Theme.ACCENT_SOFT, Theme.ACCENT, 13f, 1.4f, 3f)
        row.setPadding(Ui.dp(this, 14f), Ui.dp(this, 9f), Ui.dp(this, 14f), Ui.dp(this, 9f))
        row.visibility = View.GONE
        val icon = Ui.text(this, "📞", 17f, Theme.ACCENT)
        row.addView(icon)
        val t = Ui.text(this, "", 12.5f, Theme.INK)
        t.setPadding(Ui.dp(this, 8f), 0, 0, 0)
        row.addView(t, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val open = Ui.text(this, "回到通话", 11.5f, Theme.ACCENT)
        row.addView(open)
        val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        lp.leftMargin = Ui.dp(this, 12f)
        lp.rightMargin = Ui.dp(this, 12f)
        lp.topMargin = Ui.dp(this, 4f)
        row.layoutParams = lp
        Ui.tap(row) { CallCenter.openCurrent(this) }
        callBannerText = t
        return row
    }

    private fun refreshCallBanner() {
        val banner = callBanner ?: return
        val c = CallCenter.current
        if (c == null || c.ended) {
            banner.visibility = View.GONE
            return
        }
        val sec = if (c.connectedAt > 0) ((System.currentTimeMillis() - c.connectedAt) / 1000).coerceAtLeast(0) else 0
        val dur = String.format("%d:%02d", sec / 60, sec % 60)
        val type = if (c.video) "视频通话" else "语音通话"
        callBannerText?.text = if (c.connectedAt > 0) {
            type + "中 · " + dur + " · 点这里回到通话"
        } else if (c.incoming) {
            "有" + type + "来电 · 点这里接听"
        } else {
            type + "正在呼叫 · 点这里回到通话"
        }
        banner.visibility = View.VISIBLE
    }

    private fun buildSearch(): View {
        searchBar = Ui.row(this)
        searchBar.visibility = View.GONE
        searchBar.setPadding(Ui.dp(this, 18f), Ui.dp(this, 4f), Ui.dp(this, 14f), Ui.dp(this, 10f))
        val box = Ui.row(this)
        box.background = Theme.panel(this, Theme.SURF, Theme.LINE, 13f, 1.5f, 3f)
        box.setPadding(Ui.dp(this, 14f), 0, Ui.dp(this, 6f), 0)
        searchBar.addView(
            box,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 44f))
        )
        box.addView(Ui.icon(this, Glyph.SEARCH, Theme.SUB, 16f))
        searchEdit = EditText(this)
        searchEdit.hint = "搜会话名、内容或地址"
        searchEdit.isSingleLine = true
        searchEdit.setTextSize(14f)
        searchEdit.setTextColor(Theme.INK)
        searchEdit.setHintTextColor(Theme.alpha(Theme.SUB, 0.7f))
        searchEdit.background = null
        searchEdit.setPadding(Ui.dp(this, 10f), 0, Ui.dp(this, 8f), 0)
        box.addView(
            searchEdit,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
        )
        box.addView(Ui.iconButton(this, Glyph.CLOSE, Theme.SUB) { toggleSearch() })
        searchEdit.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {
            }

            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {
            }

            override fun afterTextChanged(e: Editable?) {
                filter = e?.toString()?.trim()?.lowercase() ?: ""
                // 连续输入时不要每敲一个字就查一次库、整表刷新一次。
                listHandler.removeCallbacks(searchRunnable)
                listHandler.postDelayed(searchRunnable, 180)
            }
        })
        return searchBar
    }

    private fun buildFab(): View {
        val f = FrameLayout(this)
        f.background = Theme.panel(this, Theme.ACCENT, Theme.LINE, 16f, 1.6f, 4f)
        val ic = IconView(this)
        ic.glyph(Glyph.PLUS).color(Theme.ON_ACCENT).stroke(2.8f)
        val lp = FrameLayout.LayoutParams(Ui.dp(this, 22f), Ui.dp(this, 22f))
        lp.gravity = Gravity.CENTER
        f.addView(ic, lp)
        Ui.tap(f) { newChatMenu() }
        return f
    }

    // ---------------- 列表 ----------------

    /** 切换 / 退出后统一换掉当前账号，旧页签和旧账号数据一起丢掉，避免“点了没反应”。 */
    private fun askNotificationPermission() {
        if (Build.VERSION.SDK_INT < 33) return
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) return
        requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 9101)
    }

    private fun applyAccount(next: Account?) {
        if (isFinishing) return
        if (next == null) {
            startActivity(Intent(this, SignInActivity::class.java))
            finish()
            return
        }
        if (::account.isInitialized && account.id == next.id) {
            account = next
            return
        }
        // 切号不靠手工刷新几个控件：整页重建，列表/标题/头像/页签全部从新账号重新取，
        // 避免出现“标记换了、数据没换”的半切换状态。
        account = next
        recreate()
    }

    private fun refreshHeader() {
        if (!::account.isInitialized) return
        avatar.set(account.shortName()).dot(false).online(core.stateOf(account.id) == Core.ST_ONLINE)
        val au = account.avatarUrl
        if (TextUtils.isEmpty(au)) {
            avatar.bitmap(null)
        } else {
            val hit = ImageCache.get(this).peek(au)
            if (hit != null) {
                // Avatar 自己会裁圆+缩放，别再在 UI 线程 createBitmap 裁一次
                avatar.bitmap(hit)
            } else {
                avatar.bitmap(null)
                val key = "acct|" + au
                avatar.tag = key
                ImageCache.get(this).load(account.id, au) { bmp ->
                    if (bmp != null && key == avatar.tag) avatar.bitmap(bmp)
                }
            }
        }
        nameView.text = account.shortName()
        statusView.text = statusText()
    }

    private fun statusText(): String {
        val st = core.stateOf(account.id)
        val mine = core.chatPrefs.myPresence(account.id)
        val custom = core.chatPrefs.myStatus(account.id)
        // 用户手动设成离开/忙碌后，不能被“连接在线”覆盖成“在线”。
        // 连接状态只负责区分离线/连接中；在线时优先显示用户自己选的状态。
        val shown = when {
            mine == "invisible" -> "不公开"
            mine == "away" -> "离开"
            mine == "busy" -> "忙碌"
            st == Core.ST_ONLINE -> "在线"
            st == Core.ST_CONNECTING -> "连接中"
            st == Core.ST_ERROR -> "连接出错"
            else -> "离线"
        }
        val withCustom = if (custom.isNotEmpty() && mine != "invisible") shown + " · " + custom else shown
        return withCustom + " · " + (if (account.isMatrix()) "Matrix" else "XMPP") + " · " + account.host()
    }

    private fun refreshList() {
        val t0 = android.os.SystemClock.uptimeMillis()
        if (!::account.isInitialized || !::adapter.isInitialized) return
        // 搜索框关掉/清空后，旧命中必须一起丢掉。否则正常点会话还会带着
        // 上一次搜索的 msgId/jumpTs，自动跳回那条消息。
        if (filter.isEmpty()) {
            searchHits.clear()
            searchSnippets.clear()
        }
        val all = core.db.sessions(account.id)
        val out = ArrayList<Session>()
        var unread = 0
        for (s in all) {
            unread += maxOf(0, s.unread)
            if (filter.isEmpty()) {
                out.add(s)
            }
        }
        if (filter.isNotEmpty()) {
            // 以前只比 lastText，所以只能搜到“最后一条”。
            // 现在直接查消息库，任何一条历史消息命中，都会把对应会话带出来。
            searchSnippets.clear()
            searchHits.clear()
            // 会话多时 contains 是 O(n)，放进 HashSet 后搜索不再卡主线程。
            val seen = HashSet<String>()
            val hits = core.db.searchMessages(account.id, "", filter, "", 500)
            for (h in hits) {
                val m = h.msg
                val key = m.peerId
                if (!seen.contains(key)) {
                    seen.add(key)
                    // 每个会话只记最近一条命中。之前只写了 searchSnippets，searchHits 一直是空的，
                    // 所以首页搜索点结果永远只打开会话最底部；这里补上真正的跳转目标。
                    searchHits[key] = m
                    val text = when (m.kind) {
                        "image" -> "[图片] " + m.body
                        "video" -> "[视频] " + m.body
                        "audio" -> "[语音] " + m.body
                        "file" -> "[文件] " + m.body
                        "poll" -> "[投票] " + m.body
                        else -> m.body
                    }.replace('\n', ' ').trim()
                    searchSnippets[key] = if (text.length > 80) text.substring(0, 80) + "…" else text
                }
            }
            for (s in all) {
                val named = (s.name + " " + core.chatPrefs.remark(account.id, s.peerId) + " " + s.peerId)
                    .lowercase().contains(filter)
                if (named && !seen.contains(s.peerId)) seen.add(s.peerId)
            }
            for (id in seen) {
                val s = all.firstOrNull { it.peerId == id }
                if (s != null) out.add(s)
            }
        }
        // 置顶区永远在最上面；置顶内部按“最近置顶”排序，后置顶的排前面。
        // 普通区只看最后消息时间：取消置顶后 pinnedAt 还留在偏好里，不能再拿它参与排序，
        // 否则一个取消置顶很久的会话会一直压住刚新建的私聊/群聊。
        out.sortWith(compareByDescending<Session> {
            core.chatPrefs.pinned(account.id, it.peerId)
        }.thenByDescending {
            if (core.chatPrefs.pinned(account.id, it.peerId)) {
                core.chatPrefs.pinnedAt(account.id, it.peerId)
            } else {
                0L
            }
        }.thenByDescending { it.lastTs })
        adapter.set(out)
        countView.text = if (unread > 0) "$unread 条未读" else if (all.isEmpty()) "" else "${all.size} 个会话"
        val empty = out.isEmpty()
        list.visibility = if (empty) View.GONE else View.VISIBLE
        Perf.mark("列表刷新", android.os.SystemClock.uptimeMillis() - t0)
        if (empty) {
            showEmpty(
                if (filter.isEmpty()) {
                    arrayOf("还没有会话", "右上角搜人，或者点右下角发起第一个对话")
                } else {
                    arrayOf("没找到", "换个关键词试试")
                }
            )
        } else {
            emptyView?.visibility = View.GONE
        }
    }

    private fun showEmpty(texts: Array<String>) {
        var box = emptyView
        if (box == null) {
            box = Ui.col(this)
            box.gravity = Gravity.CENTER
            box.setPadding(0, Ui.dp(this, 60f), 0, 0)
            val badge = LinearLayout(this)
            badge.gravity = Gravity.CENTER
            badge.background = Theme.panel(this, Theme.SURF, Theme.LINE, 13f, 1.4f, 2.5f)
            badge.addView(Ui.icon(this, Glyph.INBOX, Theme.ACCENT, 26f))
            box.addView(badge, LinearLayout.LayoutParams(Ui.dp(this, 72f), Ui.dp(this, 72f)))
            val t = Ui.title(this, "", 16f, Theme.INK)
            t.setPadding(0, Ui.dp(this, 16f), 0, 0)
            t.gravity = Gravity.CENTER
            box.addView(t)
            val s = Ui.text(this, "", 12.5f, Theme.SUB)
            s.setPadding(0, Ui.dp(this, 6f), 0, 0)
            s.gravity = Gravity.CENTER
            box.addView(s)
            emptyView = box
            content.addView(
                box,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            )
        }
        // 切到“发现/我”再切回首页时 content 被 removeAllViews，emptyView 还记着但已经没爹了；
        // 不重新挂回去，空列表就只剩一片背景。
        if (box.parent == null) {
            content.addView(
                box,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            )
        }
        box.visibility = View.VISIBLE
        (box.getChildAt(1) as TextView).text = texts[0]
        (box.getChildAt(2) as TextView).text = texts[1]
    }

    private inner class Adapter : RecyclerView.Adapter<H>() {
        private val data: MutableList<Session> = ArrayList()

        fun set(d: List<Session>) {
            data.clear()
            data.addAll(d)
            notifyDataSetChanged()
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): H = H()

        override fun onBindViewHolder(h: H, pos: Int) {
            if (pos < 0 || pos >= data.size) return
            h.bind(data[pos])
        }

        override fun getItemCount(): Int = data.size
    }

    private inner class H : RecyclerView.ViewHolder(buildRow(this@InboxActivity)) {
        val box: LinearLayout
        val row: LinearLayout
        val av: Ui.Avatar
        val name: TextView
        val preview: TextView
        val time: TextView
        val badge: TextView

        init {
            box = itemView as LinearLayout
            row = box.getChildAt(0) as LinearLayout
            av = row.getChildAt(0) as Ui.Avatar
            val mid = row.getChildAt(1) as LinearLayout
            val top = mid.getChildAt(0) as LinearLayout
            name = top.getChildAt(0) as TextView
            time = top.getChildAt(1) as TextView
            val bottom = mid.getChildAt(1) as LinearLayout
            preview = bottom.getChildAt(0) as TextView
            badge = bottom.getChildAt(1) as TextView
        }

        fun bind(s: Session) {
            val priv = s.isGroup() && s.peer2Id.isNotEmpty() &&
                core.chatPrefs.roomStyle(account.id, s.peerId) != "group"
            val shown = if (priv) s.peer2Name.ifEmpty { s.peer2Id }
                else if (TextUtils.isEmpty(s.name)) s.peerId else s.name
            val avUrl = if (priv) s.peer2Avatar else s.avatar
            av.set(shown)
            av.group(if (priv) false else s.isGroup())
            val key = s.peerId + "|" + avUrl
            av.tag = key
            val px = Ui.dp(this@InboxActivity, 46f)
            val rad = Ui.dp(this@InboxActivity, 12f).toFloat()
            if (!TextUtils.isEmpty(avUrl)) {
                val hit = ImageCache.get(this@InboxActivity).peek(avUrl)
                if (hit != null) {
                    av.bitmap(ImageCache.cropped(avUrl, hit, px, rad))
                } else {
                    av.bitmap(null)
                    fun attempt(n: Int) {
                        ImageCache.get(this@InboxActivity).load(account.id, avUrl, null, n > 0) { bmp ->
                            if (key != av.tag) return@load
                            if (bmp != null) {
                                av.bitmap(ImageCache.cropped(avUrl, bmp, px, rad))
                            } else if (n < 2) {
                                // 失败一次不能永久停在 #；最多自动补两次，网络恢复后同一条会话也能自己好。
                                av.postDelayed({
                                    if (key == av.tag) attempt(n + 1)
                                }, 1800L * (n + 1))
                            } else {
                                // 本地重试仍失败时才去服务器刷新一次头像地址。
                                val mb = if (account.isMatrix()) core.backend(account.id) as? MatrixBackend else null
                                if (mb != null && avatarTried.add(s.peerId)) {
                                    mb.refreshSessionAvatar(s, object : ChatBackend.Callback<Session> {
                                        override fun onOk(v: Session) {
                                            runOnUiThread { scheduleListRefresh() }
                                        }
                                        override fun onErr(message: String) {
                                            avatarTried.remove(s.peerId)
                                        }
                                    })
                                }
                            }
                        }
                    }
                    attempt(0)
                }
            } else {
                av.bitmap(null)
                val b = if (account.isMatrix() && !priv) core.backend(account.id) else null
                if (b != null && avatarTried.add(s.peerId)) {
                    b.enrichSession(s, object : ChatBackend.Callback<Session> {
                        override fun onOk(v: Session) {
                            // 多个会话同时补头像时只合并成一次列表刷新，以前每回来一个就整表重画。
                            runOnUiThread { scheduleListRefresh() }
                        }

                        override fun onErr(message: String) {
                            // 离线/超时不能永久拉黑这个会话，联网后要允许重试。
                            avatarTried.remove(s.peerId)
                        }
                    })
                }
            }
            av.state(if (s.isGroup() && !priv) "" else s.presence)
            // 头像的小圆点专门表示在线状态：在线绿、离开黄、忙碌红；离线不画点。
            // 未读有右侧数字角标，不需要再抢这个点。
            val remark = core.chatPrefs.remark(account.id, if (priv) s.peer2Id else s.peerId)
            val realName = if (priv) s.peer2Name.ifEmpty { s.peer2Id }
                else if (TextUtils.isEmpty(s.name)) s.peerId else s.name
            val stateText = if (s.isGroup() && !priv) "" else when (s.presence) {
                "away" -> " · 离开"
                "busy", "dnd" -> " · 忙碌"
                else -> ""
            }
            val custom = if ((s.isGroup() && !priv) || s.status.isBlank() || "offline" == s.presence) "" else " · " + s.status
            val isNewDm = !s.isGroup() && s.extra.contains("newdm:1")
            val fullStatus = stateText + custom
            name.text = (if (core.chatPrefs.pinned(account.id, s.peerId)) "★ " else "") +
                (if (remark.isNotEmpty()) remark else realName) + fullStatus +
                (if (isNewDm) " · 新私聊" else "")
            name.setTextColor(if (isNewDm) Theme.ACCENT else Theme.INK)
            name.typeface = if (s.unread > 0) Theme.BLACK else Theme.BOLD
            // 自定义状态可能很长；列表里只显示一行，点名字弹出完整内容，不能用长文字把列表挤乱。
            if (fullStatus.length > 18) {
                name.setOnClickListener { showStatus(s, remark.ifEmpty { realName }) }
            } else {
                name.setOnClickListener(null)
                name.isClickable = false
            }
            val hitText = if (filter.isNotEmpty()) searchSnippets[s.peerId] else null
            preview.text = if (hitText.isNullOrEmpty()) s.lastText else "命中：" + hitText
            preview.setTextColor(
                when {
                    !hitText.isNullOrEmpty() -> Theme.ACCENT
                    s.unread > 0 -> Theme.INK
                    else -> Theme.SUB
                }
            )
            time.text = if (s.lastTs == 0L) "" else Fmt.listTime(s.lastTs)
            if (s.unread > 0) {
                badge.visibility = View.VISIBLE
                badge.text = if (s.unread > 99) "99+" else s.unread.toString()
            } else {
                badge.visibility = View.GONE
            }
            av.setOnClickListener { avatarInfo(s) }
            // 只有当前仍在搜索时才允许带搜到的消息时间和 ID；正常点会话必须回到底部。
            val hit = if (filter.isNotEmpty()) searchHits[s.peerId] else null
            Ui.press(row) {
                openChat(
                    s.peerId, s.name, s.kind,
                    hit?.msgId ?: hit?.localId,
                    hit?.ts ?: 0L
                )
            }
            row.setOnLongClickListener {
                sessionMenu(s)
                true
            }
        }
    }

    // ---------------- 导航 / 菜单 ----------------

    override fun openPeer(peer: String, name: String, kind: String) {
        openChat(peer, name, kind)
    }

    fun openChat(peer: String, name: String, kind: String, jumpId: String? = null, jumpTs: Long = 0L) {
        Perf.start("进入会话")
        val i = Intent(this, ThreadActivity::class.java)
        i.putExtra("account", account.id)
        i.putExtra("peer", peer)
        i.putExtra("name", name)
        i.putExtra("kind", kind)
        if (!jumpId.isNullOrEmpty()) i.putExtra("msgId", jumpId)
        if (jumpTs > 0L) i.putExtra("jumpTs", jumpTs)
        startActivity(i)
    }

    /** 列表只显示一行状态；点开看完整内容，长自定义状态不会把行撑乱。 */
    private fun showStatus(s: Session, title: String) {
        val sh = Sheet.of(this).title(title)
        val p = when (s.presence) {
            "online" -> "在线"
            "away" -> "离开"
            "busy", "dnd" -> "忙碌"
            else -> "离线"
        }
        sh.note("当前状态：" + p + (if (s.status.isBlank()) "" else "\n" + s.status))
        sh.item(Glyph.CHECK, "知道了", Theme.ACCENT) { sh.dismiss() }
        sh.cancelRow().show()
    }

    private fun avatarInfo(s: Session) {
        val backend = core.ensureBackend(account)
        val priv = s.isGroup() && s.peer2Id.isNotEmpty() &&
            core.chatPrefs.roomStyle(account.id, s.peerId) != "group"
        val shown = if (priv) s.peer2Name.ifEmpty { s.peer2Id }
            else if (TextUtils.isEmpty(s.name)) s.peerId else s.name
        val avUrl = if (priv) s.peer2Avatar else s.avatar
        val sheet = Sheet.of(this).title(shown)
        val head = Ui.row(this)
        head.setPadding(Ui.dp(this, 18f), 0, Ui.dp(this, 18f), Ui.dp(this, 10f))
        val av = Ui.Avatar(this)
        av.set(shown)
        av.group(if (priv) false else s.isGroup())
        head.addView(av, LinearLayout.LayoutParams(Ui.dp(this, 52f), Ui.dp(this, 52f)))
        val col = Ui.col(this)
        val addr = Ui.mono(this, if (priv) s.peer2Id else s.peerId, 10f, Theme.SUB)
        addr.isSingleLine = true
        addr.ellipsize = TextUtils.TruncateAt.MIDDLE
        col.addView(addr)
        val kind = Ui.mono(this, if (priv) "私聊样式（双人房）" else if (s.isGroup()) "群聊/房间" else "私聊", 10f, Theme.SUB)
        col.addView(kind)
        if (s.isGroup()) {
            col.addView(Ui.mono(this, if (backend.isEncrypted(s.peerId)) "端到端加密" else "未加密", 10f,
                if (backend.isEncrypted(s.peerId)) Theme.ACCENT else Theme.SUB))
        }
        val lp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        lp.leftMargin = Ui.dp(this, 12f)
        head.addView(col, lp)
        sheet.custom(head)
        if (avUrl.isNotEmpty()) {
            ImageCache.get(this).load(account.id, avUrl) { bmp ->
                if (bmp != null) runOnUiThread { av.bitmap(ImageCache.cropped(avUrl, bmp, Ui.dp(this, 52f), Ui.dp(this, 14f).toFloat())) }
            }
        }
        val topic = backend.topicOf(s.peerId)
        if (topic.isNotEmpty()) sheet.note(topic)
        if (s.isGroup()) {
            val jr = when (backend.joinRuleOf(s.peerId)) {
                "public" -> "任何人可直接加入"
                "knock" -> "需要申请"
                "invite" -> "仅邀请"
                "restricted" -> "仅空间成员"
                else -> "加入方式未知"
            }
            sheet.note(jr + " · " + (if (backend.isEncrypted(s.peerId)) "已加密" else "未加密"))
        }
        sheet.item(Glyph.SEND, "进入会话", Theme.INK) { openChat(s.peerId, s.name, s.kind) }
        sheet.item(Glyph.INBOX, "从列表里找到这个会话", Theme.INK) { openChat(s.peerId, s.name, s.kind) }
        sheet.item(Glyph.COPY, "复制地址 / ID", Theme.INK) {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            cm?.setPrimaryClip(ClipData.newPlainText("peer", s.peerId))
            Ui.notice(this, "已复制")
        }
        sheet.cancelRow().show()
    }

    private fun sessionMenu(s: Session) {
        val sh = Sheet.of(this).title(if (TextUtils.isEmpty(s.name)) s.peerId else s.name)
            .note((if (s.isGroup()) "群聊" else "私聊") + " · " + s.address())
        if (s.unread > 0) {
            sh.item(Glyph.CHECK, "标为已读", Theme.INK) {
                core.db.clearUnread(account.id, s.peerId)
                core.updateBadge()
                refreshList()
            }
        }
        val pin = core.chatPrefs.pinned(account.id, s.peerId)
        sh.item(Glyph.STAR, if (pin) "取消置顶" else "置顶聊天", Theme.INK) {
            core.chatPrefs.setPinned(account.id, s.peerId, !pin)
            refreshList()
        }
        sh.item(Glyph.EDIT, if (core.chatPrefs.remark(account.id, s.peerId).isEmpty()) "设置备注" else "修改备注", Theme.INK) {
            val box = Ui.col(this)
            box.setPadding(Ui.dp(this, 20f), 0, Ui.dp(this, 20f), Ui.dp(this, 6f))
            val f = Ui.field(this, "备注名", "留空即取消备注")
            f.setText(core.chatPrefs.remark(account.id, s.peerId))
            box.addView(f.box)
            val d = Sheet.of(this).title("备注").custom(box)
            d.item(Glyph.CHECK, "保存", Theme.ACCENT) {
                core.chatPrefs.setRemark(account.id, s.peerId, f.value())
                refreshList()
            }
            d.cancelRow().show()
        }
        sh.item(Glyph.USERS, "查看资料", Theme.INK) {
            val d = Sheet.of(this).title(if (TextUtils.isEmpty(s.name)) s.peerId else s.name)
            d.note(
                "地址：" + s.address() +
                    "\n类型：" + (if (s.isGroup()) "群聊" else "私聊") +
                    (if (s.presence.isEmpty()) "" else "\n状态：" + s.presence)
            )
            d.cancelRow().show()
        }
        sh.item(Glyph.COPY, "复制地址", Theme.INK) {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            cm?.setPrimaryClip(ClipData.newPlainText("peer", s.address()))
            Ui.notice(this, "地址已复制")
        }
        sh.danger(Glyph.TRASH, "删除会话") {
            val c = Sheet.of(this).title("删除会话")
            c.note("会删除这台手机上的全部本地消息，服务器和对方那边的记录不受影响。")
            c.danger(Glyph.TRASH, "删除") {
                core.chatPrefs.setDeletedAt(account.id, s.peerId, System.currentTimeMillis())
                core.db.deleteSession(account.id, s.peerId)
                refreshList()
                Ui.notice(this, "会话已删除；对方再发消息会重新出现")
            }
            c.cancelRow().show()
        }
        sh.cancelRow().show()
    }

    private fun mainMenu() {
        val s = Sheet.of(this).title(account.shortName()).group("当前账号")
        s.item(Glyph.PLUS, "发起新对话", Theme.INK) { newChatMenu() }
        s.item(Glyph.SEARCH, "找人 / 找公开房间", Theme.INK) { switchTab(1) }
        s.item(Glyph.SEARCH, "搜索全部聊天记录", Theme.INK) {
            val i = Intent(this, SearchActivity::class.java)
            i.putExtra("account", account.id)
            startActivity(i)
        }
        s.item(Glyph.USERS, "附近设备 / 局域网聊天", Theme.ACCENT) {
            startActivity(Intent(this, NearbyActivity::class.java))
        }
        s.group("外观与设置")
        s.item(
            if (Theme.dark) Glyph.SUN else Glyph.MOON,
            if (Theme.dark) "换成纸白配色" else "换成石墨配色",
            Theme.INK
        ) { toggleTheme() }
        s.item(Glyph.USERS, "账号与偏好", Theme.INK) { switchTab(2) }
        s.item(Glyph.INFO, "这个协议能做什么", Theme.INK) {
            val d = Sheet.of(this).title(if (account.isMatrix()) "Matrix 能力" else "XMPP 能力")
            d.note(core.ensureBackend(account).capabilityNote())
            d.cancelRow().show()
        }
        s.danger(Glyph.EXIT, "退出登录") { logout() }
        s.cancelRow().show()
    }

    private fun newChatMenu() {
        if (tab != 0) switchTab(0)
        val s = Sheet.of(this).title("开始一段新对话")
        s.note("可以直接按 ID 找人，也可以搜公开房间。")
        s.item(Glyph.AT, "找人私聊", Theme.INK) {
            switchTab(1)
            switchDiscover(0)
        }
        s.item(Glyph.HASH, "找一个公开房间", Theme.INK) {
            switchTab(1)
            switchDiscover(1)
        }
        s.item(Glyph.USERS, "创建群聊 / 公开房间", Theme.ACCENT) {
            switchTab(1)
            switchDiscover(1)
            discover?.openCreate()
        }
        s.item(Glyph.USERS, "看我的资料", Theme.INK) { switchTab(2) }
        s.item(Glyph.USERS, "附近设备 / 局域网聊天", Theme.ACCENT) {
            startActivity(Intent(this, NearbyActivity::class.java))
        }
        s.cancelRow().show()
    }

    private fun accountMenu() {
        // 当前账号第一，上次使用的账号第二，其余按最近使用时间倒序。
        val ordered = core.accounts.ordered(account.id)
        val all = core.accounts.accounts()
        val s = Sheet.of(this).title("账号").group(all.size.toString() + " 个已登录")

        val rows = Ui.col(this)
        for (a in ordered) {
            val current = a.id == account.id
            val row = Ui.row(this)
            row.gravity = Gravity.CENTER_VERTICAL
            row.setPadding(
                Ui.dp(this, 18f), Ui.dp(this, 9f),
                Ui.dp(this, 18f), Ui.dp(this, 9f)
            )
            if (current) {
                row.background = Theme.panel(this, Theme.ACCENT_SOFT, Theme.ACCENT, 12f, 1.2f, 3f)
            }

            val av = Ui.Avatar(this)
            av.set(a.shortName()).dot(false).online(core.stateOf(a.id) == Core.ST_ONLINE)
            row.addView(av, LinearLayout.LayoutParams(Ui.dp(this, 40f), Ui.dp(this, 40f)))
            val avatarKey = "acct-menu|" + a.id + "|" + a.avatarUrl
            if (!TextUtils.isEmpty(a.avatarUrl)) {
                val hit = ImageCache.get(this).peek(a.avatarUrl)
                if (hit != null) av.bitmap(hit)
                else {
                    av.tag = avatarKey
                    ImageCache.get(this).load(a.id, a.avatarUrl) { bmp ->
                        if (bmp != null && av.tag == avatarKey) av.bitmap(bmp)
                    }
                }
            }

            val col = Ui.col(this)
            val clp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            clp.leftMargin = Ui.dp(this, 10f)
            row.addView(col, clp)
            val name = Ui.title(this, a.shortName(), 14.5f, if (current) Theme.ACCENT else Theme.INK)
            name.typeface = if (current) Theme.BLACK else Theme.BOLD
            name.isSingleLine = true
            name.ellipsize = TextUtils.TruncateAt.END
            col.addView(name)
            val addr = Ui.mono(
                this,
                (if (a.isMatrix()) "Matrix · " else "XMPP · ") + a.userId.ifEmpty { a.host() },
                9.5f, Theme.SUB
            )
            addr.isSingleLine = true
            addr.ellipsize = TextUtils.TruncateAt.MIDDLE
            addr.setPadding(0, Ui.dp(this, 2f), 0, 0)
            col.addView(addr)

            val unread = core.db.totalUnread(a.id)
            if (unread > 0) {
                val n = Ui.text(this, if (unread > 99) "99+" else unread.toString(), 10f, Theme.BG)
                n.typeface = Theme.BLACK
                n.gravity = Gravity.CENTER
                n.background = Theme.panel(this, Theme.ACCENT, Theme.ACCENT, 10f, 0f, 0f)
                n.setPadding(Ui.dp(this, 6f), Ui.dp(this, 2f), Ui.dp(this, 6f), Ui.dp(this, 2f))
                row.addView(n)
            }
            if (current) {
                val mark = Ui.mono(this, "当前", 9.5f, Theme.ACCENT)
                mark.setPadding(Ui.dp(this, 8f), 0, 0, 0)
                row.addView(mark)
            }
            Ui.tap(row) {
                s.dismiss()
                switchAccount(a)
            }
            rows.addView(row)
            val line = View(this)
            line.setBackgroundColor(Theme.alpha(Theme.LINE, 0.55f))
            val llp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1)
            llp.leftMargin = Ui.dp(this, 68f)
            rows.addView(line, llp)
        }
        s.custom(rows)
        s.item(
            Glyph.BELL,
            "账号消息关联：" + (if (core.accounts.notifyOtherAccounts()) "开" else "关"),
            Theme.INK
        ) {
            val next = !core.accounts.notifyOtherAccounts()
            core.setReceiveOtherAccounts(next)
            Ui.notice(
                this,
                if (next) "已开启：所有已登录账号都会接收消息，标题会写明账号"
                else "已关闭：只接收当前账号，其他账号先断开并保留登录，切回去会继续同步"
            )
        }
        s.note("关闭关联后只接收当前账号消息；其他账号不会被退出登录，切过去时会重新连接并补收服务器上的消息。")
        s.item(Glyph.PLUS, "添加另一个账号", Theme.ACCENT) {
            val i = Intent(this, SignInActivity::class.java)
            i.putExtra("add", true)
            startActivity(i)
        }
        s.cancelRow().show()
    }

    private fun switchAccount(a: Account) {
        if (a.id == account.id) return
        val old = account
        // 关闭“账号消息关联”时只保留一个连接，切号必须先断开旧账号；
        // 否则旧账号仍会在后台收消息，和开关的承诺不一致。
        if (!core.accounts.notifyOtherAccounts()) core.disconnect(old.id)
        core.accounts.setCurrent(a.id)
        core.connect(a)
        core.syncLinkService()
        applyAccount(a)
        Ui.notice(this, "已切到 " + a.shortName())
    }

    private fun switchDiscover(i: Int) {
        discover?.mode(i)
    }

    private fun toggleTheme() {
        Theme.save(this, !Theme.dark)
        recreate()
    }

    private fun toggleSearch() {
        val show = searchBar.visibility != View.VISIBLE
        searchBar.visibility = if (show) View.VISIBLE else View.GONE
        if (show) {
            searchEdit.requestFocus()
            searchEdit.postDelayed({
                val im = getSystemService(INPUT_METHOD_SERVICE) as? InputMethodManager
                im?.showSoftInput(searchEdit, 0)
            }, 120)
        } else {
            searchEdit.setText("")
            filter = ""
            refreshList()
        }
    }

    private fun switchTab(i0: Int) {
        val t0 = android.os.SystemClock.uptimeMillis()
        var i = i0
        if (i < 0 || i > 2) i = 0
        tab = i
        tabs.select(i)
        val home = i == 0
        headTop.visibility = if (home) View.VISIBLE else View.GONE
        titleRow.visibility = if (home) View.VISIBLE else View.GONE
        content.removeAllViews()
        val v: View
        if (i == 0) {
            v = list
            fab.visibility = View.VISIBLE
            titleView.visibility = View.VISIBLE
            countView.visibility = View.VISIBLE
            // 从“我”页切回来必须立刻重读手动状态，不能等下一次系统 onResume。
            refreshHeader()
            if (adapter.itemCount == 0) refreshList()
        } else if (i == 1) {
            if (discover == null) discover = DiscoverPane(this, core, account, this)
            v = discover!!
            fab.visibility = View.GONE
            titleView.visibility = View.GONE
            countView.visibility = View.GONE
        } else {
            if (profile == null) profile = ProfilePane(this, core, account, this)
            profile!!.refreshProfile()
            v = profile!!
            fab.visibility = View.GONE
            titleView.visibility = View.GONE
            countView.visibility = View.GONE
        }
        v.alpha = 0f
        v.translationY = Ui.dp(this, 10f).toFloat()
        content.addView(
            v,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )
        v.animate().alpha(1f).translationY(0f).setDuration(200).start()
        Perf.mark("页签切换", android.os.SystemClock.uptimeMillis() - t0)
    }

    private fun logout() {
        Sheet.of(this).title("退出登录")
            .note("只清掉本机的登录状态，服务器上的消息不会动。")
            .danger(Glyph.EXIT, "退出 " + account.shortName()) {
                core.logout(account)
                core.accounts.remove(account.id)
                core.syncLinkService()
                applyAccount(core.accounts.current())
            }
            .cancelRow().show()
    }

    // ---------------- Core 回调 ----------------

    private fun scheduleListRefresh() {
        if (isFinishing) return
        listHandler.removeCallbacks(refreshRunnable)
        listHandler.postDelayed(refreshRunnable, 180)
    }

    override fun onSessionsChanged() {
        runOnUiThread {
            if (isFinishing) return@runOnUiThread
            listHandler.removeCallbacks(refreshRunnable)
            listHandler.postDelayed(refreshRunnable, 300)
        }
    }

    override fun onMessagesChanged(accountId: String, peerId: String) {
        if (::account.isInitialized && account.id == accountId) {
            runOnUiThread {
                if (isFinishing) return@runOnUiThread
                listHandler.removeCallbacks(refreshRunnable)
                listHandler.postDelayed(refreshRunnable, 300)
            }
        }
    }

    override fun onConnectionChanged(accountId: String?, state: Int, detail: String?) {
        if (::account.isInitialized && account.id == accountId) {
            if (state == Core.ST_ONLINE) avatarTried.clear()
            runOnUiThread {
                if (!isFinishing) {
                    refreshHeader()
                    if (state == Core.ST_ONLINE) refreshList()
                }
            }
        }
    }

    override fun onTyping(accountId: String, peerId: String, typing: Boolean) {
    }

    private val verifyPrompts = HashSet<String>()
    private var identityWarned = false
    private var identityChecking = false

    override fun onVerificationRequest(accountId: String, flowId: String, userId: String, deviceId: String) {
        if (accountId != account.id || isFinishing) return
        if (!verifyPrompts.add(flowId)) return
        runOnUiThread {
            val sh = Sheet.of(this).title("设备验证请求")
            sh.note(
                (if (userId.isEmpty()) "另一台设备" else userId) +
                    (if (deviceId.isEmpty()) "" else " · " + deviceId) +
                    " 想验证这台手机。" +
                    "\n\n验证时会同时显示三组数字，只有两边完全一样才点“一致”。"
            )
            sh.item(Glyph.CHECK, "立即验证", Theme.ACCENT) {
                sh.dismiss()
                val i = Intent(this, VerifyActivity::class.java)
                i.putExtra("account", account.id)
                i.putExtra("flow", flowId)
                startActivity(i)
            }
            sh.item(Glyph.CLOSE, "稍后", Theme.SUB) { sh.dismiss() }
            sh.cancelRow().show()
        }
    }

    override fun onVerificationReady(accountId: String, flowId: String, userId: String, deviceId: String) {
        if (accountId != account.id || isFinishing) return
        runOnUiThread {
            val sh = Sheet.of(this).title("对方已接受验证")
            sh.note(
                (if (userId.isEmpty()) "对方设备" else userId) +
                    (if (deviceId.isEmpty()) "" else " · " + deviceId) +
                    " 已接受。回到验证页比对三组数字，数字一致才会完成验证。"
            )
            sh.item(Glyph.CHECK, "查看三组数字", Theme.ACCENT) {
                sh.dismiss()
                val i = Intent(this, VerifyActivity::class.java)
                i.putExtra("account", account.id)
                i.putExtra("flow", flowId)
                startActivity(i)
            }
            sh.item(Glyph.CLOSE, "稍后", Theme.SUB) { sh.dismiss() }
            sh.cancelRow().show()
        }
    }

    override fun onToast(text: String) {
        if (text.isEmpty() || isFinishing) return
        runOnUiThread { if (!isFinishing) Ui.notice(this, text) }
    }

    // ---------------- 给两页用的回调 ----------------

    override fun pickedUser(userId: String, name: String) {
        if (userId.trim().equals(account.userId.trim(), ignoreCase = true)) {
            Ui.notice(this, "这是你自己的账号，不用和自己私聊。")
            return
        }
        var bad = Addr.problem(userId, account.isMatrix())
        if (Addr.of(userId) == Addr.UNKNOWN) {
            bad = "这不是一个完整地址，没法直接开聊。" +
                (if (account.isMatrix()) "Matrix 要写成 @名字:服务器。" else "XMPP 要写成 用户名@服务器。")
        }
        if (bad != null) {
            Ui.notice(this, bad)
            return
        }
        // 已经私聊过的人，直接从已有会话进去；不然 Matrix 会再创建一条新的私聊房间。
        val old = core.findDmSession(account.id, userId)
        if (old != null) {
            openChat(old.peerId, old.name, old.kind)
            return
        }
        Ui.notice(this, "正在和 " + (if (name.isEmpty()) userId else name) + " 建立会话…")
        core.ensureBackend(account).addContact(userId, object : ChatBackend.Callback<String> {
            override fun onOk(value: String) {
                runOnUiThread {
                    openChat(if (value.isEmpty()) userId else value, if (name.isEmpty()) userId else name, "dm")
                }
            }

            override fun onErr(message: String) {
                runOnUiThread { Ui.notice(this@InboxActivity, "没打开：" + Err.friendly(message)) }
            }
        })
    }

    override fun onSwitched(a: Account) {
        if (isFinishing) return
        // 切号必须整页重建：只改字段会出现“标签换了、会话还是上一个账号”的半切换。
        account = a
        recreate()
    }

    override fun onLoggedOut() {
        if (isFinishing) return
        // 退出后重新读当前账号：有别的账号就自动登进去，没有就回登录页。
        recreate()
    }

    override fun recreateAll() {
        // 切皮肤/深浅色必须重建全部自绘控件，但重建不能把用户从「我」页丢回消息页；
        // 把当前页签带进新实例，分屏/小窗切换时看到的选中状态也保持一致。
        intent.putExtra(EXTRA_TAB, tab)
        recreate()
    }

    override fun current(): Account = account

    override fun openTab(i: Int) {
        switchTab(i)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(req: Int, res: Int, data: Intent?) {
        super.onActivityResult(req, res, data)
        if (req == 2010) {
            if (res == RESULT_OK) discover?.onRoomAvatarPicked(data?.data)
            return
        }
        if (req == 2011) {
            profile?.onImportPicked(data?.data)
            return
        }
        if (req == 2020) {
            profile?.onRecoverySavePicked(data?.data)
            return
        }
        if (req == 2001 && res == RESULT_OK && data != null && profile != null) {
            profile?.onPicked(data.data)
        } else if ((req == 2002 || req == 2003 || req == 2004) && res == RESULT_OK && data != null && profile != null) {
            val uri = data.getParcelableExtra<Uri>(android.media.RingtoneManager.EXTRA_RINGTONE_PICKED_URI)
            profile?.onTonePicked(req, uri)
        }
    }

    override fun onResume() {
        super.onResume()
        Perf.stop("返回收件箱")
        refreshCallBanner()
        callBanner?.let {
            it.removeCallbacks(callTick)
            if (it.visibility == View.VISIBLE) it.postDelayed(callTick, 1000)
        }
        // 返回收件箱时绝不整页重建：重建会重新 build 全套视图，低端机上就是 2–3 秒黑屏。
        // 这里只把账号字段换成最新的，列表用现有视图刷新；真正切号仍走 onSwitched 的 recreate。
        if (!::core.isInitialized) return
        core.updateBadge()
        maybeWarnIdentity()
        val cur = core.accounts.current()
        if (cur != null && ::account.isInitialized && cur.id != account.id) {
            account = cur
            refreshHeader()
            refreshList()
        } else if (::account.isInitialized) {
            // 从别的 App 切回来：清掉头像失败冷却并重刷，头像有就必须显示。
            ImageCache.get(this).retryFailed()
            avatarTried.clear()
            refreshHeader()
            refreshList()
        }
    }

    /** 本机设备身份被服务器旧密钥顶掉后，重建加密库只会越建越坏；这里直接给唯一可行的路。 */
    private fun maybeWarnIdentity() {
        if (identityWarned || identityChecking || !::account.isInitialized || !account.isMatrix()) return
        val b = core.backend(account.id) as? MatrixBackend ?: return
        identityChecking = true
        Thread({
            var hint = b.cryptoRepairHint()
            if (hint.isEmpty()) {
                b.checkCryptoIdentity()
                hint = b.cryptoRepairHint()
            }
            runOnUiThread {
                identityChecking = false
                if (hint.isEmpty() || identityWarned || isFinishing) return@runOnUiThread
                identityWarned = true
                val sh = Sheet.of(this).title("本机加密身份已失效")
                sh.note(
                    "服务器保存的这台设备密钥和本机不一致，所以别人发来的房间密钥永远解不开。" +
                        "\n\n重建本机加密库没有用，反而会继续换新身份。唯一办法是退出这个账号再重新登录，" +
                        "让服务器分配一个新的设备 ID。历史加密消息需要另一台已登录设备补发密钥。"
                )
                sh.danger(Glyph.EXIT, "退出并重新登录") {
                    sh.dismiss()
                    core.logout(account)
                    core.accounts.remove(account.id)
                    core.syncLinkService()
                    val i = Intent(this, SignInActivity::class.java)
                    i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
                    startActivity(i)
                    finish()
                }
                sh.item(Glyph.CLOSE, "稍后", Theme.SUB) { sh.dismiss() }
                sh.cancelRow().show()
            }
        }, "identity-check").start()
    }

    override fun onPause() {
        callBanner?.removeCallbacks(callTick)
        super.onPause()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (Sheet.closeTop(this)) return
        if (tab != 0) {
            switchTab(0)
            return
        }
        finish()
        overridePendingTransition(0, 0)
    }

    override fun onDestroy() {
        if (listening) core.removeListener(this)
        super.onDestroy()
    }

    override fun finish() {
        super.finish()
        overridePendingTransition(0, 0)
    }

    companion object {
        const val EXTRA_TAB = "tab"

        private fun buildRow(host: InboxActivity): View {
            val box = Ui.col(host)
            box.layoutParams = RecyclerView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            val row = Ui.row(host)
            row.setPadding(
                Ui.dp(host, 16f), Ui.dp(host, 13f),
                Ui.dp(host, 16f), Ui.dp(host, 13f)
            )
            box.addView(row)

            val av = Ui.Avatar(host)
            row.addView(
                av,
                LinearLayout.LayoutParams(Ui.dp(host, 46f), Ui.dp(host, 46f))
            )

            val mid = Ui.col(host)
            val mlp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            mlp.leftMargin = Ui.dp(host, 13f)
            row.addView(mid, mlp)

            val top = Ui.row(host)
            mid.addView(top)
            val n = Ui.title(host, "", 15f, Theme.INK)
            n.typeface = Theme.BLACK
            n.isSingleLine = true
            n.ellipsize = TextUtils.TruncateAt.END
            top.addView(n, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            val tm = Ui.mono(host, "", 10f, Theme.SUB)
            tm.isSingleLine = true
            tm.setPadding(Ui.dp(host, 8f), 0, 0, 0)
            top.addView(tm)

            val bottom = Ui.row(host)
            bottom.setPadding(0, Ui.dp(host, 5f), 0, 0)
            mid.addView(bottom)
            val pv = Ui.text(host, "", 12.5f, Theme.SUB)
            pv.isSingleLine = true
            pv.ellipsize = TextUtils.TruncateAt.END
            bottom.addView(pv, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            val bd = Ui.title(host, "", 10f, Theme.BG)
            bd.typeface = Theme.BLACK
            bd.gravity = Gravity.CENTER
            bd.background = Theme.panel(host, Theme.INK, Theme.INK, 6f, 1.2f, 0f)
            bd.setPadding(Ui.dp(host, 6f), 0, Ui.dp(host, 6f), 0)
            val blp = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Ui.dp(host, 20f)
            )
            blp.leftMargin = Ui.dp(host, 8f)
            bd.minimumWidth = Ui.dp(host, 22f)
            bottom.addView(bd, blp)

            val hair = Ui.hair(host)
            val hp = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                maxOf(1, Ui.dp(host, 0.7f))
            )
            hp.leftMargin = Ui.dp(host, 75f)
            box.addView(hair, hp)
            return box
        }
    }
}
