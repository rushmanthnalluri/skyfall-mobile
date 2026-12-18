package dev.skyfall.portal.streaming

import android.content.Context
import android.media.projection.MediaProjection
import dev.skyfall.portal.config.ConfigStore
import dev.skyfall.portal.core.StateHub
import dev.skyfall.portal.service.GestureController
import dev.skyfall.portal.transport.ReverseUplinkService
import java.nio.charset.StandardCharsets
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import org.json.JSONArray
import org.json.JSONObject
import org.webrtc.DataChannel
import org.webrtc.DefaultVideoDecoderFactory
import org.webrtc.DefaultVideoEncoderFactory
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

/**
 * Manages live WebRTC screen streaming sessions over reverse uplink signaling,
 * supporting aspect-fit bounding boxes, multi-viewer session caps, and DataChannel touch input.
 */
object WebRtcStreamManager {

    interface SignalingSink {
        fun sendSignal(method: String, params: JSONObject)
    }

    private data class StreamSession(
        val sessionId: String,
        val peerConnection: PeerConnection,
        var controlChannel: DataChannel? = null,
        @Volatile var connected: Boolean = false,
    )

    private var factory: PeerConnectionFactory? = null
    private var eglBase: EglBase? = null
    private val cleanup = Executors.newSingleThreadScheduledExecutor { Thread(it, "SkyfallStreamCleanup").apply { isDaemon = true } }
    private val generation = AtomicLong()
    @Volatile private var grant: ScreenCaptureService.Companion.Grant? = null
    fun isSharing() = grant != null
    private var videoCapturer: VideoCapturer? = null
    private var videoSource: VideoSource? = null
    private var videoTrack: VideoTrack? = null
    private var surfaceHelper: SurfaceTextureHelper? = null
    private var captureDimensions: CaptureBounds.Dimensions? = null

    private val sessions = ConcurrentHashMap<String, StreamSession>()

    @Volatile
    var signalingSink: SignalingSink? = null

    /** Only the local dashboard can prepare a share. Android still grants the projection. */
    @Synchronized
    fun prepareShare(context: Context) {
        check(ConfigStore.autoAcceptScreenShare && ReverseUplinkService.isConnected)
        check(grant == null)
        val ticket = generation.get()
        val approved = ScreenCaptureService.requestGrant(context) ?: error("Screen sharing was not approved")
        grant = approved
        try {
            check(ticket == generation.get() && ReverseUplinkService.isConnected && ConfigStore.autoAcceptScreenShare)
            ensureCapturePipeline(context, JSONObject())
            cleanup.schedule({
                synchronized(WebRtcStreamManager) {
                    if (grant === approved && sessions.values.none { it.connected }) {
                        stopStream(reason = "approval_expired")
                    }
                }
            }, 60, TimeUnit.SECONDS)
        } catch (e: Exception) {
            releaseCapturePipeline()
            throw e
        }
    }

    @Synchronized
    fun startStream(context: Context, params: JSONObject): JSONObject {
        val sessionId = params.optString("sessionId").takeIf { it.isNotBlank() }
            ?: UUID.randomUUID().toString()

        require(!sessions.containsKey(sessionId)) { "Stream session already active" }
        checkViewerAdmission(sessions.size, ConfigStore.streamSessionLimit, ConfigStore.autoAcceptScreenShare)

        val ticket = generation.get()
        if (videoCapturer == null) {
            grant = ScreenCaptureService.requestGrant(context)
                ?: throw IllegalStateException("Screen sharing consent denied or timed out")
        } else if (sessions.isEmpty() && !ConfigStore.autoAcceptScreenShare) {
            releaseCapturePipeline()
            error("Pre-approved screen sharing was disabled")
        }
        try {
            check(ticket == generation.get() && ReverseUplinkService.isConnected) { "Uplink closed" }
            ensureCapturePipeline(context, params)
            return startPeer(sessionId, params)
        } catch (e: Exception) {
            stopStream(sessionId, "start_failed")
            throw e
        }
    }

    internal fun checkViewerAdmission(count: Int, limit: Int, autoAccept: Boolean) {
        check(count < limit) { "Concurrent stream session limit ($limit) reached" }
        check(count == 0 || autoAccept) { "Additional viewers are disabled on the device" }
    }

    private fun startPeer(sessionId: String, params: JSONObject): JSONObject {
        val iceServers = parseIceServers(params.optJSONArray("iceServers"))
        val pc = createPeerConnection(sessionId, iceServers)
            ?: throw IllegalStateException("Failed to initialize WebRTC PeerConnection")

        val session = StreamSession(sessionId, pc)
        sessions[sessionId] = session
        cleanup.schedule({
            synchronized(WebRtcStreamManager) {
                if (sessions[sessionId] === session && !session.connected) {
                    stopStream(sessionId, "connection_timeout")
                }
            }
        }, 60, TimeUnit.SECONDS)

        val streamIds = listOf("skyfall-stream")
        videoTrack?.let { pc.addTrack(it, streamIds) }

        val dataChannel = pc.createDataChannel("skyfall-control", DataChannel.Init().apply { ordered = true })
        session.controlChannel = dataChannel
        attachControlChannel(dataChannel)

        val waitForOffer = params.optBoolean("waitForOffer", false)
        if (!waitForOffer) {
            createAndSendOffer(sessionId, pc)
        }

        val dims = captureDimensions ?: CaptureBounds.Dimensions(720, 1280)
        return JSONObject().apply {
            put("sessionId", sessionId)
            put("width", dims.width)
            put("height", dims.height)
            put("waitForOffer", waitForOffer)
            put("activeSessions", sessions.size)
        }
    }

    @Synchronized
    fun handleRemoteOffer(sessionId: String, sdp: String): JSONObject {
        val session = sessions[sessionId]
            ?: throw IllegalArgumentException("Unknown stream session: $sessionId")
        val offer = SessionDescription(SessionDescription.Type.OFFER, sdp)
        session.peerConnection.setRemoteDescription(SimpleSdpObserver(), offer)
        session.peerConnection.createAnswer(object : SimpleSdpObserver() {
            override fun onCreateSuccess(desc: SessionDescription?) {
                desc ?: return
                session.peerConnection.setLocalDescription(SimpleSdpObserver(), desc)
                signalingSink?.sendSignal(
                    "webrtc/answer",
                    JSONObject().put("sessionId", sessionId).put("sdp", desc.description),
                )
            }
        }, MediaConstraints())
        return JSONObject().put("sessionId", sessionId).put("accepted", true)
    }

    @Synchronized
    fun handleRemoteAnswer(sessionId: String?, sdp: String): JSONObject {
        val session = if (!sessionId.isNullOrBlank()) {
            sessions[sessionId]
        } else {
            sessions.values.firstOrNull()
        } ?: throw IllegalArgumentException("No active stream session for answer")

        session.peerConnection.setRemoteDescription(
            SimpleSdpObserver(),
            SessionDescription(SessionDescription.Type.ANSWER, sdp),
        )
        return JSONObject().put("sessionId", session.sessionId).put("applied", true)
    }

    @Synchronized
    fun addIceCandidate(
        sessionId: String?,
        candidate: String,
        sdpMid: String?,
        sdpMLineIndex: Int,
    ): JSONObject {
        val session = if (!sessionId.isNullOrBlank()) {
            sessions[sessionId]
        } else {
            sessions.values.firstOrNull()
        } ?: throw IllegalArgumentException("No active stream session for ICE candidate")

        session.peerConnection.addIceCandidate(IceCandidate(sdpMid, sdpMLineIndex, candidate))
        return JSONObject().put("sessionId", session.sessionId).put("added", true)
    }

    fun stopSharing(reason: String = "stopped_on_device") {
        generation.incrementAndGet()
        cleanup.execute { stopStream(reason = reason) }
    }

    @Synchronized
    fun stopStream(sessionId: String? = null, reason: String = "stopped_by_client"): JSONObject {
        val ids = if (sessionId.isNullOrBlank()) sessions.keys.toList() else listOf(sessionId)
        for (id in ids) {
            val removed = sessions.remove(id) ?: continue
            runCatching { removed.controlChannel?.close() }
            runCatching { removed.controlChannel?.dispose() }
            runCatching { removed.peerConnection.dispose() }
            signalingSink?.sendSignal(
                "stream/stopped",
                JSONObject().put("sessionId", id).put("reason", reason),
            )
        }

        if (sessions.isEmpty()) {
            releaseCapturePipeline()
        }
        return JSONObject().put("activeSessions", sessions.size)
    }

    private fun ensureCapturePipeline(context: Context, params: JSONObject) {
        if (factory == null) {
            PeerConnectionFactory.initialize(
                PeerConnectionFactory.InitializationOptions.builder(context.applicationContext)
                    .createInitializationOptions(),
            )
            val egl = EglBase.create()
            eglBase = egl
            factory = PeerConnectionFactory.builder()
                .setVideoEncoderFactory(DefaultVideoEncoderFactory(egl.eglBaseContext, true, true))
                .setVideoDecoderFactory(DefaultVideoDecoderFactory(egl.eglBaseContext))
                .createPeerConnectionFactory()
        }

        if (videoCapturer != null) return
        val projData = grant?.data
            ?: throw IllegalStateException("MediaProjection token unavailable")

        val (scrW, scrH, _) = StateHub.readDisplayMetrics(context)
        val dims = CaptureBounds.resolveTargetSize(
            screenWidth = scrW,
            screenHeight = scrH,
            width = params.optInt("width", -1).takeIf { it > 0 },
            height = params.optInt("height", -1).takeIf { it > 0 },
            maxWidth = params.optInt("maxWidth", -1).takeIf { it > 0 },
            maxHeight = params.optInt("maxHeight", -1).takeIf { it > 0 },
        )
        captureDimensions = dims
        val fps = params.optInt("fps", 24).coerceIn(5, 60)

        val capturer = ScreenCapturerAndroid(
            projData,
            object : MediaProjection.Callback() {
                override fun onStop() {
                    // WebRTC callbacks may run on the capture thread, which stopCapture joins.
                    cleanup.execute {
                        synchronized(WebRtcStreamManager) {
                            if (grant?.data === projData) stopStream(reason = "media_projection_revoked")
                        }
                    }
                }
            },
        )
        val pcf = factory!!
        val helper = SurfaceTextureHelper.create("SkyfallScreenCapture", eglBase!!.eglBaseContext)
        val source = pcf.createVideoSource(true)
        videoCapturer = capturer
        surfaceHelper = helper
        videoSource = source
        capturer.initialize(helper, context.applicationContext, source.capturerObserver)
        capturer.startCapture(dims.width, dims.height, fps)
        videoTrack = pcf.createVideoTrack("skyfall-video", source).apply { setEnabled(true) }
    }

    private fun releaseCapturePipeline() {
        runCatching { videoCapturer?.stopCapture() }
        runCatching { videoCapturer?.dispose() }
        runCatching { videoTrack?.dispose() }
        runCatching { videoSource?.dispose() }
        runCatching { surfaceHelper?.dispose() }
        videoCapturer = null
        videoTrack = null
        videoSource = null
        surfaceHelper = null
        captureDimensions = null
        grant?.close()
        grant = null
    }

    private fun createPeerConnection(
        sessionId: String,
        iceServers: List<PeerConnection.IceServer>,
    ): PeerConnection? {
        val rtcConfig = PeerConnection.RTCConfiguration(iceServers).apply {
            sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
        }
        return factory?.createPeerConnection(
            rtcConfig,
            object : PeerConnection.Observer {
                override fun onIceCandidate(candidate: IceCandidate?) {
                    candidate ?: return
                    signalingSink?.sendSignal(
                        "webrtc/ice",
                        JSONObject().apply {
                            put("sessionId", sessionId)
                            put("candidate", candidate.sdp)
                            put("sdpMid", candidate.sdpMid)
                            put("sdpMLineIndex", candidate.sdpMLineIndex)
                        },
                    )
                }

                override fun onIceConnectionChange(state: PeerConnection.IceConnectionState?) {
                    if (state == PeerConnection.IceConnectionState.CONNECTED ||
                        state == PeerConnection.IceConnectionState.COMPLETED
                    ) {
                        val peer = sessions[sessionId] ?: return
                        if (peer.connected) return
                        peer.connected = true
                        signalingSink?.sendSignal(
                            "stream/ready",
                            JSONObject().put("sessionId", sessionId),
                        )
                    } else if (state == PeerConnection.IceConnectionState.FAILED ||
                        state == PeerConnection.IceConnectionState.CLOSED
                    ) {
                        val peer = sessions[sessionId]
                        if (peer != null) cleanup.execute {
                            synchronized(WebRtcStreamManager) {
                                if (sessions[sessionId] === peer) stopStream(sessionId, reason = "ice_${state.name.lowercase()}")
                            }
                        }
                    }
                }

                override fun onDataChannel(dc: DataChannel?) {
                    dc?.let { attachControlChannel(it) }
                }

                override fun onSignalingChange(p0: PeerConnection.SignalingState?) = Unit
                override fun onIceConnectionReceivingChange(p0: Boolean) = Unit
                override fun onIceGatheringChange(p0: PeerConnection.IceGatheringState?) = Unit
                override fun onIceCandidatesRemoved(p0: Array<out IceCandidate>?) = Unit
                override fun onAddStream(p0: MediaStream?) = Unit
                override fun onRemoveStream(p0: MediaStream?) = Unit
                override fun onRenegotiationNeeded() = Unit
                override fun onAddTrack(p0: RtpReceiver?, p1: Array<out MediaStream>?) = Unit
            },
        )
    }

    private fun createAndSendOffer(sessionId: String, pc: PeerConnection) {
        val constraints = MediaConstraints().apply {
            mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveVideo", "false"))
            mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveAudio", "false"))
        }
        pc.createOffer(object : SimpleSdpObserver() {
            override fun onCreateSuccess(desc: SessionDescription?) {
                desc ?: return
                pc.setLocalDescription(SimpleSdpObserver(), desc)
                signalingSink?.sendSignal(
                    "webrtc/offer",
                    JSONObject().put("sessionId", sessionId).put("sdp", desc.description),
                )
            }

            override fun onCreateFailure(err: String?) {
                signalingSink?.sendSignal(
                    "stream/error",
                    JSONObject().put("sessionId", sessionId).put("error", "offer_failed").put("message", err.orEmpty()),
                )
            }
        }, constraints)
    }

    private fun attachControlChannel(channel: DataChannel) {
        channel.registerObserver(object : DataChannel.Observer {
            override fun onBufferedAmountChange(p0: Long) = Unit
            override fun onStateChange() = Unit
            override fun onMessage(buffer: DataChannel.Buffer?) {
                val buf = buffer ?: return
                val bytes = ByteArray(buf.data.remaining())
                buf.data.get(bytes)
                val text = String(bytes, StandardCharsets.UTF_8)
                handleControlPayload(text)
            }
        })
    }

    private fun handleControlPayload(raw: String) {
        val a11y = StateHub.accessibilityService ?: return
        val json = runCatching { JSONObject(raw) }.getOrNull() ?: return
        when (json.optString("type")) {
            "tap" -> {
                val x = json.optDouble("x", -1.0).toFloat()
                val y = json.optDouble("y", -1.0).toFloat()
                GestureController.tap(a11y, x, y)
            }
            "swipe" -> {
                GestureController.swipe(
                    a11y,
                    json.optDouble("startX", 0.0).toFloat(),
                    json.optDouble("startY", 0.0).toFloat(),
                    json.optDouble("endX", 0.0).toFloat(),
                    json.optDouble("endY", 0.0).toFloat(),
                    json.optLong("duration", 260L),
                )
            }
            "global" -> {
                GestureController.globalAction(a11y, json.optInt("action", 1))
            }
        }
    }

    private fun parseIceServers(arr: JSONArray?): List<PeerConnection.IceServer> {
        if (arr == null || arr.length() == 0) {
            return listOf(PeerConnection.IceServer.builder("stun:stun.l.google.com:19302").createIceServer())
        }
        val list = mutableListOf<PeerConnection.IceServer>()
        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue
            val urls = mutableListOf<String>()
            when (val rawUrls = item.opt("urls")) {
                is String -> urls.add(rawUrls)
                is JSONArray -> for (j in 0 until rawUrls.length()) urls.add(rawUrls.getString(j))
            }
            if (urls.isEmpty()) continue
            val builder = PeerConnection.IceServer.builder(urls)
            val user = item.optString("username")
            val cred = item.optString("credential")
            if (user.isNotBlank()) builder.setUsername(user)
            if (cred.isNotBlank()) builder.setPassword(cred)
            list.add(builder.createIceServer())
        }
        return list
    }

    private open class SimpleSdpObserver : SdpObserver {
        override fun onCreateSuccess(desc: SessionDescription?) = Unit
        override fun onSetSuccess() = Unit
        override fun onCreateFailure(err: String?) = Unit
        override fun onSetFailure(err: String?) = Unit
    }
}
