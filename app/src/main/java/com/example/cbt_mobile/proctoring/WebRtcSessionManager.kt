package com.example.cbt_mobile.proctoring

import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjection
import org.json.JSONObject
import org.webrtc.AudioSource
import org.webrtc.DataChannel
import org.webrtc.DefaultVideoDecoderFactory
import org.webrtc.HardwareVideoEncoderFactory
import org.webrtc.EglBase
import org.webrtc.IceCandidate
import org.webrtc.MediaConstraints
import org.webrtc.MediaStream
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.RtpReceiver
import org.webrtc.ScreenCapturerAndroid
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import org.webrtc.SurfaceTextureHelper
import org.webrtc.VideoCapturer
import org.webrtc.VideoSource
import org.webrtc.VideoTrack
import java.util.concurrent.atomic.AtomicBoolean

class WebRtcSessionManager(
    private val context: Context,
    projectionData: Intent,
    private val iceConfigs: List<com.example.cbt_mobile.data.ICEConfig>,
    private val sendSignal: (StreamMessage) -> Unit,
    private val sessionId: Long,
    private val onProjectionStopped: () -> Unit,
) {
    private val eglBase = EglBase.create()
    private val factory: PeerConnectionFactory
    private val capturer: VideoCapturer
    private val videoSource: VideoSource
    private val videoTrack: VideoTrack
    private val surfaceHelper: SurfaceTextureHelper
    private var peerConnection: PeerConnection? = null
    private var profileName = "gallery-low"
    private var capturing = false
    private val pendingRemoteIceCandidates = mutableListOf<IceCandidate>()
    private val closed = AtomicBoolean(false)
    private val remoteDescriptionSet = AtomicBoolean(false)
    private val offerInProgress = AtomicBoolean(false)

    init {
        PeerConnectionFactory.initialize(PeerConnectionFactory.InitializationOptions.builder(context).createInitializationOptions())
        factory = PeerConnectionFactory.builder()
            .setVideoEncoderFactory(HardwareVideoEncoderFactory(eglBase.eglBaseContext, true, true))
            .setVideoDecoderFactory(DefaultVideoDecoderFactory(eglBase.eglBaseContext))
            .createPeerConnectionFactory()
        capturer = ScreenCapturerAndroid(projectionData, object : MediaProjection.Callback() {
            override fun onStop() = onProjectionStopped()
        })
        videoSource = factory.createVideoSource(true)
        surfaceHelper = SurfaceTextureHelper.create("ScreenCaptureThread", eglBase.eglBaseContext)
        capturer.initialize(surfaceHelper, context, videoSource.capturerObserver)
        videoTrack = factory.createVideoTrack("screen-video", videoSource)
        applyProfile("gallery-low")
    }

    fun handle(message: StreamMessage) {
        if (closed.get()) return
        when (message.type) {
            "webrtc.offer" -> acceptOffer(message.payload.optString("sdp"))
            "webrtc.ice_candidate" -> {
                val candidate = IceCandidate(
                    message.payload.optString("sdp_mid"),
                    message.payload.optInt("sdp_mline_index"),
                    message.payload.optString("candidate"),
                )
                val peer = peerConnection
                if (peer != null && remoteDescriptionSet.get()) {
                    peer.addIceCandidate(candidate)
                } else {
                    synchronized(pendingRemoteIceCandidates) { pendingRemoteIceCandidates += candidate }
                }
            }
            "stream.quality" -> applyProfile(message.payload.optString("quality_profile", "gallery-low"))
            "stream.stop" -> close()
        }
    }

    private fun acceptOffer(sdp: String) {
        if (sdp.isBlank() || closed.get() || !offerInProgress.compareAndSet(false, true)) return
        val peer = peerConnection ?: createPeerConnection().also { peerConnection = it }
        peer.setRemoteDescription(SimpleSdpObserver(onSuccess = {
            if (closed.get()) return@SimpleSdpObserver
            peer.createAnswer(SimpleSdpObserver(onDescription = { answer ->
                if (closed.get()) return@SimpleSdpObserver
                peer.setLocalDescription(SimpleSdpObserver(onSuccess = {
                    if (closed.get()) return@SimpleSdpObserver
                    remoteDescriptionSet.set(true)
                    val pendingCandidates = synchronized(pendingRemoteIceCandidates) {
                        pendingRemoteIceCandidates.toList().also { pendingRemoteIceCandidates.clear() }
                    }
                    pendingCandidates.forEach(peer::addIceCandidate)
                    sendSignal(StreamMessage("webrtc.answer", sessionId, payload = JSONObject().put("type", answer.type.canonicalForm()).put("sdp", answer.description).put("quality_profile", profileName)))
                    offerInProgress.set(false)
                }), answer)
            }), MediaConstraints())
        }), SessionDescription(SessionDescription.Type.OFFER, sdp))
    }

    private fun createPeerConnection(): PeerConnection {
        val servers = iceConfigs.flatMap { config ->
            config.urls.map { url -> PeerConnection.IceServer.builder(url).setUsername(config.username).setPassword(config.credential).createIceServer() }
        }
        val config = PeerConnection.RTCConfiguration(servers).apply { sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN }
        val peer = requireNotNull(factory.createPeerConnection(config, object : PeerConnection.Observer {
            override fun onSignalingChange(state: PeerConnection.SignalingState?) = Unit
            override fun onIceConnectionChange(state: PeerConnection.IceConnectionState?) {
                runCatching {
                    if (closed.get()) return@runCatching
                    when (state) {
                        PeerConnection.IceConnectionState.CONNECTED, PeerConnection.IceConnectionState.COMPLETED -> sendSignal(StreamMessage("stream.live", sessionId, payload = JSONObject().put("quality_profile", profileName)))
                        PeerConnection.IceConnectionState.DISCONNECTED, PeerConnection.IceConnectionState.FAILED -> sendSignal(StreamMessage("stream.reconnecting", sessionId, payload = JSONObject().put("quality_profile", profileName)))
                        else -> Unit
                    }
                }
            }
            override fun onIceConnectionReceivingChange(receiving: Boolean) = Unit
            override fun onIceGatheringChange(state: PeerConnection.IceGatheringState?) = Unit
            override fun onIceCandidate(candidate: IceCandidate) {
                runCatching {
                    if (closed.get()) return@runCatching
                    sendSignal(StreamMessage("webrtc.ice_candidate", sessionId, payload = JSONObject().put("sdp_mid", candidate.sdpMid).put("sdp_mline_index", candidate.sdpMLineIndex).put("candidate", candidate.sdp)))
                }
            }
            override fun onIceCandidatesRemoved(candidates: Array<out IceCandidate>?) = Unit
            override fun onAddStream(stream: MediaStream?) = Unit
            override fun onRemoveStream(stream: MediaStream?) = Unit
            override fun onDataChannel(channel: DataChannel?) = Unit
            override fun onRenegotiationNeeded() = Unit
            override fun onAddTrack(receiver: RtpReceiver?, streams: Array<out MediaStream>?) = Unit
        }))
        peer.addTrack(videoTrack, listOf("screen-stream"))
        return peer
    }

    fun applyProfile(name: String) {
        if (closed.get()) return
        profileName = name
        val profile = CaptureProfile.from(name)
        if (profile.fps == 0) {
            if (capturing) runCatching { capturer.stopCapture() }
            capturing = false
            videoTrack.setEnabled(false)
            return
        }
        videoTrack.setEnabled(true)
        if (!capturing) {
            capturer.startCapture(profile.width, profile.height, profile.fps)
            capturing = true
        } else {
            capturer.changeCaptureFormat(profile.width, profile.height, profile.fps)
        }
        peerConnection?.senders?.firstOrNull { it.track()?.kind() == "video" }?.let { sender ->
            val parameters = sender.parameters
            parameters.encodings.forEach { it.maxBitrateBps = profile.maxBitrateBps }
            sender.parameters = parameters
        }
    }

    fun close() {
        if (!closed.compareAndSet(false, true)) return
        if (capturing) runCatching { capturer.stopCapture() }
        capturing = false
        runCatching { peerConnection?.close() }
        peerConnection = null
        synchronized(pendingRemoteIceCandidates) { pendingRemoteIceCandidates.clear() }
        remoteDescriptionSet.set(false)
        offerInProgress.set(false)
        runCatching { videoTrack.dispose() }
        runCatching { videoSource.dispose() }
        runCatching { capturer.dispose() }
        runCatching { surfaceHelper.dispose() }
        runCatching { factory.dispose() }
        runCatching { eglBase.release() }
    }
}

private class SimpleSdpObserver(
    private val onSuccess: () -> Unit = {},
    private val onDescription: (SessionDescription) -> Unit = {},
) : SdpObserver {
    override fun onCreateSuccess(description: SessionDescription) { runCatching { onDescription(description) } }
    override fun onSetSuccess() { runCatching { onSuccess() } }
    override fun onCreateFailure(error: String?) = Unit
    override fun onSetFailure(error: String?) = Unit
}
