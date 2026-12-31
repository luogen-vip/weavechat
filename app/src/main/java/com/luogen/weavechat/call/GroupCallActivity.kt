package com.luogen.weavechat.call

import android.Manifest
import android.app.Activity
import android.app.PictureInPictureParams
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Color
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Rational
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.luogen.weavechat.core.Account
import com.luogen.weavechat.core.Core
import com.luogen.weavechat.core.Session
import com.luogen.weavechat.core.UserInfo
import com.luogen.weavechat.proto.ChatBackend
import com.luogen.weavechat.ui4.Glyph
import com.luogen.weavechat.ui4.IconView
import com.luogen.weavechat.ui4.Theme
import com.luogen.weavechat.ui4.Ui
import com.luogen.weavechat.util.ImageCache
import org.json.JSONArray
import org.json.JSONObject
import org.webrtc.SurfaceViewRenderer

/** 群组音视频通话页：mesh 连接每个成员，界面按成员数量自动铺格子。 */
class GroupCallActivity : Activity(), CallCenter.Listener {
    private lateinit var core: Core
    private lateinit var account: Account
    private lateinit var session: Session
    private lateinit var call: CallCenter.Call
    private var engine: MeshEngine? = null
    private lateinit var grid: LinearLayout
    private var state: TextView? = null
    private var timer: TextView? = null
    private var incomingBar: LinearLayout? = null
    private var controls: LinearLayout? = null
    private var micBtn: LinearLayout? = null
    private var camBtn: LinearLayout? = null
    private var switchBtn: LinearLayout? = null
    private var localRenderer: SurfaceViewRenderer? = null
    private var localCell: View? = null
    private var speakerBtn: LinearLayout? = null
    private val cells = HashMap<String, SurfaceViewRenderer>()
    private val parties = java.util.concurrent.ConcurrentHashMap<String, String>()
    private val names = HashMap<String, String>()
    private val labels = HashMap<String, TextView>()
    private val avatars = HashMap<String, Ui.Avatar>()
    private val memberAvatars = HashMap<String, String>()
    private val videoSeen = HashSet<String>()
    private val earlyIce = HashMap<String, MutableList<JSONObject>>()
    private var overlay: View? = null
    private var speakerOn = false
    private var focus: AudioFocusRequest? = null
    private var started = false
    private var connectedAt = 0L
    private var chatBubble: View? = null
    private val main = Handler(Looper.getMainLooper())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        core = Core.get(this)
        val aid = intent.getStringExtra("account").orEmpty()
        val rid = intent.getStringExtra("room").orEmpty()
        val cid = intent.getStringExtra("callId").orEmpty()
        val acc = core.accounts.get(aid)
        val sess = core.db.session(aid, rid)
        val cur = CallCenter.current
        if (acc == null || sess == null || cur == null || cur.callId != cid) {
            CallUi.toast(this, "通话已经结束"); finish(); return
        }
        account = acc; session = sess; call = cur
        CallCenter.listener = this
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (Build.VERSION.SDK_INT >= 27) { setShowWhenLocked(true); setTurnScreenOn(true) }
        build()
        loadNames()
        enterAudio()
        if (call.incoming && !call.answered && !intent.getBooleanExtra("answer", false)) {
            incomingBar?.visibility = View.VISIBLE
            controls?.visibility = View.GONE
            state?.text = "群通话邀请"
        } else {
            call.answered = true
            CallNotifications.cancel(this, call)
            incomingBar?.visibility = View.GONE
            controls?.visibility = View.VISIBLE
            askStart()
        }
    }

    private fun build() {
        val root = Ui.col(this)
        root.setBackgroundColor(0xFF0A0B0E.toInt())

        val top = Ui.row(this)
        top.setPadding(Ui.dp(this, 14f), Ui.dp(this, 16f), Ui.dp(this, 14f), 0)
        top.addView(icon(Glyph.BACK, "返回") { leave() }, LinearLayout.LayoutParams(Ui.dp(this, 46f), Ui.dp(this, 46f)))
        val box = Ui.col(this)
        box.setPadding(Ui.dp(this, 10f), 0, 0, 0)
        box.addView(Ui.title(this, call.peerName, 17f, 0xFFF3F4F7.toInt()))
        state = Ui.mono(this, "群通话", 10.5f, 0xFF9AA1AE.toInt())
        box.addView(state)
        top.addView(box, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        timer = Ui.mono(this, "00:00", 13f, 0xFFD8F24E.toInt())
        top.addView(timer)
        root.addView(top)

        grid = Ui.col(this)
        grid.gravity = Gravity.CENTER
        root.addView(grid, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        val bottom = Ui.col(this)
        bottom.setPadding(Ui.dp(this, 14f), 0, Ui.dp(this, 14f), Ui.dp(this, 22f))
        val tools = Ui.row(this)
        tools.gravity = Gravity.CENTER
        tools.addView(icon(Glyph.CHAT, "打字") { openChat() }, LinearLayout.LayoutParams(0, Ui.dp(this, 66f), 1f))
        tools.addView(icon(Glyph.SMILE, "表情") { openReactions() }, LinearLayout.LayoutParams(0, Ui.dp(this, 66f), 1f))
        micBtn = icon(Glyph.MIC, "麦克风") { toggleMic() }
        tools.addView(micBtn, LinearLayout.LayoutParams(0, Ui.dp(this, 66f), 1f))
        if (call.video) {
            camBtn = icon(Glyph.CAMERA, "摄像头") { toggleCam() }
            tools.addView(camBtn, LinearLayout.LayoutParams(0, Ui.dp(this, 66f), 1f))
            switchBtn = icon(Glyph.SWITCH, "切换") { engine?.switchCamera() }
            tools.addView(switchBtn, LinearLayout.LayoutParams(0, Ui.dp(this, 66f), 1f))
        }
        speakerBtn = icon(Glyph.SPEAKER, "扬声器") { toggleSpeaker() }
        tools.addView(speakerBtn, LinearLayout.LayoutParams(0, Ui.dp(this, 66f), 1f))
        bottom.addView(tools)
        bottom.addView(Ui.spacer(this, 10f))
        val hang = Ui.primary(this, if (isHost()) "结束群通话" else "退出群通话", Runnable {
            if (isHost()) CallCenter.hangup(this, call) else CallCenter.leaveGroup(call)
            finish()
        })
        hang.background = Theme.panel(this, Theme.DANGER, Theme.LINE, 13f, 1.5f, 4f)
        hang.setTextColor(Color.WHITE)
        bottom.addView(hang)
        controls = bottom
        root.addView(bottom)

        val inc = Ui.row(this)
        inc.gravity = Gravity.CENTER
        inc.setPadding(Ui.dp(this, 18f), 0, Ui.dp(this, 18f), Ui.dp(this, 30f))
        val no = Ui.primary(this, "拒绝", Runnable { CallCenter.decline(this, call); finish() })
        no.background = Theme.panel(this, Theme.DANGER, Theme.LINE, 13f, 1.5f, 4f)
        no.setTextColor(Color.WHITE)
        val yes = Ui.primary(this, "加入群通话", Runnable { answer() })
        yes.background = Theme.panel(this, Theme.ACCENT, Theme.LINE, 13f, 1.5f, 4f)
        val lp1 = LinearLayout.LayoutParams(0, Ui.dp(this, 56f), 1f); lp1.rightMargin = Ui.dp(this, 10f)
        val lp2 = LinearLayout.LayoutParams(0, Ui.dp(this, 56f), 1f); lp2.leftMargin = Ui.dp(this, 10f)
        inc.addView(no, lp1); inc.addView(yes, lp2)
        incomingBar = inc
        inc.visibility = View.GONE
        root.addView(inc)

        setContentView(root)
        Ui.insets(root)
        main.post(tick)
    }

    private val tick = object : Runnable {
        override fun run() {
            if (connectedAt > 0) {
                val s = (System.currentTimeMillis() - connectedAt) / 1000
                timer?.text = String.format("%02d:%02d", s / 60, s % 60)
            }
            main.postDelayed(this, 1000)
        }
    }

    private fun icon(g: Glyph, label: String, click: () -> Unit): LinearLayout {
        val box = Ui.col(this)
        box.gravity = Gravity.CENTER
        val holder = FrameLayout(this)
        val ic = IconView(this).glyph(g).color(0xFFF3F4F7.toInt()).stroke(2.1f)
        holder.addView(ic, FrameLayout.LayoutParams(Ui.dp(this, 22f), Ui.dp(this, 22f), Gravity.CENTER))
        holder.background = Theme.panel(this, 0x3315171C, 0x66E9EBF0, 24f, 1.2f, 0f)
        box.addView(holder, LinearLayout.LayoutParams(Ui.dp(this, 46f), Ui.dp(this, 46f)))
        val t = Ui.mono(this, label, 9f, 0xFF9AA1AE.toInt()); t.gravity = Gravity.CENTER
        box.addView(t)
        box.setOnClickListener { click() }
        return box
    }

    private fun answer() {
        call.answered = true
        CallNotifications.cancel(this, call)
        incomingBar?.visibility = View.GONE
        controls?.visibility = View.VISIBLE
        askStart()
    }

    private fun askStart() {
        if (started) return
        val need = ArrayList<String>()
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) need.add(Manifest.permission.RECORD_AUDIO)
        if (call.video && checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) need.add(Manifest.permission.CAMERA)
        if (need.isNotEmpty()) { requestPermissions(need.toTypedArray(), 72); return }
        startEngine(call.video && checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != 72) return
        var audio = false; var cam = false
        for (i in permissions.indices) {
            if (permissions[i] == Manifest.permission.RECORD_AUDIO) audio = grantResults[i] == PackageManager.PERMISSION_GRANTED
            if (permissions[i] == Manifest.permission.CAMERA) cam = grantResults[i] == PackageManager.PERMISSION_GRANTED
        }
        if (!audio) {
            CallUi.toast(this, "没有麦克风权限")
            if (isHost()) CallCenter.hangup(this, call) else CallCenter.leaveGroup(call)
            finish()
            return
        }
        if (call.video && !cam) CallUi.toast(this, "没有摄像头权限，以语音加入")
        startEngine(call.video && cam)
    }

    private fun startEngine(video: Boolean) {
        if (started) return
        started = true
        if (!video) {
            camBtn?.visibility = View.GONE
            switchBtn?.visibility = View.GONE
            localCell?.visibility = View.GONE
        }
        CallService.start(this)
        val e = MeshEngine(this, video, object : MeshEngine.Listener {
            override fun onOffer(peerId: String, sdp: String) {
                val c = JSONObject()
                c.put("to_party", parties[peerId] ?: (peerId + ":" + call.callId))
                c.put("offer", JSONObject().put("type", "offer").put("sdp", sdp))
                CallCenter.send(call, "m.call.offer", c)
            }
            override fun onAnswer(peerId: String, sdp: String) {
                val c = JSONObject()
                c.put("to_party", parties[peerId] ?: (peerId + ":" + call.callId))
                c.put("answer", JSONObject().put("type", "answer").put("sdp", sdp))
                CallCenter.send(call, CallCenter.ANSWER, c)
            }
            override fun onIce(peerId: String, candidate: JSONObject) {
                val c = JSONObject()
                c.put("candidates", JSONArray().put(candidate))
                c.put("to_party", parties[peerId] ?: (peerId + ":" + call.callId))
                CallCenter.send(call, CallCenter.CANDIDATES, c)
            }
            override fun onConnected(peerId: String) {
                runOnUiThread {
                    if (connectedAt == 0L) connectedAt = System.currentTimeMillis()
                    call.connected = true
                    CallService.start(this@GroupCallActivity)
                    state?.text = "群通话中 · " + (cells.size + 1) + " 人"
                }
            }
            override fun onRemoteVideo(peerId: String) {
                runOnUiThread {
                    videoSeen.add(peerId)
                    avatars[peerId]?.visibility = View.GONE
                }
            }
            override fun onInfo(message: String) {
                runOnUiThread { CallUi.toast(this@GroupCallActivity, message) }
            }

            override fun onLocalVideo() {
                runOnUiThread {
                    if (!call.video || call.cameraOff) return@runOnUiThread
                    localRenderer?.visibility = View.VISIBLE
                    avatars["local"]?.visibility = View.GONE
                }
            }
            override fun onFailed(peerId: String, reason: String) {
                runOnUiThread {
                    if (peerId.isEmpty()) {
                        state?.text = reason
                        localRenderer?.visibility = View.GONE
                        avatars["local"]?.visibility = View.VISIBLE
                    }
                }
            }
        })
        engine = e
        e.start()
        for (p in cells.keys.toList()) flushIce(p)
        if (video) {
            addLocalCell()
            e.bindLocal(localRenderer)
        }
        state?.text = if (isHost()) "正在等待成员加入…" else "正在加入群通话…"
        if (!call.incoming) {
            val c = JSONObject()
            c.put("group", true)
            c.put("video", call.video)
            CallCenter.send(call, CallCenter.INVITE, c)
        } else {
            val c = JSONObject()
            c.put("group", true)
            CallCenter.send(call, "m.call.join", c)
        }
    }

    private fun loadAvatar(v: Ui.Avatar, url: String?) {
        if (url.isNullOrEmpty()) return
        val hit = ImageCache.get(this).peek(url)
        if (hit != null) {
            v.bitmap(hit)
            return
        }
        ImageCache.get(this).load(account.id, url) { bmp ->
            if (bmp != null) runOnUiThread { v.bitmap(bmp) }
        }
    }

    private fun addLocalCell() {
        if (localCell != null) return
        val cell = FrameLayout(this)
        val r = SurfaceViewRenderer(this)
        r.setBackgroundColor(0xFF15171C.toInt())
        localRenderer = r
        cell.addView(r, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        val av = Ui.Avatar(this)
        av.set(account.displayName.ifEmpty { account.shortName() })
        loadAvatar(av, account.avatarUrl)
        cell.addView(av, FrameLayout.LayoutParams(Ui.dp(this, 62f), Ui.dp(this, 62f), Gravity.CENTER))
        avatars["local"] = av
        // 视频时也先显示头像，等 onLocalVideo 回调（摄像头真正开始采集）再撤掉；
        // 摄像头失败就一直留头像，不留黑块。语音群通话则始终显示头像。
        av.visibility = View.VISIBLE
        val label = Ui.mono(this, "我", 10f, 0xFFF3F4F7.toInt())
        label.setBackgroundColor(0x66000000)
        label.setPadding(Ui.dp(this, 6f), Ui.dp(this, 3f), Ui.dp(this, 6f), Ui.dp(this, 3f))
        cell.addView(label, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.START or Gravity.BOTTOM))
        localCell = cell
        grid.addView(cell, 0, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
    }

    private fun ensureCell(peerId: String) {
        if (cells.containsKey(peerId)) return
        val cell = FrameLayout(this)
        val r = SurfaceViewRenderer(this)
        r.setBackgroundColor(0xFF15171C.toInt())
        cell.addView(r, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        val av = Ui.Avatar(this)
        av.set(names[peerId] ?: peerId)
        loadAvatar(av, memberAvatars[peerId])
        // 有画面后由 onRemoteVideo 把头像藏起来；语音通话或对方没开摄像头时一直显示头像。
        av.visibility = View.VISIBLE
        cell.addView(av, FrameLayout.LayoutParams(Ui.dp(this, 58f), Ui.dp(this, 58f), Gravity.CENTER))
        avatars[peerId] = av
        val label = Ui.mono(this, names[peerId] ?: peerId, 10f, 0xFFF3F4F7.toInt())
        labels[peerId] = label
        label.setBackgroundColor(0x66000000)
        label.setPadding(Ui.dp(this, 6f), Ui.dp(this, 3f), Ui.dp(this, 6f), Ui.dp(this, 3f))
        cell.addView(label, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.START or Gravity.BOTTOM))
        grid.addView(cell, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        cells[peerId] = r
    }

    private fun loadNames() {
        try {
            core.ensureBackend(account).members(session.peerId, object : ChatBackend.Callback<List<UserInfo>> {
                override fun onOk(value: List<UserInfo>) {
                    runOnUiThread {
                        for (u in value) {
                            if (!u.id.isNullOrEmpty()) {
                                names[u.id] = if (u.name.isNullOrEmpty()) u.id else u.name
                                memberAvatars[u.id] = u.avatar
                            }
                        }
                        for ((id, t) in labels) names[id]?.let { t.text = it }
                        for ((id, av) in avatars) {
                            if (id == "local") continue
                            av.set(names[id] ?: id)
                            loadAvatar(av, memberAvatars[id])
                        }
                    }
                }
                override fun onErr(message: String) {}
            })
        } catch (_: Exception) {}
    }

    private fun isHost(): Boolean = call.hostParty == account.userId + ":" + call.callId || !call.incoming

    override fun onPeerJoined(peerId: String, partyId: String) {
        if (peerId == account.userId) return
        parties[peerId] = partyId
        runOnUiThread {
            ensureCell(peerId)
            // 两人同时加入时不能双方都发 offer（glare 会连不上）：
            // 用户 ID 小的先发，ID 大的等对方的 offer；等不到再兜底自己发。
            if (account.userId <= peerId) {
                if (engine?.hasPeer(peerId) != true) engine?.addPeer(peerId, cells[peerId], null)
            } else {
                main.postDelayed({
                    if (!isFinishing && engine?.hasPeer(peerId) != true) {
                        engine?.addPeer(peerId, cells[peerId], null)
                    }
                }, 2500L)
            }
            flushIce(peerId)
        }
    }

    override fun onPeerLeft(peerId: String) {
        runOnUiThread {
            cells.remove(peerId)?.let { grid.removeView(it.parent as View) }
            engine?.removePeer(peerId)
            state?.text = "群通话中 · " + (cells.size + 1) + " 人"
        }
    }

    override fun onOffer(peerId: String, sdp: String) { onOfferParty(peerId, sdp, "") }

    override fun onOfferParty(peerId: String, sdp: String, partyId: String) {
        parties[peerId] = partyId.ifEmpty { peerId + ":" + call.callId }
        runOnUiThread {
            ensureCell(peerId)
            engine?.addPeer(peerId, cells[peerId], sdp)
            flushIce(peerId)
        }
    }

    override fun onAnswer(peerId: String, sdp: String) { engine?.setRemoteAnswer(peerId, sdp) }
    override fun onRemoteIceFrom(peerId: String, candidate: JSONObject) {
        val e = engine
        if (e == null || !e.hasPeer(peerId)) {
            synchronized(earlyIce) { earlyIce.getOrPut(peerId) { ArrayList() }.add(candidate) }
            return
        }
        e.addIce(peerId, candidate)
    }

    private fun flushIce(peerId: String) {
        val e = engine ?: return
        val list = synchronized(earlyIce) { earlyIce.remove(peerId) } ?: return
        for (c in list) e.addIce(peerId, c)
    }
    override fun onRemoteAnswer(sdp: String) {}
    override fun onRemoteIce(candidate: JSONObject) {}
    override fun onRemoteReaction(sender: String, emoji: String) { runOnUiThread { showReaction(emoji, names[sender] ?: sender) } }
    override fun onRemoteChat(sender: String, text: String) { runOnUiThread { showChat(text, names[sender] ?: sender) } }
    override fun onRemoteCamera(sender: String, on: Boolean) {
        runOnUiThread {
            cells[sender]?.visibility = if (on) View.VISIBLE else View.GONE
            if (!on) avatars[sender]?.visibility = View.VISIBLE
            else if (videoSeen.contains(sender)) avatars[sender]?.visibility = View.GONE
        }
    }
    override fun onEnded(reason: String) { runOnUiThread { CallUi.toast(this, reason); finish() } }
    override fun onConnected() {}

    private fun toggleMic() {
        call.muted = !call.muted
        engine?.setMuted(call.muted)
        micBtn?.alpha = if (call.muted) 0.42f else 1f
    }

    private fun toggleCam() {
        call.cameraOff = !call.cameraOff
        engine?.setCameraEnabled(!call.cameraOff)
        camBtn?.alpha = if (call.cameraOff) 0.42f else 1f
        try { CallCenter.send(call, CallCenter.CAMERA, JSONObject().put("on", !call.cameraOff)) } catch (_: Exception) {}
        localRenderer?.visibility = if (call.cameraOff) View.GONE else View.VISIBLE
        // 关闭时显示头像；重新打开先保留头像，等画面真正回来再隐藏。
        avatars["local"]?.visibility = View.VISIBLE
    }

    private fun toggleSpeaker() {
        speakerOn = !speakerOn
        (getSystemService(Context.AUDIO_SERVICE) as AudioManager).isSpeakerphoneOn = speakerOn
        speakerBtn?.alpha = if (speakerOn) 1f else 0.55f
    }

    private fun enterAudio() {
        try {
            val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
            am.mode = AudioManager.MODE_IN_COMMUNICATION
            speakerOn = call.video
            am.isSpeakerphoneOn = speakerOn
            if (Build.VERSION.SDK_INT >= 26) {
                val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE)
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build()
                    )
                    .setOnAudioFocusChangeListener { }
                    .build()
                focus = req
                am.requestAudioFocus(req)
            }
        } catch (_: Exception) {}
    }

    private fun openChat() {
        closeOverlay()
        val panel = Ui.col(this)
        panel.background = Theme.panel(this, Theme.SURF, Theme.LINE, 16f, 1.5f, 3f)
        panel.setPadding(Ui.dp(this, 14f), Ui.dp(this, 14f), Ui.dp(this, 14f), Ui.dp(this, 14f))
        val head = Ui.row(this)
        head.addView(Ui.title(this, "群通话中发消息", 16f, Theme.INK), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        head.addView(Ui.mono(this, "关闭", 11f, Theme.SUB).apply { setOnClickListener { closeOverlay() } })
        panel.addView(head)
        val f = Ui.field(this, "消息会发到群聊", "输入文字…")
        panel.addView(f.box)
        panel.addView(Ui.spacer(this, 10f))
        panel.addView(Ui.primary(this, "发送", Runnable {
            if (f.value().isNotEmpty()) { core.sendText(account, session, f.value()); closeOverlay() }
        }))
        overlay = panel
        val lp = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM)
        lp.leftMargin = Ui.dp(this, 14f); lp.rightMargin = Ui.dp(this, 14f); lp.bottomMargin = Ui.dp(this, 20f)
        (window.decorView as ViewGroup).addView(panel, lp)
    }

    private fun openReactions() {
        closeOverlay()
        val row = Ui.row(this)
        row.background = Theme.panel(this, Theme.SURF, Theme.LINE, 18f, 1.5f, 3f)
        row.setPadding(Ui.dp(this, 8f), Ui.dp(this, 8f), Ui.dp(this, 8f), Ui.dp(this, 8f))
        for (e in listOf("👍", "❤️", "😂", "😮", "😢", "👏", "🔥", "🎉")) {
            val t = Ui.text(this, e, 24f, Theme.INK)
            t.gravity = Gravity.CENTER
            t.setPadding(Ui.dp(this, 8f), Ui.dp(this, 6f), Ui.dp(this, 8f), Ui.dp(this, 6f))
            t.setOnClickListener { CallCenter.sendReaction(call, e); showReaction(e); closeOverlay() }
            row.addView(t)
        }
        overlay = row
        val lp = FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL)
        lp.bottomMargin = Ui.dp(this, 24f)
        (window.decorView as ViewGroup).addView(row, lp)
    }

    private fun showReaction(e: String, who: String = "我") {
        val t = Ui.text(this, if (who == "我") e else who + "  " + e, 22f, Color.WHITE)
        t.background = Theme.panel(this, Theme.SURF2, Theme.LINE, 22f, 1.2f, 2f)
        t.setPadding(Ui.dp(this, 14f), Ui.dp(this, 6f), Ui.dp(this, 14f), Ui.dp(this, 6f))
        (window.decorView as ViewGroup).addView(t, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
        main.postDelayed({ try { (window.decorView as ViewGroup).removeView(t) } catch (_: Exception) {} }, 1800)
    }

    private fun showChat(text: String, who: String) {
        try { chatBubble?.let { (window.decorView as ViewGroup).removeView(it) } } catch (_: Exception) {}
        val t = Ui.text(this, if (who == "我") text else who + "：" + text, 13f, Color.WHITE)
        t.background = Theme.panel(this, Theme.SURF2, Theme.ACCENT, 13f, 1.2f, 3f)
        t.setPadding(Ui.dp(this, 12f), Ui.dp(this, 9f), Ui.dp(this, 12f), Ui.dp(this, 9f))
        val lp = FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL)
        lp.bottomMargin = Ui.dp(this, 230f)
        lp.leftMargin = Ui.dp(this, 22f)
        lp.rightMargin = Ui.dp(this, 22f)
        (window.decorView as ViewGroup).addView(t, lp)
        chatBubble = t
        main.postDelayed({ try { (window.decorView as ViewGroup).removeView(t) } catch (_: Exception) {} }, 8000)
    }

    private fun closeOverlay() {
        val o = overlay ?: return
        try { (window.decorView as ViewGroup).removeView(o) } catch (_: Exception) {}
        overlay = null
    }

    private fun leave() {
        // 和 1:1 通话一样：返回聊天不挂断，聊天页显示“通话中”横幅，可再点回来。
        try {
            val i = android.content.Intent(this, com.luogen.weavechat.ui4.ThreadActivity::class.java)
                .putExtra("account", account.id)
                .putExtra("peer", session.peerId)
                .putExtra("name", if (session.name.isEmpty()) session.peerId else session.name)
                .putExtra("kind", session.kind)
                .addFlags(android.content.Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
            startActivity(i)
            return
        } catch (_: Exception) {
        }
        moveTaskToBack(true)
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (call.video && call.answered && Build.VERSION.SDK_INT >= 26 && !isFinishing) {
            try { enterPictureInPictureMode(PictureInPictureParams.Builder().setAspectRatio(Rational(9, 16)).build()) } catch (_: Exception) {}
        }
    }

    private var pipNow = false

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        pipNow = isInPictureInPictureMode
        controls?.visibility = if (isInPictureInPictureMode) View.GONE else View.VISIBLE
    }

    override fun onBackPressed() { if (overlay != null) closeOverlay() else leave() }

    override fun onDestroy() {
        super.onDestroy()
        main.removeCallbacksAndMessages(null)
        if (CallCenter.listener === this) CallCenter.listener = null
        engine?.release()
        engine = null
        try { localRenderer?.release() } catch (_: Exception) {}
        CallService.stop(this)
        try {
            val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
            am.isSpeakerphoneOn = false
            am.mode = AudioManager.MODE_NORMAL
            focus?.let { am.abandonAudioFocusRequest(it) }
            focus = null
        } catch (_: Exception) {}
        if (::call.isInitialized && !call.ended && !isChangingConfigurations && !pipNow) {
            if (isHost()) CallCenter.hangup(this, call) else CallCenter.leaveGroup(call)
        }
    }
}
