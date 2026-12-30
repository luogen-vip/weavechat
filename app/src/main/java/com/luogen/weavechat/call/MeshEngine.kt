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
 * 群通话 mesh：一个工厂、一套本地音视频轨、每个成员一条 PeerConnection。
 * 3～4 人以内不需要媒体服务器也能互相看见/听见；人更多时由界面限制加入。
 */
class MeshEngine(
    private val context: Context,
    private val video: Boolean,
    private val listener: Listener
) {
    interface Listener {
        fun onOffer(peerId: String, sdp: String)
        fun onAnswer(peerId: String, sdp: String)
        fun onIce(peerId: String, candidate: JSONObject)
        fun onConnected(peerId: String)
        fun onFailed(peerId: String, reason: String)
    }

    private val main = Handler(Looper.getMainLooper())
    private var eglBase: EglBase? = null
    private var factory: PeerConnectionFactory? = null
    private var audioSource: AudioSource? = null
    private var audioTrack: AudioTrack? = null
    private var videoSource: VideoSource? = null
    private var videoTrack: VideoTrack? = null
    private var capturer: VideoCapturer? = null
    private var captureHelper: SurfaceTextureHelper? = null
    private val links = HashMap<String, Link>()
    private var released = false

    private class Link(val pc: PeerConnection, val renderer: SurfaceViewRenderer?) {
        var remoteSet = false
        val earlyIce = ArrayList<JSONObject>()
    }

    fun start() {
        try {
            PeerConnectionFactory.initialize(
                PeerConnectionFactory.InitializationOptions.builder(context)
                    .setEnableInternalTracer(false).createInitializationOptions()
            )
            val egl = EglBase.create()
            eglBase = egl
            val adm = JavaAudioDeviceModule.builder(context)
                .setUseHardwareAcousticEchoCanceler(true)
                .setUseHardwareNoiseSuppressor(true)
                .createAudioDeviceModule()
            val f = PeerConnectionFactory.builder()
                .setAudioDeviceModule(adm)
                .setVideoEncoderFactory(DefaultVideoEncoderFactory(egl.eglBaseContext, true, true))
                .setVideoDecoderFactory(DefaultVideoDecoderFactory(egl.eglBaseContext))
                .createPeerConnectionFactory()
            factory = f
            val asrc = f.createAudioSource(MediaConstraints())
            audioSource = asrc
            audioTrack = f.createAudioTrack("mesh-audio", asrc)
            if (video) startVideo(f, egl)
        } catch (e: Exception) {
            listener.onFailed("", e.message ?: e.toString())
        }
    }

    private fun startVideo(f: PeerConnectionFactory, egl: EglBase) {
        val en: CameraEnumerator = try {
            if (Camera2Enumerator.isSupported(context)) Camera2Enumerator(context) else Camera1Enumerator(true)
        } catch (_: Throwable) { Camera1Enumerator(true) }
        val names = en.deviceNames
        if (names.isEmpty()) return
        val chosen = names.firstOrNull { en.isFrontFacing(it) } ?: names[0]
        val cap = en.createCapturer(chosen, null) ?: return
        capturer = cap
        val helper = SurfaceTextureHelper.create("mesh-capture", egl.eglBaseContext)
        captureHelper = helper
        val src = f.createVideoSource(false)
        videoSource = src
        cap.initialize(helper, context, src.capturerObserver)
        cap.startCapture(640, 480, 24)
        videoTrack = f.createVideoTrack("mesh-video", src)
    }

    /** 本地预览单独一块，不能塞进成员格子，否则每个成员画面都会叠上自己。 */
    fun bindLocal(renderer: SurfaceViewRenderer?) {
        val egl = eglBase ?: return
        renderer?.init(egl.eglBaseContext, null)
        renderer?.setMirror(true)
        videoTrack?.addSink(renderer)
    }

    /** offerSdp 为空表示由本地发 offer；不为空表示收到对方 offer，本地回 answer。 */
    fun addPeer(peerId: String, renderer: SurfaceViewRenderer?, offerSdp: String? = null) {
        if (links.containsKey(peerId)) return
        val f = factory ?: return
        val egl = eglBase ?: return
        renderer?.init(egl.eglBaseContext, null)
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
        val obs = object : PeerConnection.Observer {
            override fun onIceCandidate(candidate: IceCandidate?) {
                if (candidate == null) return
                val o = JSONObject()
                o.put("candidate", candidate.sdp)
                o.put("sdpMid", candidate.sdpMid)
                o.put("sdpMLineIndex", candidate.sdpMLineIndex)
                main.post { listener.onIce(peerId, o) }
            }
            override fun onTrack(transceiver: RtpTransceiver?) {
                val v = transceiver?.receiver?.track() as? VideoTrack ?: return
                main.post { renderer?.let { v.addSink(it) } }
            }
            override fun onConnectionChange(newState: PeerConnection.PeerConnectionState?) {
                if (newState == PeerConnection.PeerConnectionState.CONNECTED) main.post { listener.onConnected(peerId) }
                if (newState == PeerConnection.PeerConnectionState.FAILED) main.post { listener.onFailed(peerId, "网络连接失败") }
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
        val pc = f.createPeerConnection(config, obs) ?: return
        val link = Link(pc, renderer)
        links[peerId] = link
        audioTrack?.let { pc.addTrack(it, listOf("mesh-stream")) }
        videoTrack?.let { pc.addTrack(it, listOf("mesh-stream")) }
        if (offerSdp.isNullOrEmpty()) {
            pc.createOffer(object : SdpObserver {
                override fun onCreateSuccess(sdp: SessionDescription?) {
                    if (sdp == null) return
                    pc.setLocalDescription(object : SdpObserver {
                        override fun onSetSuccess() { main.post { listener.onOffer(peerId, sdp.description) } }
                        override fun onSetFailure(error: String?) { main.post { listener.onFailed(peerId, "SDP：" + error) } }
                        override fun onCreateSuccess(sdp: SessionDescription?) {}
                        override fun onCreateFailure(error: String?) {}
                    }, sdp)
                }
                override fun onCreateFailure(error: String?) { main.post { listener.onFailed(peerId, "生成 offer 失败：" + error) } }
                override fun onSetSuccess() {}
                override fun onSetFailure(error: String?) {}
            }, MediaConstraints())
        } else {
            pc.setRemoteDescription(object : SdpObserver {
                override fun onSetSuccess() {
                    link.remoteSet = true
                    flush(link)
                    pc.createAnswer(object : SdpObserver {
                        override fun onCreateSuccess(answer: SessionDescription?) {
                            if (answer == null) return
                            pc.setLocalDescription(object : SdpObserver {
                                override fun onSetSuccess() { main.post { listener.onAnswer(peerId, answer.description) } }
                                override fun onSetFailure(error: String?) { main.post { listener.onFailed(peerId, "SDP：" + error) } }
                                override fun onCreateSuccess(sdp: SessionDescription?) {}
                                override fun onCreateFailure(error: String?) {}
                            }, answer)
                        }
                        override fun onCreateFailure(error: String?) { main.post { listener.onFailed(peerId, "生成 answer 失败：" + error) } }
                        override fun onSetSuccess() {}
                        override fun onSetFailure(error: String?) {}
                    }, MediaConstraints())
                }
                override fun onSetFailure(error: String?) { main.post { listener.onFailed(peerId, "设置远端 offer 失败：" + error) } }
                override fun onCreateSuccess(sdp: SessionDescription?) {}
                override fun onCreateFailure(error: String?) {}
            }, SessionDescription(SessionDescription.Type.OFFER, offerSdp))
        }
    }

    fun setRemoteAnswer(peerId: String, sdp: String) {
        val link = links[peerId] ?: return
        link.pc.setRemoteDescription(object : SdpObserver {
            override fun onSetSuccess() { link.remoteSet = true; flush(link) }
            override fun onSetFailure(error: String?) { main.post { listener.onFailed(peerId, "设置 answer 失败：" + error) } }
            override fun onCreateSuccess(sdp: SessionDescription?) {}
            override fun onCreateFailure(error: String?) {}
        }, SessionDescription(SessionDescription.Type.ANSWER, sdp))
    }

    fun hasPeer(peerId: String): Boolean = links.containsKey(peerId)

    fun addIce(peerId: String, c: JSONObject) {
        val link = links[peerId] ?: return
        synchronized(link.earlyIce) {
            if (!link.remoteSet) { link.earlyIce.add(c); return }
        }
        try {
            link.pc.addIceCandidate(IceCandidate(c.optString("sdpMid"), c.optInt("sdpMLineIndex", 0), c.optString("candidate")))
        } catch (_: Exception) {}
    }

    private fun flush(link: Link) {
        synchronized(link.earlyIce) {
            for (c in link.earlyIce) {
                try { link.pc.addIceCandidate(IceCandidate(c.optString("sdpMid"), c.optInt("sdpMLineIndex", 0), c.optString("candidate"))) } catch (_: Exception) {}
            }
            link.earlyIce.clear()
        }
    }

    fun setMuted(muted: Boolean) { audioTrack?.setEnabled(!muted) }

    fun setCameraEnabled(on: Boolean) {
        videoTrack?.setEnabled(on)
        try { if (on) capturer?.startCapture(640, 480, 24) else capturer?.stopCapture() } catch (_: Exception) {}
    }

    fun switchCamera() { try { (capturer as? CameraVideoCapturer)?.switchCamera(null) } catch (_: Exception) {} }

    fun removePeer(peerId: String) {
        val link = links.remove(peerId) ?: return
        try { link.pc.close() } catch (_: Exception) {}
        try { link.pc.dispose() } catch (_: Exception) {}
        link.renderer?.let {
            videoTrack?.removeSink(it)
            try { it.release() } catch (_: Exception) {}
        }
    }

    fun release() {
        if (released) return
        released = true
        for (p in links.keys.toList()) removePeer(p)
        try { capturer?.stopCapture() } catch (_: Exception) {}
        try { capturer?.dispose() } catch (_: Exception) {}
        try { captureHelper?.dispose() } catch (_: Exception) {}
        try { videoTrack?.dispose() } catch (_: Exception) {}
        try { videoSource?.dispose() } catch (_: Exception) {}
        try { audioTrack?.dispose() } catch (_: Exception) {}
        try { audioSource?.dispose() } catch (_: Exception) {}
        try { factory?.dispose() } catch (_: Exception) {}
        try { eglBase?.release() } catch (_: Exception) {}
        factory = null; eglBase = null
    }
}
