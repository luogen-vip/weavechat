package com.luogen.weavechat.call

import android.content.Context
import android.os.Handler
import android.os.Looper
import org.json.JSONObject
import org.webrtc.AudioSource
import org.webrtc.AudioTrack
import org.webrtc.Camera1Enumerator
import org.webrtc.Camera2Enumerator
import org.webrtc.CameraEnumerator
import org.webrtc.CameraVideoCapturer
import org.webrtc.DataChannel
import org.webrtc.DefaultVideoDecoderFactory
import org.webrtc.DefaultVideoEncoderFactory
import org.webrtc.EglBase
import org.webrtc.IceCandidate
import org.webrtc.MediaConstraints
import org.webrtc.MediaStream
import org.webrtc.MediaStreamTrack
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.RtpReceiver
import org.webrtc.RtpTransceiver
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import org.webrtc.SurfaceTextureHelper
import org.webrtc.SurfaceViewRenderer
import org.webrtc.VideoCapturer
import org.webrtc.VideoSource
import org.webrtc.VideoTrack
import org.webrtc.audio.JavaAudioDeviceModule

/**
 * 真正的 WebRTC 媒体引擎：麦克风、摄像头、SDP、ICE、远端视频渲染都在这里。
 * 它不碰协议；CallActivity 把这里产生的 offer/answer/candidate 通过 CallCenter 发出去。
 */
class WebRtcEngine(
    private val context: Context,
    private val video: Boolean,
    private val listener: Listener
) {
    interface Listener {
        fun onLocalOffer(sdp: String)
        fun onLocalAnswer(sdp: String)
        fun onLocalIce(candidate: JSONObject)
        fun onRemoteVideo(track: VideoTrack)
        /** 本机摄像头已真正开始采集，可以撤掉本地头像占位。 */
        fun onLocalVideo() {}
        fun onConnected()
        fun onFailed(reason: String)
        /** 非致命提示，例如“已切换摄像头”。 */
        fun onInfo(message: String) {}
    }

    private val main = Handler(Looper.getMainLooper())
    private var eglBase: EglBase? = null
    private var factory: PeerConnectionFactory? = null
    private var pc: PeerConnection? = null
    private var audioSource: AudioSource? = null
    private var audioTrack: AudioTrack? = null
    private var videoSource: VideoSource? = null
    private var videoTrack: VideoTrack? = null
    private var capturer: VideoCapturer? = null
    private var cameraEnumerator: CameraEnumerator? = null
    private var captureHelper: SurfaceTextureHelper? = null
    private var localRenderer: SurfaceViewRenderer? = null
    private var remoteRenderer: SurfaceViewRenderer? = null
    private var started = false
    private var released = false
    private var remoteSet = false
    private var pendingAnswer: String? = null
    private val earlyIce = ArrayList<JSONObject>()

    fun start() {
        if (started) return
        started = true
        try {
            ensureFactory()
            val egl = eglBase ?: throw IllegalStateException("EglBase 初始化失败")
            val f = factory ?: throw IllegalStateException("WebRTC 初始化失败")
            val config = PeerConnection.RTCConfiguration(
                listOf(
                    PeerConnection.IceServer.builder("stun:stun.miwifi.com:3478").createIceServer(),
                    PeerConnection.IceServer.builder("stun:stun.chat.bilibili.com:3478").createIceServer(),
                    PeerConnection.IceServer.builder("stun:stun.hitv.com:3478").createIceServer(),
                    PeerConnection.IceServer.builder("stun:stun.l.google.com:19302").createIceServer(),
                    PeerConnection.IceServer.builder("stun:stun1.l.google.com:19302").createIceServer()
                )
            )
            config.sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
            config.continualGatheringPolicy = PeerConnection.ContinualGatheringPolicy.GATHER_CONTINUALLY
            pc = f.createPeerConnection(config, observer)
                ?: throw IllegalStateException("PeerConnection 创建失败")

            val src = f.createAudioSource(MediaConstraints())
            audioSource = src
            val at = f.createAudioTrack("weavechat-audio", src)
            audioTrack = at
            pc?.addTrack(at, listOf("weavechat-stream"))

            if (video) startVideo(f, egl)
        } catch (e: Exception) {
            listener.onFailed(e.message ?: e.toString())
        }
    }

    private fun ensureFactory() {
        if (factory != null) return
        PeerConnectionFactory.initialize(
            PeerConnectionFactory.InitializationOptions.builder(context)
                .setEnableInternalTracer(false)
                .createInitializationOptions()
        )
        val egl = EglBase.create()
        eglBase = egl
        val adm = JavaAudioDeviceModule.builder(context)
            .setUseHardwareAcousticEchoCanceler(true)
            .setUseHardwareNoiseSuppressor(true)
            .createAudioDeviceModule()
        factory = PeerConnectionFactory.builder()
            .setAudioDeviceModule(adm)
            .setVideoEncoderFactory(DefaultVideoEncoderFactory(egl.eglBaseContext, true, true))
            .setVideoDecoderFactory(DefaultVideoDecoderFactory(egl.eglBaseContext))
            .createPeerConnectionFactory()
    }

    private fun startVideo(f: PeerConnectionFactory, egl: EglBase) {
        // 有些 ROM 明明报告支持 Camera2，但枚举不到任何摄像头，或者 createCapturer 直接失败。
        // 这里 Camera2 → Camera1 逐个尝试，全部失败要明确告诉用户，而不是留一块黑屏。
        val enumerators = ArrayList<CameraEnumerator>()
        try {
            if (Camera2Enumerator.isSupported(context)) enumerators.add(Camera2Enumerator(context))
        } catch (_: Throwable) {
        }
        try {
            enumerators.add(Camera1Enumerator(true))
        } catch (_: Throwable) {
        }
        var lastError = ""
        for (en in enumerators) {
            val names = try { en.deviceNames } catch (t: Throwable) { lastError = t.message ?: ""; emptyArray<String>() }
            if (names.isEmpty()) continue
            val ordered = names.filter { runCatching { en.isFrontFacing(it) }.getOrDefault(false) } +
                names.filterNot { runCatching { en.isFrontFacing(it) }.getOrDefault(false) }
            for (name in ordered) {
                var cap: VideoCapturer? = null
                var helper: SurfaceTextureHelper? = null
                try {
                    val c = en.createCapturer(name, null) ?: continue
                    cap = c
                    helper = SurfaceTextureHelper.create("weavechat-capture", egl.eglBaseContext)
                    val src = f.createVideoSource(false)
                    c.initialize(helper, context, src.capturerObserver)
                    c.startCapture(1280, 720, 30)
                    cameraEnumerator = en
                    capturer = cap
                    captureHelper = helper
                    videoSource = src
                    val vt = f.createVideoTrack("weavechat-video", src)
                    videoTrack = vt
                    pc?.addTrack(vt, listOf("weavechat-stream"))
                    localRenderer?.let { vt.addSink(it) }
                    main.post { listener.onLocalVideo() }
                    return
                } catch (t: Throwable) {
                    lastError = t.message ?: t.toString()
                    try { cap?.dispose() } catch (_: Throwable) {}
                    try { helper?.dispose() } catch (_: Throwable) {}
                }
            }
        }
        main.post { listener.onFailed("摄像头启动失败：" + (lastError.ifEmpty { "这台手机没有可用摄像头" })) }
    }

    fun bindRenderers(local: SurfaceViewRenderer?, remote: SurfaceViewRenderer?) {
        localRenderer = local
        remoteRenderer = remote
        val egl = eglBase ?: return
        local?.let {
            it.init(egl.eglBaseContext, null)
            it.setMirror(true)
            videoTrack?.addSink(it)
        }
        remote?.let { it.init(egl.eglBaseContext, null) }
    }

    fun createOffer() {
        val p = pc ?: return
        p.createOffer(object : SdpObserver {
            override fun onCreateSuccess(sdp: SessionDescription?) {
                if (sdp == null) return
                p.setLocalDescription(object : SdpObserver {
                    override fun onSetSuccess() {
                        main.post {
                            listener.onLocalOffer(sdp.description)
                            pendingAnswer?.let { ans -> pendingAnswer = null; setRemoteAnswer(ans) }
                        }
                    }
                    override fun onSetFailure(error: String?) {
                        main.post { listener.onFailed("设置本地 SDP 失败：" + error) }
                    }
                    override fun onCreateSuccess(sdp: SessionDescription?) {}
                    override fun onCreateFailure(error: String?) {}
                }, sdp)
            }
            override fun onSetSuccess() {}
            override fun onCreateFailure(error: String?) {
                main.post { listener.onFailed("生成 offer 失败：" + error) }
            }
            override fun onSetFailure(error: String?) {}
        }, MediaConstraints())
    }

    fun acceptRemoteOffer(sdp: String) {
        val p = pc ?: return
        p.setRemoteDescription(object : SdpObserver {
            override fun onSetSuccess() {
                remoteSet = true
                flushIce()
                p.createAnswer(object : SdpObserver {
                    override fun onCreateSuccess(answer: SessionDescription?) {
                        if (answer == null) return
                        p.setLocalDescription(object : SdpObserver {
                            override fun onSetSuccess() {
                                main.post { listener.onLocalAnswer(answer.description) }
                            }
                            override fun onSetFailure(error: String?) {
                                main.post { listener.onFailed("设置本地 answer 失败：" + error) }
                            }
                            override fun onCreateSuccess(sdp: SessionDescription?) {}
                            override fun onCreateFailure(error: String?) {}
                        }, answer)
                    }
                    override fun onSetSuccess() {}
                    override fun onCreateFailure(error: String?) {
                        main.post { listener.onFailed("生成 answer 失败：" + error) }
                    }
                    override fun onSetFailure(error: String?) {}
                }, MediaConstraints())
            }
            override fun onSetFailure(error: String?) {
                main.post { listener.onFailed("设置远端 offer 失败：" + error) }
            }
            override fun onCreateSuccess(sdp: SessionDescription?) {}
            override fun onCreateFailure(error: String?) {}
        }, SessionDescription(SessionDescription.Type.OFFER, sdp))
    }

    fun setRemoteAnswer(sdp: String) {
        val p = pc
        // answer 可能比本地 offer 先到（例如权限弹窗期间），先存着，等本地 SDP 设置完再应用。
        if (p == null || p.localDescription == null) { pendingAnswer = sdp; return }
        p.setRemoteDescription(object : SdpObserver {
            override fun onSetSuccess() { remoteSet = true; flushIce() }
            override fun onSetFailure(error: String?) {
                main.post { listener.onFailed("设置远端 answer 失败：" + error) }
            }
            override fun onCreateSuccess(sdp: SessionDescription?) {}
            override fun onCreateFailure(error: String?) {}
        }, SessionDescription(SessionDescription.Type.ANSWER, sdp))
    }

    fun addRemoteIce(c: JSONObject) {
        val p = pc ?: return
        val mid = c.optString("sdpMid")
        val idx = c.optInt("sdpMLineIndex", 0)
        val sdp = c.optString("candidate")
        if (sdp.isEmpty()) return
        synchronized(earlyIce) {
            if (!remoteSet) { earlyIce.add(c); return }
        }
        try { p.addIceCandidate(IceCandidate(mid, idx, sdp)) } catch (_: Exception) {}
    }

    private fun flushIce() {
        synchronized(earlyIce) {
            for (c in earlyIce) {
                try {
                    pc?.addIceCandidate(IceCandidate(c.optString("sdpMid"), c.optInt("sdpMLineIndex", 0), c.optString("candidate")))
                } catch (_: Exception) {}
            }
            earlyIce.clear()
        }
    }

    fun setMuted(muted: Boolean) {
        audioTrack?.setEnabled(!muted)
    }

    fun setCameraEnabled(on: Boolean) {
        videoTrack?.setEnabled(on)
        if (on && capturer == null) {
            main.post { listener.onFailed("摄像头启动失败：没有可用的摄像头") }
            return
        }
        try {
            if (on) {
                capturer?.startCapture(1280, 720, 30)
                main.post { listener.onLocalVideo() }
            } else {
                capturer?.stopCapture()
            }
        } catch (t: Throwable) {
            main.post { listener.onInfo("摄像头打开失败：" + (t.message ?: "设备被占用")) }
        }
    }

    fun switchCamera() {
        val c = capturer as? CameraVideoCapturer
        if (c == null) {
            main.post { listener.onInfo("当前没有可切换的摄像头") }
            return
        }
        try {
            c.switchCamera(object : CameraVideoCapturer.CameraSwitchHandler {
                override fun onCameraSwitchDone(isFrontFacing: Boolean) {
                    main.post { listener.onInfo(if (isFrontFacing) "已切换到前置摄像头" else "已切换到后置摄像头") }
                }

                override fun onCameraSwitchError(error: String?) {
                    main.post { listener.onInfo("切换摄像头失败：" + (error ?: "设备不支持")) }
                }
            })
        } catch (t: Throwable) {
            main.post { listener.onInfo("切换摄像头失败：" + (t.message ?: "设备不支持")) }
        }
    }

    private val observer = object : PeerConnection.Observer {
        override fun onIceCandidate(candidate: IceCandidate?) {
            if (candidate == null) return
            val o = JSONObject()
            o.put("candidate", candidate.sdp)
            o.put("sdpMid", candidate.sdpMid)
            o.put("sdpMLineIndex", candidate.sdpMLineIndex)
            main.post { listener.onLocalIce(o) }
        }

        override fun onTrack(transceiver: RtpTransceiver?) {
            val v = transceiver?.receiver?.track() as? VideoTrack ?: return
            main.post {
                remoteRenderer?.let { v.addSink(it) }
                listener.onRemoteVideo(v)
            }
        }

        override fun onConnectionChange(newState: PeerConnection.PeerConnectionState?) {
            if (newState == PeerConnection.PeerConnectionState.CONNECTED) {
                main.post { listener.onConnected() }
            } else if (newState == PeerConnection.PeerConnectionState.FAILED) {
                main.post { listener.onFailed("网络连接失败") }
            }
        }

        override fun onSignalingChange(state: PeerConnection.SignalingState?) {}
        override fun onIceConnectionChange(state: PeerConnection.IceConnectionState?) {}
        override fun onIceConnectionReceivingChange(receiving: Boolean) {}
        override fun onIceGatheringChange(state: PeerConnection.IceGatheringState?) {}
        override fun onIceCandidatesRemoved(candidates: Array<out IceCandidate>?) {}
        override fun onAddStream(stream: MediaStream?) {}
        override fun onRemoveStream(stream: MediaStream?) {}
        override fun onDataChannel(channel: DataChannel?) {}
        override fun onRenegotiationNeeded() {}
    }

    fun release() {
        if (released) return
        released = true
        try { capturer?.stopCapture() } catch (_: Exception) {}
        try { capturer?.dispose() } catch (_: Exception) {}
        try { captureHelper?.dispose() } catch (_: Exception) {}
        try { videoTrack?.dispose() } catch (_: Exception) {}
        try { videoSource?.dispose() } catch (_: Exception) {}
        try { audioTrack?.dispose() } catch (_: Exception) {}
        try { audioSource?.dispose() } catch (_: Exception) {}
        try { pc?.close() } catch (_: Exception) {}
        try { pc?.dispose() } catch (_: Exception) {}
        try { factory?.dispose() } catch (_: Exception) {}
        try { eglBase?.release() } catch (_: Exception) {}
        pc = null; factory = null; eglBase = null
    }
}
