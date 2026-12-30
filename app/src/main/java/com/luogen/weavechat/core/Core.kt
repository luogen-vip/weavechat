package com.luogen.weavechat.core

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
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
import com.luogen.weavechat.ui4.InboxActivity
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
    }

    @JvmField val accounts: AccountStore = AccountStore(app)
    @JvmField val db: MsgStore = MsgStore.get(app)

    private val backends = ConcurrentHashMap<String, ChatBackend>()
    private val states = ConcurrentHashMap<String, Int>()
    private val listeners = CopyOnWriteArrayList<Listener>()

    @JvmField
    @Volatile
    var openPeer: String? = null      // 当前正在看的会话（用于免打扰判断）
    var openAccount: String? = null   // 当前打开会话所属账号，避免另一个账号的同名会话被误判为“正在看”

    private val lastNotify = java.util.concurrent.ConcurrentHashMap<String, Long>()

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
        for (a in accounts.accounts()) {
            if (a.autoConnect) connect(a)
        }
    }

    fun connect(a: Account) {
        ensureBackend(a).connect()
    }

    fun disconnect(accountId: String) {
        backends[accountId]?.disconnect()
    }

    fun logout(a: Account) {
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
            val any = accounts.accounts().any { it.autoConnect }
            val i = android.content.Intent(app, com.luogen.weavechat.service.LinkService::class.java)
            if (!any) app.stopService(i)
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

    fun sendText(a: Account, s: Session, text: String): Msg {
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
        db.insert(m)
        db.touchSession(a.id, s.peerId, text, m.ts, false)
        for (l in listeners) l.onMessagesChanged(a.id, s.peerId)
        ensureBackend(a).sendText(s, text, m)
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
            m.replyBody = target.body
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
        db.insert(m)
        db.touchSession(a.id, s.peerId, "🎙 语音", m.ts, false)
        for (l in listeners) l.onMessagesChanged(a.id, s.peerId)
        ensureBackend(a).sendAudio(s, f, m)
        return m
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
        // 自己发出去的消息被服务器回显时，绝不能当“别人发来的”消息再入库/通知一次
        val self = accounts.get(accountId)
        var unread = incUnread
        if (self != null && (m.outgoing || self.userId == m.senderId)) {
            m.outgoing = true
            unread = false
        }
        val s = ensureSession(accountId, peerId, sessionName, sessionKind)
        db.insert(m)
        val preview = previewOf(m)
        db.touchSession(accountId, peerId, preview, m.ts, unread)
        for (l in listeners) l.onMessagesChanged(accountId, peerId)
        for (l in listeners) l.onSessionsChanged()
        if (unread && !isOpen(accountId, peerId)) notifyMessage(accountId, s, m, preview)
        return m
    }

    fun isOpen(accountId: String, peerId: String): Boolean =
        accountId == openAccount && peerId == openPeer

    fun refreshSessions() {
        for (l in listeners) l.onSessionsChanged()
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
        for (l in listeners) l.onConnectionChanged(null, -1, text)
    }

    // ---------------- 通知 ----------------

    /** 会话级静音只影响这台手机的通知，不改服务器状态，也不影响对方发消息。 */
    fun isSessionMuted(accountId: String, peerId: String): Boolean =
        app.getSharedPreferences("weavechat-notify", Context.MODE_PRIVATE)
            .getBoolean("mute:$accountId|$peerId", false)

    fun setSessionMuted(accountId: String, peerId: String, muted: Boolean) {
        app.getSharedPreferences("weavechat-notify", Context.MODE_PRIVATE).edit()
            .putBoolean("mute:$accountId|$peerId", muted).apply()
    }

    private fun notifyMessage(accountId: String, s: Session, m: Msg, preview: String) {
        if (isSessionMuted(accountId, s.peerId)) return
        if (!accounts.notifyEnabled()) return
        val now = System.currentTimeMillis()
        // 同一个会话 0.7 秒内只弹一条，不同会话之间不互相吞掉。
        val key = accountId + "|" + s.peerId
        if (now - (lastNotify[key] ?: 0L) < 700) return
        lastNotify[key] = now
        val nm = app.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val ch = NotificationChannel("msg", "新消息", NotificationManager.IMPORTANCE_HIGH)
        ch.setShowBadge(true)
        ch.enableVibration(true)
        nm.createNotificationChannel(ch)

        val it = Intent(app, ThreadActivity::class.java)
        it.putExtra("account", accountId)
        it.putExtra("peer", s.peerId)
        it.putExtra("name", s.name)
        it.putExtra("kind", s.kind)
        it.putExtra("msgId", m.msgId)
        it.flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        val pi = PendingIntent.getActivity(
            app, (accountId + s.peerId).hashCode(), it,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val nid = (accountId + s.peerId).hashCode()
        fun make(icon: Bitmap?, big: Bitmap? = null): Notification {
            val b = if (Build.VERSION.SDK_INT >= 26) {
                Notification.Builder(app, "msg")
            } else {
                Notification.Builder(app)
            }
            val who = if (s.isGroup() && !TextUtils.isEmpty(m.senderName)) m.senderName + "：" else ""
            val text = who + preview
            b.setSmallIcon(com.luogen.weavechat.R.drawable.ic_notification)
                .setContentTitle(if (TextUtils.isEmpty(s.name)) s.peerId else s.name)
                .setContentText(if (text.length > 120) text.substring(0, 120) + "…" else text)
                .setAutoCancel(true)
                .setContentIntent(pi)
                .setCategory(Notification.CATEGORY_MESSAGE)
                .setPriority(Notification.PRIORITY_HIGH)
            if (icon != null) b.setLargeIcon(icon)
            if (big != null) {
                b.setStyle(
                    Notification.BigPictureStyle()
                        .bigPicture(big)
                        .setSummaryText(if (TextUtils.isEmpty(s.name)) s.peerId else s.name)
                )
            }
            return b.build()
        }
        try {
            val fallback = letterAvatar(if (TextUtils.isEmpty(s.name)) s.peerId else s.name, 192, avatarColor(s.peerId))
            nm.notify(nid, make(fallback))
            if (s.avatar.isNotEmpty()) {
                ImageCache.get(app).load(accountId, s.avatar) { bmp ->
                    if (bmp != null) {
                        try { nm.notify(nid, make(bmp)) } catch (_: SecurityException) {}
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
                "image" -> "[图片]"
                "video" -> "[视频]"
                "audio" -> "[语音]"
                "file" -> "[文件] " + m.body
                "poll" -> "[投票] " + m.body
                "location" -> "[位置] " + m.body
                else -> m.body
            }
        }
    }
}
