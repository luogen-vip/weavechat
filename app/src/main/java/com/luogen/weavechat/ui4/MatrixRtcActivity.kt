package com.luogen.weavechat.ui4

import android.app.Activity
import android.content.pm.PackageManager
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.luogen.weavechat.core.Account
import com.luogen.weavechat.core.Core
import com.luogen.weavechat.proto.ChatBackend
import com.luogen.weavechat.proto.MatrixBackend
import com.luogen.weavechat.util.Err
import io.livekit.android.LiveKit
import io.livekit.android.events.RoomEvent
import io.livekit.android.events.collect
import io.livekit.android.renderer.TextureViewRenderer
import io.livekit.android.room.Room
import io.livekit.android.room.track.VideoTrack
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Element Call / MatrixRTC 的真实客户端：向 homeserver 取 transport，再拿 OpenID token
 * 到 lk-jwt-service 换 LiveKit 的 url + jwt，最后用 LiveKit SDK 收发音视频。
 *
 * 不伪造“已接通”：服务器没有开启 MatrixRTC、没有 LiveKit，或 token 换不到时，直接说明原因。
 */
class MatrixRtcActivity : Activity() {
    private lateinit var core: Core
    private lateinit var account: Account
    private lateinit var roomId: String
    private lateinit var roomName: String
    private lateinit var backend: MatrixBackend
    private var room: Room? = null
    private lateinit var grid: LinearLayout
    private lateinit var status: TextView
    private lateinit var timer: TextView
    private lateinit var micBtn: TextView
    private lateinit var camBtn: TextView
    private lateinit var speakerBtn: TextView
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val http = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .build()
    private var joined = false
    private var startedAt = 0L
    private var mic = true
    private var cam = true
    private var speaker = false
    private val tiles = HashMap<String, FrameLayout>()
    private val tick = object : Runnable {
        override fun run() {
            if (joined) {
                val s = ((System.currentTimeMillis() - startedAt) / 1000).coerceAtLeast(0)
                timer.text = String.format(java.util.Locale.US, "%02d:%02d", s / 60, s % 60)
                timer.postDelayed(this, 1000)
            }
        }
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        Theme.load(this)
        Theme.window(this)
        core = Core.get(this)
        val accId = intent.getStringExtra("account").orEmpty()
        account = core.accounts.get(accId) ?: run { Ui.notice(this, "账号不存在"); finish(); return }
        roomId = intent.getStringExtra("room").orEmpty()
        roomName = intent.getStringExtra("name").orEmpty().ifEmpty { roomId }
        backend = core.ensureBackend(account) as? MatrixBackend ?: run {
            Ui.notice(this, "MatrixRTC 只适用于 Matrix 房间"); finish(); return
        }
        if (roomId.isEmpty()) { Ui.notice(this, "房间不存在"); finish(); return }
        setContentView(build())
        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED ||
            checkSelfPermission(android.Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(android.Manifest.permission.RECORD_AUDIO, android.Manifest.permission.CAMERA), 7301)
        } else {
            join()
        }
    }

    private fun build(): View {
        val root = FrameLayout(this)
        root.setBackgroundColor(0xFF07080A.toInt())
        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL
        col.setPadding(Ui.dp(this, 10f), Ui.dp(this, 18f), Ui.dp(this, 10f), Ui.dp(this, 12f))
        val top = Ui.row(this)
        top.gravity = Gravity.CENTER_VERTICAL
        val close = Ui.title(this, "←", 26f, 0xFFFFFFFF.toInt())
        close.setPadding(Ui.dp(this, 4f), 0, Ui.dp(this, 8f), 0)
        close.setOnClickListener { hangup() }
        top.addView(close)
        val names = Ui.col(this)
        names.addView(Ui.title(this, roomName, 15f, 0xFFF2F4F8.toInt()))
        status = Ui.text(this, "正在连接 MatrixRTC…", 10.5f, 0xFF9AA1AE.toInt())
        names.addView(status)
        top.addView(names, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        timer = Ui.mono(this, "00:00", 12f, 0xFFF2F4F8.toInt())
        top.addView(timer)
        col.addView(top)
        grid = LinearLayout(this)
        grid.orientation = LinearLayout.VERTICAL
        col.addView(grid, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        val bar = Ui.row(this)
        bar.gravity = Gravity.CENTER
        micBtn = ctrl("麦克风", true) {
            mic = !mic
            scope.launch { room?.localParticipant?.setMicrophoneEnabled(mic) }
            syncButtons()
        }
        camBtn = ctrl("摄像头", true) {
            cam = !cam
            scope.launch { room?.localParticipant?.setCameraEnabled(cam) }
            syncButtons()
        }
        speakerBtn = ctrl("扬声器", false) { speaker = !speaker; applySpeaker(); syncButtons() }
        bar.addView(micBtn); bar.addView(camBtn); bar.addView(speakerBtn)
        val hang = Ui.primary(this, "挂断", Runnable { hangup() })
        hang.background = Theme.round(0xFFE5484D.toInt(), this, 23f)
        val hlp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 46f))
        hlp.topMargin = Ui.dp(this, 8f)
        col.addView(hang, hlp)
        col.addView(bar)
        root.addView(col, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        return root
    }

    private fun ctrl(label: String, on: Boolean, click: () -> Unit): TextView {
        val t = Ui.pill(this, label, on, Runnable { click() })
        val lp = LinearLayout.LayoutParams(0, Ui.dp(this, 38f), 1f)
        lp.setMargins(Ui.dp(this, 4f), 0, Ui.dp(this, 4f), 0)
        t.layoutParams = lp
        return t
    }

    private fun syncButtons() {
        micBtn.text = if (mic) "麦克风开" else "麦克风关"
        camBtn.text = if (cam) "摄像头开" else "摄像头关"
        speakerBtn.text = if (speaker) "扬声器" else "听筒"
    }

    private fun applySpeaker() {
        try {
            val am = getSystemService(android.content.Context.AUDIO_SERVICE) as android.media.AudioManager
            am.mode = android.media.AudioManager.MODE_IN_COMMUNICATION
            @Suppress("DEPRECATION")
            run { am.isSpeakerphoneOn = speaker }
        } catch (_: Exception) {
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != 7301) return
        val ok = grantResults.isNotEmpty() && grantResults.all { it == PackageManager.PERMISSION_GRANTED }
        if (ok) join() else {
            status.text = "没有麦克风/摄像头权限，无法加入通话"
            Ui.notice(this, "需要麦克风和摄像头权限才能加入通话")
        }
    }

    private fun join() {
        val encryptedRoom = backend.isEncryptedRoom(roomId)
        status.text = if (encryptedRoom)
            "房间已加密：本版本只能收发未加密的 MatrixRTC 媒体"
        else "正在向服务器查询通话传输…"
        Thread {
            try {
                if (!encryptedRoom) runOnUiThread { status.text = "正在向服务器查询通话传输…" }
                val transports = backend.rtcTransports()
                var service = ""
                for (i in 0 until transports.length()) {
                    val t = transports.optJSONObject(i) ?: continue
                    if (t.optString("type") == "livekit") {
                        service = t.optString("livekit_service_url")
                        if (service.isNotEmpty()) break
                    }
                }
                if (service.isEmpty()) {
                    runOnUiThread {
                        status.text = "这个服务器没有开启 MatrixRTC / Element Call"
                        Ui.notice(this, "服务器未提供 Element Call 的 LiveKit 传输，不能加入群通话")
                    }
                    return@Thread
                }
                val openid = backend.rtcOpenIdToken()
                val body = JSONObject()
                    .put("room", roomId)
                    .put("openid_token", openid)
                    .put("device_id", account.deviceId)
                val req = Request.Builder()
                    .url(service.trimEnd('/') + "/sfu/get")
                    .post(body.toString().toRequestBody("application/json".toMediaType()))
                    .build()
                val resp = http.newCall(req).execute()
                val text = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) throw IllegalStateException("换通话令牌失败（HTTP " + resp.code + "）")
                val cfg = JSONObject(text)
                val url = cfg.optString("url")
                val jwt = cfg.optString("jwt")
                if (url.isEmpty() || jwt.isEmpty()) throw IllegalStateException("服务器没有返回 LiveKit 地址")
                backend.rtcJoin(roomId, service, object : ChatBackend.Callback<String> {
                    override fun onOk(value: String) {}
                    override fun onErr(message: String) {}
                })
                runOnUiThread { connect(url, jwt) }
            } catch (e: Exception) {
                runOnUiThread {
                    status.text = "连接失败：" + Err.friendly(e.message ?: "")
                    Ui.notice(this, "MatrixRTC 连接失败：" + Err.friendly(e.message ?: ""))
                    backend.rtcLeave(roomId)
                }
            }
        }.start()
    }

    private fun connect(url: String, jwt: String) {
        status.text = "正在连接 LiveKit…"
        val r = LiveKit.create(applicationContext)
        room = r
        scope.launch {
            launch {
                r.events.collect { ev ->
                    when (ev) {
                        is RoomEvent.Connected -> {
                            joined = true
                            startedAt = System.currentTimeMillis()
                            status.text = "已加入群通话 · 参与者 " + (r.remoteParticipants.size + 1)
                            timer.post(tick)
                            scope.launch { r.localParticipant.setMicrophoneEnabled(true) }
                            scope.launch { r.localParticipant.setCameraEnabled(true) }
                            attachLocal(r)
                        }
                        is RoomEvent.ParticipantConnected -> status.text = "已加入群通话 · 参与者 " + (r.remoteParticipants.size + 1)
                        is RoomEvent.ParticipantDisconnected -> status.text = "已加入群通话 · 参与者 " + (r.remoteParticipants.size + 1)
                        is RoomEvent.TrackSubscribed -> {
                            val t = ev.track
                            if (t is VideoTrack) attachRemote((ev.participant.identity?.value ?: "对方"), t)
                        }
                        is RoomEvent.Disconnected -> {
                            joined = false
                            status.text = "通话已断开"
                        }
                        else -> {}
                    }
                }
            }
            try {
                r.connect(url, jwt, io.livekit.android.ConnectOptions(autoSubscribe = true))
            } catch (e: Exception) {
                status.text = "LiveKit 连接失败：" + Err.friendly(e.message ?: "")
                Ui.notice(this@MatrixRtcActivity, "LiveKit 连接失败：" + Err.friendly(e.message ?: ""))
            }
        }
    }

    private fun attachLocal(r: Room) {
        val track = r.localParticipant.getTrackPublication(io.livekit.android.room.track.Track.Source.CAMERA)?.track as? VideoTrack ?: return
        val cell = tile("我", "local")
        val renderer = TextureViewRenderer(this)
        r.initVideoRenderer(renderer)
        track.addRenderer(renderer)
        cell.addView(renderer, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
    }

    private fun attachRemote(id: String, track: VideoTrack) {
        val cell = tiles[id] ?: tile(id.substringBefore(":"), id)
        val renderer = TextureViewRenderer(this)
        room?.initVideoRenderer(renderer)
        track.addRenderer(renderer)
        cell.addView(renderer, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
    }

    private fun tile(name: String, key: String): FrameLayout {
        tiles[key]?.let { return it }
        val cell = FrameLayout(this)
        cell.setBackgroundColor(0xFF17191E.toInt())
        val label = TextView(this)
        label.text = name
        label.setTextColor(0xFFFFFFFF.toInt())
        label.textSize = 11f
        label.setBackgroundColor(0x66000000.toInt())
        label.setPadding(Ui.dp(this, 6f), Ui.dp(this, 2f), Ui.dp(this, 6f), Ui.dp(this, 2f))
        cell.addView(label, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.START))
        val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        lp.setMargins(0, Ui.dp(this, 4f), 0, Ui.dp(this, 4f))
        grid.addView(cell, lp)
        tiles[key] = cell
        return cell
    }

    private fun hangup() {
        if (isFinishing) return
        joined = false
        timer.removeCallbacks(tick)
        scope.launch { try { room?.disconnect() } catch (_: Exception) {} }
        backend.rtcLeave(roomId)
        finish()
    }

    override fun onDestroy() {
        joined = false
        timer.removeCallbacks(tick)
        try { room?.disconnect() } catch (_: Exception) {}
        scope.cancel()
        super.onDestroy()
    }
}
