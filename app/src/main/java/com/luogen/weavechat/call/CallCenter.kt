package com.luogen.weavechat.call

import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import com.luogen.weavechat.core.Account
import com.luogen.weavechat.core.Core
import com.luogen.weavechat.core.Session
import com.luogen.weavechat.proto.ChatBackend
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/**
 * 通话状态与信令的总入口。
 *
 * 媒体完全不在这里做：这里只负责“谁在呼叫谁、SDP/ICE 怎么穿过 Matrix/XMPP 到对面”，
 * 真正的音视频在 CallActivity 里由 WebRtcEngine 建立。这样通知、锁屏接听和通话页
 * 可以共用一套状态，不会出现“通知能接、页面接不了”的两套逻辑。
 */
object CallCenter {
    const val INVITE = "m.call.invite"
    const val ANSWER = "m.call.answer"
    const val CANDIDATES = "m.call.candidates"
    const val HANGUP = "m.call.hangup"
    const val REJECT = "m.call.reject"
    const val REACTION = "m.call.reaction"
    const val CHAT = "m.call.chat"
    const val CAMERA = "m.call.camera"

    class Call(
        val accountId: String,
        val roomId: String,
        val callId: String,
        val peerId: String,
        val peerName: String,
        val video: Boolean,
        val incoming: Boolean,
        val offerSdp: String?,
        val group: Boolean = false,
        val hostParty: String = "",
        val createdAt: Long = System.currentTimeMillis()
    ) {
        @Volatile var answered: Boolean = false
        @Volatile var connected: Boolean = false
        @Volatile var remoteAnswer: String? = null
        @Volatile var ended: Boolean = false
        val pendingIce: MutableList<JSONObject> = ArrayList()
        @Volatile var muted: Boolean = false
        @Volatile var cameraOff: Boolean = false
        @Volatile var speaker: Boolean = false
        @Volatile var connectedAt: Long = 0L
    }

    interface Listener {
        fun onRemoteAnswer(sdp: String)
        fun onRemoteIce(candidate: JSONObject)
        fun onRemoteReaction(sender: String, emoji: String)
        fun onRemoteChat(sender: String, text: String) {}
        fun onEnded(reason: String)
        fun onConnected()
        fun onPeerJoined(peerId: String, partyId: String) {}
        fun onPeerLeft(peerId: String) {}
        fun onOffer(peerId: String, sdp: String) {}
        fun onOfferParty(peerId: String, sdp: String, partyId: String) { onOffer(peerId, sdp) }
        fun onAnswer(peerId: String, sdp: String) {}
        fun onRemoteIceFrom(peerId: String, candidate: JSONObject) {}
        /** 对方开/关摄像头：关了就显示真实头像，不留黑块。 */
        fun onRemoteCamera(sender: String, on: Boolean) {}
    }

    @Volatile private var app: Context? = null
    @Volatile var current: Call? = null

    /** 通话信令发送放到单线程：ICE 候选回调在主线程，这里不能再去读数据库。 */
    private val sendIo = java.util.concurrent.Executors.newSingleThreadExecutor { r ->
        Thread(r, "call-send").apply { isDaemon = true }
    }
    @Volatile var listener: Listener? = null
    private val main = Handler(Looper.getMainLooper())

    fun install(ctx: Context) {
        app = ctx.applicationContext
        CallNotifications.install(ctx.applicationContext)
    }

    private fun core(): Core? = app?.let { Core.get(it) }

    fun startOutgoing(ctx: Context, account: Account, session: Session, video: Boolean) {
        if (!account.isMatrix() && !account.isXmpp()) return
        val backend = try { core()?.ensureBackend(account) } catch (e: Exception) {
            CallUi.toast(ctx, "账号还没连上，先等连接完成")
            return
        } ?: return
        if (!backend.supportsCalls()) {
            CallUi.toast(ctx, "当前协议或服务器不支持通话")
            return
        }
        if (current != null) {
            CallUi.toast(ctx, "已经在通话中")
            return
        }
        val callId = UUID.randomUUID().toString()
        val peer = if (session.isGroup()) session.peerId else session.address()
        val call = Call(
            accountId = account.id,
            roomId = session.peerId,
            callId = callId,
            peerId = peer,
            peerName = if (session.name.isNotEmpty()) session.name else peer,
            video = video,
            incoming = false,
            offerSdp = null,
            group = session.isGroup(),
            hostParty = account.userId + ":" + callId
        )
        current = call
        if (!call.group) main.postDelayed({ timeout(call, false) }, 60_000)
        val cls = if (call.group) GroupCallActivity::class.java else CallActivity::class.java
        val i = Intent(ctx, cls)
            .putExtra("account", account.id)
            .putExtra("room", session.peerId)
            .putExtra("callId", callId)
            .putExtra("video", video)
            .putExtra("group", call.group)
            .putExtra("incoming", false)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        ctx.startActivity(i)
    }

    /** 后端从 timeline / XMPP 扩展里解出通话事件后统一送到这里。
     *  同步线程只负责解析，真正的通知/WebRTC 操作必须切回主线程，
     *  否则通话信令会卡住整个账号的消息同步。 */
    fun onCallEvent(accountId: String, roomId: String, type: String, content: JSONObject, sender: String) {
        val copy = try { JSONObject(content.toString()) } catch (_: Exception) { content }
        main.post { handleCallEvent(accountId, roomId, type, copy, sender) }
    }

    private fun handleCallEvent(accountId: String, roomId: String, type: String, content: JSONObject, sender: String) {
        val c = core() ?: return
        val acc = c.accounts.get(accountId) ?: return
        if (sender == acc.userId) return
        val callId = content.optString("call_id")
        if (callId.isEmpty()) return
        val myParty = acc.userId + ":" + callId
        val toParty = content.optString("to_party")
        if (toParty.isNotEmpty() && toParty != myParty) return
        val call = current
        when (type) {
            INVITE -> {
                val offer = content.optJSONObject("offer")?.optString("sdp").orEmpty()
                val video = content.optBoolean("video", false)
                val group = content.optBoolean("group", false)
                val sentAt = content.optLong("ts", 0L)
                if (sentAt > 0 && System.currentTimeMillis() - sentAt > 90_000L) return
                if (offer.isEmpty() && !group) return
                if (call != null && call.callId != callId) {
                    // 忙线：真实回一条 reject，不让对方一直响。
                    if (c.db.session(accountId, roomId) == null) {
                        c.ensureSession(accountId, roomId, roomId, if (group) "group" else "dm")
                    }
                    val busy = JSONObject()
                    busy.put("call_id", callId)
                    busy.put("party_id", acc.userId + ":" + callId)
                    busy.put("reason", "busy")
                    rawSend(c, accountId, roomId, REJECT, busy)
                    return
                }
                if (call != null && call.callId == callId) return
                val sess = c.db.session(accountId, roomId)
                    ?: c.ensureSession(accountId, roomId, roomId, if (group) "group" else "dm")
                val peerName = if (sess.name.isNotEmpty()) sess.name else roomId
                val incoming = Call(
                    accountId = accountId,
                    roomId = roomId,
                    callId = callId,
                    peerId = sender,
                    peerName = peerName,
                    video = video,
                    incoming = true,
                    offerSdp = if (offer.isEmpty()) null else offer,
                    group = group,
                    hostParty = content.optString("party_id", sender + ":" + callId)
                )
                current = incoming
                app?.let {
                    CallNotifications.showIncoming(it, incoming)
                    // Android 8+ 来电必须在响铃期间有前台服务，否则后台/锁屏时通知
                    // 很容易被系统延后，用户听到铃声时已经晚了，甚至只剩挂断结果。
                    CallService.start(it)
                }
                main.postDelayed({ timeout(incoming, true) }, 60_000)
            }
            "m.call.join" -> {
                if (call == null || call.callId != callId || !call.group) return
                val party = content.optString("party_id", sender + ":" + callId)
                listener?.onPeerJoined(sender, party)
            }
            "m.call.offer" -> {
                if (call == null || call.callId != callId || !call.group) return
                val sdp = content.optJSONObject("offer")?.optString("sdp").orEmpty()
                if (sdp.isNotEmpty()) listener?.onOfferParty(sender, sdp, content.optString("party_id"))
            }
            ANSWER -> {
                if (call == null || call.callId != callId) return
                val sdp = content.optJSONObject("answer")?.optString("sdp").orEmpty()
                if (sdp.isEmpty()) return
                call.remoteAnswer = sdp
                call.answered = true
                if (call.connectedAt == 0L) call.connectedAt = System.currentTimeMillis()
                if (call.group) listener?.onAnswer(sender, sdp) else listener?.onRemoteAnswer(sdp)
            }
            CANDIDATES -> {
                if (call == null || call.callId != callId) return
                val arr = content.optJSONArray("candidates") ?: JSONArray()
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    synchronized(call.pendingIce) { call.pendingIce.add(o) }
                    if (call.group) listener?.onRemoteIceFrom(sender, o) else listener?.onRemoteIce(o)
                }
            }
            "m.call.leave" -> {
                if (call == null || call.callId != callId || !call.group) return
                listener?.onPeerLeft(sender)
            }
            HANGUP, REJECT -> {
                if (call == null || call.callId != callId) return
                if (call.group && type == REJECT) {
                    listener?.onPeerLeft(sender)
                    return
                }
                val raw = content.optString("reason", if (type == REJECT) "declined" else "hangup")
                val reason = when (raw) {
                    "declined", "user_rejected" -> "对方已拒绝"
                    "busy" -> "对方忙线"
                    "timeout", "invite_timeout" -> "对方无应答"
                    "hangup", "user_hangup" -> "对方已挂断"
                    "ice_failed" -> "网络连接失败，通话已结束"
                    "unknown_error" -> "通话出错，已结束"
                    else -> if (raw.isBlank()) "通话已结束" else raw
                }
                listener?.onEnded(reason)
                finish(call, reason)
            }
            REACTION -> {
                if (call == null || call.callId != callId) return
                listener?.onRemoteReaction(sender, content.optString("emoji"))
            }
            CHAT -> {
                if (call == null || call.callId != callId) return
                val text = content.optString("text")
                if (text.isNotBlank()) listener?.onRemoteChat(sender, text)
            }
            CAMERA -> {
                if (call == null || call.callId != callId) return
                listener?.onRemoteCamera(sender, content.optBoolean("on", true))
            }
        }
    }

    fun send(call: Call, type: String, content: JSONObject, cb: ChatBackend.Callback<String>? = null) {
        sendIo.execute {
            val c = core() ?: return@execute
            val payload = JSONObject(content.toString())
            payload.put("call_id", call.callId)
            payload.put("ts", System.currentTimeMillis())
            payload.put("party_id", (c.accounts.get(call.accountId)?.userId ?: "") + ":" + call.callId)
            // 标准 Matrix 1:1 通话邀请需要数字 version 和 lifetime；Element 等客户端
            // 缺少/类型不对时会直接丢弃邀请，表现就是“打过去完全没反应”。
            payload.put("version", 1)
            if (type == INVITE) {
                payload.put("lifetime", 60_000L)
            }
            rawSend(c, call.accountId, call.roomId, type, payload, cb)
        }
    }

    private fun rawSend(
        core: Core, accountId: String, roomId: String, type: String, content: JSONObject,
        cb: ChatBackend.Callback<String>? = null
    ) {
        val acc = core.accounts.get(accountId) ?: return
        val session = core.db.session(accountId, roomId) ?: Session().also {
            it.accountId = accountId
            it.peerId = roomId
            it.kind = "dm"
            it.name = roomId
        }
        val backend = try { core.backend(accountId) ?: core.ensureBackend(acc) } catch (e: Exception) {
            cb?.onErr(e.message ?: "账号未连接")
            return
        }
        backend.sendCallEvent(session, type, content, object : ChatBackend.Callback<String> {
            override fun onOk(value: String) { cb?.onOk(value) }
            override fun onErr(message: String) { cb?.onErr(message) }
        })
    }

    private fun timeout(call: Call, incoming: Boolean) {
        if (current !== call || call.answered || call.ended || call.connected) return
        val c = JSONObject()
        c.put("reason", "timeout")
        if (call.group && call.hostParty.isNotEmpty() && incoming) c.put("to_party", call.hostParty)
        send(call, if (incoming) REJECT else HANGUP, c)
        val reason = if (incoming) "未接听" else "对方无应答"
        listener?.onEnded(reason)
        finish(call, reason)
    }

    /** 回到一个仍在进行的通话：不重新接听、不改状态，只是把通话页放到最前。 */
    fun openCurrent(ctx: Context) {
        val call = current ?: return
        if (call.ended) return
        val cls = if (call.group) GroupCallActivity::class.java else CallActivity::class.java
        val i = Intent(ctx, cls)
            .putExtra("account", call.accountId)
            .putExtra("room", call.roomId)
            .putExtra("callId", call.callId)
            .putExtra("video", call.video)
            .putExtra("group", call.group)
            .putExtra("incoming", call.incoming)
            .addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
        try {
            ctx.startActivity(i)
        } catch (_: Exception) {
            CallUi.toast(ctx, "通话已经结束")
        }
    }

    fun accept(ctx: Context, call: Call) {        call.answered = true
        if (call.connectedAt == 0L) call.connectedAt = System.currentTimeMillis()
        CallNotifications.cancel(ctx, call)
        val cls = if (call.group) GroupCallActivity::class.java else CallActivity::class.java
        val i = Intent(ctx, cls)
            .putExtra("account", call.accountId)
            .putExtra("room", call.roomId)
            .putExtra("callId", call.callId)
            .putExtra("video", call.video)
            .putExtra("group", call.group)
            .putExtra("incoming", true)
            .putExtra("answer", true)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        ctx.startActivity(i)
    }

    fun decline(ctx: Context, call: Call) {
        val c = JSONObject()
        c.put("reason", "declined")
        if (call.group && call.hostParty.isNotEmpty()) c.put("to_party", call.hostParty)
        send(call, REJECT, c)
        finish(call, "已拒绝")
    }

    fun leaveGroup(call: Call) {
        val c = JSONObject()
        c.put("reason", "leave")
        send(call, "m.call.leave", c)
        finish(call, "已退出通话")
    }

    fun hangup(ctx: Context, call: Call, reason: String = "hangup") {
        val c = JSONObject()
        c.put("reason", reason)
        send(call, HANGUP, c)
        finish(call, "已挂断")
    }

    fun finish(call: Call, reason: String = "通话已结束") {
        if (call.ended) return
        call.ended = true
        if (current?.callId == call.callId) current = null
        writeCallRecord(call, reason)
        app?.let {
            CallNotifications.cancel(it, call)
            CallService.stop(it)
        }
    }

    /** 通话结束后在会话里留一条真实记录：类型、时长、结果都能看到。 */
    private fun writeCallRecord(call: Call, reason: String) {
        val c = core() ?: return
        try {
            val sess = c.db.session(call.accountId, call.roomId) ?: return
            val m = com.luogen.weavechat.core.Msg()
            m.accountId = call.accountId
            m.peerId = call.roomId
            m.senderId = if (call.incoming) call.peerId else (c.accounts.get(call.accountId)?.userId ?: "")
            m.senderName = if (call.incoming) call.peerName else "你"
            m.ts = System.currentTimeMillis()
            m.outgoing = !call.incoming
            m.kind = "call"
            m.state = "sent"
            val sec = if (call.connectedAt > 0) ((m.ts - call.connectedAt) / 1000).coerceAtLeast(0) else 0
            val type = if (call.video) "视频通话" else "语音通话"
            val dur = if (sec > 0) String.format("%d:%02d", sec / 60, sec % 60) else ""
            m.body = if (sec > 0) type + " · " + dur else type + " · " + reason
            val ex = JSONObject()
            ex.put("call", true)
            ex.put("video", call.video)
            ex.put("group", call.group)
            ex.put("incoming", call.incoming)
            ex.put("duration", sec)
            ex.put("reason", reason)
            m.extra = ex.toString()
            c.db.insert(m)
            val last = c.db.lastMessage(call.accountId, call.roomId)
            if (last != null) {
                sess.lastTs = last.ts
                val missed = call.incoming && !call.answered
                sess.lastText = when {
                    missed -> "未接" + type
                    !call.incoming -> "你发起了" + type
                    else -> "收到" + type
                }
                c.db.upsertSession(sess)
            }
            c.refreshSessions()
            c.refreshMessages(call.accountId, call.roomId)
            // 未接来电不能只在聊天里留一条灰记录：通知栏也要提示，
            // 否则用户锁屏没看到响铃就完全不知道错过了什么。
            val missed = call.incoming && !call.answered &&
                (reason.contains("未接") || reason.contains("无应答"))
            if (missed) c.notifyMissedCall(call.accountId, sess, call.video, true)
        } catch (_: Exception) {
        }
    }

    fun sendReaction(call: Call, emoji: String) {
        val c = JSONObject()
        c.put("emoji", emoji)
        send(call, REACTION, c)
    }

    fun sendChat(call: Call, text: String) {
        val c = JSONObject()
        c.put("text", text)
        send(call, CHAT, c)
    }
}
