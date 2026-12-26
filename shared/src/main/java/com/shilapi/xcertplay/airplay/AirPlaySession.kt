package com.shilapi.xcertplay.airplay

import android.util.Log
import com.shilapi.xcertplay.mfi.MfiAuthenticator
import com.shilapi.xcertplay.transport.BlockingDuplexByteStream
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.Closeable
import java.io.IOException
import java.math.BigInteger
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean

data class AirPlayDeviceInfo(
    val name: String,
    val deviceId: String,
    val wifiMac: String,
    val model: String,
)

/** Session lifecycle and command callbacks for the driver/UI layer. */
interface AirPlaySessionListener {
    /** Explicit, live opt-in. A negotiated video stream alone does not lift the ordinary body cap. */
    fun allowsLargeVideoResources(session: AirPlaySession): Boolean = false
    /** A bounded video body was discarded; no request ID can be decoded from its missing body. */
    fun onVideoResourceRejected(session: AirPlaySession, streamId: Long, reason: String, bodyBytes: Int) {}
    fun onTcpAccepted(event: AirPlayTcpAccepted) {}
    fun onSessionActive(session: AirPlaySession) {}
    fun onSessionEnded(session: AirPlaySession) {}
    /**
     * After the session SETUP the iPhone waited for its event connection in vain and closed the control connection.
     * Called on the control thread, which holds no lock, before [onSessionEnded].
     */
    fun onEventConnectionMissing(session: AirPlaySession) {}
    fun onVideoFrameRendered(session: AirPlaySession) {}
    /** Validated downstream; immutable copy of iPhone's top-left grayscale coverage PNG. */
    fun onCornerMask(session: AirPlaySession, png: ByteArray, displayWidth: Int) {}
    fun onTransportError(message: String) {}
    fun onDeviceInfo(session: AirPlaySession, info: AirPlayDeviceInfo) {}
    fun onHostUiRequested(session: AirPlaySession) {}
    fun onCommand(session: AirPlaySession, type: String, params: Map<String, Any?>) {}
    /** Video in car: a playback message on a remote control session (X-Apple-StreamID). */
    fun onRemoteControlMessage(session: AirPlaySession, streamId: Long, message: Map<String, Any?>) {}
    /** Video in car: the iPhone tore down one remote control session; CarPlay goes on. */
    fun onRemoteControlStreamEnded(session: AirPlaySession, streamId: Long) {}
    /** Video in car: requestUI "videoplayback:", the iPhone asks the car to show its video player. */
    fun onVideoPlaybackUiRequested(session: AirPlaySession) {}
    /** False when this listener drops "TRACE " lines: the session then skips building their hex dumps. */
    val wantsTrace: Boolean get() = true
    fun onDebugLog(message: String) {}
}

/** Stream transport seam; media decode/render is supplied by a later layer. */
interface AirPlayMediaHandler {
    fun onScreen(session: AirPlaySession, type: Int, stream: Map<String, Any?>): Int? = null
    fun onAudio(session: AirPlaySession, type: Int, stream: Map<String, Any?>): Map<String, Any?>? = null
    fun onDataStream(session: AirPlaySession, stream: Map<String, Any?>): Map<String, Any?>? = null
    /** CarPlay's main buffered audio (type 103): the SETUP response, or null to decline it. */
    fun onBufferedAudio(session: AirPlaySession, stream: Map<String, Any?>): Map<String, Any?>? = null
    /**
     * SETRATE, SETRATEANCHORTIME, GETANCHOR and FLUSHBUFFERED for the buffered stream: the response
     * plist (the anchor), or null for an empty 200.
     */
    fun onBufferedAudioControl(session: AirPlaySession, method: String, body: Map<String, Any?>): Map<String, Any?>? = null
    fun onFeedback(session: AirPlaySession): Map<String, Any?>? = null
    fun onTeardown(session: AirPlaySession, type: Int) {}
    fun onSessionClosed(session: AirPlaySession) {}
    fun setIapTunnelHandler(handler: ((BlockingDuplexByteStream) -> Boolean)?) {}
    fun onSetupResponseSent(session: AirPlaySession) {}
    /** duckAudio (true) and unduckAudio (false): the iPhone marks the start and end of a navigation prompt. */
    fun onAudioDuck(session: AirPlaySession, ducked: Boolean) {}
    /**
     * False while no screen is attached that could show the main screen's frames, e.g. while CarPlay
     * is hidden behind another app. No frame can then render to prove that a session works.
     */
    fun hasMainScreenOutput(): Boolean = true
    /**
     * How many times a screen for the main screen has been attached; it only grows. A change shows that
     * one was attached in between, even if CarPlay was hidden again before [hasMainScreenOutput] was asked.
     */
    fun mainScreenOutputAttachments(): Long = 0L
}

/**
 * One CarPlay AirPlay control connection.
 *
 * It owns the RTSP framing, pairing/auth/info routing, the encrypted event channel used for HID
 * input, stream SETUP/TEARDOWN routing, the NTP timing exchange, and the keep-alive socket.
 */
class AirPlaySession(
    private val socket: Socket,
    private val config: AirPlayConfig,
    private val identity: AirPlayIdentity,
    private val pairings: PairingStore,
    private val mfi: MfiAuthenticator?,
    private val listener: AirPlaySessionListener,
    private val media: AirPlayMediaHandler,
) : Closeable {
    internal val pairSetup = PairSetup(identity, pairings)
    internal val pairVerify = PairVerify(identity, pairings)
    internal var cipher: ControlCipher? = null
    internal var controlBodyBudget = ControlBodyBudget.shared
    internal var encBuf = ByteArray(0)
    internal var deviceBtMac = ""
    internal val activeStreams = linkedSetOf<Int>()
    @Volatile private var videoControlStreamIds: Set<Long> = emptySet()

    /** Counts the iPhone's cluster stream setups; 0 while no cluster stream is up. */
    @Volatile var clusterStream = 0
        private set
    private var clusterStreamSetups = 0
    @Volatile private var mainScreenToken: Any? = null
    @Volatile private var mainFrameRendered = false
    // Activity 重建后仍可判断当前会话的中控主视频是否已经出帧。
    val hasRenderedMainFrame: Boolean get() = mainFrameRendered && !closed.get()
    @Volatile private var audioReceived = false
    /** The iPhone sent decrypted main audio (music, calls, prompts, Siri; types 100, 102, 103) on this session. */
    val hasReceivedAudio: Boolean get() = audioReceived && !closed.get()
    @Volatile private var mainVideoReceived = false
    /**
     * The iPhone sent a decrypted main-screen frame (type 110) on this session. The stream's codec configuration
     * and its keepalives, all that the stuck iPhones in #975 and #249 send on it, do not count.
     */
    val hasReceivedMainVideo: Boolean get() = mainVideoReceived && !closed.get()

    private val closed = AtomicBoolean(false)
    internal val isClosed: Boolean get() = closed.get()
    private val notified = AtomicBoolean(false)
    private var eventServer: ServerSocket? = null
    /** The event port SETUP gave the iPhone, 0 before that. Kept, like the two below, after teardown. */
    @Volatile private var eventPort = 0
    @Volatile private var eventPortOpenedNanos = 0L
    @Volatile private var eventConnectionArrived = false
    private var eventSocket: Socket? = null
    private var eventCipher: ControlCipher? = null
    private var eventCseq = 0
    private var pendingNightMode: Boolean? = null
    private val firstTouchSendLogged = AtomicBoolean(false)
    private val touchSendFailureLogged = AtomicBoolean(false)
    // Only the controller's single touch thread calls sendTouch.
    private val touchSlots = AirPlayTouchSlots(AirPlayHid.TOUCH_CONTACTS)
    private val ntp = NtpClock()
    private var keepAliveSocket: DatagramSocket? = null
    private var keepAliveThread: Thread? = null
    private val eventWriteLock = Any()
    private val eventThreads = CopyOnWriteArrayList<Thread>()

    val host: String = socket.inetAddress?.hostAddress ?: ""
    val localAddress: InetAddress? = socket.localAddress
    private val peerAddress: InetAddress? = socket.inetAddress
    internal val remoteAddress: InetAddress?
        get() = (socket.remoteSocketAddress as? InetSocketAddress)?.address
    val controllerId: String? get() = pairVerify.verifiedControllerId
    val sharedSecret: ByteArray? get() = pairVerify.shared?.copyOf()
    val videoInCar: Boolean get() = config.videoInCar
    private val videoPlaybackAvailability = VideoPlaybackAvailability { allowed ->
        sendCommand(
            linkedMapOf(
                "type" to "setVideoPlaybackAllowed",
                "params" to linkedMapOf("videoPlaybackAllowed" to allowed),
            ),
        )
    }

    fun syncedNtp(): BigInteger = ntp.syncedNtp()

    internal fun logDebug(message: String) = debugLog(message)

    internal fun videoFrameRendered() {
        if (closed.get()) return
        mainFrameRendered = true
        listener.onVideoFrameRendered(this)
    }

    /** Called for every decrypted audio packet, so it only writes the first time. */
    internal fun noteAudioReceived() {
        if (!audioReceived) audioReceived = true
    }

    /** Called for every decrypted main-screen frame, so it only writes the first time. */
    internal fun noteMainVideoReceived() {
        if (!mainVideoReceived) mainVideoReceived = true
    }

    internal fun logTrace(message: String) = trace { message }

    fun start() {
        Thread(::runControl, "airplay-control").apply {
            isDaemon = true
            start()
        }
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        videoControlStreamIds = emptySet()
        mainScreenToken = null
        clearClusterContent()
        safeClose(socket)
        try {
            media.onSessionClosed(this)
        } catch (error: Exception) {
            Log.w(TAG, "airplay media stream teardown failed", error)
        }
        teardown()
        if (notified.compareAndSet(false, true)) listener.onSessionEnded(this)
    }

    /** Stable identity of the usable primary screen; replaced on SETUP, absent after teardown/close. */
    internal fun mainScreenSessionToken(): Any? = if (closed.get()) null else mainScreenToken

    /**
     * Asks the iPhone to draw CarPlay's cluster UI on the alt screen (showUI with the display's URL,
     * then a keyframe) or to stop drawing it (stopUI). The stream stays up either way; CarKit handles
     * both as car-initiated commands for a screen UUID.
     */
    fun setClusterUiShown(shown: Boolean): Boolean {
        synchronized(clusterCommandLock) {
            if (closed.get() || clusterStream <= 0) return false
            val content = synchronized(clusterContentLock) { clusterContent } ?: return false
            if (!shown) {
                val sent = sendCommand(mapOf("type" to "stopUI",
                    "params" to mapOf("uuid" to AirPlayInfoPlist.ALT_UUID)))
                return synchronized(clusterContentLock) {
                    val current = clusterContent ?: return false
                    if (closed.get() || current.stream != content.stream) {
                        if (sent) clusterContent = current.copy(displayed = null, shown = false, token = Any())
                        return false
                    }
                    if (sent) clusterContent = current.copy(shown = false)
                    sent
                }
            }
            return showClusterUrl(content, content.requested ?: return false)
        }
    }

    private data class ClusterContent(val stream: Int, val requested: String?, val displayed: String?,
        val shown: Boolean = true, val token: Any = Any())
    private val clusterContentLock = Any()
    private val clusterCommandLock = Any()
    @Volatile private var clusterContent: ClusterContent? = null
    private var requestedClusterUrl = config.cluster?.initialUrl // guarded by clusterContentLock

    /** Last delivered content for this stream. Pending selections never grant wheel zoom eligibility. */
    fun clusterUrl(): String? = clusterContentRoute()?.second

    /** One immutable snapshot keeps content and generation checks consistent without locking keys. */
    internal fun clusterContentRoute(): Triple<Int, String?, Any>? {
        val content = clusterContent ?: return null
        if (closed.get() || content.stream != clusterStream) return null
        return Triple(content.stream, content.displayed, content.token)
    }

    /**
     * Switches the dashboard to another of the iPhone's `altScreenURLs` without reconnecting: `showUI`
     * with that URL and a keyframe (on a Tang this switches map, turn card and both at once). With [send]
     * false (the map is paused) the URL is only kept for the next `showUI`. False without a cluster stream.
     */
    fun setClusterUrl(url: String, send: Boolean): Boolean {
        return synchronized(clusterCommandLock) {
            val content = synchronized(clusterContentLock) {
                val current = clusterContent ?: return false
                if (closed.get() || current.stream != clusterStream || config.cluster == null) return false
                requestedClusterUrl = url
                current.copy(requested = url).also { clusterContent = it }
            }
            if (!send) true else showClusterUrl(content, url)
        }
    }

    /** Seeds a retained controller selection even when this phone has not set up its cluster yet. */
    internal fun restoreClusterUrl(url: String, send: Boolean): Boolean = synchronized(clusterCommandLock) {
        val content = synchronized(clusterContentLock) {
            if (closed.get() || config.cluster == null) return false
            requestedClusterUrl = url
            clusterContent?.copy(requested = url)?.also { clusterContent = it }
        }
        if (content == null || !send || (content.shown && content.displayed == url)) true
        else showClusterUrl(content, url)
    }

    private fun showClusterUrl(content: ClusterContent, url: String): Boolean {
        if (closed.get() || clusterStream != content.stream) return false
        val uuid = AirPlayInfoPlist.ALT_UUID
        val uiSent = sendCommand(mapOf("type" to "showUI", "params" to mapOf("uuid" to uuid, "url" to url)))
        val sent = uiSent && clusterStream == content.stream && !closed.get() &&
            sendCommand(mapOf("type" to "forceKeyFrame", "params" to mapOf("uuid" to uuid)))
        return synchronized(clusterContentLock) {
            val current = clusterContent ?: return false
            if (closed.get() || current.stream != content.stream || clusterStream != content.stream) {
                // A command already in flight can outlast re-SETUP. Its displayed result is unknown.
                if (uiSent) clusterContent = current.copy(displayed = null, token = Any())
                return false
            }
            if (uiSent) clusterContent = current.copy(displayed = if (sent) url else null,
                shown = true, token = Any())
            sent
        }
    }

    private fun beginClusterContent() = synchronized(clusterContentLock) {
        val stream = ++clusterStreamSetups
        val initial = config.cluster?.initialUrl
        clusterContent = ClusterContent(stream, requestedClusterUrl, initial)
        clusterStream = stream
    }

    private fun clearClusterContent() = synchronized(clusterContentLock) {
        clusterStream = 0
        clusterContent = null
    }

    // Re-SETUP starts at initialURL. Reapply the saved live selection only after SETUP was answered,
    // or the event channel becomes ready, without claiming it was displayed before delivery.
    private fun reapplyClusterContent() {
        synchronized(clusterCommandLock) {
            val content = clusterContent ?: return
            val requested = content.requested ?: return
            if (content.shown && requested != content.displayed) showClusterUrl(content, requested)
        }
    }

    /**
     * Zooms CarPlay's dashboard map one step, as a car's own zoom controls do: the car command
     * changeMapZoomLevel for the cluster screen's UUID. Seen with Apple Maps on a Tang: zoomDirection 0
     * zooms in, 1 zooms out. Sent only while the cluster stream is up.
     */
    fun changeMapZoomLevel(zoomIn: Boolean): Boolean = clusterStream > 0 && sendCommand(
        linkedMapOf(
            "type" to "changeMapZoomLevel",
            "params" to linkedMapOf(
                "uuid" to AirPlayInfoPlist.ALT_UUID,
                "zoomDirection" to if (zoomIn) ZOOM_DIRECTION_IN else ZOOM_DIRECTION_OUT,
            ),
        ),
    )

    /** Moves CarPlay on the main screen to one of its declared view areas, without reconnecting. */
    fun showViewArea(index: Int): Boolean =
        sendCommand(AirPlayInfoPlist.viewAreaCommand(index, config.main.viewAreas?.size ?: 1))

    fun sendCommand(command: Map<String, Any?>): Boolean = synchronized(eventWriteLock) {
        sendCommandLocked(command)
    }

    /**
     * A message on a video in car remote control session, framed like the iPhone's own: POST /command
     * with X-Apple-StreamID and {params: {data: bplist(message)}}.
     */
    fun sendRemoteControlMessage(streamId: Long, message: Map<String, Any?>): Boolean = synchronized(eventWriteLock) {
        sendCommandLocked(
            linkedMapOf("params" to linkedMapOf("data" to BplistCodec.encode(message))),
            "X-Apple-StreamID: $streamId\r\n",
        )
    }

    /**
     * Video in car: retains whether video may play now and sends the latest value once SETUP has
     * enabled video and the event channel is ready. An iPhone without the feature gets no command.
     */
    internal fun setVideoPlaybackAllowed(allowed: Boolean): VideoPlaybackDelivery =
        videoPlaybackAvailability.setDesired(allowed)

    private fun sendCommandLocked(command: Map<String, Any?>, extraHeaders: String = ""): Boolean {
        val socket = eventSocket ?: return false
        val cipher = eventCipher ?: return false
        eventCseq++
        val body = BplistCodec.encode(command)
        val head = "POST /command RTSP/1.0\r\n" + extraHeaders +
            "Content-Type: $PLIST_CONTENT_TYPE\r\n" +
            "Content-Length: ${body.size}\r\n" +
            "CSeq: $eventCseq\r\n\r\n"
        trace { "airplay event tx headers=$head bodyHex=${body.toHex()}" }
        return try {
            val bytes = cipher.encrypt(head.toByteArray(Charsets.US_ASCII) + body)
            val output = socket.getOutputStream()
            output.write(bytes)
            output.flush()
            true
        } catch (error: Exception) {
            Log.w(TAG, "airplay event command failed type=${command["type"]}", error)
            // A write that fails because the session is already closing, or because the event reader has
            // just let go of this socket after its own end, is a consequence, not a reason.
            if (!closed.get() && eventSocket === socket) {
                reportLog(StreamEndDiagnostics.eventCommandFailed(command["type"], error))
            }
            close()
            false
        }
    }

    /** [contacts] carry Android pointer ids; an empty list releases every finger. */
    fun sendTouch(contacts: List<AirPlayContact>): Boolean {
        val scaled = touchSlots.assign(contacts).map {
            it.copy(x = it.x * config.main.widthPixels, y = it.y * config.main.heightPixels)
        }
        val report = AirPlayHid.touchReport(scaled)
        val sendStartNs = System.nanoTime()
        val sent = sendHidReport(AirPlayHid.TOUCH_HID_UID, report)
        if (sent) com.shilapi.xcertplay.media.TouchLatencyProbe.onTouchSent(sendStartNs, System.nanoTime() - sendStartNs)
        if (sent && firstTouchSendLogged.compareAndSet(false, true)) {
            val first = scaled.firstOrNull()
            Log.i(
                TAG,
                "airplay touch report sent contacts=${scaled.size} first=" +
                    "(${first?.x},${first?.y},down=${first?.down}) report=${report.toHexString()}",
            )
        } else if (!sent && touchSendFailureLogged.compareAndSet(false, true)) {
            Log.w(TAG, "airplay touch dropped: event channel is not ready")
        }
        return sent
    }

    fun sendKnob(state: AirPlayKnobState, momentary: Boolean = true) {
        sendHidReport(AirPlayHid.KNOB_HID_UID, AirPlayHid.knobReport(state))
        if (momentary) sendHidReport(AirPlayHid.KNOB_HID_UID, AirPlayHid.knobReport(AirPlayKnobState()))
    }

    fun sendKnobSelect(down: Boolean) =
        sendHidReport(AirPlayHid.KNOB_HID_UID, AirPlayHid.knobReport(AirPlayKnobState(select = down)))

    fun sendMedia(index: Int) {
        sendHidReport(AirPlayHid.MEDIA_HID_UID, AirPlayHid.mediaReport(index))
        sendHidReport(AirPlayHid.MEDIA_HID_UID, AirPlayHid.mediaReport(0))
    }

    /** Presses [index] and keeps it down until [releaseMedia]; the iPhone seeks while Fast Forward or Rewind is held. */
    fun holdMedia(index: Int) = sendHidReport(AirPlayHid.MEDIA_HID_UID, AirPlayHid.mediaReport(index))

    fun releaseMedia() = sendHidReport(AirPlayHid.MEDIA_HID_UID, AirPlayHid.mediaReport(0))

    fun sendTelephony(index: Int) {
        sendHidReport(AirPlayHid.TELEPHONY_HID_UID, AirPlayHid.telephonyReport(index))
        sendHidReport(AirPlayHid.TELEPHONY_HID_UID, AirPlayHid.telephonyReport(0))
    }

    fun invokeSiri() {
        sendCommand(linkedMapOf("type" to "requestSiri", "params" to linkedMapOf("siriAction" to 2)))
        sendCommand(linkedMapOf("type" to "requestSiri", "params" to linkedMapOf("siriAction" to 3)))
    }

    fun sendIapMessage(data: ByteArray, timeoutMillis: Long = 0L): Boolean {
        require(timeoutMillis >= 0) { "timeoutMillis must not be negative" }
        val command = linkedMapOf<String, Any?>(
            "type" to "iAPSendMessage",
            "params" to linkedMapOf("data" to data),
        )
        if (timeoutMillis == 0L) return sendCommand(command)

        val deadlineNanos = System.nanoTime() + timeoutMillis * NANOS_PER_MILLISECOND
        while (true) {
            val sent = synchronized(eventWriteLock) {
                if (eventSocket == null || eventCipher == null) {
                    null
                } else {
                    sendCommandLocked(command)
                }
            }
            if (sent != null) return sent
            if (closed.get()) return false

            val remainingNanos = deadlineNanos - System.nanoTime()
            if (remainingNanos <= 0) return false
            val sleepMillis = minOf(
                EVENT_READY_POLL_MILLIS,
                (remainingNanos + NANOS_PER_MILLISECOND - 1) / NANOS_PER_MILLISECOND,
            ).coerceAtLeast(1)
            try {
                Thread.sleep(sleepMillis)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                return false
            }
        }
    }

    fun setNightMode(night: Boolean): Boolean = synchronized(eventWriteLock) {
        pendingNightMode = night
        sendPendingNightModeLocked()
    }

    private fun sendPendingNightModeLocked(): Boolean {
        val night = pendingNightMode ?: return true
        val sent = sendCommandLocked(
            linkedMapOf("type" to "setNightMode", "params" to linkedMapOf("nightMode" to night)),
        )
        if (sent) pendingNightMode = null
        return sent
    }

    private fun sendHidReport(uid: Int, report: ByteArray): Boolean =
        sendCommand(
            linkedMapOf(
                "type" to "hidSendReport",
                "uuid" to uid.toString(16),
                "hidReport" to report,
            ),
        )

    private fun runControl() {
        com.shilapi.xcertplay.network.TcpLiveness.configure(socket) { debugLog(it) }
        val input = BufferedInputStream(socket.getInputStream())
        val output = BufferedOutputStream(socket.getOutputStream())
        val controlReader = ControlMessageReader(
            ::videoResourceStreams, controlBodyBudget, log = { debugLog(it) },
            allowsLargeVideoResources = { listener.allowsLargeVideoResources(this) },
        )
        var closedByIphone = false
        val buffer = ByteArray(READ_CHUNK_BYTES)
        var closeReason = "session closed"
        var refusalReported = false
        try {
            while (!closed.get()) {
                val count = input.read(buffer)
                if (count < 0) {
                    closeReason = "peer EOF"
                    closedByIphone = true
                    break
                }
                var plaintext = buffer.copyOf(count)
                val activeCipher = cipher
                if (activeCipher != null) {
                    encBuf += plaintext
                    val decrypted = try {
                        activeCipher.decrypt(encBuf)
                    } catch (error: Exception) {
                        closeReason = "control decrypt failed: ${error.message ?: error.javaClass.simpleName}"
                        Log.e(TAG, "airplay $closeReason encrypted=${encBuf.size}", error)
                        break
                    }
                    encBuf = decrypted.rest
                    plaintext = decrypted.data
                }
                val requests = controlReader.feed(plaintext)
                try {
                    for (request in requests) {
                        val cseq = request.headers["cseq"] ?: "-"
                        val path = request.path.lowercase()
                        val showInDebugOverlay =
                            !path.endsWith("/feedback") &&
                                !(request.method == "POST" && path.endsWith("/command"))
                        debugLog(
                            "airplay rx ${request.method} ${request.path} cseq=$cseq body=${request.body.size}",
                            showInDebugOverlay,
                        )
                        if (showInDebugOverlay) debugLog(
                            AirPlayControlDiagnostics.request(request.method, request.path, request.body.size),
                            false,
                        )
                        trace {
                            if (request.videoResource) "airplay video control rx stream=${request.headers["x-apple-streamid"]} bodyBytes=${request.body.size}"
                            else "airplay control rx headers=${request.headers} " +
                                "bodyHex=${request.body.toHex()}"
                        }
                        val response = try {
                            // activeCipher, not cipher: a request read together with pair-verify M3 also arrived in clear.
                            if (activeCipher == null && needsPairVerify(request)) {
                                // The report gets the first one only, so a peer that keeps asking cannot fill it.
                                debugLog(
                                    AirPlayControlDiagnostics.request(request.method, request.path, request.body.size) +
                                        " refused before pair-verify",
                                    !refusalReported,
                                )
                                refusalReported = true
                                RtspMessage.Response(status = STATUS_AUTHORIZATION_REQUIRED)
                            } else {
                                handle(request)
                            }
                        } catch (error: OutOfMemoryError) {
                            if (!request.videoResource) throw error
                            debugLog("video resource rejected reason=heap_pressure")
                            RtspMessage.Response(status = 200)
                        } catch (error: Exception) {
                            Log.e(
                                TAG,
                                "airplay handler failed ${request.method} ${request.path} cseq=$cseq",
                                error,
                            )
                            RtspMessage.Response(status = 500)
                        }
                        debugLog(
                            "airplay tx status=${response.status ?: 200} cseq=$cseq body=${response.body.size}",
                            showInDebugOverlay,
                        )
                        if (showInDebugOverlay) debugLog(
                            "airplay control response status=${response.status ?: 200} contentBytes=${response.body.size}",
                            false,
                        )
                        val wire = RtspMessage.buildResponse(request, response)
                        trace { "airplay control tx wireHex=${wire.toHex()}" }
                        output.write(cipher?.encrypt(wire) ?: wire)
                        if (cipher == null && pairVerify.controlKeys != null) {
                            val keys = pairVerify.controlKeys!!
                            cipher = ControlCipher(keys.readKey, keys.writeKey)
                            debugLog("airplay control encryption enabled")
                            // Drops a request that began in clear. The iPhone's encrypted bytes must not finish it.
                            controlReader.close()
                        }
                    }
                } finally { requests.forEach { it.close() } }
                output.flush()
                notifySetupResponseSent()
            }
        } catch (error: Exception) {
            closeReason = "control I/O failed: ${error.message ?: error.javaClass.simpleName}"
            if (!closed.get()) Log.e(TAG, "airplay $closeReason", error)
        } finally {
            controlReader.close()
            debugLog("airplay control closing reason=$closeReason activeStreams=$activeStreams videoConfigured=${config.videoInCar} controlEncrypted=${cipher != null} videoStreams=$videoControlStreamIds")
            reportMissingEventConnection(closedByIphone)
            close()
        }
    }

    /**
     * The control cipher exists only after the controller proved its key in pair-verify M3, so a request
     * that arrives in clear comes from a peer nobody has authenticated. Everything that changes the session
     * needs that proof. An iPhone sends all of it encrypted: the event channel and every media stream take
     * their keys from pair-verify, so no session works without it.
     *
     * Pairing, the static device info and auth-setup are answered in clear. auth-setup proves this accessory
     * to the iPhone and changes nothing in the session. Reports show it encrypted from iOS 15 on, but none
     * shows when iOS 14 and older send it, and iOS 12 is known to connect over Wi-Fi (#509). A request that
     * [handle] ignores keeps its empty 200 for the same reason.
     *
     * Add every request that [handle] learns to act on here.
     */
    private fun needsPairVerify(request: RtspMessage.Request): Boolean {
        val path = request.path.lowercase()
        return request.method in SESSION_METHODS || request.method in BUFFERED_AUDIO_METHODS ||
            path.endsWith("/feedback") || RtspMessage.isCommandPath(request.path)
    }

    private fun handle(request: RtspMessage.Request): RtspMessage.Response {
        when (request.method) {
            "SETUP" -> return handleSetup(request)
            "SET_PARAMETER" -> {
                // iOS can replace the mask when the display changes; never decode PNG on RTSP.
                if (config.main.useIphoneCornerMask && request.body.size <=
                    IPhoneCornerMaskWireLimit.MAX_PNG_BYTES + 64 * 1024) {
                    val value = runCatching { BplistCodec.decode(request.body) }.getOrNull()
                    findIphoneCornerMask(value)?.let(::notifyCornerMask)
                }
                return RtspMessage.Response(status = 200)
            }
            "RECORD" -> {
                listener.onSessionActive(this)
                return RtspMessage.Response(status = 200)
            }
            "TEARDOWN" -> return handleTeardown(request)
        }

        if (config.bufferedAudioOutputEnabled && request.method in BUFFERED_AUDIO_METHODS) {
            val body = if (request.body.isEmpty() && request.method == "GETANCHOR") emptyMap() else {
                runCatching { asMap(BplistCodec.decode(request.body)) }.getOrNull()
                    ?: return RtspMessage.Response(status = 400)
            }
            val response = media.onBufferedAudioControl(this, request.method, body)
            if (request.method != "GETANCHOR") debugLog("airplay ${request.method} $body -> ${response ?: "ok"}")
            return if (response == null) RtspMessage.Response(status = 200) else RtspMessage.Response(
                headers = mapOf("Content-Type" to PLIST_CONTENT_TYPE),
                body = BplistCodec.encode(response),
            )
        }

        val path = request.path.lowercase()
        return when {
            path.endsWith("/pair-setup") -> RtspMessage.Response(
                headers = mapOf("Content-Type" to PAIRING_CONTENT_TYPE),
                body = pairSetup.handle(request.body),
            )
            path.endsWith("/pair-verify") -> RtspMessage.Response(
                headers = mapOf("Content-Type" to PAIRING_CONTENT_TYPE),
                body = pairVerify.handle(request.body),
            )
            path.endsWith("/auth-setup") -> {
                val body = mfi?.let { MfiSapAuthSetup.handle(request.body, it) }
                if (body == null) RtspMessage.Response(status = 400)
                else RtspMessage.Response(headers = mapOf("Content-Type" to OCTET_CONTENT_TYPE), body = body)
            }
            path.endsWith("/info") -> {
                val info = AirPlayInfoPlist.build(config)
                if (request.body.isNotEmpty()) {
                    val requestInfo = try {
                        BplistCodec.decode(request.body).toString()
                    } catch (_: Exception) {
                        "<unparseable ${request.body.size} bytes>"
                    }
                    debugLog("airplay /info request=$requestInfo")
                }
                Log.i(
                    TAG,
                    "airplay /info features=${info["features"]} " +
                        "audioFormats=${(info["audioFormats"] as? List<*>)?.size ?: 0} " +
                        "audioLatencies=${(info["audioLatencies"] as? List<*>)?.size ?: 0}",
                )
                debugLog(
                    "airplay /info videoInCar=${config.videoInCar} " +
                        "videoPlaybackAllowed=${if (config.videoInCar) VideoInCar.allowed else "not-offered"}",
                )
                debugLog("airplay /info displays=${info["displays"]}")
                RtspMessage.Response(
                    headers = mapOf("Content-Type" to PLIST_CONTENT_TYPE),
                    body = BplistCodec.encode(info),
                )
            }
            request.method == "POST" && RtspMessage.isCommandPath(request.path) -> handleCommand(request)
            request.method == "POST" && path.endsWith("/feedback") -> {
                val body = media.onFeedback(this)
                if (body == null) {
                    RtspMessage.Response(status = 200)
                } else {
                    RtspMessage.Response(
                        headers = mapOf("Content-Type" to PLIST_CONTENT_TYPE),
                        body = BplistCodec.encode(body),
                    )
                }
            }
            else -> RtspMessage.Response(status = 200)
        }
    }

    private fun notifySetupResponseSent() {
        try {
            media.onSetupResponseSent(this)
        } catch (error: Exception) {
            Log.w(TAG, "airplay SETUP response callback failed", error)
        }
        reapplyClusterContent()
    }

    private fun debugLog(message: String, uiVisible: Boolean = true) {
        Log.i(TAG, message)
        if (uiVisible) reportLog(message)
    }

    /** The report half of [debugLog], for a line whose logcat entry already carries the stack trace. */
    private fun reportLog(message: String) {
        try {
            listener.onDebugLog(message)
        } catch (error: Exception) {
            Log.w(TAG, "debug log callback failed", error)
        }
    }

    private inline fun trace(message: () -> String) {
        if (!listener.wantsTrace) return
        try {
            listener.onDebugLog("TRACE ${message()}")
        } catch (error: Exception) {
            Log.w(TAG, "trace log callback failed", error)
        }
    }

    private fun handleSetup(request: RtspMessage.Request): RtspMessage.Response {
        val dict = try {
            asMap(BplistCodec.decode(request.body)) ?: return RtspMessage.Response(status = 400)
        } catch (error: Exception) {
            Log.e(TAG, "airplay SETUP plist decode failed body=${request.body.size}", error)
            return RtspMessage.Response(status = 400)
        }
        debugLog("airplay SETUP keys=${dict.keys.sorted()}")
        val streams = dict["streams"] as? List<*>
        if (streams != null) {
            val responseStreams = handleStreams(streams)
            debugLog("airplay SETUP response streams=$responseStreams")
            val body = BplistCodec.encode(linkedMapOf("streams" to responseStreams))
            trace { "airplay SETUP response bplistHex=${body.toHex()}" }
            return RtspMessage.Response(headers = mapOf("Content-Type" to PLIST_CONTENT_TYPE), body = body)
        }

        val name = string(dict["name"])
        val deviceId = string(dict["deviceID"])
        val wifiMac = string(dict["macAddress"]).lowercase()
        val model = string(dict["model"])
        debugLog(AirPlayPeerDiagnostics.summary(model, string(dict["osVersion"]), string(dict["sourceVersion"]),
            string(dict["osBuildVersion"])))
        if (deviceId.isNotEmpty()) deviceBtMac = deviceId
        if (name.isNotEmpty() || deviceId.isNotEmpty() || wifiMac.isNotEmpty()) {
            listener.onDeviceInfo(this, AirPlayDeviceInfo(name, deviceId, wifiMac, model))
        }

        val peerTimingPort = long(dict["timingPort"])?.toInt() ?: 0
        val response = linkedMapOf<String, Any?>(
            "timingPort" to openTiming(peerTimingPort),
            "eventPort" to openEvent(),
        )
        if (dict["keepAliveLowPower"] == true || dict["keepAliveLowPower"] == 1L) {
            response["keepAlivePort"] = openKeepAlive()
        }
        debugLog(StreamEndDiagnostics.sessionPorts(response["eventPort"], response["timingPort"], response["keepAlivePort"]))
        val features = setupEnabledFeatures(config, dict["features"] as? List<*>)
        val videoPlaybackEnabled = VideoInCar.FEATURE in features
        val videoDelivery = videoPlaybackAvailability.setFeatureEnabled(videoPlaybackEnabled)
        debugLog("airplay video playback negotiated=$videoPlaybackEnabled availability=$videoDelivery")
        response["enabledFeatures"] = features
        return RtspMessage.Response(
            headers = mapOf("Content-Type" to PLIST_CONTENT_TYPE),
            body = BplistCodec.encode(response),
        )
    }

    private fun handleStreams(streams: List<*>): List<Any?> {
        val result = arrayListOf<Any?>()
        for (entry in streams) {
            val stream = asMap(entry) ?: continue
            val type = long(stream["type"])?.toInt() ?: continue
            debugLog("airplay SETUP stream type=$type payload=$stream")
            when (type) {
                STREAM_TYPE_MAIN_SCREEN, STREAM_TYPE_ALT_SCREEN -> {
                    val port = media.onScreen(this, type, stream)
                    debugLog("airplay screen stream type=$type dataPort=${port ?: "rejected"}")
                    if (port != null) {
                        if (type == STREAM_TYPE_MAIN_SCREEN && config.main.useIphoneCornerMask) {
                            findIphoneCornerMask(stream)?.let(::notifyCornerMask)
                        }
                        activeStreams.add(type)
                        if (type == STREAM_TYPE_ALT_SCREEN) beginClusterContent()
                        else mainScreenToken = Any()
                        result.add(linkedMapOf("type" to type, "dataPort" to port))
                    }
                }
                STREAM_TYPE_MAIN_AUDIO, STREAM_TYPE_ALT_AUDIO, STREAM_TYPE_MAIN_HIGH_AUDIO -> {
                    val streamResponse = media.onAudio(this, type, stream)
                    debugLog(
                        "airplay audio stream type=$type accepted=${streamResponse != null} " +
                            "dataPort=${streamResponse?.get("dataPort") ?: "none"} " +
                            "controlPort=${streamResponse?.get("controlPort") ?: "none"}",
                    )
                    if (streamResponse != null) {
                        activeStreams.add(type)
                        result.add(streamResponse)
                    }
                }
                STREAM_TYPE_MAIN_BUFFERED_AUDIO -> {
                    val streamResponse = if (config.bufferedAudioOutputEnabled) media.onBufferedAudio(this, stream) else null
                    debugLog("airplay buffered audio stream accepted=${streamResponse != null} " +
                        "dataPort=${streamResponse?.get("dataPort") ?: "none"}")
                    if (streamResponse != null) {
                        activeStreams.add(type)
                        result.add(streamResponse)
                    }
                }
                STREAM_TYPE_DATA -> {
                    val uuid = (stream["clientTypeUUID"] as? String)?.uppercase()
                    val videoControl = config.videoInCar && uuid in VideoInCar.REMOTE_CONTROL_UUIDS &&
                        (stream["controlType"] as? Number)?.toInt() == 1
                    val streamResponse = media.onDataStream(this, stream)
                    if (videoControl && streamResponse != null) debugLog(VideoControlEvidence.setup(stream, streamResponse))
                    debugLog(
                        "airplay data stream type=$type accepted=${streamResponse != null} " +
                            "dataPort=${streamResponse?.get("dataPort") ?: "none"}",
                    )
                    if (streamResponse != null) {
                        activeStreams.add(type)
                        result.add(streamResponse)
                        val id = (streamResponse["streamID"] as? Number)?.toLong()
                        if (videoControl && id != null && id > 2) {
                            // The cap bounds the registry only. A stream is never refused for it: video would stop opening
                            // until CarPlay reconnects. The iPhone tears each stream down by id; a leftover makes the oldest id go.
                            val tracked = (videoControlStreamIds + id).toList()
                            if (tracked.size > MAX_VIDEO_CONTROL_STREAMS) {
                                debugLog("video resource stream forgotten id=${tracked.first()} reason=stream_limit")
                            }
                            videoControlStreamIds = tracked.takeLast(MAX_VIDEO_CONTROL_STREAMS).toSet()
                            debugLog("video resource stream registered id=$id")
                        }
                    }
                }
                else -> debugLog("airplay unsupported stream type=$type")
            }
        }
        return result
    }

    private fun videoResourceStreams(): Set<Long> =
        if (cipher != null && config.videoInCar) videoControlStreamIds else emptySet()

    private fun handleCommand(request: RtspMessage.Request): RtspMessage.Response {
        val streamId = request.headers["x-apple-streamid"]?.toLongOrNull()
        if (request.rejectionReason != null) {
            debugLog("video resource rejected stream=$streamId bytes=${request.rejectedBodyBytes} reason=${request.rejectionReason}")
            if (request.videoResource && streamId != null) {
                listener.onVideoResourceRejected(this, streamId, request.rejectionReason, request.rejectedBodyBytes)
            }
            return RtspMessage.Response(status = 200)
        }
        // A large body that was admitted at the header can finish even if the setting changed during receipt.
        val admittedLargeBody = request.videoResource && request.body.size > 1024 * 1024
        val videoResource = RtspMessage.isCommandPath(request.path) && streamId in videoResourceStreams() &&
            (admittedLargeBody || listener.allowsLargeVideoResources(this))
        val decode: (ByteArray) -> Any? = if (videoResource) BplistCodec::decodeVideoResource else BplistCodec::decode
        val body = try {
            asMap(if (videoResource && request.body.size > 1024 * 1024)
                BplistCodec.decodeVideoResourceView(request.body) else decode(request.body)) ?: emptyMap()
        } catch (_: Exception) {
            if (videoResource) debugLog("video resource plist rejected stream=$streamId bytes=${request.body.size}")
            emptyMap<String, Any?>()
        }
        val type = string(body["type"])
        val params = asMap(body["params"]) ?: emptyMap()
        debugLog("airplay command type=$type keys=${params.keys.sorted()}")
        val data = params["data"]
        if (streamId != null && (data is ByteArray || data is BplistCodec.DataSlice)) {
            runCatching { asMap(if (data is BplistCodec.DataSlice)
                BplistCodec.decodeVideoResourceView(data) else decode(data as ByteArray)) }.getOrNull()?.let { message ->
                val resourceData = (message["response"] as? Map<*, *>)?.get("FCUP_Response_Data")
                val resourceReply = message["type"] == "unhandledURL" && message["kind"] == "response" &&
                    (resourceData is ByteArray || resourceData is BplistCodec.DataSlice)
                if (request.body.size <= 1024 * 1024 || (videoResource && resourceReply)) {
                    VideoControlEvidence.received(streamId, message)?.let(::debugLog)
                    listener.onRemoteControlMessage(this, streamId, message)
                } else debugLog("video resource message rejected stream=$streamId reason=unexpected_type")
            }
            return RtspMessage.Response(status = 200)
        }
        if (request.body.size > 1024 * 1024) {
            debugLog("video resource message rejected stream=$streamId reason=unexpected_envelope")
            return RtspMessage.Response(status = 200)
        }
        when (type) {
            "duckAudio" -> media.onAudioDuck(this, true)
            "unduckAudio" -> media.onAudioDuck(this, false)
        }
        if (type == "requestUI" && string(params["url"]) == VideoInCar.UI_URL) {
            listener.onVideoPlaybackUiRequested(this)
        } else if (type == "requestUI") {
            listener.onHostUiRequested(this)
        }
        listener.onCommand(this, type, params)
        return RtspMessage.Response(status = 200)
    }

    private fun handleTeardown(request: RtspMessage.Request): RtspMessage.Response {
        val decodedBody = try {
            BplistCodec.decode(request.body)
        } catch (_: Exception) {
            null
        }
        val types = teardownStreamTypes(decodedBody)
        val tornDownIds = (((decodedBody as? Map<*, *>)?.get("streams") as? List<*>).orEmpty())
            .mapNotNull { ((it as? Map<*, *>)?.get("streamID") as? Number)?.toLong() }.toSet()
        val videoControlBefore = videoControlStreamIds
        videoControlStreamIds = if (types == null) emptySet() else videoControlBefore - tornDownIds
        for (id in videoControlBefore intersect tornDownIds) {
            debugLog("video control teardown stream=$id")
            listener.onRemoteControlStreamEnded(this, id)
        }

        debugLog(
            "airplay TEARDOWN types=${types ?: "all"} activeBefore=$activeStreams " +
                "body=${request.body.size} bytes payload=$decodedBody",
        )
        trace { "airplay TEARDOWN raw${request.body.size}Hex=${request.body.toHex()}" }

        // Restore wheel input before releasing media resources, which may take time to close.
        if (types == null || STREAM_TYPE_MAIN_SCREEN in types) mainScreenToken = null
        if (types == null || STREAM_TYPE_ALT_SCREEN in types) clearClusterContent()
        if (types == null) {
            activeStreams.toList().forEach { media.onTeardown(this, it) }
            activeStreams.clear()
        } else {
            types.forEach { type -> if (activeStreams.remove(type)) media.onTeardown(this, type) }
        }
        if (STREAM_TYPE_ALT_SCREEN !in activeStreams) clearClusterContent()
        return RtspMessage.Response(status = 200)
    }

    private fun notifyCornerMask(png: ByteArray) {
        if (png.size !in 45..IPhoneCornerMaskWireLimit.MAX_PNG_BYTES) return
        listener.onCornerMask(this, png.copyOf(), config.main.widthPixels)
    }

    private fun openTiming(peerPort: Int): Int {
        val port = ntp.listen()
        if (peerPort > 0) peerAddress?.let { ntp.start(it, peerPort) }
        return port
    }

    private fun openKeepAlive(): Int {
        val socket = DatagramSocket(null)
        socket.reuseAddress = true
        socket.bind(InetSocketAddress(InetAddress.getByName("::"), 0))
        keepAliveSocket = socket
        keepAliveThread = Thread({ runKeepAlive(socket) }, "airplay-keepalive").apply {
            isDaemon = true
            start()
        }
        return socket.localPort
    }

    private fun runKeepAlive(socket: DatagramSocket) {
        val buffer = ByteArray(512)
        while (!closed.get()) {
            try {
                socket.receive(DatagramPacket(buffer, buffer.size))
            } catch (_: Exception) {
                if (closed.get()) return
            }
        }
    }

    private fun openEvent(): Int {
        val server = ServerSocket(0, 50, InetAddress.getByName("::"))
        eventServer = server
        eventPortOpenedNanos = System.nanoTime()
        eventPort = server.localPort
        spawnEvent("airplay-event-accept") { acceptEvent(server) }
        return server.localPort
    }

    private fun teardown() {
        videoPlaybackAvailability.setEventReady(false)
        videoPlaybackAvailability.setFeatureEnabled(false)
        ntp.close()
        safeClose(keepAliveSocket)
        keepAliveSocket = null
        keepAliveThread?.interrupt()
        keepAliveThread = null
        safeClose(eventServer)
        eventServer = null
        safeClose(eventSocket)
        eventSocket = null
        eventCipher = null
        eventThreads.forEach { it.interrupt() }
        eventThreads.clear()
    }

    /**
     * The iPhone opens the event connection within a second after SETUP. On a head unit whose firewall drops
     * the event port it waits 30 s for it and then closes the control connection (#1408). One that closes
     * sooner had another reason, so that only leaves the line.
     */
    private fun reportMissingEventConnection(closedByIphone: Boolean) {
        if (closed.get() || eventPort == 0 || eventConnectionArrived) return
        val waitedMillis = (System.nanoTime() - eventPortOpenedNanos) / NANOS_PER_MILLISECOND
        debugLog(StreamEndDiagnostics.eventConnectionMissing(eventPort, waitedMillis))
        if (!closedByIphone || waitedMillis < EVENT_CONNECTION_MISSING_MILLIS) return
        try {
            listener.onEventConnectionMissing(this)
        } catch (error: Exception) {
            Log.w(TAG, "event connection callback failed", error)
        }
    }

    private fun acceptEvent(server: ServerSocket) {
        try {
            val expected = peerAddress ?: throw IOException("control peer unknown")
            val socket = server.acceptFrom(expected) { debugLog("airplay event rejected sender outside the control session") }
            eventConnectionArrived = true
            socket.setSoLinger(true, 0)
            // Avoid Nagle coalescing on this interactive event connection: small HID/event writes
            // need not wait for earlier unacknowledged data.
            socket.tcpNoDelay = true
            debugLog("airplay event connection accepted from ${socket.remoteSocketAddress} noDelay=${socket.tcpNoDelay}")
            eventSocket = socket
            val shared = pairVerify.shared
            if (shared == null) {
                Log.e(TAG, "airplay event rejected: pair-verify shared secret unavailable")
                safeClose(socket)
                close()
                return
            }
            val writeKey = AirPlayCrypto.hkdfSha512(
                shared,
                "Events-Salt".asciiBytes(),
                "Events-Write-Encryption-Key".asciiBytes(),
                32,
            )
            val readKey = AirPlayCrypto.hkdfSha512(
                shared,
                "Events-Salt".asciiBytes(),
                "Events-Read-Encryption-Key".asciiBytes(),
                32,
            )
            eventCipher = ControlCipher(readKey, writeKey)
            synchronized(eventWriteLock) {
                sendPendingNightModeLocked()
            }
            val videoDelivery = videoPlaybackAvailability.setEventReady(true)
            debugLog("airplay video event ready availability=$videoDelivery")
            reapplyClusterContent()
            runEventRead(socket)
        } catch (error: Exception) {
            if (!closed.get()) {
                Log.e(TAG, "airplay event accept failed", error)
                close()
            }
        }
    }

    private fun runEventRead(socket: Socket) {
        var endReason: String? = null
        try {
            val input = BufferedInputStream(socket.getInputStream())
            val output = BufferedOutputStream(socket.getOutputStream())
            var encrypted = ByteArray(0)
            val frames = ControlFrameBuffer(READ_CHUNK_BYTES)
            val buffer = ByteArray(READ_CHUNK_BYTES)
            while (!closed.get()) {
                val count = input.read(buffer)
                if (count < 0) {
                    // Not the iPhone's EOF when DiPlay is closing the session itself.
                    if (!closed.get()) endReason = "peer EOF"
                    break
                }
                val cipher = eventCipher ?: break
                encrypted += buffer.copyOf(count)
                val decrypted = try {
                    cipher.decrypt(encrypted)
                } catch (error: Exception) {
                    Log.e(TAG, "airplay event decrypt failed encrypted=${encrypted.size}", error)
                    reportLog(StreamEndDiagnostics.eventDecryptFailed(encrypted.size, error))
                    endReason = "decrypt failed"
                    break
                }
                encrypted = decrypted.rest
                frames.append(decrypted.data)
                for (message in frames.drain()) {
                    if (message.method.startsWith("RTSP/") || message.method.startsWith("HTTP/")) continue
                    debugLog(
                        "airplay event rx ${message.method} ${message.path} cseq=${message.headers["cseq"] ?: "-"} body=${message.body.size}",
                    )
                    val response = RtspMessage.buildResponse(message, RtspMessage.Response(status = 200))
                    trace {
                        "airplay event rx headers=${message.headers} " +
                            "bodyHex=${message.body.toHex()}"
                    }
                    trace { "airplay event tx wireHex=${response.toHex()}" }
                    synchronized(eventWriteLock) {
                        output.write(cipher.encrypt(response))
                        output.flush()
                    }
                }
            }
        } catch (error: Exception) {
            if (!closed.get()) {
                // A read, the write of a reply, or a message that does not parse.
                Log.e(TAG, "airplay event I/O failed", error)
                reportLog(StreamEndDiagnostics.eventIoFailed(error))
                endReason = "I/O failed"
            }
        } finally {
            debugLog(StreamEndDiagnostics.eventConnectionClosed(endReason ?: "session closed"))
            videoPlaybackAvailability.setEventReady(false)
            if (eventSocket === socket) eventSocket = null
            eventCipher = null
            safeClose(socket)
            if (!closed.get()) close()
        }
    }

    private fun spawnEvent(name: String, body: () -> Unit) {
        val thread = Thread(body, name).apply { isDaemon = true }
        eventThreads.add(thread)
        thread.start()
    }

    private companion object {
        const val TAG = "xcertplay-usb"
        const val PLIST_CONTENT_TYPE = "application/x-apple-binary-plist"
        const val PAIRING_CONTENT_TYPE = "application/pairing+tlv8"
        const val OCTET_CONTENT_TYPE = "application/octet-stream"
        const val STATUS_AUTHORIZATION_REQUIRED = 470

        const val STREAM_TYPE_MAIN_SCREEN = 110
        const val STREAM_TYPE_ALT_SCREEN = 111
        const val STREAM_TYPE_MAIN_AUDIO = 100
        const val STREAM_TYPE_ALT_AUDIO = 101
        const val STREAM_TYPE_MAIN_HIGH_AUDIO = 102
        const val STREAM_TYPE_DATA = 130
        const val STREAM_TYPE_MAIN_BUFFERED_AUDIO = 103
        private val SESSION_METHODS = setOf("SETUP", "RECORD", "TEARDOWN", "SET_PARAMETER")
        private val BUFFERED_AUDIO_METHODS = setOf("SETRATE", "SETRATEANCHORTIME", "GETANCHOR", "FLUSHBUFFERED")

        const val READ_CHUNK_BYTES = 16 * 1024
        private const val MAX_VIDEO_CONTROL_STREAMS = 16
        const val ZOOM_DIRECTION_IN = 0
        const val ZOOM_DIRECTION_OUT = 1
        const val EVENT_READY_POLL_MILLIS = 25L
        const val EVENT_CONNECTION_MISSING_MILLIS = 10_000L
        const val NANOS_PER_MILLISECOND = 1_000_000L
    }
}

/** The features SETUP enables; video in car only when configured and the iPhone [proposed] it. */
/** The session feature the iPhone proposes for main buffered audio. */
internal const val MAIN_BUFFERED_FEATURE = "mainBuffered"

internal object IPhoneCornerMaskWireLimit {
    const val MAX_PNG_BYTES = 512 * 1024
}

/** The mask may arrive inside the screen stream SETUP entry or in a runtime parameter plist. */
internal fun findIphoneCornerMask(value: Any?, depth: Int = 0): ByteArray? {
    if (depth > 6) return null
    return when (value) {
        is Map<*, *> -> {
            val candidate = value["topLeftCornerMask"] as? ByteArray
            if (candidate != null) candidate
            else value.values.firstNotNullOfOrNull { findIphoneCornerMask(it, depth + 1) }
        }
        is List<*> -> value.firstNotNullOfOrNull { findIphoneCornerMask(it, depth + 1) }
        else -> null
    }
}

internal fun setupEnabledFeatures(config: AirPlayConfig, proposed: List<*>?): List<String> {
    val features = mutableListOf<String>()
    if (config.hevc) features.add("hevc")
    features.add("iAPChannel")
    features.add("viewAreas")
    if (config.cluster != null) features.add("altScreen")
    if (config.main.useIphoneCornerMask && proposed.orEmpty().contains("cornerMasks")) features.add("cornerMasks")
    if (config.videoInCar && proposed.orEmpty().contains(VideoInCar.FEATURE)) features.add(VideoInCar.FEATURE)
    if (config.bufferedAudioOutputEnabled && proposed.orEmpty().contains(MAIN_BUFFERED_FEATURE)) features.add(MAIN_BUFFERED_FEATURE)
    return features
}

/**
 * The stream types a TEARDOWN body closes, or null when it names none (the whole session). Several
 * type-130 streams can be open, the iAP tunnel (streamID 1) and video in car's data streams; tearing
 * down one of the latter must not close the iAP tunnel.
 */
internal fun teardownStreamTypes(body: Any?): List<Int>? {
    val entries = ((body as? Map<*, *>)?.get("streams") as? List<*>).orEmpty().mapNotNull { entry ->
        val stream = entry as? Map<*, *> ?: return@mapNotNull null
        val type = (stream["type"] as? Number)?.toInt() ?: return@mapNotNull null
        type to (stream["streamID"] as? Number)?.toLong()
    }
    if (entries.isEmpty()) return null
    return entries.filterNot { (type, streamId) -> type == 130 && streamId != null && streamId != 1L }.map { it.first }
}

internal fun safeClose(closeable: Closeable?) {
    try {
        closeable?.close()
    } catch (_: Exception) {
        // Best-effort close.
    }
}

private fun ByteArray.toHex(): String =
    joinToString(separator = "") { byte -> "%02x".format(byte.toInt() and 0xff) }

private fun asMap(value: Any?): Map<String, Any?>? {
    val map = value as? Map<*, *> ?: return null
    val result = LinkedHashMap<String, Any?>(map.size)
    for ((key, entry) in map) result[key.toString()] = entry
    return result
}

private fun string(value: Any?): String = value as? String ?: ""

private fun long(value: Any?): Long? = (value as? Number)?.toLong()
