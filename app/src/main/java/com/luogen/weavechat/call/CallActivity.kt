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
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.luogen.weavechat.core.Account
import com.luogen.weavechat.core.Core
import com.luogen.weavechat.core.Session
import com.luogen.weavechat.ui4.Glyph
import com.luogen.weavechat.ui4.IconView
import com.luogen.weavechat.ui4.Theme
import com.luogen.weavechat.ui4.Ui
import com.luogen.weavechat.util.ImageCache
import org.json.JSONArray
import org.json.JSONObject
import org.webrtc.SurfaceViewRenderer
import org.webrtc.VideoTrack

/**
 * 全屏通话页：真实 WebRTC 媒体 + 信令 + 通话中文字/表情 + 画中画。
 * 没有假按钮：每个按钮都会改真实的 track / 发送真实的信令。
 */
class CallActivity : Activity(), CallCenter.Listener {
    private lateinit var core: Core
    private lateinit var account: Account
    private lateinit var session: Session
    private lateinit var call: CallCenter.Call
    private var engine: WebRtcEngine? = null
    private var remote: SurfaceViewRenderer? = null
    private var local: SurfaceViewRenderer? = null
    private var localBox: FrameLayout? = null
    private var localAvatar: Ui.Avatar? = null
    private var stateText: TextView? = null
    private var timerText: TextView? = null
    private var micBtn: LinearLayout? = null
    private var camBtn: LinearLayout? = null
    private var speakerBtn: LinearLayout? = null
    private var switchBtn: LinearLayout? = null
    private var incomingBar: LinearLayout? = null
    private var avatarView: View? = null
    private var controlBar: LinearLayout? = null
    private var overlay: View? = null
    private var reactionOverlay: View? = null
    private var started = false
    private var engineVideo = false
    private var remoteHasVideo = false
    private var speakerOn = false
    private var focus: AudioFocusRequest? = null
    private var connectedAt = 0L
    private var chatBubble: View? = null
    private val main = Handler(Looper.getMainLooper())
    private val tick = object : Runnable {
        override fun run() {
            val t = timerText ?: return
            if (connectedAt > 0) {
                val s = (System.currentTimeMillis() - connectedAt) / 1000
                t.text = String.format("%02d:%02d", s / 60, s % 60)
            }
            main.postDelayed(this, 1000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        core = Core.get(this)
        val accountId = intent.getStringExtra("account").orEmpty()
        val roomId = intent.getStringExtra("room").orEmpty()
        val callId = intent.getStringExtra("callId").orEmpty()
        val acc = core.accounts.get(accountId)
        val sess = core.db.session(accountId, roomId)
        val current = CallCenter.current
        if (acc == null || sess == null || current == null || current.callId != callId) {
            CallUi.toast(this, "通话已经结束")
            finish()
            return
        }
        account = acc
        session = sess
        call = current
        CallCenter.listener = this
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (Build.VERSION.SDK_INT >= 27) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        }
        buildUi()
        enterAudioMode()
        if (call.incoming && !call.answered && intent.getBooleanExtra("answer", false) == false) {
            incomingBar?.visibility = View.VISIBLE
            controlBar?.visibility = View.GONE
            stateText?.text = if (call.video) "邀请你视频通话" else "邀请你语音通话"
        } else {
            call.answered = true
            CallNotifications.cancel(this, call)
            incomingBar?.visibility = View.GONE
            controlBar?.visibility = View.VISIBLE
            askAndStart(call.video)
        }
    }

    private fun buildUi() {
        val root = FrameLayout(this)
        root.setBackgroundColor(0xFF0A0B0E.toInt())

        remote = SurfaceViewRenderer(this).apply {
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            setBackgroundColor(0xFF0A0B0E.toInt())
        }
        root.addView(remote)

        val avatar = LinearLayout(this)
        avatar.orientation = LinearLayout.VERTICAL
        avatar.gravity = Gravity.CENTER
        // 通话页显示真实头像；没有头像时才退回名字首字。
        val face = Ui.Avatar(this)
        face.set(call.peerName.ifEmpty { "?" })
        loadPeerAvatar(face)
        avatar.addView(face, LinearLayout.LayoutParams(Ui.dp(this, 112f), Ui.dp(this, 112f)))
        val name = Ui.title(this, call.peerName, 24f, 0xFFF3F4F7.toInt())
        name.gravity = Gravity.CENTER
        name.setPadding(0, Ui.dp(this, 14f), 0, 0)
        val sub = Ui.mono(this, if (call.video) "视频通话" else "语音通话", 11f, 0xFF9AA1AE.toInt())
        sub.gravity = Gravity.CENTER
        avatar.addView(name)
        avatar.addView(Ui.spacer(this, 8f))
        avatar.addView(sub)
        avatarView = avatar
        root.addView(avatar, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER))

        val top = Ui.row(this)
        top.setPadding(Ui.dp(this, 18f), Ui.dp(this, 18f), Ui.dp(this, 18f), 0)
        val back = iconButton(Glyph.BACK, "返回") { leave() }
        top.addView(back, LinearLayout.LayoutParams(Ui.dp(this, 46f), Ui.dp(this, 46f)))
        val titleBox = Ui.col(this)
        titleBox.setPadding(Ui.dp(this, 12f), 0, 0, 0)
        titleBox.addView(Ui.title(this, call.peerName, 17f, 0xFFF3F4F7.toInt()))
        stateText = Ui.mono(this, if (call.incoming) "来电" else "正在呼叫…", 10.5f, 0xFF9AA1AE.toInt())
        titleBox.addView(stateText)
        top.addView(titleBox, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        timerText = Ui.mono(this, "00:00", 13f, 0xFFD8F24E.toInt())
        top.addView(timerText)
        root.addView(top, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP))

        // 本地画面加一层头像占位：摄像头关闭时显示自己的头像，而不是一块黑。
        val holder = FrameLayout(this)
        holder.setBackgroundColor(0xFF15171C.toInt())
        local = SurfaceViewRenderer(this).apply {
            setBackgroundColor(0xFF15171C.toInt())
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            setPadding(0, 0, 0, 0)
        }
        holder.addView(local!!)
        val mine = Ui.Avatar(this)
        mine.set(account.displayName.ifEmpty { account.shortName() })
        loadAvatar(mine, account)
        holder.addView(mine, FrameLayout.LayoutParams(Ui.dp(this, 58f), Ui.dp(this, 58f), Gravity.CENTER))
        localAvatar = mine
        localBox = holder
        val llp = FrameLayout.LayoutParams(Ui.dp(this, 110f), Ui.dp(this, 150f), Gravity.TOP or Gravity.END)
        llp.topMargin = Ui.dp(this, 92f)
        llp.rightMargin = Ui.dp(this, 16f)
        root.addView(holder, llp)
        holder.visibility = if (call.video && (!call.incoming || call.answered)) View.VISIBLE else View.GONE
        mine.visibility = View.GONE

        val bottom = Ui.col(this)
        bottom.setPadding(Ui.dp(this, 18f), 0, Ui.dp(this, 18f), Ui.dp(this, 26f))
        val reaction = Ui.row(this)
        reaction.gravity = Gravity.CENTER
        reaction.addView(iconButton(Glyph.CHAT, "打字") { openChat() }, LinearLayout.LayoutParams(Ui.dp(this, 58f), Ui.dp(this, 70f)))
        reaction.addView(iconButton(Glyph.SMILE, "表情") { openReactions() }, LinearLayout.LayoutParams(Ui.dp(this, 58f), Ui.dp(this, 70f)))
        bottom.addView(reaction)
        bottom.addView(Ui.spacer(this, 12f))

        val controls = Ui.row(this)
        controls.gravity = Gravity.CENTER
        micBtn = iconButton(Glyph.MIC, "麦克风") { toggleMic() }
        camBtn = iconButton(Glyph.CAMERA, "摄像头") { toggleCamera() }
        speakerBtn = iconButton(Glyph.SPEAKER, "扬声器") { toggleSpeaker() }
        switchBtn = iconButton(Glyph.SWITCH, "切换") { engine?.switchCamera() }
        controls.addView(micBtn, LinearLayout.LayoutParams(0, Ui.dp(this, 78f), 1f))
        if (call.video) controls.addView(camBtn, LinearLayout.LayoutParams(0, Ui.dp(this, 78f), 1f))
        controls.addView(speakerBtn, LinearLayout.LayoutParams(0, Ui.dp(this, 78f), 1f))
        if (call.video) controls.addView(switchBtn, LinearLayout.LayoutParams(0, Ui.dp(this, 78f), 1f))
        bottom.addView(controls)
        bottom.addView(Ui.spacer(this, 18f))

        // 呼出等待和已接通都使用真正的圆形挂断按钮，不再是横贯整屏的文字按钮。
        val hang = actionCircle(
            Glyph.PHONE,
            if (call.incoming && !call.answered) "挂断" else "结束通话",
            Theme.DANGER
        ) {
            CallCenter.hangup(this, call)
            finish()
        }
        bottom.addView(hang, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ))
        controlBar = bottom
        bottom.tag = "callControls"
        root.addView(bottom, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM))

        val inc = Ui.row(this)
        inc.tag = "incomingBar"
        inc.gravity = Gravity.CENTER
        inc.setPadding(Ui.dp(this, 18f), 0, Ui.dp(this, 18f), Ui.dp(this, 30f))
        val decline = actionCircle(Glyph.PHONE, "拒绝", Theme.DANGER) {
            CallCenter.decline(this, call)
            finish()
        }
        val answer = actionCircle(if (call.video) Glyph.VIDEO else Glyph.PHONE, "接听", Theme.ACCENT) {
            answerInPlace()
        }
        val lp1 = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        lp1.rightMargin = Ui.dp(this, 16f)
        inc.addView(decline, lp1)
        val lp2 = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        lp2.leftMargin = Ui.dp(this, 16f)
        inc.addView(answer, lp2)
        incomingBar = inc
        inc.visibility = View.GONE
        root.addView(inc, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM))

        setContentView(root)
        Ui.insets(root)
        main.post(tick)
    }

    private fun loadAvatar(v: Ui.Avatar, a: Account = account) {
        val url = a.avatarUrl
        if (url.isEmpty()) return
        val hit = ImageCache.get(this).peek(url)
        if (hit != null) {
            v.bitmap(hit)
            return
        }
        ImageCache.get(this).load(a.id, url) { bmp ->
            if (bmp != null) runOnUiThread { v.bitmap(bmp) }
        }
    }

    /** 对方头像来自会话缓存；没有就是首字母，不再错误地加载成本机账号头像。 */
    private fun loadPeerAvatar(v: Ui.Avatar) {
        val url = session.avatar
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

    /**
     * 通话页圆形操作键：和系统来电界面一致，图标在圆里，文字在下面。
     * 圆本身有真实描边和投影，不能再用一条横向大按钮代替接听/挂断。
     */
    private fun actionCircle(g: Glyph, label: String, color: Int, click: () -> Unit): LinearLayout {
        val box = Ui.col(this)
        box.gravity = Gravity.CENTER
        val holder = FrameLayout(this)
        holder.background = Theme.panel(this, color, Theme.LINE, 40f, 1.6f, 3f)
        val ic = IconView(this).glyph(g).color(Color.WHITE).stroke(2.2f)
        holder.addView(ic, FrameLayout.LayoutParams(Ui.dp(this, 28f), Ui.dp(this, 28f), Gravity.CENTER))
        box.addView(holder, LinearLayout.LayoutParams(Ui.dp(this, 68f), Ui.dp(this, 68f)))
        val t = Ui.title(this, label, 11f, 0xFFF3F4F7.toInt())
        t.gravity = Gravity.CENTER
        t.setPadding(0, Ui.dp(this, 8f), 0, 0)
        box.addView(t)
        Ui.tap(box) { click() }
        return box
    }

    private fun iconButton(g: Glyph, label: String, click: () -> Unit): LinearLayout {
        val box = Ui.col(this)
        box.gravity = Gravity.CENTER
        val holder = FrameLayout(this)
        val ic = IconView(this).glyph(g).color(0xFFF3F4F7.toInt()).stroke(2.1f)
        holder.addView(ic, FrameLayout.LayoutParams(Ui.dp(this, 23f), Ui.dp(this, 23f), Gravity.CENTER))
        holder.background = Theme.panel(this, 0x3315171C, 0x66E9EBF0, 26f, 1.2f, 0f)
        box.addView(holder, LinearLayout.LayoutParams(Ui.dp(this, 52f), Ui.dp(this, 52f)))
        val t = Ui.mono(this, label, 9.5f, 0xFF9AA1AE.toInt())
        t.gravity = Gravity.CENTER
        box.addView(t)
        box.setOnClickListener { click() }
        return box
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.getBooleanExtra("answer", false) && call.incoming && !call.answered) answerInPlace()
    }

    private fun answerInPlace() {
        call.answered = true
        CallNotifications.cancel(this, call)
        incomingBar?.visibility = View.GONE
        controlBar?.visibility = View.VISIBLE
        askAndStart(call.video)
    }

    private fun askAndStart(wantVideo: Boolean) {
        if (started) return
        val need = ArrayList<String>()
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) need.add(Manifest.permission.RECORD_AUDIO)
        if (wantVideo && checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) need.add(Manifest.permission.CAMERA)
        if (need.isNotEmpty()) {
            requestPermissions(need.toTypedArray(), 71)
            return
        }
        startEngine(wantVideo && checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != 71) return
        var audio = false
        var camera = false
        for (i in permissions.indices) {
            if (permissions[i] == Manifest.permission.RECORD_AUDIO) audio = grantResults[i] == PackageManager.PERMISSION_GRANTED
            if (permissions[i] == Manifest.permission.CAMERA) camera = grantResults[i] == PackageManager.PERMISSION_GRANTED
        }
        if (!audio) {
            CallUi.toast(this, "没有麦克风权限，无法通话")
            CallCenter.hangup(this, call)
            finish()
            return
        }
        if (call.video && !camera) CallUi.toast(this, "没有摄像头权限，将以语音继续")
        startEngine(call.video && camera)
    }

    private fun startEngine(video: Boolean) {
        if (started) return
        started = true
        engineVideo = video
        localBox?.visibility = if (video) View.VISIBLE else View.GONE
        local?.visibility = if (video) View.VISIBLE else View.GONE
        // 摄像头真正出画之前先盖自己的头像，避免一上来就是黑块。
        localAvatar?.visibility = if (video && !call.cameraOff) View.VISIBLE else View.GONE
        if (!video) {
            camBtn?.visibility = View.GONE
            switchBtn?.visibility = View.GONE
        }
        CallService.start(this)
        val e = WebRtcEngine(this, video, object : WebRtcEngine.Listener {
            override fun onLocalOffer(sdp: String) {
                val c = JSONObject()
                c.put("version", 1)
                c.put("video", call.video)
                c.put("offer", JSONObject().put("type", "offer").put("sdp", sdp))
                c.put("lifetime", 60000)
                CallCenter.send(call, CallCenter.INVITE, c)
                runOnUiThread { stateText?.text = "正在呼叫…" }
            }
            override fun onLocalAnswer(sdp: String) {
                val c = JSONObject()
                c.put("answer", JSONObject().put("type", "answer").put("sdp", sdp))
                CallCenter.send(call, CallCenter.ANSWER, c)
                runOnUiThread { stateText?.text = "正在接通…" }
            }
            override fun onLocalIce(candidate: JSONObject) {
                val c = JSONObject()
                c.put("candidates", JSONArray().put(candidate))
                CallCenter.send(call, CallCenter.CANDIDATES, c)
            }
            override fun onRemoteVideo(track: VideoTrack) {
                runOnUiThread {
                    remoteHasVideo = true
                    avatarView?.visibility = View.GONE
                }
            }

            override fun onLocalVideo() {
                runOnUiThread {
                    if (!call.video || call.cameraOff) return@runOnUiThread
                    local?.visibility = View.VISIBLE
                    localAvatar?.visibility = View.GONE
                }
            }
            override fun onConnected() {
                runOnUiThread {
                    call.connected = true
                    connectedAt = System.currentTimeMillis()
                    call.connectedAt = connectedAt
                    stateText?.text = "已接通"
                    CallService.start(this@CallActivity)
                }
            }
            override fun onFailed(reason: String) {
                runOnUiThread {
                    stateText?.text = reason
                    CallUi.toast(this@CallActivity, reason)
                    // 摄像头没起来时别让用户只看到一块黑：保留真实头像占位。
                    if (call.video) {
                        local?.visibility = View.GONE
                        localAvatar?.visibility = View.VISIBLE
                    }
                }
            }

            override fun onInfo(message: String) {
                runOnUiThread { CallUi.toast(this@CallActivity, message) }
            }
        })
        engine = e
        // 必须先让引擎创建 EglBase，再 init SurfaceViewRenderer；反过来会黑屏。
        e.start()
        e.bindRenderers(local, remote)
        val pending = synchronized(call.pendingIce) { ArrayList(call.pendingIce) }
        for (o in pending) e.addRemoteIce(o)
        if (call.incoming) {
            val offer = call.offerSdp
            if (!offer.isNullOrEmpty()) e.acceptRemoteOffer(offer)
            else stateText?.text = "来电信息不完整"
        } else {
            e.createOffer()
        }
        val ans = call.remoteAnswer
        if (!ans.isNullOrEmpty()) e.setRemoteAnswer(ans)
    }

    override fun onRemoteAnswer(sdp: String) { engine?.setRemoteAnswer(sdp) }
    override fun onRemoteIce(candidate: JSONObject) { engine?.addRemoteIce(candidate) }
    override fun onRemoteReaction(sender: String, emoji: String) { runOnUiThread { showReaction(emoji, false) } }
    override fun onRemoteChat(sender: String, text: String) { runOnUiThread { showChat(text, call.peerName) } }
    override fun onRemoteCamera(sender: String, on: Boolean) {
        runOnUiThread {
            if (!call.video) return@runOnUiThread
            remote?.visibility = if (on) View.VISIBLE else View.GONE
            if (!on) avatarView?.visibility = View.VISIBLE
            else if (remoteHasVideo) avatarView?.visibility = View.GONE
        }
    }
    override fun onEnded(reason: String) {
        runOnUiThread {
            CallUi.toast(this, reason)
            finish()
        }
    }
    override fun onConnected() {}

    private fun toggleMic() {
        call.muted = !call.muted
        engine?.setMuted(call.muted)
        micBtn?.alpha = if (call.muted) 0.42f else 1f
    }

    private fun toggleCamera() {
        if (!call.video) return
        call.cameraOff = !call.cameraOff
        engine?.setCameraEnabled(!call.cameraOff)
        camBtn?.alpha = if (call.cameraOff) 0.42f else 1f
        // 通知对方：我关了摄像头就显示我的头像，开了再恢复画面。
        try {
            CallCenter.send(call, CallCenter.CAMERA, JSONObject().put("on", !call.cameraOff))
        } catch (_: Exception) {
        }
        // 关摄像头时不要留一块黑：显示自己的头像；打开后再恢复画面。
        local?.visibility = if (call.cameraOff) View.GONE else View.VISIBLE
        // 重新打开时先保留头像，等摄像头发回第一帧再撤掉。
        localAvatar?.visibility = View.VISIBLE
    }

    private fun toggleSpeaker() {
        speakerOn = !speakerOn
        val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        am.isSpeakerphoneOn = speakerOn
        speakerBtn?.alpha = if (speakerOn) 1f else 0.55f
    }

    private fun enterAudioMode() {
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
        head.addView(Ui.title(this, "通话中发消息", 16f, Theme.INK), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        head.addView(Ui.mono(this, "关闭", 11f, Theme.SUB).apply { setOnClickListener { closeOverlay() } })
        panel.addView(head)
        panel.addView(Ui.spacer(this, 10f))
        val f = Ui.field(this, "文字会实时显示在通话里，也会发到会话", "输入文字…")
        panel.addView(f.box)
        panel.addView(Ui.spacer(this, 10f))
        val send = Ui.primary(this, "发送", Runnable {
            val text = f.value().trim()
            if (text.isNotEmpty()) {
                core.sendText(account, session, text)
                CallCenter.sendChat(call, text)
                showChat(text, "我")
                closeOverlay()
            }
        })
        panel.addView(send)
        overlay = panel
        val lp = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM)
        lp.leftMargin = Ui.dp(this, 14f); lp.rightMargin = Ui.dp(this, 14f); lp.bottomMargin = Ui.dp(this, 20f)
        (window.decorView as ViewGroup).addView(panel, lp)
    }

    private fun openReactions() {
        // 再点一次“表情”必须收起，不能只能按返回；和输入法面板一样是可切换状态。
        if (reactionOverlay != null) {
            closeOverlay()
            return
        }
        closeOverlay()
        val shell = Ui.col(this)
        shell.background = Theme.panel(this, Theme.SURF, Theme.LINE, 18f, 1.5f, 3f)
        shell.setPadding(Ui.dp(this, 8f), Ui.dp(this, 6f), Ui.dp(this, 8f), Ui.dp(this, 6f))
        val row = Ui.row(this)
        val scroll = HorizontalScrollView(this)
        scroll.isHorizontalScrollBarEnabled = false
        scroll.addView(row, ViewGroup.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        val emojis = listOf(
            "👍", "❤️", "😂", "😮", "😢", "👏", "🔥", "🎉",
            "😍", "🥰", "😎", "🤔", "😅", "🙈", "💯", "✅",
            "❌", "🙏", "💪", "👀", "🌹", "🍻", "⭐", "🚀",
            "🥳", "😴", "🤯", "🤝", "👌", "✌️", "💐", "🌈"
        )
        for (e in emojis) {
            val t = Ui.text(this, e, 24f, Theme.INK)
            t.gravity = Gravity.CENTER
            t.setPadding(Ui.dp(this, 9f), Ui.dp(this, 7f), Ui.dp(this, 9f), Ui.dp(this, 7f))
            t.setOnClickListener {
                CallCenter.sendReaction(call, e)
                showReaction(e, true)
                closeOverlay()
            }
            row.addView(t)
        }
        shell.addView(scroll)
        overlay = shell
        reactionOverlay = shell
        val lp = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM
        )
        lp.leftMargin = Ui.dp(this, 14f)
        lp.rightMargin = Ui.dp(this, 14f)
        lp.bottomMargin = Ui.dp(this, 24f)
        (window.decorView as ViewGroup).addView(shell, lp)
    }

    private fun showReaction(emoji: String, mine: Boolean) {
        val t = Ui.text(this, emoji, 38f, Color.WHITE)
        t.background = Theme.panel(this, if (mine) Theme.ACCENT else Theme.SURF2, Theme.LINE, 22f, 1.2f, 2f)
        t.setPadding(Ui.dp(this, 14f), Ui.dp(this, 6f), Ui.dp(this, 14f), Ui.dp(this, 6f))
        val lp = FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER)
        (window.decorView as ViewGroup).addView(t, lp)
        main.postDelayed({ try { (window.decorView as ViewGroup).removeView(t) } catch (_: Exception) {} }, 1800)
    }

    private fun showChat(text: String, who: String) {
        try { chatBubble?.let { (window.decorView as ViewGroup).removeView(it) } } catch (_: Exception) {}
        val t = Ui.text(this, if (who == "我") text else who + "：" + text, 13f, Color.WHITE)
        t.background = Theme.panel(this, Theme.SURF2, Theme.ACCENT, 13f, 1.2f, 3f)
        t.setPadding(Ui.dp(this, 12f), Ui.dp(this, 9f), Ui.dp(this, 12f), Ui.dp(this, 9f))
        val lp = FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL)
        lp.bottomMargin = Ui.dp(this, 210f)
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
        reactionOverlay = null
    }

    private fun leave() {
        // 返回聊天时通话不能断：把聊天页放到前面，通话页留在栈里继续采集/播放。
        // 聊天页顶部会出现“语音/视频通话中 + 时长”，点一下就能回到这里。
        try {
            val i = android.content.Intent(this, com.luogen.weavechat.ui4.ThreadActivity::class.java)
                .putExtra("account", account.id)
                .putExtra("peer", session.peerId)
                .putExtra("name", if (session.name.isEmpty()) session.peerId else session.name)
                .putExtra("kind", session.kind)
                .putExtra("fromCall", true)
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
        if (isInPictureInPictureMode) {
            controlBar?.visibility = View.GONE
            incomingBar?.visibility = View.GONE
        } else if (call.answered) {
            controlBar?.visibility = View.VISIBLE
        }
    }

    override fun onBackPressed() {
        if (overlay != null) { closeOverlay(); return }
        leave()
    }

    override fun onDestroy() {
        super.onDestroy()
        main.removeCallbacksAndMessages(null)
        if (CallCenter.listener === this) CallCenter.listener = null
        engine?.release()
        engine = null
        try { local?.release() } catch (_: Exception) {}
        try { remote?.release() } catch (_: Exception) {}
        CallService.stop(this)
        try {
            val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
            am.isSpeakerphoneOn = false
            am.mode = AudioManager.MODE_NORMAL
            focus?.let { am.abandonAudioFocusRequest(it) }
            focus = null
        } catch (_: Exception) {}
        // 页面可能还没走完 onCreate 就被销毁，call 未必初始化；小窗里被系统回收也不能挂断。
        if (::call.isInitialized && !call.ended && !isChangingConfigurations && !pipNow) {
            // 通话页被系统销毁时不能让对方一直等；正常按返回/小窗不会走到这里。
            CallCenter.hangup(this, call)
        }
    }
}
