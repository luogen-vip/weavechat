package com.luogen.weavechat.core

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.text.TextUtils
import com.luogen.weavechat.proto.ChatBackend
import com.luogen.weavechat.proto.MatrixBackend
import com.luogen.weavechat.proto.XmppBackend
import com.luogen.weavechat.service.NotifyActionReceiver
import com.luogen.weavechat.ui4.InboxActivity
import com.luogen.weavechat.ui4.MapActivity
import com.luogen.weavechat.ui4.ThreadActivity
import com.luogen.weavechat.util.ImageCache
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

/** 应用内核：持有所有账号的连接、写库、派发界面回调与通知。 */
class Core private constructor(private val app: Context) {
    interface Listener {
        fun onSessionsChanged()
        fun onMessagesChanged(accountId: String, peerId: String)
        fun onConnectionChanged(accountId: String?, state: Int, detail: String?)
        fun onTyping(accountId: String, peerId: String, typing: Boolean)
        fun onTypingUsers(accountId: String, peerId: String, users: MutableList<String>) {
        }
        /** 后台失败/同步提示；没有页面在前台时自然没人接收，不能影响协议线程。 */
        fun onToast(text: String) {}
        /** 会话里某个成员的状态发生变化（在线/离开/自定义状态）。 */
        fun onPresenceChanged(accountId: String, peerId: String, userId: String, presence: String, status: String) {}

        /** 收到别的设备发来的验证请求：前台页面应直接弹应用内确认，而不是只出通知。 */
        fun onVerificationRequest(accountId: String, flowId: String, userId: String, deviceId: String) {}
        /** 我们发起的验证，对方已经接受并进入 SAS；前台页面应提示看数字。 */
        fun onVerificationReady(accountId: String, flowId: String, userId: String, deviceId: String) {}
    }

    @JvmField val accounts: AccountStore = AccountStore(app)
    @JvmField val db: MsgStore = MsgStore.get(app)
    @JvmField val chatPrefs: ChatPrefs = ChatPrefs(app)
    @JvmField val verifyLog: VerifyLog = VerifyLog(app)

    private val backends = ConcurrentHashMap<String, ChatBackend>()
    private val states = ConcurrentHashMap<String, Int>()
    private val listeners = CopyOnWriteArrayList<Listener>()

    @JvmField
    @Volatile
    var openPeer: String? = null      // 当前正在看的会话（用于免打扰判断）
    var openAccount: String? = null   // 当前打开会话所属账号，避免另一个账号的同名会话被误判为“正在看”

    private val lastNotify = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val lastVerifyNotify = java.util.concurrent.ConcurrentHashMap<String, Long>()
    /** 已挂到通知栏的消息通知 ID；已读时按会话撤掉，桌面角标才会跟着消失。 */
    private val notifiedIds = java.util.concurrent.ConcurrentHashMap.newKeySet<Int>()

    private fun messageNid(accountId: String, peerId: String): Int =
        (accountId + "|" + peerId).hashCode()

    /** 快捷回复/标记已读后，把对应会话的通知撤掉。 */
    fun cancelMessageNotification(accountId: String, peerId: String) {
        val nm = app.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        try { nm.cancel(messageNid(accountId, peerId)) } catch (_: Exception) {}
    }

    init {
        ensureNotificationChannels()
    }

    /** 每次进“我”页也补建一次渠道：升级后系统设置里才会出现“桌面图标角标”。 */
    fun ensureNotificationChannels() {
        try {
            val nm = app.getSystemService(Context.NOTIFICATION_SERVICE) as? android.app.NotificationManager
            if (nm != null && android.os.Build.VERSION.SDK_INT >= 26) {
                val ch = NotificationChannel("msg", "新消息", android.app.NotificationManager.IMPORTANCE_HIGH)
                ch.setShowBadge(true)
                ch.enableVibration(true)
                nm.createNotificationChannel(ch)
            }
        } catch (_: Exception) {
        }
    }

    fun addListener(l: Listener) {
        if (!listeners.contains(l)) listeners.add(l)
    }

    fun removeListener(l: Listener) {
        listeners.remove(l)
    }

    // ---------------- 连接管理 ----------------

    fun backend(accountId: String): ChatBackend? = backends[accountId]

    fun ensureBackend(a: Account): ChatBackend {
        var b = backends[a.id]
        if (b == null) {
            b = if (a.isMatrix()) MatrixBackend(app, this, a) else XmppBackend(app, this, a)
            backends[a.id] = b
        }
        return b
    }

    fun connectAll() {
        val all = accounts.notifyOtherAccounts()
        val cur = accounts.currentId()
        for (a in accounts.accounts()) {
            // “账号消息关联”关闭时只连接当前账号；其他账号的消息先留在服务器，
            // 切回去时再同步，不会因为没连接就丢消息。
            if (a.autoConnect && (all || a.id == cur)) connect(a)
        }
    }

    /** 切换“账号消息关联”：关闭后只接收当前账号，其他账号断开但保留登录态。 */
    fun setReceiveOtherAccounts(v: Boolean) {
        accounts.setNotifyOtherAccounts(v)
        val cur = accounts.currentId()
        for (a in accounts.accounts()) {
            if (a.id == cur) {
                if (a.autoConnect) connect(a)
            } else if (v) {
                if (a.autoConnect) connect(a)
            } else {
                disconnect(a.id)
            }
        }
        syncLinkService()
    }

    fun connect(a: Account) {
        ensureBackend(a).connect()
    }

    fun disconnect(accountId: String) {
        backends[accountId]?.disconnect()
    }

    fun logout(a: Account) {
        // 退出登录前先结束这个账号正在进行的通话，否则麦克风/摄像头会一直占着，之后的来电全被当成“忙”
        try {
            val c = com.luogen.weavechat.call.CallCenter.current
            if (c != null && c.accountId == a.id) com.luogen.weavechat.call.CallCenter.hangup(app, c)
        } catch (_: Exception) {
        }
        val b = backends.remove(a.id)
        if (b != null) {
            try {
                b.logout()
            } catch (_: Exception) {
            }
        }
        states.remove(a.id)
        lastNotify.keys.removeAll { it.startsWith(a.id + "|") }
    }

    /** 退出最后一个账号后停掉常驻服务，别让通知栏一直挂着“保持连接”。 */
    fun syncLinkService() {
        try {
            val all = accounts.notifyOtherAccounts()
            val cur = accounts.currentId()
            val any = accounts.accounts().any { it.autoConnect && (all || it.id == cur) }
            val i = android.content.Intent(app, com.luogen.weavechat.service.LinkService::class.java)
            if (any) {
                if (android.os.Build.VERSION.SDK_INT >= 26) app.startForegroundService(i)
                else app.startService(i)
            } else {
                app.stopService(i)
            }
        } catch (_: Exception) {
        }
    }

    fun stateOf(accountId: String): Int = states[accountId] ?: ST_OFFLINE

    fun setState(accountId: String, st: Int, detail: String?) {
        states[accountId] = st
        for (l in listeners) l.onConnectionChanged(accountId, st, detail)
    }

    // ---------------- 收发 ----------------

    fun ensureSession(accountId: String, peerId: String, name: String?, kind: String?): Session {
        var s = db.session(accountId, peerId)
        if (s == null) {
            s = Session()
            s.accountId = accountId
            s.peerId = peerId
            s.kind = kind ?: "dm"
            s.name = name ?: peerId
            db.upsertSession(s)
        } else if (!name.isNullOrEmpty() && name != s.name && !s.isGroup()) {
            s.name = name
            db.upsertSession(s)
        }
        return s
    }

    /**
     * 找一个已经存在的私聊会话。Matrix 私聊的真实地址是房间 ID，不能直接拿对方
     * @user:server 去 db.session() 查，否则每次从搜索结果点“私聊”都会再建一个房间。
     */
    fun findDmSession(accountId: String, userId: String): Session? {
        val want = userId.trim()
        if (want.isEmpty()) return null
        for (s in db.sessions(accountId)) {
            if (s.isGroup()) continue
            if (s.peerId == want || s.address() == want) return s
            for (tag in s.extra.split(',')) {
                if (tag.trim() == "peer:$want") return s
            }
        }
        return null
    }

    /** 备注优先；没有备注才用协议里的最新名字。 */
    fun titleOf(s: Session): String {
        val remark = chatPrefs.remark(s.accountId, s.peerId)
        if (remark.isNotEmpty()) return remark
        return if (s.name.isEmpty()) s.peerId else s.name
    }

    /** 备注之后仍要能看到对方在协议里的最新名字。 */
    fun subtitleOf(s: Session): String {
        val remark = chatPrefs.remark(s.accountId, s.peerId)
        val real = if (s.name.isEmpty()) s.peerId else s.name
        return if (remark.isNotEmpty() && remark != real) real else ""
    }

    fun sendText(a: Account, s: Session, text: String, mentions: List<String> = emptyList()): Msg {
        val m = Msg()
        m.accountId = a.id
        m.peerId = s.peerId
        m.body = text
        m.ts = System.currentTimeMillis()
        m.outgoing = true
        m.kind = "text"
        m.state = "sending"
        m.senderId = a.userId
        m.senderName = if (a.displayName.isEmpty()) a.shortName() else a.displayName
        m.localId = "L" + m.ts + "_" + (Math.random() * 10000).toInt()
        if (mentions.isNotEmpty()) {
            val arr = org.json.JSONArray()
            val seen = HashSet<String>()
            for (id in mentions) if (id.isNotBlank() && seen.add(id)) arr.put(id)
            // 只写结构化提及，正文仍保留 @昵称；第三方客户端据此高亮，织语自己也据此识别。
            m.extra = org.json.JSONObject().put("mentions", arr).toString()
        }
        db.insert(m)
        db.touchSession(a.id, s.peerId, text, m.ts, false)
        for (l in listeners) l.onMessagesChanged(a.id, s.peerId)
        ensureBackend(a).sendText(s, text, m)
        return m
    }

    /**
     * 表情贴纸：本地消息类型记为 sticker，方便织语渲染成大图和动效；
     * 协议里仍然发送标准 emoji 文本，这样其他客户端至少能显示静态版，不会收到坏附件。
     */
    fun sendSticker(a: Account, s: Session, glyph: String, animated: Boolean): Msg {
        val m = Msg()
        m.accountId = a.id
        m.peerId = s.peerId
        m.body = glyph
        m.ts = System.currentTimeMillis()
        m.outgoing = true
        m.kind = "sticker"
        m.state = "sending"
        m.senderId = a.userId
        m.senderName = if (a.displayName.isEmpty()) a.shortName() else a.displayName
        m.localId = "L" + m.ts + "_" + (Math.random() * 10000).toInt()
        val ex = org.json.JSONObject()
        ex.put("sticker", true)
        ex.put("emoji", glyph)
        ex.put("animated", animated)
        m.extra = ex.toString()
        db.insert(m)
        db.touchSession(a.id, s.peerId, glyph, m.ts, false)
        for (l in listeners) l.onMessagesChanged(a.id, s.peerId)
        ensureBackend(a).sendText(s, glyph, m)
        return m
    }

    /** 分享个人/群名片：文本里带标准 matrix.to 链接，别的客户端也能点开；织语自己渲染成卡片。 */
    fun sendCard(a: Account, s: Session, cardType: String, cardId: String, cardName: String, cardAvatar: String): Msg {
        val user = cardType != "room"
        val title = if (user) "个人名片" else "群名片"
        val link = if (a.isMatrix()) {
            "https://matrix.to/#/" + cardId
        } else {
            if (user) "xmpp:" + cardId else "xmpp:" + cardId
        }
        val text = "【" + title + "】" + cardName + "\n" + cardId + "\n" + link
        val m = Msg()
        m.accountId = a.id
        m.peerId = s.peerId
        m.body = text
        m.ts = System.currentTimeMillis()
        m.outgoing = true
        m.kind = "card"
        m.state = "sending"
        m.senderId = a.userId
        m.senderName = if (a.displayName.isEmpty()) a.shortName() else a.displayName
        m.localId = "L" + m.ts + "_" + (Math.random() * 10000).toInt()
        val ex = org.json.JSONObject()
        ex.put("card", true)
        ex.put("cardType", if (user) "user" else "room")
        ex.put("cardId", cardId)
        ex.put("cardName", cardName)
        ex.put("cardAvatar", cardAvatar)
        m.extra = ex.toString()
        db.insert(m)
        db.touchSession(a.id, s.peerId, "[" + title + "] " + cardName, m.ts, false)
        for (l in listeners) l.onMessagesChanged(a.id, s.peerId)
        ensureBackend(a).sendCard(s, m)
        return m
    }

    /** 回复一条消息：本地先插入引用摘要，发送时由后端带上 in_reply_to。 */
    fun sendReply(a: Account, s: Session, text: String, target: Msg?): Msg {
        val m = Msg()
        m.accountId = a.id
        m.peerId = s.peerId
        m.body = text
        m.ts = System.currentTimeMillis()
        m.outgoing = true
        m.kind = "text"
        m.state = "sending"
        m.senderId = a.userId
        m.senderName = if (a.displayName.isEmpty()) a.shortName() else a.displayName
        m.localId = "L" + m.ts + "_" + (Math.random() * 10000).toInt()
        if (target != null) {
            m.replyTo = if (!android.text.TextUtils.isEmpty(target.msgId)) target.msgId else target.localId
            m.replySender = if (android.text.TextUtils.isEmpty(target.senderName)) target.senderId else target.senderName
            // 图片/语音等消息的 body 可能为空，引用摘要必须用类型占位，否则对方只看到“原消息”。
            m.replyBody = if (target.body.trim().isEmpty()) previewOf(target) else target.body
            m.replyKind = target.kind.ifEmpty { "text" }
            m.replyMedia = target.mediaUrl
        }
        db.insert(m)
        db.touchSession(a.id, s.peerId, text, m.ts, false)
        for (l in listeners) l.onMessagesChanged(a.id, s.peerId)
        ensureBackend(a).sendText(s, text, m)
        return m
    }

    fun sendImage(a: Account, s: Session, uri: Uri, mime: String?, caption: String = ""): Msg {
        val f = fileForUri(a, uri, "image.jpg")
        val m = Msg()
        m.accountId = a.id
        m.peerId = s.peerId
        m.body = caption
        m.kind = "image"
        m.ts = System.currentTimeMillis()
        m.outgoing = true
        m.state = "sending"
        m.senderId = a.userId
        m.senderName = if (a.displayName.isEmpty()) a.shortName() else a.displayName
        m.localPath = f.absolutePath
        m.mediaUrl = f.absolutePath
        m.localId = "L" + m.ts + "_" + (Math.random() * 10000).toInt()
        db.insert(m)
        db.touchSession(a.id, s.peerId, "[图片]", m.ts, false)
        for (l in listeners) l.onMessagesChanged(a.id, s.peerId)
        ensureBackend(a).sendImage(s, f, m)
        return m
    }

    /**
     * 气泡图片：把“当前气泡样式 + 文字”在本地画成 PNG 再按普通图片发送。
     * 这是真实图片，对方用任何客户端都能看到同一套气泡；本机 extra 保留标记，
     * 用来隐藏重复的图片外框，并在转发/长按时仍能取到原文。
     */
    fun sendBubbleImage(a: Account, s: Session, uri: Uri, bubbleKey: String, text: String): Msg {
        val f = fileForUri(a, uri, "bubble.png")
        val m = Msg()
        m.accountId = a.id
        m.peerId = s.peerId
        // 正文仍保留文字：通知、搜索和“复制文字”都还能用；图片已经画了同样的字。
        m.body = text
        m.kind = "image"
        m.ts = System.currentTimeMillis()
        m.outgoing = true
        m.state = "sending"
        m.senderId = a.userId
        m.senderName = if (a.displayName.isEmpty()) a.shortName() else a.displayName
        m.localPath = f.absolutePath
        m.mediaUrl = f.absolutePath
        m.mediaSize = f.length()
        m.localId = "L" + m.ts + "_" + (Math.random() * 10000).toInt()
        val ex = org.json.JSONObject()
        ex.put("bubbleImage", true)
        ex.put("bubbleKey", bubbleKey)
        ex.put("text", text)
        m.extra = ex.toString()
        db.insert(m)
        db.touchSession(a.id, s.peerId, text.replace('\n', ' ').take(80), m.ts, false)
        for (l in listeners) l.onMessagesChanged(a.id, s.peerId)
        ensureBackend(a).sendImage(s, f, m)
        return m
    }

    /** 内置贴纸：作为真实图片/动画 WebP 发送，并在本地 extra 里保留贴纸标记用于界面展示。 */
    fun sendStickerImage(a: Account, s: Session, uri: Uri, mime: String, asset: String, animated: Boolean): Msg {
        val f = fileForUri(a, uri, if (animated) "sticker.webp" else "sticker.png")
        val m = Msg()
        m.accountId = a.id
        m.peerId = s.peerId
        m.body = ""
        m.kind = "image"
        m.ts = System.currentTimeMillis()
        m.outgoing = true
        m.state = "sending"
        m.senderId = a.userId
        m.senderName = if (a.displayName.isEmpty()) a.shortName() else a.displayName
        m.localPath = f.absolutePath
        m.mediaUrl = f.absolutePath
        m.mediaSize = f.length()
        m.localId = "L" + m.ts + "_" + (Math.random() * 10000).toInt()
        val ex = org.json.JSONObject()
        ex.put("sticker", true)
        ex.put("animated", animated)
        ex.put("asset", asset)
        ex.put("mime", mime)
        m.extra = ex.toString()
        db.insert(m)
        db.touchSession(a.id, s.peerId, "[贴纸]", m.ts, false)
        for (l in listeners) l.onMessagesChanged(a.id, s.peerId)
        ensureBackend(a).sendImage(s, f, m)
        return m
    }

    /** content:// 不能直接当 File 用，统一落到缓存文件，相册、相机、文件管理器都兼容。 */
    private fun fileForUri(a: Account, uri: Uri, fallbackName: String): File {
        if ("file" == uri.scheme) {
            val p = uri.path
            if (!p.isNullOrEmpty()) return File(p)
        }
        val dir = File(app.cacheDir, "out")
        if (!dir.exists()) dir.mkdirs()
        var name = fallbackName
        try {
            app.contentResolver.query(uri, null, null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val idx = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) {
                        val n = c.getString(idx)
                        if (!n.isNullOrEmpty()) name = n
                    }
                }
            }
        } catch (_: Exception) {
        }
        val safe = name.replace(Regex("[\\\\/:*?\"<>|]"), "_")
        val f = File(dir, System.currentTimeMillis().toString() + "_" + safe)
        app.contentResolver.openInputStream(uri)?.use { input ->
            f.outputStream().use { out -> input.copyTo(out) }
        } ?: throw IllegalStateException("读不到文件")
        return f
    }

    fun sendFile(a: Account, s: Session, uri: Uri, name: String, caption: String = ""): Msg {
        val f = fileForUri(a, uri, name)
        val m = Msg()
        m.accountId = a.id
        m.peerId = s.peerId
        m.body = if (caption.isEmpty()) name else caption
        m.kind = "file"
        m.ts = System.currentTimeMillis()
        m.outgoing = true
        m.state = "sending"
        m.senderId = a.userId
        m.senderName = if (a.displayName.isEmpty()) a.shortName() else a.displayName
        m.localPath = f.absolutePath
        m.mediaUrl = f.absolutePath
        m.localId = "L" + m.ts + "_" + (Math.random() * 10000).toInt()
        db.insert(m)
        db.touchSession(a.id, s.peerId, "📎 $name", m.ts, false)
        for (l in listeners) l.onMessagesChanged(a.id, s.peerId)
        ensureBackend(a).sendFile(s, f, m)
        return m
    }

    fun sendVideo(a: Account, s: Session, uri: Uri, name: String, caption: String = ""): Msg {
        val f = fileForUri(a, uri, name)
        val m = Msg()
        m.accountId = a.id
        m.peerId = s.peerId
        m.body = if (caption.isEmpty()) name else caption
        m.kind = "video"
        m.ts = System.currentTimeMillis()
        m.outgoing = true
        m.state = "sending"
        m.senderId = a.userId
        m.senderName = if (a.displayName.isEmpty()) a.shortName() else a.displayName
        m.localPath = f.absolutePath
        m.mediaUrl = f.absolutePath
        m.localId = "L" + m.ts + "_" + (Math.random() * 10000).toInt()
        db.insert(m)
        db.touchSession(a.id, s.peerId, "🎬 视频", m.ts, false)
        for (l in listeners) l.onMessagesChanged(a.id, s.peerId)
        ensureBackend(a).sendVideo(s, f, m)
        return m
    }

    fun sendAudio(a: Account, s: Session, uri: Uri, name: String): Msg {
        val f = fileForUri(a, uri, name)
        val m = Msg()
        m.accountId = a.id
        m.peerId = s.peerId
        m.body = name
        m.kind = "audio"
        m.ts = System.currentTimeMillis()
        m.outgoing = true
        m.state = "sending"
        m.senderId = a.userId
        m.senderName = if (a.displayName.isEmpty()) a.shortName() else a.displayName
        m.localPath = f.absolutePath
        m.mediaUrl = f.absolutePath
        m.localId = "L" + m.ts + "_" + (Math.random() * 10000).toInt()
        try {
            val mmr = android.media.MediaMetadataRetriever()
            mmr.setDataSource(f.absolutePath)
            val d = mmr.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            mmr.release()
            if (d > 0) m.extra = org.json.JSONObject().put("duration", d).toString()
        } catch (_: Exception) {
        }
        db.insert(m)
        db.touchSession(a.id, s.peerId, "🎙 语音", m.ts, false)
        for (l in listeners) l.onMessagesChanged(a.id, s.peerId)
        ensureBackend(a).sendAudio(s, f, m)
        return m
    }

    /** 发送一条位置消息；实时位置还会把 liveId/expiresAt 一起带给对方。 */
    fun sendLocation(
        a: Account, s: Session, lat: Double, lon: Double, name: String,
        address: String, liveId: String = "", expiresAt: Long = 0L, accuracy: Double = 0.0
    ): Msg {
        val m = Msg()
        m.accountId = a.id
        m.peerId = s.peerId
        m.body = address.ifEmpty { name.ifEmpty { "位置" } }
        m.kind = "location"
        m.ts = System.currentTimeMillis()
        m.outgoing = true
        m.state = "sending"
        m.senderId = a.userId
        m.senderName = if (a.displayName.isEmpty()) a.shortName() else a.displayName
        m.localId = "L" + m.ts + "_" + (Math.random() * 10000).toInt()
        val ex = org.json.JSONObject()
        ex.put("location", true)
        ex.put("lat", lat)
        ex.put("lon", lon)
        ex.put("accuracy", accuracy)
        if (name.isNotEmpty()) ex.put("name", name)
        if (address.isNotEmpty()) ex.put("address", address)
        if (liveId.isNotEmpty()) {
            ex.put("live", true)
            ex.put("liveId", liveId)
            ex.put("expiresAt", expiresAt)
        }
        m.extra = ex.toString()
        db.insert(m)
        db.touchSession(a.id, s.peerId, if (liveId.isEmpty()) "📍 " + m.body else "📍 正在共享实时位置", m.ts, false)
        if (liveId.isNotEmpty()) {
            db.upsertLive(a.id, s.peerId, liveId, a.userId, m.senderName, lat, lon, accuracy,
                m.ts, expiresAt, true)
        }
        for (l in listeners) l.onMessagesChanged(a.id, s.peerId)
        ensureBackend(a).sendLocation(s, m)
        return m
    }

    /** 收到实时位置更新：只改位置表，不重复插入聊天消息，卡片和地图会即时移动。 */
    fun onLiveLocation(
        accountId: String, peerId: String, liveId: String, userId: String, userName: String,
        lat: Double, lon: Double, accuracy: Double, active: Boolean, expiresAt: Long
    ) {
        if (liveId.isEmpty()) return
        val s = ensureSession(accountId, peerId, null, null)
        db.upsertLive(accountId, peerId, liveId, userId, userName, lat, lon, accuracy,
            System.currentTimeMillis(), expiresAt, active)
        for (l in listeners) l.onMessagesChanged(accountId, peerId)
        for (l in listeners) l.onSessionsChanged()
    }

    fun stopLiveLocation(a: Account, s: Session, liveId: String, userId: String, userName: String) {
        db.stopLive(a.id, s.peerId, liveId, userId)
        // 自己停止共享时必须同时收掉前台服务和通知；只改数据库的话，
        // 通知栏会一直停在“正在共享 / 停止共享”，看起来像没停成功。
        if (userId == a.userId) {
            try { com.luogen.weavechat.service.LiveLocationService.stop(app) } catch (_: Exception) {}
        }
        for (l in listeners) l.onMessagesChanged(a.id, s.peerId)
        ensureBackend(a).sendLiveLocation(s, liveId, 0.0, 0.0, 0.0, false, 0L,
            object : ChatBackend.Callback<String> {
                override fun onOk(value: String) {}
                override fun onErr(message: String) {}
            })
    }

    fun activeLive(accountId: String, peerId: String): MutableList<LiveLocation> =
        db.liveLocations(accountId, peerId, true)

    /**
     * 本地发起/推进实时位置共享。先写库让界面立刻看到，再发给对方；
     * 发送失败不回滚本地位置，因为下一次定时更新还会重试，界面不会闪。
     */
    fun pushLiveLocation(
        a: Account, s: Session, liveId: String, lat: Double, lon: Double, accuracy: Double,
        active: Boolean, expiresAt: Long, cb: ChatBackend.Callback<String>? = null
    ) {
        db.upsertLive(a.id, s.peerId, liveId, a.userId, if (a.displayName.isEmpty()) a.shortName() else a.displayName,
            lat, lon, accuracy, System.currentTimeMillis(), expiresAt, active)
        for (l in listeners) l.onMessagesChanged(a.id, s.peerId)
        ensureBackend(a).sendLiveLocation(s, liveId, lat, lon, accuracy, active, expiresAt,
            object : ChatBackend.Callback<String> {
                override fun onOk(value: String) { cb?.onOk(value) }
                override fun onErr(message: String) { cb?.onErr(message) }
            })
    }

    /** 协议层把某个成员的最新状态交给这里统一入库、刷新界面。 */
    fun onPresence(
        accountId: String, peerId: String, userId: String,
        presence: String, status: String, refresh: Boolean = true
    ) {
        if (userId.isEmpty()) return
        db.setMemberPresence(accountId, peerId, userId, presence, status, System.currentTimeMillis())
        val s = db.session(accountId, peerId)
        if (s != null && !s.isGroup() && (s.peerId == userId || s.address() == userId)) {
            db.setPresenceStatus(accountId, peerId, presence, status)
        }
        for (l in listeners) l.onPresenceChanged(accountId, peerId, userId, presence, status)
        if (refresh) for (l in listeners) l.onSessionsChanged()
    }

    /** 后端收到消息后统一走这里：入库、更新会话、通知界面。 */
    fun onIncoming(
        accountId: String,
        peerId: String,
        m: Msg,
        sessionName: String?,
        sessionKind: String?,
        incUnread: Boolean
    ): Msg? {
        if (m.msgId.isNotEmpty() && db.exists(accountId, m.msgId)) return null
        // 投票在服务器上可能回显成多个事件（不同客户端/不同 MSC 版本）。
        // 同一个会话、同一个问题在两分钟内只保留一张投票卡片，后面的只绑定 event_id。
        // 名片以普通文本发出去，其他客户端也能看到并点开 matrix.to 链接；
        // 织语收到后还原成卡片，不依赖私有事件类型。
        // 不能只认“第一行正好是【个人名片】”：回复引用、转发前缀、其他客户端加的空行
        // 都会让原来的 startsWith 失效，最后只剩一行文字。这里同时看结构化元数据、标题位置和链接。
        run {
            val ex0 = try { org.json.JSONObject(m.extra ?: "") } catch (_: Exception) { org.json.JSONObject() }
            val metaCard = ex0.optBoolean("card", false)
            val idxUser = m.body.indexOf("【个人名片】")
            val idxRoom = m.body.indexOf("【群名片】")
            val idx = when {
                idxUser >= 0 && (idxRoom < 0 || idxUser <= idxRoom) -> idxUser
                idxRoom >= 0 -> idxRoom
                else -> -1
            }
            if (metaCard || idx >= 0) {
                val type = if (idxRoom >= 0 && (idxUser < 0 || idxRoom < idxUser)) "room"
                else ex0.optString("cardType").ifEmpty { "user" }
                val tail = if (idx >= 0) m.body.substring(idx) else m.body
                val marker = if (type == "room" && tail.startsWith("【群名片】")) "【群名片】" else "【个人名片】"
                val clean = tail.removePrefix(marker).trim()
                val lines = clean.split('\n').map { it.trim() }.filter { it.isNotEmpty() }
                var name = ex0.optString("cardName")
                var id = ex0.optString("cardId")
                if (name.isEmpty()) name = lines.firstOrNull().orEmpty()
                if (id.isEmpty()) {
                    // 标准 matrix.to / xmpp: 链接最可靠；没有链接再取第二行。
                    val link = Regex("(https://matrix\\.to/#/[^\\s]+|xmpp:[^\\s]+)").find(clean)?.value.orEmpty()
                    id = when {
                        link.startsWith("https://matrix.to/#/") -> java.net.URLDecoder.decode(
                            link.removePrefix("https://matrix.to/#/"), "UTF-8"
                        )
                        link.startsWith("xmpp:") -> link.removePrefix("xmpp:")
                        lines.size >= 2 -> lines[1]
                        else -> ""
                    }
                }
                // 去掉 matrix.to 链接和 ID 行，剩下的第一行才是名字；群名片常带房间别名。
                if (name == id || name.startsWith("http") || name.startsWith("xmpp:")) {
                    name = lines.firstOrNull { it != id && !it.startsWith("http") && !it.startsWith("xmpp:") }.orEmpty()
                }
                val ex = org.json.JSONObject()
                ex.put("card", true)
                ex.put("cardType", type)
                ex.put("cardId", id)
                ex.put("cardName", name.ifEmpty { id })
                ex.put("cardAvatar", ex0.optString("cardAvatar"))
                m.kind = "card"
                m.extra = ex.toString()
            }
        }
        if (m.kind == "poll" && m.msgId.isNotEmpty()) {
            val prev = db.recentMessage(accountId, peerId, "poll", m.body, 180_000L)
            // 必须是同一个人发的才算重复；否则群里两个人发同样的问题，第二个人的投票会被丢掉
            if (prev != null && prev.senderId == m.senderId && !prev.msgId.equals(m.msgId)) {
                if (prev.msgId.isEmpty()) {
                    db.updateState(accountId, prev.localId, m.msgId, "ok")
                    if (m.extra.isNotEmpty()) db.updateExtra(accountId, m.msgId, m.extra)
                }
                return null
            }
        }
        // 删除会话只是从本机列表移除，不是退出聊天。旧消息/回执/状态不能把它立刻重建，
        // 但删除时间点之后的新消息必须重新建立会话并正常提示。
        val deletedAt = chatPrefs.deletedAt(accountId, peerId)
        if (deletedAt > 0) {
            if (m.ts > 0 && m.ts <= deletedAt) return null
            chatPrefs.clearDeletedAt(accountId, peerId)
        }
        // 清空本机记录后，Matrix 的 /sync 回填、XMPP 的 MAM 历史都会把旧消息再送回来。
        // 用清除时间点做硬过滤：只有清除之后的消息才允许重新入库。
        val clearedAt = chatPrefs.clearedAt(accountId, peerId)
        if (clearedAt > 0 && m.ts > 0 && m.ts <= clearedAt) return null
        // 自己发出去的消息被服务器回显时，绝不能当“别人发来的”消息再入库/通知一次
        val self = accounts.get(accountId)
        var unread = incUnread
        if (self != null && (m.outgoing || self.userId == m.senderId)) {
            m.outgoing = true
            unread = false
        }
        val existed = db.session(accountId, peerId) != null
        val s = ensureSession(accountId, peerId, sessionName, sessionKind)
        // 第一次收到这个人的私聊：即使还没打开过，也要在列表上明确标“新私聊”。
        // 点进会话后 markRead 会清掉；不是靠未读数猜的。
        if (!existed && unread && !s.isGroup()) db.markNewDm(accountId, peerId)
        db.insert(m)
        val preview = previewOf(m)
        db.touchSession(accountId, peerId, preview, m.ts, unread)
        updateBadge()
        for (l in listeners) l.onMessagesChanged(accountId, peerId)
        for (l in listeners) l.onSessionsChanged()
        if (unread && !isOpen(accountId, peerId)) notifyMessage(accountId, s, m, preview)
        if (!m.outgoing) relayBridge(accountId, peerId, s, m)
        return m
    }

    /**
     * 客户端侧桥接：把本机收到的消息转发到用户指定的另一个会话/账号。
     * 不是服务端 bridge，织语离线时不会转发；界面会明确提示这一点。
     */
    private fun relayBridge(accountId: String, peerId: String, source: Session, m: Msg) {
        val target = BridgeStore.target(app, accountId, peerId) ?: return
        val cut = target.indexOf('|')
        if (cut <= 0) return
        val targetAccount = target.substring(0, cut)
        val targetPeer = target.substring(cut + 1)
        if (targetAccount == accountId && targetPeer == peerId) return
        val ta = accounts.get(targetAccount) ?: return
        val ts = db.session(targetAccount, targetPeer) ?: return
        val from = if (source.name.isNotEmpty()) source.name else peerId
        val proto = if (accounts.get(accountId)?.isMatrix() == true) "Matrix" else "XMPP"
        val body = when (m.kind) {
            "text", "notice" -> m.body
            "image" -> "[图片] " + m.body
            "sticker" -> "[贴纸] " + m.body
            "video" -> "[视频] " + m.body
            "audio" -> "[语音] " + m.body
            "file" -> "[文件] " + m.body
            "location" -> "[位置] " + m.body
            "poll" -> "[投票] " + m.body
            "card" -> "[名片] " + m.body
            else -> m.body
        }
        if (body.isBlank()) return
        // 明确标识来源，接收方一眼知道这是桥接消息，不会误以为是对方本人打的字。
        val text = "🌉 桥接 · " + from + "（" + proto + "）：" + body
        try {
            sendText(ta, ts, text)
        } catch (_: Exception) {
        }
    }

    fun isOpen(accountId: String, peerId: String): Boolean =
        accountId == openAccount && peerId == openPeer

    /** 真正清空本机记录：先记清除时间点，再删库，防止同步/历史把旧消息补回来。 */
    fun clearHistory(accountId: String, peerId: String) {
        chatPrefs.setClearedAt(accountId, peerId, System.currentTimeMillis())
        db.clearConversation(accountId, peerId)
        for (l in listeners) l.onMessagesChanged(accountId, peerId)
        for (l in listeners) l.onSessionsChanged()
    }

    fun refreshSessions() {
        updateBadge()
        for (l in listeners) l.onSessionsChanged()
    }

    /**
     * 桌面数字角标：所有已登录账号的未读总数，收到/已读时立刻更新。
     * 不等待 15 秒轮询，也不靠通知栏里是否还有通知。
     */
    fun updateBadge() {
        try {
            var total = 0
            for (a in accounts.accounts()) total += db.totalUnread(a.id)
            // 已读会话必须同时撤掉它的消息通知。只发角标广播、不撤通知的话，
            // 启动器会继续按旧通知的 number 显示数字，表现为“读了还在”。
            val nm = app.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            val keep = HashSet<Int>()
            for (a in accounts.accounts()) {
                for (s in db.sessions(a.id)) {
                    val nid = messageNid(a.id, s.peerId)
                    if (s.unread > 0) {
                        keep.add(nid)
                    } else {
                        try { nm?.cancel(nid) } catch (_: Exception) {}
                        notifiedIds.remove(nid)
                    }
                }
            }
            if (total == 0) {
                for (nid in notifiedIds.toList()) {
                    try { nm?.cancel(nid) } catch (_: Exception) {}
                    notifiedIds.remove(nid)
                }
            } else {
                for (nid in notifiedIds.toList()) {
                    if (!keep.contains(nid)) {
                        try { nm?.cancel(nid) } catch (_: Exception) {}
                        notifiedIds.remove(nid)
                    }
                }
            }
            com.luogen.weavechat.util.Badge.update(app, if (accounts.badgeEnabled()) total else 0)
        } catch (_: Exception) {
        }
    }

    /** 本机写入的消息（例如通话记录）也要让已经打开的聊天页立刻重载，不用退出再进。 */
    fun refreshMessages(accountId: String, peerId: String) {
        for (l in listeners) l.onMessagesChanged(accountId, peerId)
    }

    fun dispatchTyping(accountId: String, peerId: String, typing: Boolean) {
        for (l in listeners) l.onTyping(accountId, peerId, typing)
    }

    fun dispatchTypingUsers(accountId: String, peerId: String, users: MutableList<String>) {
        for (l in listeners) l.onTypingUsers(accountId, peerId, users)
    }

    fun context(): Context = app

    fun dispatchMessages(accountId: String, peerId: String) {
        for (l in listeners) l.onMessagesChanged(accountId, peerId)
    }

    fun toast(text: String) {
        for (l in listeners) {
            try {
                l.onToast(text)
            } catch (_: Exception) {
            }
        }
    }

    // ---------------- 通知 ----------------

    /** 会话级静音只影响这台手机的通知，不改服务器状态，也不影响对方发消息。 */
    fun isSessionMuted(accountId: String, peerId: String): Boolean {
        val sp = app.getSharedPreferences("weavechat-notify", Context.MODE_PRIVATE)
        if (sp.getBoolean("mute:$accountId|$peerId", false)) return true
        val until = sp.getLong("muteUntil:$accountId|$peerId", 0L)
        if (until > 0L && System.currentTimeMillis() < until) return true
        if (until > 0L && System.currentTimeMillis() >= until) {
            // 到点自动恢复，不需要用户再进设置里关一次。
            sp.edit().remove("muteUntil:$accountId|$peerId").apply()
        }
        return false
    }

    fun setSessionMuted(accountId: String, peerId: String, muted: Boolean) {
        val ed = app.getSharedPreferences("weavechat-notify", Context.MODE_PRIVATE).edit()
        if (muted) ed.putBoolean("mute:$accountId|$peerId", true)
        else ed.remove("mute:$accountId|$peerId").remove("muteUntil:$accountId|$peerId")
        ed.apply()
    }

    /** 指定时间静音；0 或负数表示取消。 */
    fun setSessionMutedUntil(accountId: String, peerId: String, until: Long) {
        val ed = app.getSharedPreferences("weavechat-notify", Context.MODE_PRIVATE).edit()
        ed.remove("mute:$accountId|$peerId")
        if (until > System.currentTimeMillis()) ed.putLong("muteUntil:$accountId|$peerId", until)
        else ed.remove("muteUntil:$accountId|$peerId")
        ed.apply()
    }

    /** 会话级通知规则：all / mentions / none。默认 all。 */
    fun sessionRule(accountId: String, peerId: String): String =
        app.getSharedPreferences("weavechat-notify", Context.MODE_PRIVATE)
            .getString("rule:$accountId|$peerId", "all") ?: "all"

    fun setSessionRule(accountId: String, peerId: String, rule: String) {
        app.getSharedPreferences("weavechat-notify", Context.MODE_PRIVATE).edit()
            .putString("rule:$accountId|$peerId", rule).apply()
    }

    /** 全局通知分类开关；默认全部开启。key: dm/group/mention/media/location/call */
    fun notifyCategory(key: String): Boolean =
        app.getSharedPreferences("weavechat-notify", Context.MODE_PRIVATE)
            .getBoolean("cat:$key", true)

    fun setNotifyCategory(key: String, on: Boolean) {
        app.getSharedPreferences("weavechat-notify", Context.MODE_PRIVATE).edit()
            .putBoolean("cat:$key", on).apply()
    }

    /** 别的客户端发来设备验证时，不能只躺在「设备验证」页里；要像消息一样弹通知。 */
    fun notifyVerification(accountId: String, flowId: String, userId: String, deviceId: String) {
        // 同一台设备 20 秒内只提示一次：原始 to_device 预提示和加密库解析完成后的正式请求
        // 会各来一次，绝不能变成两条通知/两次弹层。
        val nk = accountId + "|" + userId + "|" + deviceId
        val now = System.currentTimeMillis()
        if (now - (lastVerifyNotify[nk] ?: 0L) < 20_000L) return
        lastVerifyNotify[nk] = now
        // 应用在前台时先让页面弹应用内确认；通知仍然保留，锁屏/后台也能看到。
        for (l in listeners) {
            try { l.onVerificationRequest(accountId, flowId, userId, deviceId) } catch (_: Exception) {}
        }
        if (!accounts.notifyEnabled()) return
        val nm = app.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        ensureNotificationChannels()
        val i = Intent(app, com.luogen.weavechat.ui4.VerifyActivity::class.java)
        i.putExtra("account", accountId)
        i.putExtra("flow", flowId)
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val pi = PendingIntent.getActivity(
            app, ("verify:" + flowId).hashCode(), i,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val b = Notification.Builder(app, "msg")
            .setSmallIcon(com.luogen.weavechat.R.drawable.ic_notification)
            .setContentTitle("设备验证请求")
            .setContentText((if (userId.isEmpty()) "另一台设备" else userId) +
                (if (deviceId.isEmpty()) "" else " · " + deviceId) + " 想验证这台设备")
            .setAutoCancel(true)
            .setContentIntent(pi)
            .setCategory(Notification.CATEGORY_MESSAGE)
            .setPriority(Notification.PRIORITY_HIGH)
            .setDefaults(Notification.DEFAULT_ALL)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setWhen(System.currentTimeMillis())
        try {
            nm.notify(("verify:" + flowId).hashCode(), b.build())
        } catch (_: SecurityException) {
        }
    }

    /** 对方接受我们发起的验证后，应用内也要提示，否则用户不知道回验证页看数字。 */
    fun notifyVerificationReady(accountId: String, flowId: String, userId: String, deviceId: String) {
        for (l in listeners) {
            try { l.onVerificationReady(accountId, flowId, userId, deviceId) } catch (_: Exception) {}
        }
        if (!accounts.notifyEnabled()) return
        val nm = app.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        ensureNotificationChannels()
        val i = Intent(app, com.luogen.weavechat.ui4.VerifyActivity::class.java)
        i.putExtra("account", accountId)
        i.putExtra("flow", flowId)
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val pi = PendingIntent.getActivity(
            app, ("verify-ready:" + flowId).hashCode(), i,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val b = Notification.Builder(app, "msg")
            .setSmallIcon(com.luogen.weavechat.R.drawable.ic_notification)
            .setContentTitle("设备验证：对方已接受")
            .setContentText("回到「设备验证」比对三组数字")
            .setAutoCancel(true)
            .setContentIntent(pi)
            .setCategory(Notification.CATEGORY_MESSAGE)
            .setPriority(Notification.PRIORITY_HIGH)
            .setDefaults(Notification.DEFAULT_ALL)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setWhen(System.currentTimeMillis())
        try { nm.notify(("verify-ready:" + flowId).hashCode(), b.build()) } catch (_: SecurityException) {}
    }

    /** 通知里是否显示群名/发送者/正文；默认都显示。 */
    fun notifyShow(key: String): Boolean =
        app.getSharedPreferences("weavechat-notify", Context.MODE_PRIVATE)
            .getBoolean("show:$key", true)

    fun setNotifyShow(key: String, on: Boolean) {
        app.getSharedPreferences("weavechat-notify", Context.MODE_PRIVATE)
            .edit().putBoolean("show:$key", on).apply()
    }

    /** 锁屏是否显示具体消息内容；默认显示，用户可在通知设置里关闭。 */
    fun lockScreenContentEnabled(): Boolean =
        app.getSharedPreferences("weavechat-notify", Context.MODE_PRIVATE)
            .getBoolean("lockscreen_content", true)

    fun setLockScreenContentEnabled(on: Boolean) {
        app.getSharedPreferences("weavechat-notify", Context.MODE_PRIVATE)
            .edit().putBoolean("lockscreen_content", on).apply()
    }

    /** 锁屏显示通知本身；关闭时只隐藏内容，不取消通知。 */
    fun lockScreenVisibility(): Int = Notification.VISIBILITY_PRIVATE

    private fun isMentionForMe(s: Session, m: Msg, accountId: String): Boolean {
        val acc = accounts.get(accountId) ?: return false
        val body = m.body
        val replied = m.replySender.equals(acc.shortName(), true) ||
            m.replySender.equals(acc.displayName, true) ||
            m.replySender.equals(acc.userId, true)
        return replied || body.contains("@" + acc.shortName()) || body.contains("@" + acc.userId) ||
            body.contains("@所有人") || body.contains("@all") || body.contains("@here")
    }

    /** 未接语音/视频通话：聊天列表留记录、通知栏也要明确告诉用户错过了什么。 */
    fun notifyMissedCall(accountId: String, s: Session, video: Boolean, incoming: Boolean) {
        if (!incoming || isSessionMuted(accountId, s.peerId)) return
        if (!accounts.notifyEnabled()) return
        if (!accounts.notifyOtherAccounts() && accountId != accounts.currentId()) return
        val nm = app.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        ensureNotificationChannels()
        val i = Intent(app, ThreadActivity::class.java)
        i.putExtra("account", accountId)
        i.putExtra("peer", s.peerId)
        i.putExtra("name", s.name)
        i.putExtra("kind", s.kind)
        i.flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        val pi = PendingIntent.getActivity(
            app, ("missed:" + accountId + s.peerId).hashCode(), i,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val who = if (s.name.isNotEmpty()) s.name else s.peerId
        val title = if (video) "未接视频通话" else "未接语音通话"
        val b = Notification.Builder(app, "msg")
            .setSmallIcon(com.luogen.weavechat.R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(who)
            .setAutoCancel(true)
            .setContentIntent(pi)
            .setCategory(Notification.CATEGORY_MISSED_CALL)
            .setPriority(Notification.PRIORITY_HIGH)
            .setDefaults(Notification.DEFAULT_ALL)
            .setVisibility(lockScreenVisibility())
            .setWhen(System.currentTimeMillis())
        try { nm.notify(("missed:" + accountId + s.peerId).hashCode(), b.build()) } catch (_: SecurityException) {}
    }

    private fun notifyMessage(accountId: String, s: Session, m: Msg, preview: String) {
        if (isSessionMuted(accountId, s.peerId)) return
        if (sessionRule(accountId, s.peerId) == "none") return
        if (!accounts.notifyEnabled()) return
        // 全局分类：私聊/群聊/提及/媒体/位置。默认全开，关掉哪类就真的不再弹哪类。
        if (s.isGroup() && !notifyCategory("group")) return
        if (!s.isGroup() && !notifyCategory("dm")) return
        val mention = isMentionForMe(s, m, accountId)
        val groupEvent = m.kind == "notice" && m.extra.contains("groupEvent")
        // “仅 @我”不应该吞掉群名/成员/权限变更这类系统事件；它们不是聊天噪音。
        if (sessionRule(accountId, s.peerId) == "mentions" && !mention && !groupEvent) return
        if (s.isGroup() && !notifyCategory("mention") && mention) return
        when (m.kind) {
            "image", "video", "audio", "file", "sticker" -> if (!notifyCategory("media")) return
            "location" -> if (!notifyCategory("location")) return
        }
        // 多账号时，用户可能只想让“当前正在用的账号”弹通知。
        // 关掉关联后，其他账号的消息照常同步入库，只是不弹通知，避免混淆。
        if (!accounts.notifyOtherAccounts() && accountId != accounts.currentId()) return
        val now = System.currentTimeMillis()
        // 同一个会话 0.7 秒内只弹一条，不同会话之间不互相吞掉。
        val key = accountId + "|" + s.peerId
        if (now - (lastNotify[key] ?: 0L) < 700) return
        lastNotify[key] = now
        val nm = app.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val tone = chatPrefs.messageTone()
        val chId = if (tone.isEmpty()) "msg" else "msg_" + Math.abs(tone.hashCode())
        val ch = NotificationChannel(chId, "新消息", NotificationManager.IMPORTANCE_HIGH)
        ch.setShowBadge(true)
        ch.enableVibration(true)
        if (tone.isNotEmpty()) {
            try {
                ch.setSound(
                    Uri.parse(tone),
                    android.media.AudioAttributes.Builder()
                        .setUsage(android.media.AudioAttributes.USAGE_NOTIFICATION)
                        .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build()
                )
            } catch (_: Exception) {
            }
        }
        nm.createNotificationChannel(ch)

        val locEx = if (m.kind == "location") {
            try { org.json.JSONObject(m.extra ?: "") } catch (_: Exception) { null }
        } else null
        val it = Intent(app, if (locEx != null) MapActivity::class.java else ThreadActivity::class.java)
        it.putExtra("account", accountId)
        it.putExtra("peer", s.peerId)
        it.putExtra("name", s.name)
        it.putExtra("kind", s.kind)
        it.putExtra("msgId", m.msgId)
        if (locEx != null) {
            it.putExtra("lat", locEx.optDouble("lat", Double.NaN))
            it.putExtra("lon", locEx.optDouble("lon", Double.NaN))
            it.putExtra("label", m.body)
        }
        it.flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        val pi = PendingIntent.getActivity(
            app, (accountId + s.peerId).hashCode(), it,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val nid = messageNid(accountId, s.peerId)
        val multiAccount = accounts.accounts().size > 1
        val notifierAccount = accounts.get(accountId)
        val accountLabel = notifierAccount?.shortName() ?: accountId
        var unreadTotal = 0
        for (a in accounts.accounts()) unreadTotal += db.totalUnread(a.id)
        fun make(icon: Bitmap?, big: Bitmap? = null): Notification {
            val b = if (Build.VERSION.SDK_INT >= 26) {
                Notification.Builder(app, chId)
            } else {
                Notification.Builder(app)
            }
            val who = if (!TextUtils.isEmpty(m.senderName) && notifyShow("sender")) m.senderName + " " else ""
            val acc = accounts.get(accountId)
            val mention = acc != null && s.isGroup() &&
                (m.body.contains("@" + acc.shortName()) || m.body.contains("@所有人") ||
                    m.body.contains("@all") || m.body.contains("@" + acc.userId))
            val whoMention = if (mention) {
                (if (TextUtils.isEmpty(m.senderName)) "有人" else m.senderName) + " @了你 · "
            } else ""
            val action = when (m.kind) {
                "image" -> if (isStickerMessage(m)) {
                    if (try { org.json.JSONObject(m.extra ?: "").optBoolean("animated", false) } catch (_: Exception) { false })
                        "发来一个动态贴纸" else "发来一个贴纸"
                } else "发来一张图片"
                "sticker" -> "发来一个表情贴纸"
                "video" -> "发来一个视频"
                "audio" -> "发来一段语音"
                "file" -> "发来一个文件" + (if (m.body.isEmpty()) "" else "：" + m.body)
                "poll" -> "发起了一个投票"
                "card" -> "发来一张名片" + (if (previewCard(m).isEmpty()) "" else "：" + previewCard(m))
                "location" -> if (isLiveMessage(m)) "开始共享实时位置" else "发来一个位置"
                else -> preview
            }
            val text = if (!notifyShow("content")) "有新消息" else whoMention + who + action
            val sessionTitle = if (!notifyShow("group") && s.isGroup()) "群聊"
                else if (TextUtils.isEmpty(s.name)) s.peerId else s.name
            val kindTitle = when (m.kind) {
                "poll" -> "投票"
                "card" -> "名片"
                "location" -> if (isLiveMessage(m)) "实时位置" else "位置"
                "audio" -> "语音"
                "video" -> "视频"
                "file" -> "文件"
                "image" -> if (isStickerMessage(m)) "贴纸" else "图片"
                "sticker" -> "贴纸"
                else -> ""
            }
            val titleText = if (kindTitle.isEmpty()) sessionTitle else kindTitle + " · " + sessionTitle
            // 多账号时必须在通知标题里写明是哪一个账号；否则同名账号会让用户分不清。
            val otherAccount = multiAccount && accounts.notifyOtherAccounts() && accountId != accounts.currentId()
            val shownTitle = if (otherAccount) accountLabel + "（其他账号）· " + titleText
                else if (multiAccount) accountLabel + " · " + titleText else titleText
            b.setSmallIcon(com.luogen.weavechat.R.drawable.ic_notification)
                .setContentTitle(shownTitle)
                .setContentText(if (text.length > 120) text.substring(0, 120) + "…" else text)
                .setAutoCancel(true)
                .setContentIntent(pi)
                .setCategory(Notification.CATEGORY_MESSAGE)
                .setPriority(Notification.PRIORITY_HIGH)
                .setVisibility(lockScreenVisibility())
            com.luogen.weavechat.util.Badge.number(b, if (accounts.badgeEnabled()) unreadTotal else 0)
            if (icon != null) b.setLargeIcon(icon)
            if (big != null) {
                b.setStyle(
                    Notification.BigPictureStyle()
                        .bigPicture(big)
                        .setSummaryText(if (TextUtils.isEmpty(s.name)) s.peerId else s.name)
                )
            }
            // 通知栏直接回复：回复走同一个后端，发到当前这个会话。
            val replyKey = "reply_text"
            val replyIntent = Intent(app, NotifyActionReceiver::class.java)
                .setAction(NotifyActionReceiver.ACTION_REPLY)
                .putExtra("account", accountId)
                .putExtra("peer", s.peerId)
            val replyPi = PendingIntent.getBroadcast(
                app, ("reply:" + accountId + s.peerId).hashCode(), replyIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
            )
            val remote = RemoteInput.Builder(replyKey).setLabel("回复").build()
            b.addAction(
                Notification.Action.Builder(
                    android.graphics.drawable.Icon.createWithResource(app, com.luogen.weavechat.R.drawable.ic_send),
                    "回复", replyPi
                ).addRemoteInput(remote).build()
            )
            val readIntent = Intent(app, NotifyActionReceiver::class.java)
                .setAction(NotifyActionReceiver.ACTION_READ)
                .putExtra("account", accountId)
                .putExtra("peer", s.peerId)
            val readPi = PendingIntent.getBroadcast(
                app, ("read:" + accountId + s.peerId).hashCode(), readIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            b.addAction(
                Notification.Action.Builder(
                    android.graphics.drawable.Icon.createWithResource(app, com.luogen.weavechat.R.drawable.ic_check),
                    "标记已读", readPi
                ).build()
            )
            if (!lockScreenContentEnabled()) {
                // 锁屏不显示内容，但不是把通知整条藏掉：系统仍显示“有新消息”。
                val pub = Notification.Builder(app, chId)
                    .setSmallIcon(com.luogen.weavechat.R.drawable.ic_notification)
                    .setContentTitle("织语")
                    .setContentText("有新消息")
                    .setVisibility(Notification.VISIBILITY_PUBLIC)
                    .build()
                b.setPublicVersion(pub)
            }
            return b.build()
        }
        try {
            val fallback = letterAvatar(if (TextUtils.isEmpty(s.name)) s.peerId else s.name, 192, avatarColor(s.peerId))
            nm.notify(nid, make(fallback))
            notifiedIds.add(nid)
            fun loadAvatar() {
                if (s.avatar.isEmpty()) return
                ImageCache.get(app).load(accountId, s.avatar) { bmp ->
                    if (bmp != null) {
                        try { nm.notify(nid, make(bmp)) } catch (_: SecurityException) {}
                    }
                }
            }
            if (s.avatar.isNotEmpty()) {
                loadAvatar()
            } else {
                // 通知不能等网络：先用首字母立刻弹出，同时补全会话/发送者头像后再用同一通知 ID 替换。
                val b = backend(accountId)
                if (b != null) {
                    try {
                        b.enrichSession(s, object : ChatBackend.Callback<Session> {
                            override fun onOk(value: Session) {
                                if (!TextUtils.isEmpty(value?.avatar)) {
                                    s.avatar = value!!.avatar
                                    loadAvatar()
                                }
                            }
                            override fun onErr(message: String) {}
                        })
                    } catch (_: Exception) {}
                    if (s.isGroup()) {
                        try {
                            b.members(s.peerId, object : ChatBackend.Callback<List<UserInfo>> {
                                override fun onOk(value: List<UserInfo>) {
                                    val u = value?.firstOrNull { it.id == m.senderId }
                                    if (u != null && !TextUtils.isEmpty(u.avatar)) {
                                        ImageCache.get(app).load(accountId, u.avatar) { bmp ->
                                            if (bmp != null) {
                                                try { nm.notify(nid, make(bmp)) } catch (_: SecurityException) {}
                                            }
                                        }
                                    }
                                }
                                override fun onErr(message: String) {}
                            })
                        } catch (_: Exception) {}
                    }
                }
            }
            if ("image" == m.kind) {
                val url = if (!TextUtils.isEmpty(m.localPath)) m.localPath else m.mediaUrl
                if (!TextUtils.isEmpty(url)) {
                    ImageCache.get(app).load(accountId, url) { bmp ->
                        if (bmp != null) {
                            try { nm.notify(nid, make(fallback, bmp)) } catch (_: SecurityException) {}
                        }
                    }
                }
            }
        } catch (_: SecurityException) {
        }
    }

    private fun avatarColor(key: String): Int {
        val colors = intArrayOf(0xFF2F6BFF.toInt(), 0xFF00A37A.toInt(), 0xFFE4572E.toInt(), 0xFF7A4DFF.toInt(), 0xFFB8860B.toInt())
        return colors[(key.hashCode() and 0x7fffffff) % colors.size]
    }

    fun letterAvatar(name: String?, size: Int, color: Int): Bitmap {
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.color = color
        c.drawCircle(size / 2f, size / 2f, size / 2f, p)
        p.color = Color.WHITE
        p.textSize = size * 0.42f
        p.textAlign = Paint.Align.CENTER
        val letter = if (name.isNullOrEmpty()) "?" else name.substring(0, 1).uppercase()
        val r = Rect()
        p.getTextBounds(letter, 0, letter.length, r)
        c.drawText(letter, size / 2f, size / 2f - r.exactCenterY(), p)
        return bmp
    }

    fun ignoringBattery(): Boolean {
        return try {
            val pm = app.getSystemService(Context.POWER_SERVICE) as? PowerManager
            pm != null && pm.isIgnoringBatteryOptimizations(app.packageName)
        } catch (_: Exception) {
            false
        }
    }

    fun requestIgnoreBattery() {
        try {
            val pm = app.getSystemService(Context.POWER_SERVICE) as? PowerManager
            if (pm != null && !pm.isIgnoringBatteryOptimizations(app.packageName)) {
                val i = Intent(android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS)
                i.data = Uri.parse("package:" + app.packageName)
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                app.startActivity(i)
            }
        } catch (_: Exception) {
        }
    }

    fun sessionsOf(accountId: String): MutableList<Session> = db.sessions(accountId)

    fun allAccounts(): MutableList<Account> = ArrayList(accounts.accounts())

    companion object {
        @JvmStatic
        fun isStickerMessage(m: Msg): Boolean {
            return try { org.json.JSONObject(m.extra ?: "").optBoolean("sticker", false) } catch (_: Exception) { false }
        }

        @JvmStatic
        fun isLiveMessage(m: Msg): Boolean {
            return try { org.json.JSONObject(m.extra ?: "").optBoolean("live", false) } catch (_: Exception) { false }
        }

        private fun previewCard(m: Msg): String {
            return try {
                val ex = org.json.JSONObject(m.extra ?: "")
                ex.optString("cardName", m.body)
            } catch (_: Exception) { m.body }
        }

        const val ST_OFFLINE = 0
        const val ST_CONNECTING = 1
        const val ST_ONLINE = 2
        const val ST_ERROR = 3

        @Volatile
        private var instance: Core? = null

        @JvmStatic
        @Synchronized
        fun get(ctx: Context): Core {
            val appCtx = ctx.applicationContext
            var i = instance
            if (i == null || i.app !== appCtx) {
                i = Core(appCtx)
                instance = i
            }
            return i
        }

        @JvmStatic
        fun previewOf(m: Msg): String {
            return when (m.kind) {
                "image" -> if (isStickerMessage(m)) {
                    if (try { org.json.JSONObject(m.extra ?: "").optBoolean("animated", false) } catch (_: Exception) { false })
                        "[动态贴纸]" else "[贴纸]"
                } else "[图片]"
                "video" -> "[视频]"
                "audio" -> "[语音]"
                "file" -> "[文件] " + m.body
                "poll" -> "[投票] " + m.body
                "card" -> "[名片] " + previewCard(m)
                "sticker" -> "[贴纸] " + m.body
                "location" -> if (isLiveMessage(m)) "[实时位置] " + m.body else "[位置] " + m.body
                else -> {
                    if (m.kind == "image" && isStickerMessage(m)) "[贴纸]"
                    else m.body
                }
            }
        }
    }
}
