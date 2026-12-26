package com.shilapi.xcertplay.network

import android.content.Context
import android.content.Intent
import android.net.VpnService
import android.os.Binder
import android.os.IBinder
import android.os.ParcelFileDescriptor
import android.util.Log
import com.shilapi.xcertplay.airplay.AirPlayListenerIdentity
import com.shilapi.xcertplay.airplay.AirPlayTcpAccepted
import com.shilapi.xcertplay.airplay.isInternalAirPlayPeer
import com.shilapi.xcertplay.airplay.AirPlayConfig
import com.shilapi.xcertplay.airplay.AirPlayIdentity
import com.shilapi.xcertplay.airplay.AirPlayMediaHandler
import com.shilapi.xcertplay.airplay.AirPlaySession
import com.shilapi.xcertplay.airplay.AirPlaySessionListener
import com.shilapi.xcertplay.airplay.ControlBodyBudget
import com.shilapi.xcertplay.airplay.PairingStore
import com.shilapi.xcertplay.mfi.MfiAuthenticator
import com.shilapi.xcertplay.transport.NcmUsbBridge
import java.io.IOException
import java.net.Inet6Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.util.Collections
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/**
 * Hosts the AirPlay TCP listener for both NCM/VPN and local-only Wi-Fi transports.
 *
 * The wired path also owns the Android VPN tunnel and NCM IPv6 bridge. VPN consent is requested
 * with [prepare] before binding.
 */
class CarPlayVpnService : VpnService() {
    inner class LocalBinder : Binder() {
        val service: CarPlayVpnService get() = this@CarPlayVpnService
    }

    sealed class AttachResult {
        data object Started : AttachResult()
        data object AlreadyStarted : AttachResult()
        data class Failed(val message: String) : AttachResult()
    }

    private data class AirPlayAttachment(
        val address: InetAddress,
        val config: AirPlayConfig,
        val identity: AirPlayIdentity,
        val pairings: PairingStore,
        val mfi: MfiAuthenticator?,
        val listener: AirPlaySessionListener,
        val media: AirPlayMediaHandler,
        val additionalAddresses: List<InetAddress> = emptyList(),
        val listenerIdentity: AirPlayListenerIdentity? = null,
        val servedAddresses: List<InetAddress> = emptyList(),
    )

    private val binder = LocalBinder()
    private val active = AtomicBoolean(false)
    private val connectionLimits = AirPlayConnectionLimits()
    private val prePairWatchdog = ScheduledThreadPoolExecutor(1) { task ->
        Thread(task, "airplay-pre-pair-watchdog").apply { isDaemon = true }
    }.apply { removeOnCancelPolicy = true }
    private val limitEvents = AtomicInteger()
    internal var controlBodyBudget = ControlBodyBudget.shared
    private val sessionsLock = Any()
    private val sessions = mutableSetOf<AirPlaySession>()
    /** The open sessions whose end the app is told about: all but the head unit's own connections to a wireless listener. */
    private val reportedSessions = mutableSetOf<AirPlaySession>()
    @Volatile private var attachment: AirPlayAttachment? = null
    private var serverSocket: ServerSocket? = null
    private var additionalServers: List<ServerSocket> = emptyList()
    private var bridge: Ipv6NcmBridge? = null
    private var tun: ParcelFileDescriptor? = null
    private var attachGeneration = 0

    /** The exception chain behind the latest [AttachResult.Failed], for the diagnostic log. */
    @Volatile var lastAttachFailure: String? = null
        private set

    override fun onBind(intent: Intent?): IBinder = binder

    @Synchronized
    fun attach(
        ncm: NcmUsbBridge,
        linkLocal: String,
        hostMac: ByteArray,
        config: AirPlayConfig,
        identity: AirPlayIdentity,
        pairings: PairingStore,
        mfi: MfiAuthenticator?,
        listener: AirPlaySessionListener,
        media: AirPlayMediaHandler,
    ): AttachResult {
        if (active.get()) {
            Log.i(TAG, "replacing stale NCM/VPN attachment")
            releaseLocked()
        }
        active.set(true)
        val generation = ++attachGeneration
        return try {
            val address = InetAddress.getByName(linkLocal)
            if (address !is Inet6Address || !address.isLinkLocalAddress) {
                throw IllegalArgumentException("linkLocal must be a link-local IPv6 literal")
            }
            require(hostMac.size == 6) { "hostMac must be 6 bytes" }

            val tunFd = Builder()
                .addAddress(linkLocal, LINK_PREFIX)
                .addRoute(LINK_LOCAL_ROUTE, LINK_PREFIX)
                .setSession(SESSION_NAME)
                .setMtu(TUN_MTU)
                .setBlocking(true)
                // An empty app list routes every UID through this VPN. Scope it before establish;
                // rejection must reach the existing attachment cleanup, never an unscoped retry.
                .addAllowedApplication(packageName)
                .establish()
                ?: throw IOException("VpnService.establish returned null")
            tun = tunFd

            val ipv6Bridge = Ipv6NcmBridge(ncm, tunFd, hostMac, address.address) { error ->
                onTransportError(generation, listener, error)
            }
            ipv6Bridge.start()
            bridge = ipv6Bridge

            startAirPlayServer(
                generation,
                AirPlayAttachment(scopedToTunnel(address, listener), config, identity, pairings, mfi, listener, media),
            )
            AttachResult.Started
        } catch (error: Exception) {
            releaseLocked()
            lastAttachFailure = attachFailure(error)
            AttachResult.Failed(error.message ?: error.javaClass.simpleName)
        }
    }

    /**
     * Starts the AirPlay listener on the local-only Wi-Fi AP address without establishing a VPN or
     * NCM bridge.
     */
    @Synchronized
    fun attachWireless(
        bindAddress: InetAddress,
        config: AirPlayConfig,
        identity: AirPlayIdentity,
        pairings: PairingStore,
        mfi: MfiAuthenticator?,
        listener: AirPlaySessionListener,
        media: AirPlayMediaHandler,
        additionalBindAddresses: List<InetAddress> = emptyList(),
        listenerIdentity: AirPlayListenerIdentity? = null,
    ): AttachResult {
        if (active.get()) {
            Log.i(TAG, "replacing stale local-only Wi-Fi attachment")
            releaseLocked()
        }
        active.set(true)
        val generation = ++attachGeneration
        return try {
            startAirPlayServer(
                generation,
                AirPlayAttachment(bindAddress, config, identity, pairings, mfi, listener, media,
                    additionalBindAddresses, listenerIdentity),
            )
            AttachResult.Started
        } catch (error: Exception) {
            releaseLocked()
            lastAttachFailure = attachFailure(error)
            AttachResult.Failed(error.message ?: error.javaClass.simpleName)
        }
    }

    /** Releases the active AirPlay listener and whichever VPN/NCM transport resources are active. */
    @Synchronized
    fun detach() {
        releaseLocked()
    }

    @Synchronized
    fun detachWireless(owner: AirPlayListenerIdentity) {
        if (attachment?.listenerIdentity === owner) releaseLocked()
    }

    fun isAttached(): Boolean = active.get() && attachment != null

    /** Port the AirPlay listener actually bound, which may differ from the configured port. */
    fun boundPort(): Int? = attachment?.config?.port

    /**
     * The requested addresses that have a listener, in request order. An address the kernel
     * refused is missing, and the caller must not publish it.
     */
    fun servedAddresses(): List<InetAddress> = attachment?.servedAddresses.orEmpty()

    override fun onDestroy() {
        detach()
        prePairWatchdog.shutdownNow()
        super.onDestroy()
    }

    /**
     * Linux rejects bind() to a link-local IPv6 address without a scope id (EINVAL). Android 8+
     * IoBridge.bind looks the scope up itself, but Android 7.x binds natively in
     * PlainSocketImpl.socketBind and never derives one, so the unscoped wired listener failed with
     * "Invalid argument". Scope it to the tunnel that owns the address on every version; when no
     * interface owns it, keep the unscoped address and the platform's own behavior.
     */
    private fun scopedToTunnel(address: Inet6Address, listener: AirPlaySessionListener): InetAddress {
        if (address.scopeId != 0) return address
        var interfaces = emptyList<TunnelCandidate>()
        repeat(TUN_LOOKUP_ATTEMPTS) { attempt ->
            if (attempt > 0) Thread.sleep(TUN_LOOKUP_DELAY_MILLIS)
            interfaces = tunnelCandidates()
            selectTunnelInterface(address, interfaces)?.let { owner ->
                runCatching { listener.onDebugLog("wired AirPlay listener scope iface=${owner.name} index=${owner.index}") }
                return Inet6Address.getByAddress(null, address.address, owner.index)
            }
        }
        val tunnels = interfaces.filter { it.name.startsWith("tun") }.joinToString(",") { it.name }.ifEmpty { "none" }
        runCatching { listener.onDebugLog("wired AirPlay listener scope iface=not_found tun=$tunnels; binding unscoped") }
        return address
    }

    private fun tunnelCandidates(): List<TunnelCandidate> = runCatching {
        NetworkInterface.getNetworkInterfaces()?.let { Collections.list(it) }.orEmpty().map { networkInterface ->
            TunnelCandidate(networkInterface.name, networkInterface.index, Collections.list(networkInterface.inetAddresses))
        }
    }.getOrDefault(emptyList())

    private fun startAirPlayServer(
        generation: Int,
        replacement: AirPlayAttachment,
    ) {
        limitEvents.set(0)
        val listeners = if (replacement.additionalAddresses.isEmpty()) {
            AirPlayPortSelector.BoundListeners(
                listOf(AirPlayPortSelector.bind(replacement.address, replacement.config.port) { busy, bound ->
                    Log.w(TAG, "AirPlay port $busy is in use; listening on $bound instead")
                }),
                listOf(replacement.address),
                emptyList(),
            )
        } else {
            AirPlayPortSelector.bindAll(listOf(replacement.address) + replacement.additionalAddresses,
                replacement.config.port) { busy, bound ->
                Log.w(TAG, "AirPlay port $busy is in use; listening on $bound instead")
            }
        }
        listeners.dropped.forEach { failure ->
            Log.w(TAG, "AirPlay listener not served: ${failure.message}")
            runCatching { replacement.listener.onDebugLog("airplay listener dropped ${failure.message}") }
        }
        val servers = listeners.servers
        val server = servers.first()
        attachment = replacement.copy(
            config = replacement.config.copy(port = server.localPort),
            servedAddresses = listeners.addresses,
        )
        serverSocket = server
        additionalServers = servers.drop(1)
        servers.forEach { bound ->
            runCatching { replacement.listener.onDebugLog(
                "airplay listener ready family=${if (bound.inetAddress is Inet6Address) "IPv6" else "IPv4"} port=${bound.localPort}",
            ) }
            Thread(
                { acceptLoop(generation, bound) },
                "airplay-accept",
            ).apply {
                isDaemon = true
                start()
            }
        }
    }

    private fun acceptLoop(
        generation: Int,
        server: ServerSocket,
    ) {
        try {
            while (active.get()) {
                val socket: Socket = server.accept()
                if (!handleAccepted(generation, server, socket, System.nanoTime())) return
            }
        } catch (error: IOException) {
            if (active.get()) {
                attachment?.listener?.let { onTransportError(generation, it, error) }
            }
        }
    }

    /** Returns false when the listener is stale and the accept loop must stop. */
    internal fun handleAccepted(
        generation: Int,
        server: ServerSocket,
        socket: Socket,
        acceptedAtNanos: Long,
    ): Boolean {
        var heldSlot: AirPlayConnectionLimits.Slot? = null
        var startedSession: AirPlaySession? = null
        try {
            // Opt-in (AirPlayConfig.limitControlConnections). Off, no connection is counted, refused, dropped or timed out.
            val limited = attachment?.config?.limitControlConnections == true
            val evicted = AtomicBoolean()
            val timedOut = AtomicBoolean()
            val becameActive = AtomicBoolean()
            if (limited) {
                val acquired = connectionLimits.tryAcquire(socket.inetAddress) {
                    evicted.set(true)
                    runCatching { socket.close() }
                }
                if (acquired == null) {
                    Log.w(TAG, "airplay connection from ${socket.remoteSocketAddress} refused: connection limit")
                    reportLimit("refused reason=connection_limit")
                    socket.close()
                    return true
                }
                heldSlot = acquired
            }
            val slot = heldSlot
            Log.i(TAG, "airplay connection accepted from ${socket.remoteSocketAddress}")
            try {
                socket.tcpNoDelay = true
                socket.keepAlive = true
                socket.setSoLinger(true, 0)
            } catch (_: SocketException) {
                // The peer reset the socket, or a limit eviction closed it; one bad socket must not end the loop.
                slot?.let(connectionLimits::release)
                socket.close()
                return true
            }
            val watchdog = AtomicReference<ScheduledFuture<*>?>()
            val ended = AtomicBoolean()
            val session = synchronized(this) {
                if (!active.get() || generation != attachGeneration ||
                    (serverSocket !== server && additionalServers.none { it === server })) {
                    socket.close()
                    slot?.let(connectionLimits::release)
                    return false
                }
                val current = attachment
                if (current == null) {
                    socket.close()
                    slot?.let(connectionLimits::release)
                    return false
                }
                val internalPeer = isInternalAirPlayPeer(socket.inetAddress, socket.localAddress)
                val reported = current.listenerIdentity == null || !internalPeer
                current.listenerIdentity?.let { owner ->
                    current.listener.onTcpAccepted(AirPlayTcpAccepted(
                        owner, internalPeer, acceptedAtNanos,
                    ))
                }
                runCatching { current.listener.onDebugLog(
                    "airplay TCP accepted family=${if (socket.inetAddress is Inet6Address) "IPv6" else "IPv4"}",
                ) }
                AirPlaySession(
                    socket = socket,
                    config = current.config,
                    identity = current.identity,
                    pairings = current.pairings,
                    mfi = current.mfi,
                    listener = object : AirPlaySessionListener by current.listener {
                        override fun allowsLargeVideoResources(session: AirPlaySession): Boolean =
                            current.listener.allowsLargeVideoResources(session)

                        override fun onVideoResourceRejected(session: AirPlaySession, streamId: Long, reason: String, bodyBytes: Int) =
                            current.listener.onVideoResourceRejected(session, streamId, reason, bodyBytes)

                        override fun onSessionActive(session: AirPlaySession) {
                            becameActive.set(true)
                            if (reported) current.listener.onSessionActive(session)
                        }

                        override fun onRemoteControlMessage(
                            session: AirPlaySession,
                            streamId: Long,
                            message: Map<String, Any?>,
                        ) {
                            current.listener.onRemoteControlMessage(session, streamId, message)
                        }

                        override fun onVideoPlaybackUiRequested(session: AirPlaySession) {
                            current.listener.onVideoPlaybackUiRequested(session)
                        }

                        override fun onRemoteControlStreamEnded(session: AirPlaySession, streamId: Long) {
                            current.listener.onRemoteControlStreamEnded(session, streamId)
                        }

                        override fun onSessionEnded(session: AirPlaySession) {
                            slot?.let(connectionLimits::release)
                            ended.set(true)
                            watchdog.get()?.cancel(false)
                            if (evicted.get()) reportLimit("dropped reason=connection_limit")
                            removeSession(session)
                            // While no session is active, the app takes the end of any connection for a lost session and
                            // starts over. A connection that the limits ended before it became the session must not do
                            // that while another one is open: the iPhone may be connecting there right now. Without
                            // another one it is reported, or a start whose only connection stalled would wait for ever.
                            // A connection of the head unit itself is not another one: the app never hears of its end.
                            val endedByLimit = (evicted.get() || timedOut.get()) && !becameActive.get()
                            if (endedByLimit && hasReportedSession()) return
                            if (reported) current.listener.onSessionEnded(session)
                        }
                    },
                    media = current.media,
                ).also { created ->
                    startedSession = created
                    slot?.verified = { created.controllerId != null }
                    created.controlBodyBudget = controlBodyBudget
                    addSession(created, reported)
                }
            }
            if (limited) {
                val future = prePairWatchdog.schedule(
                    Runnable {
                        if (session.controllerId == null) {
                            timedOut.set(true)
                            reportLimit("closed reason=no_pair_verify afterMs=${AirPlayConnectionLimits.PRE_PAIR_VERIFY_TIMEOUT_MILLIS}")
                            session.close()
                        }
                    },
                    AirPlayConnectionLimits.PRE_PAIR_VERIFY_TIMEOUT_MILLIS,
                    TimeUnit.MILLISECONDS,
                )
                watchdog.set(future)
                if (ended.get()) future.cancel(false)
            }
            session.start()
            return true
        } catch (error: Exception) {
            // One bad connection must not end the accept thread: an uncaught exception there kills the process.
            Log.w(TAG, "airplay connection from ${socket.remoteSocketAddress} dropped: ${error.javaClass.simpleName}", error)
            // The process used to end here, which a crash record showed. Now the report has to say it, without the address.
            runCatching { attachment?.listener?.onDebugLog("airplay connection dropped error=${error.javaClass.simpleName}") }
            runCatching { startedSession?.close() }
            runCatching { socket.close() }
            heldSlot?.let(connectionLimits::release)
            return true
        }
    }

    /**
     * Says in the diagnostic report that the connection limits acted, without an address. Only the 1st, 2nd,
     * 4th, 8th ... event of a listener is written, so a flood of connections cannot push everything else out of the report.
     */
    private fun reportLimit(event: String) {
        val count = limitEvents.incrementAndGet()
        if ((count and (count - 1)) != 0) return
        runCatching { attachment?.listener?.onDebugLog("airplay connection $event limitEvents=$count") }
    }

    private fun addSession(session: AirPlaySession, reported: Boolean) {
        synchronized(sessionsLock) {
            sessions.add(session)
            if (reported) reportedSessions.add(session)
        }
    }

    private fun hasReportedSession(): Boolean = synchronized(sessionsLock) { reportedSessions.isNotEmpty() }

    private fun removeSession(session: AirPlaySession?) {
        if (session == null) return
        synchronized(sessionsLock) {
            sessions.remove(session)
            reportedSessions.remove(session)
        }
    }

    private fun closeSessionsLocked() {
        synchronized(sessionsLock) {
            sessions.toList().forEach { session ->
                try {
                    session.close()
                } catch (error: Exception) {
                    Log.w(TAG, "AirPlay session replacement failed", error)
                }
            }
            sessions.clear()
            reportedSessions.clear()
        }
    }

    private fun onTransportError(
        generation: Int,
        listener: AirPlaySessionListener,
        error: Throwable,
    ) {
        val message = error.message ?: error.javaClass.simpleName
        Log.e(TAG, "CarPlay transport stopped: $message", error)
        Thread(
            {
                val releasedGeneration = synchronized(this) {
                    if (generation != attachGeneration) return@Thread
                    releaseLocked()
                    attachGeneration
                }
                listener.onTransportError(message)
                synchronized(this) {
                    if (attachGeneration == releasedGeneration && !active.get()) stopSelf()
                }
            },
            "airplay-teardown",
        ).apply {
            isDaemon = true
            start()
        }
    }

    /** Caller must hold this service's monitor. Closes only resources active for this attachment. */
    private fun releaseLocked() {
        attachGeneration += 1
        active.set(false)
        attachment = null
        serverSocket?.close()
        serverSocket = null
        additionalServers.forEach { it.close() }
        additionalServers = emptyList()
        closeSessionsLocked()
        bridge?.close()
        bridge = null
        tun?.close()
        tun = null
    }

    companion object {
        private const val TAG = "xcertplay-usb"
        private const val LINK_PREFIX = 64
        private const val LINK_LOCAL_ROUTE = "fe80::"
        private const val SESSION_NAME = "xcertplay CarPlay"
        private const val TUN_MTU = 1500
        private const val TUN_LOOKUP_ATTEMPTS = 10
        private const val TUN_LOOKUP_DELAY_MILLIS = 50L

        internal data class TunnelCandidate(val name: String, val index: Int, val addresses: List<InetAddress>)

        /**
         * Picks the interface that owns [address]. A tun interface wins when another interface
         * happens to carry the same link-local address.
         */
        internal fun selectTunnelInterface(address: Inet6Address, interfaces: List<TunnelCandidate>): TunnelCandidate? {
            val owners = interfaces.filter { candidate ->
                candidate.index > 0 && candidate.addresses.any { owned ->
                    owned is Inet6Address && owned.address.contentEquals(address.address)
                }
            }
            return owners.firstOrNull { it.name.startsWith("tun") } ?: owners.firstOrNull()
        }

        /** Returns the VPN consent intent, or null when consent is already granted. */
        fun prepare(context: Context): Intent? = VpnService.prepare(context)

        /**
         * Android 7.1 reported only "Invalid argument" when establish failed (#557); name the
         * exception chain and the frame that threw, so the rejected VPN setting can be identified.
         */
        internal fun attachFailure(error: Throwable): String {
            val chain = generateSequence(error) { it.cause }.take(4).joinToString(" <- ") { failure ->
                "${failure.javaClass.simpleName}: ${failure.message ?: "no message"}"
            }
            val origin = error.stackTrace.firstOrNull()
                ?.let { " at ${it.className.substringAfterLast('.')}.${it.methodName}" }.orEmpty()
            // A multi-address bind names each family's own failure (#1356).
            val addresses = error.suppressed.filterIsInstance<AirPlayPortSelector.AddressBindFailure>()
                .joinToString("; ") { it.message.orEmpty() }
            return chain + origin + if (addresses.isEmpty()) "" else " [$addresses]"
        }
    }
}
