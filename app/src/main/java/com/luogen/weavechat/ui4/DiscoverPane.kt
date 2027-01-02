package com.luogen.weavechat.ui4

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Typeface
import android.text.TextUtils
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.luogen.weavechat.core.Account
import com.luogen.weavechat.core.Core
import com.luogen.weavechat.core.RoomInfo
import com.luogen.weavechat.core.Session
import com.luogen.weavechat.core.UserInfo
import com.luogen.weavechat.proto.Addr
import com.luogen.weavechat.proto.ChatBackend
import com.luogen.weavechat.util.Err
import com.luogen.weavechat.util.ImageCache
import java.util.ArrayList
import java.util.HashSet

/** 发现：搜人私聊，或搜公开房间加入。 */
class DiscoverPane(
    c: Context,
    private val core: Core,
    private val account: Account,
    private val host: Host
) : ScrollView(c) {

    interface Host {
        fun openPeer(peerId: String, name: String, kind: String)
        fun pickedUser(userId: String, name: String)

        /** 当前账号加不了这个网络的人时，引导去添加一个对应协议的账号 */
        fun addAccount(protocol: String)

        /** 创建房间时选头像，由 Activity 统一转发结果 */
        fun pickRoomAvatar()
    }

    private val seg: Ui.Seg
    private val input: EditText
    private val results: LinearLayout
    private val status: TextView
    private var mode = 0
    /** 正在加入的房间，防止连点发两次 join。 */
    private val joining = HashSet<String>()
    private var searching = false
    private var searchSeq = 0
    private var lastRooms: List<RoomInfo> = ArrayList()
    private var lastRoomQuery = ""
    private var newRoomAvatar: java.io.File? = null
    private var newRoomAvatarLabel: TextView? = null

    init {
        isFillViewport = true
        isVerticalScrollBarEnabled = false
        clipToPadding = false

        val page = Ui.col(c)
        page.setPadding(Ui.dp(c, 18f), Ui.dp(c, 4f), Ui.dp(c, 18f), Ui.dp(c, 90f))
        addView(
            page,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )

        val title = Ui.display(c, "发现")
        page.addView(title)
        val sub = Ui.text(
            c,
            if (account.isXmpp()) "按 ID 找人私聊，或者按群地址加入 XMPP 群。XMPP 群（MUC）和私聊是两套东西。"
            else "按 ID 找人，或者搜一个公开房间。Matrix 的多人房间就是群聊，两人房间就是私聊。",
            13f, Theme.SUB
        )
        sub.setPadding(0, Ui.dp(c, 8f), 0, 0)
        page.addView(sub)

        if (core.ensureBackend(account).supportsRoomCreation()) {
            val create = Ui.pill(
                c,
                if (account.isXmpp()) "创建 XMPP 群" else "创建 Matrix 房间",
                false,
                Runnable { createRoomDialog() }
            )
            val clp = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Ui.dp(c, 34f)
            )
            clp.topMargin = Ui.dp(c, 12f)
            page.addView(create, clp)
        }

        if (account.isMatrix()) {
            val hot = Ui.pill(c, "热门房间推荐", false, Runnable { loadHotRooms() })
            val hlp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, Ui.dp(c, 34f))
            hlp.topMargin = Ui.dp(c, 8f)
            page.addView(hot, hlp)
        }

        page.addView(Ui.spacer(c, 14f))

        seg = Ui.Seg(c, "找人", "找房间")
        page.addView(
            seg,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                Ui.dp(c, 40f)
            )
        )

        page.addView(Ui.spacer(c, 14f))

        val searchRow = Ui.row(c)
        val box = Ui.row(c)
        box.background = Theme.panel(c, Theme.SURF, Theme.LINE, 12f, 1.5f, 3f)
        box.setPadding(Ui.dp(c, 14f), 0, Ui.dp(c, 6f), 0)
        searchRow.addView(box, LinearLayout.LayoutParams(0, Ui.dp(c, 46f), 1f))
        box.addView(Ui.icon(c, Glyph.SEARCH, Theme.SUB, 16f))
        input = EditText(c)
        input.hint = userHint()
        input.isSingleLine = true
        input.setTextSize(14f)
        input.setTextColor(Theme.INK)
        input.setHintTextColor(Theme.alpha(Theme.SUB, 0.7f))
        input.background = null
        input.setPadding(Ui.dp(c, 10f), 0, Ui.dp(c, 8f), 0)
        box.addView(input, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
        val go = Ui.pill(c, "搜索", true) { doSearch() }
        val glp = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            Ui.dp(c, 34f)
        )
        glp.leftMargin = Ui.dp(c, 8f)
        searchRow.addView(go, glp)
        page.addView(searchRow)

        page.addView(Ui.spacer(c, 10f))
        status = Ui.text(c, "", 12f, Theme.SUB)
        page.addView(status)

        page.addView(Ui.spacer(c, 6f))
        results = Ui.col(c)
        page.addView(results)

        seg.onPick = Runnable {
            mode = seg.index()
            searchSeq++
            searching = false
            input.hint = if (mode == 0) userHint() else roomHint()
            results.removeAllViews()
            hintForMode()
        }
        hintForMode()
    }

    fun mode(i: Int) {
        if (i < 0 || i > 1) return
        seg.select(i)
        mode = i
        searchSeq++
        searching = false
        input.hint = if (mode == 0) userHint() else roomHint()
        results.removeAllViews()
        hintForMode()
    }

    /** 示例必须跟当前账号协议一致：XMPP 账号不能显示 @user:server 这种 Matrix 写法。 */
    private fun userHint(): String = if (account.isXmpp()) "用户名或 user@服务器" else "用户名或 @user:server"

    private fun roomHint(): String = if (account.isXmpp()) "群地址，比如 chat@conference.服务器" else "房间名、#房间:服务器 或地址"

    private fun fitted(v: android.view.View, h: Int): android.view.View {
        v.layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(context, h.toFloat())
        )
        return v
    }

    fun openCreate() {
        createRoomDialog()
    }

    private fun createRoomDialog() {
        val ctx = context
        val s = Sheet.of(ctx as android.app.Activity).title(if (account.isXmpp()) "创建 XMPP 群（MUC）" else "创建 Matrix 房间")
        s.note(
            if (account.isXmpp())
                "XMPP 的群是服务器上的 MUC 房间，必须有群地址；和联系人私聊是两种东西。密码房只有知道密码的人能进。"
            else
                "Matrix 里没有单独的“群”类型：多人房间就是群聊，两人房间就是私聊。下面创建的是多人房间，按加入规则公开或邀请；加密房间创建后自动启用端到端加密。"
        )
        val name = Ui.field(ctx, "群名称", "例如：周末技术闲聊")
        s.custom(name.box)
        val topic = Ui.field(ctx, "简介（可不填）", "这个群聊什么")
        s.custom(topic.box)
        if (account.isMatrix()) {
            // 群头像放在名称/简介下面：先定这个群长什么样，再邀请人，不再压在最底部。
            newRoomAvatar = null
            val avRow = Ui.row(ctx)
            avRow.setPadding(Ui.dp(ctx, 16f), Ui.dp(ctx, 9f), Ui.dp(ctx, 16f), Ui.dp(ctx, 9f))
            avRow.background = Theme.panel(ctx, Theme.SURF, Theme.LINE, 12f, 1.5f, 3f)
            avRow.addView(Ui.icon(ctx, Glyph.IMAGE, Theme.SUB, 18f))
            val avCol = Ui.col(ctx)
            val alp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            alp.leftMargin = Ui.dp(ctx, 12f)
            avRow.addView(avCol, alp)
            avCol.addView(Ui.title(ctx, "群头像", 13.5f, Theme.INK))
            val label = Ui.text(ctx, "使用默认（点这里从相册选）", 11f, Theme.SUB)
            label.setPadding(0, Ui.dp(ctx, 3f), 0, 0)
            avCol.addView(label)
            newRoomAvatarLabel = label
            Ui.tap(avRow) { host.pickRoomAvatar() }
            s.custom(avRow)
        }
        val invites = Ui.field(ctx, "邀请成员（可不填）", "填用户 ID，多个用逗号分隔")
        s.custom(invites.box)
        // 从现有私聊里点选联系人，避免让用户手打一长串 ID。
        // 点选结果必须和“创建”按钮共享同一个集合；以前 picked 声明在 if 里，
        // 创建时读的 invitePick 永远为空，点选的人根本没被邀请。
        val picked = LinkedHashSet<String>()
        val contacts = core.db.sessions(account.id).filter { !it.isGroup() }.take(12)
        if (contacts.isNotEmpty()) {
            val chips = Ui.col(ctx)
            for (c in contacts) {
                val row = Ui.row(ctx)
                row.setPadding(Ui.dp(ctx, 18f), Ui.dp(ctx, 6f), Ui.dp(ctx, 18f), Ui.dp(ctx, 6f))
                val av = Ui.Avatar(ctx)
                row.addView(av, LinearLayout.LayoutParams(Ui.dp(ctx, 30f), Ui.dp(ctx, 30f)))
                av.set(if (c.name.isEmpty()) c.peerId.take(1) else c.name.take(1))
                if (c.avatar.isNotEmpty()) {
                    val hit = ImageCache.get(ctx).peek(c.avatar)
                    if (hit != null) av.bitmap(hit)
                    else ImageCache.get(ctx).load(account.id, c.avatar) { bmp -> if (bmp != null) av.bitmap(bmp) }
                }
                val t = Ui.text(ctx, if (c.name.isEmpty()) c.peerId else c.name, 13f, Theme.INK)
                t.maxLines = 1
                t.ellipsize = android.text.TextUtils.TruncateAt.MIDDLE
                val lp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                lp.leftMargin = Ui.dp(ctx, 10f)
                row.addView(t, lp)
                val mark = Ui.text(ctx, "选择", 10.5f, Theme.SUB)
                row.addView(mark)
                Ui.tap(row) {
                    val id = c.address()
                    if (picked.contains(id)) {
                        picked.remove(id)
                        mark.text = "选择"
                        mark.setTextColor(Theme.SUB)
                    } else {
                        picked.add(id)
                        mark.text = "已选"
                        mark.setTextColor(Theme.ACCENT)
                    }
                }
                chips.addView(row)
            }
            s.custom(chips)
        }
        s.group("谁能加入")
        val join = Ui.Seg(ctx, "任何人", "需要申请", "仅邀请")
        join.select(0)
        s.custom(fitted(join, 40))
        s.group("新成员能看到的历史")
        val hist = Ui.Seg(ctx, "加入后", "仅成员", "任何人")
        hist.select(1)
        s.custom(fitted(hist, 40))
        val pub = Ui.SwitchRow(ctx, "公开到房间目录", "关闭后别人搜不到，只能靠地址或邀请进入", true, null)
        s.custom(pub)
        val enc = Ui.SwitchRow(ctx, "端到端加密", "开启后新消息加密，历史消息不受影响", true, null)
        if (!account.isXmpp()) s.custom(enc)
        val pwd = if (account.isXmpp()) Ui.field(ctx, "房间密码（可不填）", "留空就是不设密码") else null
        if (pwd != null) s.custom(pwd.box)
        val btn = Ui.primary(ctx, "创建", Runnable {
            val n = name.value()
            if (n.isEmpty()) {
                Ui.notice(ctx, "先填群名称")
                return@Runnable
            }
            s.dismiss()
            val joinRule = when (join.index()) {
                1 -> "knock"
                2 -> "invite"
                else -> "public"
            }
            val history = when (hist.index()) {
                0 -> "joined"
                1 -> "shared"
                else -> "world_readable"
            }
            core.ensureBackend(account).createRoomEx(
                n, topic.value(), pub.value(), enc.value(), joinRule, history, pwd?.value().orEmpty(),
                object : ChatBackend.Callback<String> {
                override fun onOk(value: String) {
                    if (value.isEmpty()) return
                    (ctx as android.app.Activity).runOnUiThread {
                        val av = newRoomAvatar
                        if (av != null && av.exists()) {
                            core.ensureBackend(account).setRoomAvatar(value, av, object : ChatBackend.Callback<String> {
                                override fun onOk(url: String) { }
                                override fun onErr(message: String) {
                                    (ctx as android.app.Activity).runOnUiThread {
                                        Ui.notice(ctx, "群建好了，但头像没传上去：" + Err.friendly(message))
                                    }
                                }
                            })
                        }
                        val ids = LinkedHashSet<String>()
                        for (x in picked) ids.add(x)
                        for (x in invites.value().split(',', '，', ';', '；', ' ')) {
                            if (x.trim().isNotEmpty()) ids.add(x.trim())
                        }
                        for (uid in ids) {
                            core.ensureBackend(account).inviteToRoom(value, uid, object : ChatBackend.Callback<String> {
                                override fun onOk(v: String) {}
                                override fun onErr(message: String) {
                                    (ctx as android.app.Activity).runOnUiThread {
                                        Ui.notice(ctx, "邀请 " + uid + " 失败：" + Err.friendly(message))
                                    }
                                }
                            })
                        }
                        host.openPeer(value, n, "group")
                    }
                }
                override fun onErr(message: String) {
                    (ctx as android.app.Activity).runOnUiThread { Ui.notice(ctx, Err.friendly(message)) }
                }
            })
        })
        // 表单太长时按钮固定在底部，不能滚到屏幕外面，也不能被压成细线。
        s.footer(btn, "取消").show()
    }

    fun onRoomAvatarPicked(uri: android.net.Uri?) {
        if (uri == null) return
        try {
            val dir = java.io.File(context.cacheDir, "room")
            if (!dir.exists()) dir.mkdirs()
            val f = java.io.File(dir, "new_room_" + System.currentTimeMillis() + ".jpg")
            context.contentResolver.openInputStream(uri)?.use { input ->
                f.outputStream().use { out -> input.copyTo(out) }
            }
            if (f.exists() && f.length() > 0) {
                newRoomAvatar = f
                newRoomAvatarLabel?.text = "已选择，创建后自动上传"
                Ui.notice(context as android.app.Activity, "群头像已选好，点创建就会上传")
            }
        } catch (_: Exception) {
            Ui.notice(context as android.app.Activity, "这张图读不出来")
        }
    }

    private fun hintForMode() {
        if (results.childCount > 0) return
        status.text = if (mode == 0) {
            if (account.isXmpp()) "输个 XMPP 地址试试，比如 luogen@jabber.org"
            else "输个 Matrix ID 试试，比如 luogen 或 @luogen:matrix.org"
        } else {
            if (account.isXmpp()) "可以输群地址，比如 chat@conference.jabber.org，也可以直接搜关键词"
            else "可以搜 #房间:服务器，也可以直接搜关键词"
        }
        addTips()
    }

    /** 没结果时给一张「怎么写地址」的小抄，避免用户面对空白页。示例只显示当前协议，绝不混用。 */
    private fun addTips() {
        val card = Ui.col(context)
        card.background = Theme.panel(context, Theme.SURF, Theme.LINE, 16f, 1.5f, 4f)
        card.setPadding(
            Ui.dp(context, 16f), Ui.dp(context, 14f),
            Ui.dp(context, 16f), Ui.dp(context, 14f)
        )
        val clp = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
        clp.topMargin = Ui.dp(context, 16f)
        results.addView(card, clp)

        val head = Ui.label(context, if (account.isXmpp()) "XMPP 地址怎么写" else "Matrix 地址怎么写")
        card.addView(head)

        val tips = if (account.isXmpp()) arrayOf(
            arrayOf("XMPP 用户", "luogen@jabber.org"),
            arrayOf("XMPP 群聊（MUC）", "chat@conference.jabber.org")
        ) else arrayOf(
            arrayOf("Matrix 用户", "@luogen:matrix.org"),
            arrayOf("Matrix 房间", "#开源社区:matrix.org")
        )
        for (t in tips) {
            val row = Ui.row(context)
            val rlp = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            rlp.topMargin = Ui.dp(context, 9f)
            card.addView(row, rlp)
            val k = Ui.text(context, t[0], 12f, Theme.SUB)
            row.addView(k, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            val v = Ui.text(context, t[1], 12f, Theme.INK)
            v.typeface = Typeface.MONOSPACE
            // 示例地址长按即可复制，省得用户照着屏幕一个字一个字打；
            // 复制后可直接粘到上面的输入框，替换前面的部分就能用。
            v.setOnLongClickListener {
                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
                cm?.setPrimaryClip(android.content.ClipData.newPlainText("address", t[1]))
                Ui.notice(context as android.app.Activity, "已复制示例地址")
                true
            }
            row.addView(v)
        }
        val foot = Ui.text(
            context,
            if (account.isXmpp())
                "当前是 XMPP 账号，所以不显示 Matrix 示例；示例地址长按可复制。"
            else
                "当前是 Matrix 账号，所以不显示 XMPP 示例；示例地址长按可复制。",
            11.5f, Theme.alpha(Theme.SUB, 0.9f)
        )
        foot.setPadding(0, Ui.dp(context, 12f), 0, 0)
        card.addView(foot)
    }

    /** Matrix 服务器的公开房间目录，空关键词就是该服务器当前推荐/热门的一批。 */
    private fun loadHotRooms() {
        if (searching) return
        searching = true
        val seq = ++searchSeq
        mode = 1
        seg.select(1)
        input.hint = roomHint()
        status.text = "正在从服务器取热门房间…"
        results.removeAllViews()
        val b = try {
            core.ensureBackend(account)
        } catch (e: RuntimeException) {
            searching = false
            status.text = "还没连上：" + (e.message ?: "服务器没有响应")
            return
        }
        b.searchPublicRooms("", object : ChatBackend.Callback<List<RoomInfo>> {
            override fun onOk(value: List<RoomInfo>) {
                post {
                    if (seq != searchSeq) return@post
                    // 不总是按“热门”顺序：每点一次随机打乱，避免永远只看到同一批。
                    renderRooms(value.shuffled(), "")
                    if (value.isNotEmpty()) status.text = "随机推荐房间 · 再点一次换一批"
                }
            }

            override fun onErr(message: String) {
                post {
                    if (seq != searchSeq) return@post
                    searching = false
                    status.text = "热门房间取不到：" + Err.friendly(message)
                }
            }
        })
    }

    private fun doSearch() {
        if (searching) return
        val q = input.text.toString().trim()
        if (q.isEmpty()) {
            status.text = "先输入要搜的内容"
            return
        }
        if (guardProtocol(q)) return
        val bad = Addr.problem(q, account.isMatrix())
        if (bad != null) {
            results.removeAllViews()
            status.text = "这个地址用不了"
            note(bad)
            return
        }
        searching = true
        val seq = ++searchSeq
        status.text = "正在搜…"
        results.removeAllViews()
        val b: ChatBackend
        try {
            b = core.ensureBackend(account)
        } catch (e: RuntimeException) {
            searching = false
            status.text = "连接还没准备好：" + e.message
            return
        }
        if (mode == 0) {
            b.searchUsers(q, object : ChatBackend.Callback<List<UserInfo>> {
                override fun onOk(value: List<UserInfo>) {
                    post {
                        if (seq == searchSeq) renderUsers(value)
                    }
                }

                override fun onErr(message: String) {
                    post {
                        if (seq != searchSeq) return@post
                        searching = false
                        status.text = "搜索失败：" + Err.friendly(message)
                    }
                }
            })
        } else {
            b.searchPublicRooms(q, object : ChatBackend.Callback<List<RoomInfo>> {
                override fun onOk(value: List<RoomInfo>) {
                    post {
                        if (seq == searchSeq) renderRooms(value, q)
                    }
                }

                override fun onErr(message: String) {
                    post {
                        if (seq != searchSeq) return@post
                        searching = false
                        status.text = "搜索失败：" + Err.friendly(message)
                    }
                }
            })
        }
    }

    private fun renderUsers(list: List<UserInfo>?) {
        searching = false
        results.removeAllViews()
        if (list == null || list.isEmpty()) {
            val q = input.text.toString().trim()
            val bad = Addr.problem(q, account.isMatrix())
            if (bad != null) {
                status.text = "没有搜到这个人"
                note(bad)
                return
            }
            status.text = "没有搜到这个人的公开资料。如果 ID 没写错，可以直接私聊："
            if (q.isNotEmpty()) addDirect(q)
            return
        }
        status.text = list.size.toString() + " 个结果"
        for (u in list) {
            if (Addr.of(u.id) == Addr.XMPP && !Addr.validXmppJid(u.id)) continue
            val name = if (u.name.isEmpty()) u.id else u.name
            val self = u.id.trim().equals(account.userId.trim(), ignoreCase = true)
            addRow(
                u.avatar, seed(u.id), name,
                u.id + (if (self) " · 这是你自己" else if (u.friend) " · 已加好友" else ""),
                if (self) "这是你" else "私聊", false,
                { profileSheet(u.id, if (u.name.isEmpty()) u.id else u.name, false) },
                {
                    if (self) (context as? android.app.Activity)?.let { Ui.notice(it, "这是你自己的账号，不用和自己私聊。") }
                    else host.pickedUser(u.id, u.name)
                }
            )
        }
    }

    private fun addDirect(id: String) {
        val bad = Addr.problem(id, account.isMatrix())
        if (bad != null) {
            note(bad)
            return
        }
        val self = id.trim().equals(account.userId.trim(), ignoreCase = true)
        addRow("", seed(id), id, if (self) "这是你自己的账号" else "没有公开资料，按这个 ID 直接建会话", if (self) "这是你" else "私聊", true) {
            if (self) (context as? android.app.Activity)?.let { Ui.notice(it, "这是你自己的账号，不用和自己私聊。") }
            else host.pickedUser(id, id)
        }
    }

    /** 说明卡：不跑请求，只把话讲清楚 */
    private fun note(text: String) {
        val card = Ui.col(context)
        card.background = Theme.panel(context, Theme.SURF, Theme.LINE, 14f, 1.5f, 4f)
        card.setPadding(
            Ui.dp(context, 16f), Ui.dp(context, 14f),
            Ui.dp(context, 16f), Ui.dp(context, 14f)
        )
        val t = Ui.text(context, text, 12.5f, Theme.INK)
        t.setLineSpacing(Ui.dp(context, 4f).toFloat(), 1f)
        card.addView(t)
        val lp = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
        lp.topMargin = Ui.dp(context, 10f)
        results.addView(card, lp)
    }

    private fun renderRooms(list: List<RoomInfo>?, query: String) {
        searching = false
        lastRooms = if (list == null) ArrayList() else ArrayList(list)
        lastRoomQuery = query
        results.removeAllViews()
        if (list == null || list.isEmpty()) {
            if (query.startsWith("#") || query.startsWith("!")) {
                // 这是“目录里没这个房间”，不是“这个房间不存在”；按地址仍然可以尝试加入。
                status.text = "公开目录里没有这个房间，但可以按地址直接尝试加入。"
                addJoin(query, query, "按地址直接加入")
            } else {
                status.text = "没搜到公开房间。也可以直接输入房间地址加入。"
            }
            return
        }
        status.text = list.size.toString() + " 个房间"
        for (r in list) {
            val sub = (if (r.topic.isEmpty()) r.id else r.topic) +
                (if (r.members > 0) " · " + r.members + " 人" else "") +
                when (r.joinRule) {
                    "knock" -> " · 需申请"
                    "invite" -> " · 仅邀请"
                    "restricted" -> " · 需空间成员同意"
                    else -> ""
                }
            val rn = if (r.name.isEmpty()) r.id else r.name
            val action = when {
                r.joined -> "进入"
                r.joinRule == "knock" || r.joinRule == "restricted" -> "申请加入"
                r.joinRule == "invite" -> "仅邀请"
                else -> "加入"
            }
            val run = Runnable {
                if (!r.joined && r.joinRule == "invite") {
                    Ui.notice(context as android.app.Activity, "这个房间只能由管理员邀请，不能直接申请")
                } else {
                    // restricted 也先尝试 join；服务器拒绝时会自动 knock，
                    // 让用户能提交申请而不是只看到“仅邀请”。
                    join(r)
                }
            }
            addRow(r.avatar, seed(r.id), rn, sub, action, r.joined,
                { profileSheet(r.id, rn, true) }, run)
        }
    }

    private fun addJoin(id: String, name: String, sub: String) {
        val r = RoomInfo()
        r.id = id
        r.name = name
        addRow("", seed(id), name, sub, "加入", true) { join(r) }
    }

    private fun join(r: RoomInfo) {
        if (r.joined) {
            // 已经加入过的房间直接打开，不要再走一次 join，也不要把状态改成“正在加入”。
            val s = core.ensureSession(account.id, r.id, if (r.name.isEmpty()) r.id else r.name, "group")
            s.joined = true
            core.db.upsertSession(s)
            host.openPeer(r.id, s.name, "group")
            return
        }
        if (account.isXmpp()) {
            val ctx = context
            val sheet = Sheet.of(ctx as android.app.Activity).title("加入群聊")
            sheet.note("如果房间设置了密码，请填写；没有密码就留空。")
            val f = Ui.field(ctx, "房间密码（可不填）", "没有密码就留空")
            f.edit.inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
            sheet.custom(f.box)
            val go = Ui.primary(ctx, "加入", Runnable {
                sheet.dismiss()
                if (joining.add(r.id)) doJoin(r, f.value())
            })
            sheet.custom(go)
            sheet.cancelRow().show()
            return
        }
        if (joining.add(r.id)) doJoin(r, "")
    }

    private fun doJoin(r: RoomInfo, password: String) {
        status.text = "正在进入 " + (if (r.name.isEmpty()) r.id else r.name) + "…"
        val backend: ChatBackend
        try {
            backend = core.ensureBackend(account)
        } catch (e: RuntimeException) {
            joining.remove(r.id)
            status.text = "还没连上：" + e.message
            return
        }
        backend.joinRoom(r.id, password, object : ChatBackend.Callback<String> {
            override fun onOk(value: String) {
                if (value.startsWith("knock:")) {
                    // 申请制房间只提交了 knock，不能当成已加入、也不能打开空房间。
                    post {
                        joining.remove(r.id)
                        status.text = "已提交加入申请，等管理员批准"
                        Ui.notice(context as android.app.Activity, "已提交申请，管理员批准后会在消息页出现这个房间")
                    }
                    return
                }
                val peer = if (value.isEmpty()) r.id else value
                val s: Session = core.ensureSession(
                    account.id, peer,
                    if (r.name.isEmpty()) peer else r.name, "group"
                )
                s.joined = true
                core.db.upsertSession(s)
                post {
                    joining.remove(r.id)
                    r.joined = true
                    for (x in lastRooms) if (x.id == r.id) x.joined = true
                    searchSeq++
                    renderRooms(lastRooms, lastRoomQuery)
                    status.text = "已加入 " + (if (r.name.isEmpty()) r.id else r.name) + "，正在打开…"
                    host.openPeer(peer, s.name, "group")
                }
            }

            override fun onErr(message: String) {
                post {
                    joining.remove(r.id)
                    status.text = "进不去：$message"
                }
            }
        })
    }

    /** 地址属于另一个网络：讲清楚原因，并给一个「去加对应账号」的出口 */
    private fun guardProtocol(q: String): Boolean {
        val p = Addr.of(q)
        if (p == Addr.UNKNOWN) return false
        val matrixAccount = account.isMatrix()
        if ((p == Addr.MATRIX && matrixAccount) || (p == Addr.XMPP && !matrixAccount)) return false

        searching = false
        results.removeAllViews()
        val other = Addr.protocolName(p)
        val mine = if (matrixAccount) "Matrix" else "XMPP"
        status.text = "这是 $other 地址，当前账号是 $mine，不能直接加"

        val card = Ui.col(context)
        card.background = Theme.panel(context, Theme.SURF, Theme.LINE, 14f, 1.5f, 4f)
        card.setPadding(
            Ui.dp(context, 16f), Ui.dp(context, 14f),
            Ui.dp(context, 16f), Ui.dp(context, 12f)
        )
        val clp = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
        clp.topMargin = Ui.dp(context, 12f)
        results.addView(card, clp)

        val h = Ui.title(context, "$other 和 $mine 是两个独立网络", 14f, Theme.INK)
        h.typeface = Theme.BLACK
        card.addView(h)
        val body = Ui.text(
            context,
            "两个协议之间不能互相发消息，也没有办法把 $other 的账号「转换」过来。" +
                "你输入的是 $q，要聊它，得先添加一个 $other 账号。",
            12f, Theme.SUB
        )
        body.setLineSpacing(Ui.dp(context, 3f).toFloat(), 1f)
        body.setPadding(0, Ui.dp(context, 6f), 0, Ui.dp(context, 12f))
        card.addView(body)

        val add = Ui.pill(
            context, "添加 $other 账号", true
        ) {
            host.addAccount(if (p == Addr.MATRIX) Account.P_MATRIX else Account.P_XMPP)
        }
        card.addView(
            add,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Ui.dp(context, 38f)
            )
        )
        return true
    }

    /** 把搜索结果/房间发成名片消息给最近会话，不用先加好友。 */
    private fun shareCard(id: String, name: String, room: Boolean) {
        val act = context as? android.app.Activity ?: return
        val targets = core.db.sessions(account.id).filter { it.joined }.take(12)
        if (targets.isEmpty()) {
            Ui.notice(act, "还没有可以发名片的会话")
            return
        }
        val sh = Sheet.of(act).title(if (room) "分享群名片" else "分享个人名片")
        sh.note(name + "\n" + id)
        for (t in targets) {
            val row = Ui.row(act)
            row.setPadding(Ui.dp(act, 14f), Ui.dp(act, 8f), Ui.dp(act, 14f), Ui.dp(act, 8f))
            val av = Ui.Avatar(act)
            row.addView(av, android.widget.LinearLayout.LayoutParams(Ui.dp(act, 38f), Ui.dp(act, 38f)))
            if (t.avatar.isNotEmpty()) {
                val hit = ImageCache.get(act).peek(t.avatar)
                if (hit != null) av.bitmap(hit)
                else ImageCache.get(act).load(account.id, t.avatar) { bmp -> if (bmp != null) av.bitmap(bmp) }
            }
            val col = Ui.col(act)
            val lp = android.widget.LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            lp.leftMargin = Ui.dp(act, 10f)
            row.addView(col, lp)
            col.addView(Ui.title(act, if (t.name.isEmpty()) t.peerId else t.name, 13f, Theme.INK))
            val sid = Ui.mono(act, t.peerId, 9f, Theme.SUB)
            sid.maxLines = 1
            col.addView(sid)
            Ui.tap(row) {
                sh.dismiss()
                core.sendCard(account, t, if (room) "room" else "user", id, name, "")
                Ui.notice(act, "名片已发给 " + (if (t.name.isEmpty()) t.peerId else t.name))
            }
            sh.custom(row)
        }
        sh.cancelRow().show()
    }

    /** 点头像先看资料，而不是直接开聊。 */
    private fun profileSheet(id: String, name: String, room: Boolean) {
        val act = context as? android.app.Activity ?: return
        val sh = Sheet.of(act).title(name)
        sh.note((if (room) "房间地址：\n" else "账号 ID：\n") + id)
        if (!room) {
            sh.item(Glyph.CHAT, "发消息", Theme.ACCENT) {
                sh.dismiss()
                host.pickedUser(id, name)
            }
        } else {
            val r = lastRooms.firstOrNull { it.id == id }
            sh.item(Glyph.CHAT, if (r?.joined == true) "进入这个房间" else "加入这个房间", Theme.ACCENT) {
                sh.dismiss()
                if (r != null) join(r) else addJoin(id, name, "按地址加入")
            }
        }
        sh.item(Glyph.SEND, if (room) "分享群名片…" else "分享个人名片…", Theme.INK) {
            sh.dismiss()
            shareCard(id, name, room)
        }
        sh.item(Glyph.COPY, if (room) "复制房间地址" else "复制账号 ID", Theme.INK) {
            val cm = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
            cm?.setPrimaryClip(android.content.ClipData.newPlainText("id", id))
            Ui.notice(act, "已复制")
        }
        sh.note(if (room) "房间资料来自服务器公开目录；加入后才创建本地会话。" else "公开资料有限，只有服务器愿意公开的名字和头像。")
        sh.cancelRow().show()
    }

    private fun addRow(
        avatar: String?, seed: String, title: String, sub: String,
        action: String, filled: Boolean, onAvatar: Runnable? = null, run: Runnable
    ) {
        val row = Ui.row(context)
        row.setPadding(
            Ui.dp(context, 4f), Ui.dp(context, 12f),
            Ui.dp(context, 4f), Ui.dp(context, 12f)
        )
        val av = Ui.Avatar(context)
        av.set(seed)
        av.group(title.startsWith("#") || title.startsWith("!"))
        if (!avatar.isNullOrEmpty()) {
            val hit: Bitmap? = ImageCache.get(context).peek(avatar)
            if (hit != null) av.bitmap(hit)
            else ImageCache.get(context).load(account.id, avatar) { bmp ->
                if (bmp != null) av.bitmap(bmp)
            }
        }
        row.addView(av, LinearLayout.LayoutParams(Ui.dp(context, 44f), Ui.dp(context, 44f)))
        if (onAvatar != null) Ui.tap(av) { onAvatar.run() }
        val mid = Ui.col(context)
        val mlp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        mlp.leftMargin = Ui.dp(context, 12f)
        row.addView(mid, mlp)
        val t = Ui.title(context, title, 14.5f, Theme.INK)
        t.isSingleLine = true
        t.ellipsize = TextUtils.TruncateAt.END
        mid.addView(t)
        val s = Ui.text(context, sub, 11.5f, Theme.SUB)
        s.isSingleLine = true
        s.ellipsize = TextUtils.TruncateAt.END
        s.setPadding(0, Ui.dp(context, 3f), 0, 0)
        mid.addView(s)
        row.addView(Ui.pill(context, action, filled, run))
        results.addView(row)
        results.addView(Ui.hair(context))
    }

    companion object {
        /** 头像首字母：@luogen:matrix.org -> L；#房间:server -> # */
        private fun seed(id: String?): String {
            if (id == null) return "?"
            var s = id.trim()
            if (s.startsWith("#") || s.startsWith("!")) return "#"
            if (s.startsWith("@")) s = s.substring(1)
            var cut = s.indexOf(':')
            if (cut > 0) s = s.substring(0, cut)
            cut = s.indexOf('@')
            if (cut > 0) s = s.substring(0, cut)
            return if (s.isEmpty()) "?" else s
        }
    }
}
