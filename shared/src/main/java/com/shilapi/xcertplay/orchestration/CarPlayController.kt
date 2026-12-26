package com.shilapi.xcertplay.orchestration

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothA2dp
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothHeadset
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothSocket
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import com.shilapi.xcertplay.BluetoothDiagnosticSnapshot
import android.provider.Settings
import android.util.Log
import com.shilapi.xcertplay.airplay.AirPlayListenerIdentity
import com.shilapi.xcertplay.airplay.AirPlayTcpAccepted
import com.shilapi.xcertplay.airplay.AirPlayConfig
import com.shilapi.xcertplay.airplay.AirPlayContact
import com.shilapi.xcertplay.airplay.AirPlayKnobState
import com.shilapi.xcertplay.airplay.AirPlayDeviceInfo
import com.shilapi.xcertplay.airplay.AirPlayIdentity
import com.shilapi.xcertplay.airplay.AirPlayMediaHandler
import com.shilapi.xcertplay.airplay.AirPlaySession
import com.shilapi.xcertplay.airplay.AirPlaySessionListener
import com.shilapi.xcertplay.airplay.PairingStore
import com.shilapi.xcertplay.airplay.VideoInCar
import com.shilapi.xcertplay.airplay.VideoResourceFile
import com.shilapi.xcertplay.airplay.VideoResourceStore
import com.shilapi.xcertplay.airplay.spoolVideoResource
import com.shilapi.xcertplay.airplay.VideoPlaybackDelivery
import com.shilapi.xcertplay.hud.BydBluetoothSuspend
import com.shilapi.xcertplay.hud.CarMusicLinkDrop
import com.shilapi.xcertplay.hud.BydNavigationOutputs
import com.shilapi.xcertplay.iap2.session.Iap2Session
import com.shilapi.xcertplay.mfi.Iap2MfiAuthenticationClient
import com.shilapi.xcertplay.mfi.MfiAuthenticationClient
import com.shilapi.xcertplay.mfi.RemoteMfiAuthenticationClient
import com.shilapi.xcertplay.mfi.LocalMfiAuthenticationClient
import com.shilapi.xcertplay.network.CarPlayBonjour
import com.shilapi.xcertplay.network.diagnosticSummary
import com.shilapi.xcertplay.network.CarPlayVpnService
import com.shilapi.xcertplay.network.LocalOnlyHotspotManager
import com.shilapi.xcertplay.network.ManualHotspotManager
import com.shilapi.xcertplay.network.ExistingWifiManager
import com.shilapi.xcertplay.network.HotspotAddressPolicy
import com.shilapi.xcertplay.network.HotspotAddressRecovery
import com.shilapi.xcertplay.network.ProvenAddressFamily
import com.shilapi.xcertplay.network.WifiP2pGroupManager
import com.shilapi.xcertplay.network.WifiScanPause
import com.shilapi.xcertplay.network.WirelessHotspotInfo
import com.shilapi.xcertplay.network.WirelessHotspotBackend
import com.shilapi.xcertplay.network.WirelessHotspotManager
import com.shilapi.xcertplay.network.WirelessInterfaceDiagnostics
import com.shilapi.xcertplay.network.WirelessReceiveDiagnostics
import com.shilapi.xcertplay.network.WirelessStartupPolicy
import com.shilapi.xcertplay.network.WirelessStartupException
import com.shilapi.xcertplay.network.WirelessStartupFailure
import com.shilapi.xcertplay.network.WirelessStartupDiagnostics
import com.shilapi.xcertplay.network.startSessionAddressSummary
import com.shilapi.xcertplay.network.startSessionHostAddresses
import com.shilapi.xcertplay.transport.BlockingDuplexByteStream
import com.shilapi.xcertplay.transport.BluetoothAdapterProof
import com.shilapi.xcertplay.transport.BluetoothLinkCheck
import com.shilapi.xcertplay.transport.BluetoothRadioCheck
import com.shilapi.xcertplay.transport.BluetoothRfcommDuplexStream
import com.shilapi.xcertplay.transport.Ch341DeviceMatcher
import com.shilapi.xcertplay.transport.Ch341I2cTransport
import com.shilapi.xcertplay.transport.Ch341UsbHost
import com.shilapi.xcertplay.transport.Ch341UsbSession
import com.shilapi.xcertplay.transport.Iap2IdentificationConfig
import com.shilapi.xcertplay.transport.Iap2LocationProvider
import com.shilapi.xcertplay.transport.Iap2UsbMuxHost
import com.shilapi.xcertplay.transport.Iap2UsbSession
import com.shilapi.xcertplay.transport.Iap2WiredCarPlayEndpoint
import com.shilapi.xcertplay.transport.Iap2WiredControlClient
import com.shilapi.xcertplay.transport.Iap2WiredControlTerminal
import com.shilapi.xcertplay.transport.Iap2WirelessCarPlayEndpoint
import com.shilapi.xcertplay.transport.Iap2WirelessControlClient
import com.shilapi.xcertplay.transport.Iap2WirelessControlTerminal
import com.shilapi.xcertplay.transport.Iap2WirelessIdentification
import com.shilapi.xcertplay.transport.Iap2WirelessLinkRole
import com.shilapi.xcertplay.transport.forWirelessLink
import com.shilapi.xcertplay.transport.I2cTransport
import com.shilapi.xcertplay.transport.I2cTransportException
import com.shilapi.xcertplay.transport.IphoneCarPlayConfiguration
import com.shilapi.xcertplay.transport.IphoneUsbAdbGrant
import com.shilapi.xcertplay.transport.IphoneUsbException
import com.shilapi.xcertplay.transport.IphoneUsbHost
import com.shilapi.xcertplay.transport.IphoneUsbMatcher
import com.shilapi.xcertplay.transport.LinuxI2cTransport
import com.shilapi.xcertplay.transport.LockdownCarKitClient
import com.shilapi.xcertplay.transport.LockdownPairingClient
import com.shilapi.xcertplay.transport.LockdownPairRecord
import com.shilapi.xcertplay.transport.NcmFunctionDiscovery
import com.shilapi.xcertplay.transport.NcmUsbBridge
import java.io.Closeable
import java.io.IOException
import java.net.InetAddress
import java.net.Inet6Address
import java.net.NetworkInterface
import java.util.Locale
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

sealed class CarPlayStatus {
    data object DiscoveringMfi : CarPlayStatus()
    data object WaitingForMfi : CarPlayStatus()
    data object RequestingMfiPermission : CarPlayStatus()
    data object MfiReady : CarPlayStatus()
    data object StartingHotspot : CarPlayStatus()
    data class HotspotReady(
        val ssid: String,
        val band: String,
        val channel: Int,
        val bssid: String,
        val address: String,
        val backend: String,
    ) : CarPlayStatus()
    data object WaitingForPairedIphone : CarPlayStatus()
    data object ConnectingBluetooth : CarPlayStatus()
    data object RunningWireless : CarPlayStatus()
    data object WirelessActive : CarPlayStatus()
    data object WirelessActiveFallback : CarPlayStatus()
    data object DiscoveringIphone : CarPlayStatus()
    data object WaitingForIphone : CarPlayStatus()
    data class IphoneNotListed(val nonHubDeviceListed: Boolean) : CarPlayStatus()
    data object RequestingIphonePermission : CarPlayStatus()
    data object WaitingForReenumeration : CarPlayStatus()
    data object SelectingConfiguration : CarPlayStatus()
    data object OpeningDataPaths : CarPlayStatus()
    data object Pairing : CarPlayStatus()
    data object ConnectingControl : CarPlayStatus()
    data object AttachingNetwork : CarPlayStatus()
    data object RunningControl : CarPlayStatus()
    data object ControlEnded : CarPlayStatus()
    data class Failed(val message: String, val wifiResetRequired: Boolean = false,
        val startupFailure: WirelessStartupFailure? = null, val knownCause: ConnectionFailureCause? = null) : CarPlayStatus()
}

internal fun isWirelessHandoffInProgress(
    handoffRequested: Boolean,
    tunnelActive: Boolean,
    sessionActive: Boolean,
): Boolean = handoffRequested || tunnelActive || sessionActive

/**
 * True when an RFCOMM EOF should keep the Wi-Fi tunnel instead of failing bring-up.
 *
 * A clean Bluetooth EOF is [Iap2LinkEngine.feedEof], which dies with no reason. The link
 * pump then throws [IOException] "iAP2 link ended", so [Iap2WirelessControlClient.run]
 * never returns [Iap2WirelessControlTerminal.CHANNEL_CLOSED]. Once an AirPlay session is
 * up, a frame has rendered, or this generation has sent CarPlayStartSession and received the
 * phone's session SETUP (deviceID) on an accepted AirPlay control connection. Before any of
 * those, the bring-up failure path still runs. A SETUP-only keep-alive is provisional: the
 * caller must fail the generation if no session arrives.
 */
internal fun isRfcommEofAfterAirPlaySession(
    error: Throwable,
    sessionActive: Boolean,
    frameRendered: Boolean,
    airPlaySetupReached: Boolean = false,
): Boolean =
    (sessionActive || frameRendered || airPlaySetupReached) &&
        error is IOException &&
        error.message?.contains("iAP2 link ended") == true

/**
 * Wires the complete wired or wireless CarPlay path: MFi coprocessor discovery, iPhone bring-up,
 * iAP2 control, transport setup, and the AirPlay media/input sessions.
 *
 * All blocking USB/I2C work runs on one worker executor. Status callbacks are delivered on the
 * main thread. This class is the integration seam only and is not evidence of hardware operation.
 */
class CarPlayController(
    context: Context,
    private val config: CarPlayRuntimeConfig,
    private val airPlayConfig: AirPlayConfig,
    private val identity: AirPlayIdentity,
    private val pairings: PairingStore,
    listener: AirPlaySessionListener,
    private val media: AirPlayMediaHandler,
    reportStatus: (CarPlayStatus) -> Unit,
    private val loadPairRecord: (devicePublicKeyPem: ByteArray) -> LockdownPairRecord? = { null },
    /** The most recently saved record, for an iPhone whose DevicePublicKey could not be read. */
    private val loadNewestPairRecord: () -> LockdownPairRecord? = { null },
    private val savePairRecord: (LockdownPairRecord) -> Unit = {},
    private val clearPairRecord: (devicePublicKeyPem: ByteArray) -> Unit = {},
    private val locationProvider: Iap2LocationProvider? = null,
    private val vehicleStatusProvider: com.shilapi.xcertplay.transport.VehicleStatusProvider? = null,
) : Closeable {
    /** Wired restarts must not claim the iPhone while this controller still owns USB work. */
    val isWiredTransport: Boolean get() = config.transport == CarPlayTransport.WIRED

    init {
        require(!config.locationReportingEnabled || locationProvider != null) {
            "A location provider is required when location reporting is enabled"
        }
        WifiScanPause.restoreIfNeeded(context.applicationContext)
        BydNavigationOutputs.start(context.applicationContext)
        BydNavigationOutputs.setClusterStreamControl(::applyClusterUi)
    }

    private enum class Phase { IDLE, MFI, WIRELESS, IPHONE, REENUMERATION, DATAPATHS, CONTROL }

    private val appContext = context.applicationContext
    val diagnosticAttempt = diagnosticAttempts.incrementAndGet()
    private val diagnosticRun = AtomicInteger()
    private val usbManager: UsbManager? = context.getSystemService(UsbManager::class.java)
    private fun currentBluetoothAdapter(): BluetoothAdapter? =
        runCatching { appContext.getSystemService(BluetoothManager::class.java)?.adapter }
            .getOrNull() ?: runCatching { BluetoothAdapter.getDefaultAdapter() }.getOrNull()

    private fun awaitBluetoothEnabled(adapter: BluetoothAdapter, timeoutMillis: Long = 3_000L): Boolean {
        if (adapter.isEnabled) return true
        val deadline = SystemClock.elapsedRealtime() + timeoutMillis
        while (SystemClock.elapsedRealtime() < deadline) {
            val state = runCatching { adapter.state }.getOrNull()
            if (state == BluetoothAdapter.STATE_ON || adapter.isEnabled) return true
            if (state != BluetoothAdapter.STATE_TURNING_ON) break
            SystemClock.sleep(100)
        }
        return adapter.isEnabled
    }
    private val iphoneHost by lazy {
        IphoneUsbHost(
            appContext,
            requireUsbManager(),
            if (config.iphoneDevices.isNotEmpty()) {
                IphoneUsbMatcher(config.iphoneDevices)
            } else {
                IphoneUsbMatcher.appleVendor()
            },
            onDiagnostic = ::connectionDiagnostic,
        )
    }
    private val executor: ExecutorService = Executors.newSingleThreadExecutor()
    private val touchExecutor: ExecutorService = Executors.newSingleThreadExecutor()
    private val tunnelExecutor: ExecutorService = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val hostId = UUID.randomUUID().toString().uppercase(Locale.US)
    private val systemBuid = UUID.randomUUID().toString().uppercase(Locale.US)
    private val lifecycleLock = Any()
    @Volatile private var uiListener: AirPlaySessionListener? = listener
    @Volatile private var uiStatusReporter: ((CarPlayStatus) -> Unit)? = reportStatus
    private val permissionGrant = AtomicBoolean(false)
    private val availabilityPollGeneration = AtomicInteger(0)
    private var permissionPollGeneration = 0
    private var reenumerationAttempts = 0
    @Volatile private var wiredDeviceName: String? = null
    private val usbAdbGrantAttempts = mutableSetOf<String>()
    private val pendingUsbAdbGrants = mutableSetOf<String>()
    private var lastReportedStatus: CarPlayStatus? = null
    private var mfiResetLogged = false

    @Volatile private var closed = false
    @Volatile private var phase = Phase.IDLE
    @Volatile private var ch341Host: Ch341UsbHost? = null
    @Volatile private var mfiSession: MfiSession? = null
    @Volatile private var mux: Iap2UsbMuxHost? = null
    @Volatile private var csm: Iap2Session? = null
    @Volatile private var activeSession: AirPlaySession? = null
    @Volatile private var requestedDashboardUrl: String? = airPlayConfig.cluster?.initialUrl
    /** The iPhone this controller opened the wireless iAP2 link to, for [CarMusicLinkDrop]. */
    @Volatile private var wirelessIphoneAddress: String? = null
    private val clusterUiLock = Any()
    private var clusterUiStream: Pair<AirPlaySession, Int>? = null
    private var clusterUiShown = true
    // Immutable snapshots keep accessibility key filtering away from the network-writing UI lock.
    @Volatile private var clusterUiVisibility: Pair<Pair<AirPlaySession, Int>, Boolean>? = null
    @Volatile private var dashboardMapOutputVisible = false
    private val dashboardMapEpoch = AtomicInteger()
    private val playbackStatus = com.shilapi.xcertplay.media.CarPlayPlaybackStatus()

    private val albumReplayLock = Any()
    private var initialArtworkReplay: com.shilapi.xcertplay.transport.Iap2ArtworkTransfer? = null

    fun nowPlayingSnapshot(): com.shilapi.xcertplay.media.CarPlayNowPlaying =
        synchronized(playbackStatus) { playbackStatus.nowPlaying }

    /** One bounded payload, never a nearest-cover guess when a reference is absent. */
    fun matchingArtworkSnapshot(id: Int?): com.shilapi.xcertplay.transport.Iap2ArtworkTransfer? =
        synchronized(albumReplayLock) { initialArtworkReplay?.takeIf { id != null && it.id == id } }


    /** 手动媒体操作取消自动静音的待发动作；可从任意调用线程触发。 */
    @Volatile var manualMediaControlListener: (() -> Unit)? = null

    /** Told when the iPhone starts or stops playing media; may run on any thread. */
    @Volatile var playbackListener: ((Boolean) -> Unit)? = null

    /** Told when retained iPhone now-playing metadata changes; may run on any thread. */
    @Volatile var nowPlayingListener: ((com.shilapi.xcertplay.media.CarPlayNowPlaying) -> Unit)? = null

    /** Told when an iAP2 Now Playing artwork transfer completes; may run on the link worker. */
    @Volatile var artworkListener: ((Int, ByteArray) -> Unit)? = null

    /** Video in car; set before [start] to offer it to the iPhone (with AirPlayConfig.videoInCar). */
    @Volatile var videoListener: CarPlayVideoListener? = null
    @Volatile private var videoGate: VideoInCarGate? = null
    /** Android's own Wi-Fi station while a wired session runs (#1233). */
    @Volatile private var wifiStationWatch: com.shilapi.xcertplay.network.WifiStationWatch? = null
    /** The iPhone's route guidance during the current session, summarized when it ends (#1196). */
    private val routeGuidance = com.shilapi.xcertplay.hud.RouteGuidanceTally()
    private val routeGuidanceSession = AtomicBoolean(false)

    /** Answers the iPhone on a video in car remote control session; a network write, any thread. */
    fun sendVideoMessage(streamId: Long, message: Map<String, Any?>): Boolean =
        activeSession?.sendRemoteControlMessage(streamId, message) ?: false

    @Volatile private var hotspot: WirelessHotspotManager? = null
    @Volatile private var wifiScanPause: WifiScanPause? = null
    // The opt-in Wi-Fi performance hints, held while a wireless session is the active one. Written under
    // wirelessResourceLock; the session callbacks take that lock only while the hints are on or still held.
    @Volatile private var wirelessPerformance: com.shilapi.xcertplay.network.WirelessPerformanceLock? = null
    @Volatile private var bonjour: CarPlayBonjour? = null
    private val wirelessResourceLock = Any()
    private val wirelessFailureReported = AtomicBoolean(false)
    @Volatile private var instantBluetoothLink: InstantBluetoothLink? = null
    /** Times the unreal-Bluetooth control connect; tests replace it so the 50 ms gate does not depend on the machine. */
    @Volatile private var bluetoothLinkCheckNanos: () -> Long = { System.nanoTime() }
    @Volatile private var firstTcpWatchdog: FirstTcpWatchdog? = null
    @Volatile private var wiredStartWatchdog: WiredStartWatchdog? = null
    @Volatile private var wiredSessionActive = false
    @Volatile private var wiredStartSentAtNanos: Long? = null
    @Volatile private var wirelessPublishedAddress: InetAddress? = null
    @Volatile private var wirelessAlternateAddress: InetAddress? = null
    @Volatile private var wirelessAddressRecovery: HotspotAddressRecovery? = null
    @Volatile private var wirelessHotspotInfo: WirelessHotspotInfo? = null
    private val startupTimer = java.util.concurrent.ScheduledThreadPoolExecutor(1) { task ->
        Thread(task, "diplay-first-tcp-timeout").apply { isDaemon = true }
    }.apply { removeOnCancelPolicy = true }
    @Volatile private var wirelessDiagnostics: WirelessStartupDiagnostics? = null
    @Volatile private var bluetoothSocket: BluetoothSocket? = null
    @Volatile private var bluetoothStream: BluetoothRfcommDuplexStream? = null
    @Volatile private var wirelessTunnelChannel: Iap2Session? = null
    @Volatile private var wirelessRuntimeIdentification: Iap2IdentificationConfig? = null
    @Volatile private var wirelessAirPlayEndpoint: Iap2WirelessCarPlayEndpoint? = null
    @Volatile private var vpnService: CarPlayVpnService? = null
    @Volatile private var vpnBound = false
    private val wirelessHandoffRequested = AtomicBoolean(false)
    private val wirelessTunnelReady = AtomicBoolean(false)
    private val wirelessActiveReported = AtomicBoolean(false)
    /** Set when the handoff fell back and kept Bluetooth as the only iAP2 channel. */
    private val wirelessHandoffFellBack = AtomicBoolean(false)
    private val wirelessGeneration = AtomicInteger(0)
    private val wirelessConnectionProof = WirelessConnectionProof<AirPlaySession>()
    private val wirelessAirPlayHandshake = WirelessAirPlayHandshake()
    @Volatile private var setupKeepAliveWatch: SetupKeepAliveWatch? = null
    @Volatile private var setupKeepAliveTask: Runnable? = null

    private var permissionCloseable: Closeable? = null
    private var attachCloseable: Closeable? = null
    private var detachCloseable: Closeable? = null
    // Over this controller's life, so a cable that keeps dropping shows as a count (#1216).
    private val usbIphoneAttaches = AtomicInteger()
    private val usbIphoneDetaches = AtomicInteger()
    private var ch341PermissionCloseable: Closeable? = null
    private var lastCh341Listing: String? = null
    private var lastIphoneListing: String? = null
    private var iphoneWaitStartedAt: Long? = null
    private var vpnLatch = CountDownLatch(1)
    private val teardownComplete = CountDownLatch(1)
    internal var wiredCloseTimeoutMillis = WIRED_EXECUTOR_CLOSE_TIMEOUT_MILLIS

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, binder: IBinder) {
            vpnService = (binder as CarPlayVpnService.LocalBinder).service
            vpnLatch.countDown()
        }

        override fun onServiceDisconnected(name: ComponentName) {
            vpnService = null
            fail(IphoneUsbException.DeviceUnavailable("CarPlay VPN service disconnected"))
        }
    }

    private data class SessionCornerMask(val session: AirPlaySession, val png: ByteArray, val width: Int)
    @Volatile private var currentCornerMask: SessionCornerMask? = null

    /** The live AirPlay session, for a new host that adopts the running stream without a session-active callback. */
    fun activeAirPlaySession(): AirPlaySession? = activeSession?.takeIf { !closed && !it.isClosed }

    /** The video session can outlive its Activity; the new host must be able to replay the mask. */
    fun activeIphoneCornerMask(): Triple<AirPlaySession, ByteArray, Int>? {
        val current = currentCornerMask ?: return null
        if (closed || activeSession !== current.session || current.session.isClosed) return null
        return Triple(current.session, current.png.copyOf(), current.width)
    }

    /** Settings → Advanced → Connection (experimental): Wi-Fi performance hints, for wireless sessions only. */
    private fun wirelessHintsWanted(): Boolean = config.transport == CarPlayTransport.WIRELESS &&
        com.shilapi.xcertplay.network.WirelessPerformanceSettings.enabled(appContext)

    private val sessionListener = object : AirPlaySessionListener {
        // Trace lines reach logcat and the UI; build them only for `setprop log.tag.DiPlayTrace VERBOSE` or a UI that wants them.
        override val wantsTrace: Boolean
            get() = uiListener?.wantsTrace == true || Log.isLoggable(TRACE_LOG_TAG, Log.VERBOSE)

        override fun onVideoFrameRendered(session: AirPlaySession) {
            if (!closed && !session.isClosed && activeSession === session) {
                uiListener?.onVideoFrameRendered(session)
            }
        }

        override fun onCornerMask(session: AirPlaySession, png: ByteArray, displayWidth: Int) {
            if (closed || session.isClosed) return
            if (activeSession != null && activeSession !== session) return
            currentCornerMask = SessionCornerMask(session, png.copyOf(), displayWidth)
            uiListener?.onCornerMask(session, png, displayWidth)
        }
        override fun onSessionActive(session: AirPlaySession) {
            wiredSessionActive = true
            wiredStartWatchdog?.sessionActive()
            if (currentCornerMask?.session !== session) currentCornerMask = null
            val replacement = activeSession !== session
            if (replacement) {
                routeGuidanceSession.set(true)
                BydNavigationOutputs.start(appContext)
                BydNavigationOutputs.carPlaySessionStarted()
                com.shilapi.xcertplay.glance.CarPlayGlance.setConnected(true)
                // The gear may have changed since /info.
                if (videoListener != null) {
                    val delivery = session.setVideoPlaybackAllowed(VideoInCar.allowed)
                    debugLog("video in car session allowed=${VideoInCar.allowed} delivery=$delivery")
                }
            }
            val wantsHints = wirelessHintsWanted()
            if (!wantsHints && wirelessPerformance == null) {
                // Hints off (the default): no lock, so the RTSP reply never waits for the wireless stack.
                activeSession = session
            } else synchronized(wirelessResourceLock) {
                if (wantsHints && !closed && !session.isClosed) {
                    (wirelessPerformance ?: com.shilapi.xcertplay.network.WirelessPerformanceLock.create(appContext, ::debugLog)
                        .also { wirelessPerformance = it }).acquire()
                } else {
                    wirelessPerformance?.close()
                    wirelessPerformance = null
                }
                activeSession = session
            }
            val btPrefs = appContext.getSharedPreferences("xcertplay_airplay", android.content.Context.MODE_PRIVATE)
            if (btPrefs.getBoolean("bt_suspend_during_carplay", false)) {
                // close() marks [closed], and a closing session marks itself before onSessionEnded
                // clears it, ahead of each resume; the pause checks all three under resume's lock.
                BydBluetoothSuspend.suspend(appContext, this@CarPlayController, btSuspendDelayMs(btPrefs),
                    log = { debugLog(it) }) {
                    !closed && activeSession === session && !session.isClosed
                }
            }
            // Wireless: the iPhone the iAP2 link was opened to, so no iPhone has to be chosen. Wired: the chosen one.
            val sessionIphone = if (config.transport == CarPlayTransport.WIRELESS) {
                wirelessIphoneAddress
            } else {
                config.wirelessBluetoothDeviceAddress
            }
            // Settings → Advanced → Video and audio (#1343).
            CarMusicLinkDrop.start(appContext, this@CarPlayController,
                enabled = btPrefs.getBoolean("car_music_link_drop", false),
                carBluetoothAudio = airPlayConfig.usesCarBluetoothForMusic, address = sessionIphone,
                stillActive = { !closed && activeSession === session && !session.isClosed }) { debugLog(it) }
            if (replacement) restoreDashboardContent(session)
            debugLog(
                "AirPlay session active controller=${session.controllerId ?: "unknown"} " +
                    "peer=${session.host}",
            )
            uiListener?.onSessionActive(session)
        }

        override fun onSessionEnded(session: AirPlaySession) {
            if (currentCornerMask?.session === session) currentCornerMask = null
            val endedCurrent = if (!wirelessHintsWanted() && wirelessPerformance == null) {
                // Hints off (the default): as before, without wirelessResourceLock. This can run under the VPN
                // service's monitor, which closeWirelessStack takes while it holds that lock.
                (activeSession === session).also { if (it) activeSession = null }
            } else synchronized(wirelessResourceLock) {
                if (activeSession !== session) false else {
                    wirelessPerformance?.close()
                    wirelessPerformance = null
                    activeSession = null
                    true
                }
            }
            if (endedCurrent) {
                finishRouteGuidance()
                synchronized(albumReplayLock) { initialArtworkReplay = null }
                BydNavigationOutputs.endNow(preserveTurnOverlay = !closed && config.transport == CarPlayTransport.WIRELESS)
                BydBluetoothSuspend.resume(appContext, this@CarPlayController) { debugLog(it) }
                // Marked as connection diagnostics: the restore lands after the session, and the report keeps those.
                CarMusicLinkDrop.stop(appContext, this@CarPlayController) { connectionDiagnostic(it) }
                com.shilapi.xcertplay.glance.CarPlayGlance.setConnected(false)
                videoListener?.onVideoSessionEnded()
                synchronized(playbackStatus) {
                    val wasPlaying = playbackStatus.playing
                    playbackStatus.clearAll()?.let { it to wasPlaying }
                }?.let { (cleared, wasPlaying) ->
                    nowPlayingListener?.invoke(cleared)
                    if (wasPlaying) playbackListener?.invoke(false)
                }
            }
            debugLog("AirPlay session ended peer=${session.host}")
            uiListener?.onSessionEnded(session)
        }

        override fun onTransportError(message: String) {
            debugLog("AirPlay transport error: $message")
            uiListener?.onTransportError(message)
        }

        override fun onDeviceInfo(session: AirPlaySession, info: AirPlayDeviceInfo) {
            debugLog(
                "AirPlay device info name=${info.name} deviceId=${info.deviceId} " +
                    "wifiMac=${info.wifiMac} model=${info.model}",
            )
            uiListener?.onDeviceInfo(session, info)
        }

        // The user tapped the car icon in CarPlay: show the head unit's own menu, like its Home button.
        // The session keeps running in the background, so returning to DiPlay resumes CarPlay.
        override fun onHostUiRequested(session: AirPlaySession) {
            debugLog("CarPlay requested the car UI; opening the head-unit home screen")
            runCatching {
                appContext.startActivity(
                    Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
            }.onFailure { debugLog("Car home screen could not open: ${it.javaClass.simpleName}") }
            uiListener?.onHostUiRequested(session)
        }

        override fun onRemoteControlMessage(session: AirPlaySession, streamId: Long, message: Map<String, Any?>) {
            val receiver = videoListener
            if (activeSession !== session || receiver == null) return
            if (message["type"] == "unhandledURL") {
                val response = message["response"] as? Map<*, *>
                val id = (response?.get("FCUP_Response_RequestID") as? Number)?.toLong()
                if (id == null || !receiver.claimVideoResourceResponse(streamId, id)) {
                    debugLog("video resource response dropped stream=$streamId request=$id reason=not_pending")
                    return
                }
            }
            val next = spoolVideoResource(message) { VideoResourceStore.shared(appContext.cacheDir) }
            if (next["type"] == "unhandledURL") {
                val response = next["response"] as? Map<*, *>
                val data = response?.get("FCUP_Response_Data")
                val bytes = when (data) { is ByteArray -> data.size.toLong(); is VideoResourceFile -> data.length; else -> 0L }
                debugLog("video resource response stream=$streamId request=${response?.get("FCUP_Response_RequestID")} status=${response?.get("FCUP_Response_StatusCode")} bytes=$bytes storage=${if (data is VideoResourceFile) "file" else "memory"}")
            }
            receiver.onVideoMessage(streamId, next)
        }

        override fun allowsLargeVideoResources(session: AirPlaySession): Boolean =
            activeSession === session && videoListener?.usesIphoneNetworkForVideo() == true

        override fun onVideoResourceRejected(session: AirPlaySession, streamId: Long, reason: String, bodyBytes: Int) {
            if (activeSession === session) videoListener?.onVideoResourceRejected(streamId, reason, bodyBytes)
        }

        override fun onRemoteControlStreamEnded(session: AirPlaySession, streamId: Long) {
            if (activeSession === session) videoListener?.onVideoStreamEnded(streamId)
        }

        override fun onVideoPlaybackUiRequested(session: AirPlaySession) {
            debugLog("CarPlay requested the car's video player")
            if (activeSession === session) videoListener?.onVideoUiRequested()
        }

        override fun onCommand(session: AirPlaySession, type: String, params: Map<String, Any?>) {
            debugLog(
                "AirPlay command type=$type params=${params.keys.sorted().joinToString(",")}",
            )
            if (
                config.transport == CarPlayTransport.WIRELESS &&
                !closed &&
                activeSession === session &&
                isBluetoothHandoffCommand(type) &&
                wirelessHandoffRequested.compareAndSet(false, true)
            ) {
                debugLog(
                    "wireless CarPlay Bluetooth handoff requested; " +
                        "waiting for tunnel iAP2 readiness",
                )
                armWirelessHandoffWatchdog(wirelessGeneration.get())
                maybeCompleteWirelessHandoff()
            }
            uiListener?.onCommand(session, type, params)
        }

        override fun onDebugLog(message: String) {
            debugLog(message)
        }
    }

    fun attachUi(
        listener: AirPlaySessionListener,
        reportStatus: (CarPlayStatus) -> Unit,
    ) {
        uiListener = listener
        uiStatusReporter = reportStatus
        mainHandler.post {
            if (uiListener === listener) lastReportedStatus?.let(reportStatus)
        }
    }

    fun isClosed(): Boolean = closed

    /** Nonblocking identity for wheel controls: only an unclosed phone with an accepted primary stream. */
    fun activeAirPlaySessionToken(): Any? {
        if (closed) return null
        val session = activeSession ?: return null
        val token = session.mainScreenSessionToken() ?: return null
        return token.takeIf { !closed && activeSession === session && session.mainScreenSessionToken() === token }
    }

    fun hasActiveAirPlayAttachment(): Boolean = synchronized(lifecycleLock) {
        !closed && vpnService?.isAttached() == true
    }

    fun start() {
        synchronized(this) {
            if (closed) return
        }
        connectionDiagnostic("start transport=${config.transport}")
        if (!hasRequiredUsbService()) return
        // Lines from outputs that started with the app, before this log existed, arrive as their current state.
        com.shilapi.xcertplay.hud.NavigationOutputLog.attach(this) { debugLog(it) }
        if (config.transport == CarPlayTransport.WIRED && wifiStationWatch == null) {
            wifiStationWatch = com.shilapi.xcertplay.network.WifiStationWatch(appContext) { connectionDiagnostic(it) }
                .also { it.start() }
        }
        videoListener?.let { listener ->
            videoGate = VideoInCarGate(
                readParked = listener::readParked,
                onChanged = { allowed ->
                    val delivery = activeSession?.setVideoPlaybackAllowed(allowed)
                        ?: VideoPlaybackDelivery.QUEUED
                    debugLog("video in car allowed=$allowed delivery=$delivery")
                    listener.onVideoAllowedChanged(allowed)
                },
                onObserved = { parked, reason ->
                    debugLog(VideoInCarDiagnostics.gearLine(parked, reason))
                    runCatching { listener.onGearObserved(parked) }
                        .onFailure { Log.w(IphoneCarPlayConfiguration.TAG, "gear observer failed", it) }
                },
                unreadableReason = listener::gearUnreadableReason,
            ).also { it.start() }
        }
        if (config.transport == CarPlayTransport.WIRED) {
            permissionCloseable = iphoneHost.registerPermissionReceiver(::onIphonePermission)
            attachCloseable = iphoneHost.registerAttachReceiver(::onIphoneAttached)
            detachCloseable = iphoneHost.registerDetachReceiver(::onIphoneDetached)
        }
        startMfi()
    }

    /** Reopens the CH341/MFi path without restarting the app. */
    fun reconnectMfi() = synchronized(lifecycleLock) {
        if (closed) return
        closeMfiSession()
        startMfi()
    }

    /** Re-runs iPhone discovery/bring-up using the already-open MFi session. */
    fun reconnectIphone() = synchronized(lifecycleLock) {
        if (closed) return
        if (mfiSession == null) {
            startMfi()
        } else if (config.transport == CarPlayTransport.WIRELESS) {
            restartWireless()
        } else {
            startIphone()
        }
    }

    /** A queued move that a newer move of the same fingers may still overwrite. */
    private class PendingMove(val session: AirPlaySession, var contacts: List<AirPlayContact>)

    private val touchLock = Any()
    private var lastTouch: List<AirPlayContact>? = null
    private var pendingMove: PendingMove? = null

    /**
     * A move keeps the same fingers down. Behind a slow write it replaces the move still waiting in
     * the queue, so only the newest position is sent. Presses and releases are never merged.
     */
    fun sendTouch(contacts: List<AirPlayContact>): Boolean {
        if (closed) return false
        val session = activeSession ?: return false
        return try {
            synchronized(touchLock) {
                val isMove = contacts.isNotEmpty() && contacts.all { it.down } &&
                    lastTouch?.filter { it.down }?.map { it.id }?.toSet() == contacts.map { it.id }.toSet()
                lastTouch = contacts
                val pending = pendingMove
                if (isMove && pending != null && pending.session === session) {
                    pending.contacts = contacts
                    return true
                }
                if (!isMove) {
                    pendingMove = null
                    touchExecutor.execute { session.sendTouch(contacts) }
                } else {
                    val move = PendingMove(session, contacts)
                    touchExecutor.execute {
                        val latest = synchronized(touchLock) {
                            if (pendingMove === move) pendingMove = null
                            move.contacts
                        }
                        session.sendTouch(latest)
                    }
                    // Set only after execute() accepted the task, and still under touchLock, which the task needs to start.
                    pendingMove = move
                }
            }
            true
        } catch (_: Exception) {
            false
        }
    }

    /** Moves CarPlay on the main screen to its declared view area [index], for example another dock edge. */
    fun showViewArea(index: Int): Boolean {
        if (closed) return false
        val session = activeSession ?: return false
        val token = session.mainScreenSessionToken() ?: return false
        return try {
            touchExecutor.execute {
                if (!closed && activeSession === session && session.mainScreenSessionToken() === token) {
                    debugLog("View area $index sent=${session.showViewArea(index)}")
                }
            }
            true
        } catch (_: Exception) {
            false
        }
    }

    /** Sends a CarPlay knob/touchpad movement or button state through the AirPlay HID channel. */
    fun sendKnob(state: AirPlayKnobState, momentary: Boolean = true): Boolean {
        if (closed) return false
        val session = activeSession ?: return false
        val token = session.mainScreenSessionToken() ?: return false
        if (closed || activeSession !== session) return false
        return try {
            touchExecutor.execute {
                if (!closed && activeSession === session && session.mainScreenSessionToken() === token) {
                    session.sendKnob(state, momentary)
                }
            }
            true
        } catch (_: Exception) {
            false
        }
    }

    /** Sends one CarPlay media-button press (an [com.shilapi.xcertplay.airplay.AirPlayHid] media index). */
    /** The host reports its physical cluster surface independently of the centre-map pause policy. */
    fun setDashboardMapOutputVisible(visible: Boolean) {
        val next = visible && !closed
        if (dashboardMapOutputVisible == next) return
        dashboardMapOutputVisible = next
        dashboardMapEpoch.incrementAndGet()
    }

    /** Immutable stream geometry retained when a new host adopts this background controller. */
    fun configuredClusterSize(): Pair<Int, Int>? = airPlayConfig.cluster?.let { it.widthPixels to it.heightPixels }

    /** A visible physical map and its session/stream generation; null for a paused/virtual/turn-card route. */
    fun dashboardMapRoute(): Any? {
        val session = activeSession ?: return null
        val content = session.clusterContentRoute() ?: return null
        val stream = content.first
        val route = session to stream
        val visibility = clusterUiVisibility
        val shown = visibility?.takeIf { it.first == route }?.second ?: true
        if (!DashboardMapEligibility.permits(content.second,
                dashboardMapOutputVisible, stream, shown, closed)) return null
        return Triple(session, stream, dashboardMapEpoch.get() to content.third)
    }

    /** Whether the wheel can currently control the visible dashboard map. */
    fun dashboardMapStreaming(): Boolean = dashboardMapRoute() != null

    /** One zoom step for the dashboard map, as the car's own zoom controls send it. */
    fun zoomDashboardMap(zoomIn: Boolean): Boolean {
        val route = dashboardMapRoute() ?: return false
        val session = activeSession ?: return false
        return try {
            touchExecutor.execute {
                if (activeSession === session && dashboardMapRoute() == route) session.changeMapZoomLevel(zoomIn)
            }
            true
        } catch (_: Exception) {
            false
        }
    }

    /** Opens Siri on the iPhone, as the car's voice button does in CarPlay. */
    fun requestSiri(): Boolean {
        if (closed) return false
        val session = activeSession ?: return false
        return try {
            touchExecutor.execute { session.invokeSiri() }
            true
        } catch (_: Exception) {
            false
        }
    }

    /** Answers the ringing call on the iPhone (telephony Hook Switch), as the wheel's call button does. */
    fun answerCall(): Boolean = sendTelephony(TELEPHONY_HOOK_SWITCH)

    /** Ends the current call or declines the ringing one (telephony Drop). */
    fun endCall(): Boolean = sendTelephony(TELEPHONY_DROP)

    private fun sendTelephony(index: Int): Boolean {
        if (closed) return false
        val session = activeSession ?: return false
        return try {
            touchExecutor.execute { session.sendTelephony(index) }
            true
        } catch (_: Exception) {
            false
        }
    }

    /** 只向采样时的主屏会话发送；排队期间重连会丢弃旧操作。 */
    fun sendMediaButtonForSession(index: Int, expectedToken: Any, shouldSend: () -> Boolean = { true }): Boolean {
        if (closed) return false
        val session = activeSession ?: return false
        if (session.mainScreenSessionToken() !== expectedToken) return false
        return try {
            touchExecutor.execute {
                if (!closed && activeSession === session &&
                    session.mainScreenSessionToken() === expectedToken && runCatching(shouldSend).getOrDefault(false)) session.sendMedia(index)
            }
            true
        } catch (_: Exception) { false }
    }

    fun sendMediaButton(index: Int): Boolean {
        if (closed) return false
        val session = activeSession ?: return false
        runCatching { manualMediaControlListener?.invoke() }
        return try {
            touchExecutor.execute { session.sendMedia(index) }
            true
        } catch (_: Exception) {
            false
        }
    }

    /** Whether this connection declared Fast Forward and Rewind to the iPhone ([AirPlayConfig.mediaSeekKeys]). */
    fun mediaSeekKeysDeclared(): Boolean = airPlayConfig.mediaSeekKeys

    /**
     * Presses a seek key ([CarPlayMediaButton.FAST_FORWARD] or [CarPlayMediaButton.REWIND]) and keeps it
     * down until [releaseMediaButton]. False when this connection did not declare the seek keys.
     */
    fun holdMediaButton(index: Int): Boolean {
        if (!mediaSeekKeysDeclared()) return false
        return onMediaSession { it.holdMedia(index) }
    }

    /** Lets go of the key [holdMediaButton] pressed. */
    fun releaseMediaButton(): Boolean = onMediaSession { it.releaseMedia() }

    private fun onMediaSession(action: (AirPlaySession) -> Unit): Boolean {
        if (closed) return false
        val session = activeSession ?: return false
        return try {
            touchExecutor.execute { action(session) }
            true
        } catch (_: Exception) {
            false
        }
    }

    override fun close() {
        synchronized(wirelessResourceLock) {
            if (closed) return
            closed = true
            wirelessPerformance?.close()
            wirelessPerformance = null
            // Order cancellation with address-preference commits and generation replacement.
            wirelessGeneration.incrementAndGet()
            dashboardMapOutputVisible = false
        }
        // A wired setup step can fail after disconnect. Still run the remaining cleanup.
        fun closeSetupStep(name: String, close: () -> Unit) {
            try {
                close()
            } catch (error: Throwable) {
                if (!isWiredTransport) throw error
                debugLog("$name teardown failed", error)
                connectionDiagnostic("teardown resource=$name completed=false")
            }
        }

        closeSetupStep("TCP watchdog") { firstTcpWatchdog?.terminate() }
        closeSetupStep("wired startup watchdog") { wiredStartWatchdog?.terminate() }
        closeSetupStep("setup keep-alive") { cancelSetupKeepAlive() }
        closeSetupStep("BYD Bluetooth") { BydBluetoothSuspend.resume(appContext, this) { debugLog(it) } }
        closeSetupStep("car music link") { CarMusicLinkDrop.stop(appContext, this) { connectionDiagnostic(it) } }
        closeSetupStep("startup timer") { startupTimer.shutdownNow() }
        closeSetupStep("manual hotspot") { (hotspot as? ManualHotspotManager)?.close() }
        val teardownStarted = System.nanoTime()
        connectionDiagnostic("teardown begin transport=${config.transport}")
        closeSetupStep("video gate") { videoGate?.close() }
        closeSetupStep("Wi-Fi station watch") {
            wifiStationWatch?.close()
            wifiStationWatch = null
        }
        closeSetupStep("route guidance") { finishRouteGuidance() }
        closeSetupStep("navigation output log") { com.shilapi.xcertplay.hud.NavigationOutputLog.detach(this) }
        closeSetupStep("BYD navigation") { BydNavigationOutputs.endNow() }
        closeSetupStep("CarPlay glance") { com.shilapi.xcertplay.glance.CarPlayGlance.setConnected(false) }
        closeSetupStep("cluster stream") { BydNavigationOutputs.clearClusterStreamControl(::applyClusterUi) }
        closeSetupStep("USB receivers") { closeReceivers() }
        availabilityPollGeneration.incrementAndGet()
        permissionPollGeneration += 1
        closeSetupStep("touch executor") { touchExecutor.shutdownNow() }
        closeSetupStep("tunnel executor") { tunnelExecutor.shutdownNow() }
        val service = vpnService
        closeSetupStep("VPN binding") { unbindVpn() }
        Thread(
            {
                try {
                    if (config.transport == CarPlayTransport.WIRELESS) {
                        closeBestEffort("wireless stack") { closeWirelessStack(service) }
                        closeBestEffort("Wi-Fi scan pause") { wifiScanPause?.close() }
                        wifiScanPause = null
                    } else {
                        closeBestEffort("CSM") { csm?.close() }
                        csm = null
                    }
                    closeBestEffort("USBMUX") { mux?.close() }
                    mux = null
                    if (config.transport == CarPlayTransport.WIRED) {
                        closeBestEffort("VPN/NCM") { service?.detach() }
                    }
                    closeBestEffort("MFi") { mfiSession?.close() }
                    mfiSession = null
                    wirelessRuntimeIdentification = null
                    wirelessAirPlayEndpoint = null
                    closeBestEffort("location provider") { locationProvider?.close() }
                } finally {
                    executor.shutdownNow()
                    val executorTerminated = try {
                        executor.awaitTermination(
                            if (isWiredTransport) wiredCloseTimeoutMillis else EXECUTOR_CLOSE_TIMEOUT_MILLIS,
                            TimeUnit.MILLISECONDS,
                        )
                    } catch (_: InterruptedException) {
                        Thread.currentThread().interrupt()
                        false
                    }
                    connectionDiagnostic(
                        "teardown end elapsedMs=${elapsedMillis(teardownStarted)} " +
                            "executorTerminated=$executorTerminated",
                    )
                    teardownComplete.countDown()
                }
            },
            "xcertplay-controller-teardown",
        ).apply {
            isDaemon = true
            start()
        }
    }

    /**
     * Switches what the dashboard shows to another of the iPhone's cluster contents without reconnecting;
     * a paused map stays paused and comes back with the new content. Completion reports delivery
     * or a retained paused selection; the settings UI can reconnect when delivery fails.
     */
    fun showDashboardContent(url: String, onComplete: (Boolean) -> Unit) {
        val session = activeSession
        val stream = session?.clusterStream ?: 0
        if (closed || session == null || stream <= 0) {
            onComplete(false)
            return
        }
        try {
            touchExecutor.execute {
                val sent = synchronized(clusterUiLock) {
                    if (closed || activeSession !== session || session.clusterStream != stream) {
                        return@synchronized false
                    }
                    // A cluster stream DiPlay has not paused yet starts with the map drawn.
                    val shown = clusterUiShown || clusterUiStream != session to stream
                    val delivered = session.setClusterUrl(url, send = shown)
                    val sent = delivered && !closed && activeSession === session && session.clusterStream == stream
                    // The wheel zoom follows what the dashboard shows now, so zoom mode starts over.
                    if (sent) {
                        requestedDashboardUrl = url
                        dashboardMapEpoch.incrementAndGet()
                    }
                    debugLog("Dashboard content: $url sent=$sent")
                    sent
                }
                onComplete(sent)
            }
        } catch (_: java.util.concurrent.RejectedExecutionException) {
            onComplete(false)
        }
    }

    /** A new phone inherits the last accepted selection; all command work stays off its listener. */
    private fun restoreDashboardContent(session: AirPlaySession) {
        try {
            touchExecutor.execute {
                synchronized(clusterUiLock) {
                    if (closed || activeSession !== session) return@synchronized
                    val url = requestedDashboardUrl ?: return@synchronized
                    val stream = session.clusterStream
                    val shown = clusterUiShown || clusterUiStream != session to stream
                    val restored = session.restoreClusterUrl(url, send = shown)
                    if (restored && !closed && activeSession === session && session.clusterStream == stream && stream > 0) {
                        dashboardMapEpoch.incrementAndGet()
                    }
                }
            }
        } catch (_: java.util.concurrent.RejectedExecutionException) {
            // Closing the controller also discards the pending restore.
        }
    }

    // Each new cluster stream starts with the map drawn (its initialURL); send only real changes.
    private fun applyClusterUi(requestedShown: Boolean) = synchronized(clusterUiLock) {
        val shown = requestedShown && !com.shilapi.xcertplay.airplay.ClusterPlayerSettings.enabled(appContext)
        val session = activeSession ?: return@synchronized
        val stream = session.clusterStream.takeIf { it > 0 } ?: return@synchronized
        if (clusterUiStream != session to stream) {
            clusterUiStream = session to stream
            clusterUiShown = true
            clusterUiVisibility = (session to stream) to true
        }
        if (shown == clusterUiShown && (!shown || session.clusterUrl() != null)) return@synchronized
        if (session.setClusterUiShown(shown)) {
            clusterUiShown = shown
            clusterUiVisibility = (session to stream) to shown
            dashboardMapEpoch.incrementAndGet()
            debugLog("Cluster map: ${if (shown) "showUI, the cluster shows the map" else "stopUI, the cluster hides the map"}")
        }
    }

    /** One summary line per session that became active: what route guidance the iPhone sent (#1196). */
    private fun finishRouteGuidance() {
        if (!routeGuidanceSession.compareAndSet(true, false)) return
        try {
            debugLog(routeGuidance.finish(
                com.shilapi.xcertplay.hud.BydOutputSettings.enabled(appContext),
                com.shilapi.xcertplay.hud.BydOutputSettings.navigationReceivers(appContext),
            ))
        } catch (error: RuntimeException) {
            Log.w(IphoneCarPlayConfiguration.TAG, "route guidance summary failed", error)
        }
    }

    /** Waits for USB, iAP2, MFi and VPN teardown; intended for a non-main lifecycle thread. */
    fun awaitClosed(timeoutMillis: Long): Boolean {
        require(timeoutMillis >= 0) { "timeoutMillis must not be negative" }
        return try {
            teardownComplete.await(timeoutMillis, TimeUnit.MILLISECONDS) &&
                (!isWiredTransport || executor.isTerminated)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            false
        }
    }

    // HUD (SOME/IP) and cluster (AMap broadcast) keep separate state so one failing cannot stall the other.
    private fun onRouteFrame(frame: com.shilapi.xcertplay.iap2.wire.Iap2Frame) {
        routeGuidance.accept(frame.messageId, frame.payload)
        BydNavigationOutputs.onFrame(frame)
        com.shilapi.xcertplay.glance.CarPlayGlance.onFrame(frame)
        synchronized(playbackStatus) {
            val previousPlaying = playbackStatus.playing
            playbackStatus.acceptUpdate(frame)?.let { it to (it.playing != previousPlaying) }
        }?.let { (update, playingChanged) ->
            nowPlayingListener?.invoke(update)
            if (playingChanged) playbackListener?.invoke(update.playing)
        }
    }

    enum class InitialAlbumRefreshResult { SENT, FAILED, CLOSED, INACTIVE_SESSION, CANCELLED, CHANNEL_UNAVAILABLE }

    /** Existing metadata channel and worker; the caller owns the single-send budget. */
    fun refreshInitialNowPlaying(
        stillNeeded: () -> Boolean,
        beforeSend: () -> Boolean = { true },
        onFinished: (InitialAlbumRefreshResult) -> Unit = {},
    ) {
        var result = InitialAlbumRefreshResult.CANCELLED
        run {
            try {
                if (closed) { result = InitialAlbumRefreshResult.CLOSED; return@run }
                if (activeSession == null) { result = InitialAlbumRefreshResult.INACTIVE_SESSION; return@run }
                if (!stillNeeded()) return@run
                // The RFCOMM bootstrap is not the runtime metadata channel after wireless handoff.
                val channel = if (config.transport == CarPlayTransport.WIRELESS) wirelessTunnelChannel else csm
                if (channel == null) {
                    result = InitialAlbumRefreshResult.CHANNEL_UNAVAILABLE
                    debugLog("album recovery skipped channel=unavailable")
                    return@run
                }
                if (closed) { result = InitialAlbumRefreshResult.CLOSED; return@run }
                if (!stillNeeded() || !beforeSend()) return@run
                // Claim only at the send boundary; preflight skips leave the budget intact.
                result = InitialAlbumRefreshResult.FAILED
                channel.send(com.shilapi.xcertplay.iap2.message.Iap2ControlMessages.startNowPlayingUpdates(), 250)
                result = InitialAlbumRefreshResult.SENT
                debugLog("album recovery subscription sent")
            } catch (error: Exception) {
                debugLog("album recovery subscription failed type=${error.javaClass.simpleName}")
            } finally {
                onFinished(result)
            }
        }
    }

    private fun onArtworkTransfer(transfer: com.shilapi.xcertplay.transport.Iap2ArtworkTransfer) {
        if (closed) return
        synchronized(albumReplayLock) {
            initialArtworkReplay = transfer.takeIf { it.bytes.size <= 1024 * 1024 }
        }
        debugLog("iap2 artwork transfer id=0x${transfer.id.toString(16)} bytes=${transfer.bytes.size}")
        artworkListener?.invoke(transfer.id, transfer.bytes)
    }

    private fun startMfi() {
        if (!hasRequiredUsbService()) return
        availabilityPollGeneration.incrementAndGet()
        phase = Phase.MFI
        onStatus(CarPlayStatus.DiscoveringMfi)
        val offlineDirectory = java.io.File(appContext.noBackupFilesDir, LocalMfiAuthenticationClient.DIRECTORY)
        when (config.mfiTarget) {
            MfiTarget.LOCAL -> openLocalMfi(offlineDirectory)
            MfiTarget.USB_CH341 -> {
                debugLog("mfi discovery backend=CH341 devices=${config.ch341Devices}")
                val host = ch341Host ?: Ch341UsbHost(
                    appContext,
                    requireUsbManager(),
                    Ch341DeviceMatcher(config.ch341Devices),
                ).also {
                    ch341Host = it
                    ch341PermissionCloseable = it.registerPermissionReceiver(::onCh341Permission)
                }
                checkCh341Mfi(host)
            }
            MfiTarget.I2C -> {
                debugLog("mfi discovery backend=Linux I2C path=${config.linuxI2cPath}")
                openLinuxMfi()
            }
            MfiTarget.REMOTE -> {
                debugLog("mfi discovery backend=Remote server=${config.remoteMfiServer.orEmpty()}")
                openRemoteMfi()
            }
        }
    }

    private fun openLocalMfi(directory: java.io.File) {
        debugLog("mfi discovery backend=LocalOffline remoteFallback=disabled")
        executor.execute {
            try {
                val signatures = AtomicInteger(0)
                val client = LocalMfiAuthenticationClient.load(directory) { size ->
                    debugLog("mfi local signature count=${signatures.incrementAndGet()} digestBytes=$size")
                }
                if (closed || phase != Phase.MFI) return@execute
                mfiSession = MfiSession(client, null)
                debugLog("mfi local offline ready protocolMajor=${client.protocolMajor()} certificateBytes=${client.readCertificate().size}")
                onStatus(CarPlayStatus.MfiReady)
                startPhone()
            } catch (error: Throwable) {
                // A broken local identity must fail closed rather than silently use the helper.
                fail(error)
            }
        }
    }

    private fun openRemoteMfi() {
        executor.execute {
            try {
                val client = RemoteMfiAuthenticationClient(
                    serverAddress = checkNotNull(config.remoteMfiServer),
                    token = config.remoteMfiToken,
                )
                client.reset()
                val protocolMajor = client.protocolMajor()
                if (closed || phase != Phase.MFI) return@execute
                mfiSession = MfiSession(client, null)
                debugLog(
                    "mfi remote service ready server=${config.remoteMfiServer} " +
                        "protocolMajor=$protocolMajor",
                )
                onStatus(CarPlayStatus.MfiReady)
                startPhone()
            } catch (error: Throwable) {
                fail(error)
            }
        }
    }

    private fun checkCh341Mfi(host: Ch341UsbHost) {
        if (closed || phase != Phase.MFI) return
        val device = host.discover().firstOrNull()
        if (device == null) {
            reportCh341Missing(host)
            waitForMfi()
        } else {
            debugLog("mfi CH341 listed ${Ch341UsbHost.describe(device)}")
            availabilityPollGeneration.incrementAndGet()
            requestCh341Permission(device)
        }
    }

    // "MFi coprocessor not present" said only that no configured CH341 was listed. What Android does list shows
    // whether the adapter left the bus or came back under another identity after a session (#792). Each poll
    // reports only a change.
    private fun reportCh341Missing(host: Ch341UsbHost) {
        val listed = runCatching { host.listedDevices().joinToString(", ") }.getOrElse { "unavailable" }
        if (listed == lastCh341Listing) return
        lastCh341Listing = listed
        debugLog("mfi CH341 not listed by Android; USB devices=[$listed]")
    }

    private fun openLinuxMfi() {
        executor.execute {
            try {
                val transport = LinuxI2cTransport.open(config.linuxI2cPath!!)
                try {
                    mfiSession = MfiSession(MfiRuntime.scan(transport), transport)
                    debugLog("mfi Linux I2C coprocessor ready path=${config.linuxI2cPath}")
                    onStatus(CarPlayStatus.MfiReady)
                    startPhone()
                } catch (error: Throwable) {
                    transport.close()
                    throw error
                }
            } catch (error: MfiCoprocessorNotFoundException) {
                debugLog("mfi Linux discovery failed: ${error.message}")
                waitForMfi()
            } catch (error: Throwable) {
                fail(error)
            }
        }
    }

    private fun requestCh341Permission(device: UsbDevice) {
        try {
            when (val request = ch341Host!!.requestPermission(device)) {
                is Ch341UsbHost.PermissionRequest.AlreadyGranted -> {
                    permissionGrant.set(false)
                    onCh341Permission(Ch341UsbHost.PermissionResult.Granted(request.device))
                }
                is Ch341UsbHost.PermissionRequest.Requested -> {
                    permissionGrant.set(false)
                    onStatus(CarPlayStatus.RequestingMfiPermission)
                    pollCh341Permission(device)
                }
            }
        } catch (error: Throwable) {
            fail(error)
        }
    }

    private fun onCh341Permission(result: Ch341UsbHost.PermissionResult) {
        if (closed || phase != Phase.MFI) return
        when (result) {
            is Ch341UsbHost.PermissionResult.Granted -> {
                // The system broadcast and CarUsbHandler's direct grant can both observe success.
                if (!permissionGrant.compareAndSet(false, true)) return
                permissionPollGeneration++
                openCh341(result.device)
            }
            is Ch341UsbHost.PermissionResult.Denied -> {
                permissionGrant.set(true)
                onStatus(CarPlayStatus.Failed("CH341 USB permission was denied"))
            }
        }
    }

    /** Some car systems grant USB access through CarUsbHandler without delivering a broadcast. */
    private fun pollCh341Permission(device: UsbDevice) {
        val generation = ++permissionPollGeneration
        val deadlineNanos = System.nanoTime() + PERMISSION_POLL_TIMEOUT_MILLIS * 1_000_000L
        val check = object : Runnable {
            override fun run() {
                if (closed || phase != Phase.MFI || generation != permissionPollGeneration) return
                if (requireUsbManager().hasPermission(device)) {
                    onCh341Permission(Ch341UsbHost.PermissionResult.Granted(device))
                    return
                }
                if (System.nanoTime() >= deadlineNanos) {
                    if (permissionGrant.compareAndSet(false, true)) {
                        onStatus(
                            CarPlayStatus.Failed(
                                "MFi USB permission was not granted; reconnect the CH341 to retry",
                            ),
                        )
                    }
                    return
                }
                mainHandler.postDelayed(this, PERMISSION_POLL_INTERVAL_MILLIS)
            }
        }
        mainHandler.postDelayed(check, PERMISSION_POLL_INTERVAL_MILLIS)
    }

    private fun openCh341(device: UsbDevice) {
        ch341Host!!.openAsync(device, executor) { result ->
            when (result) {
                is Ch341UsbHost.OpenResult.Connected -> {
                    val session: Ch341UsbSession = result.session
                    if (closed || phase != Phase.MFI) {
                        session.close()
                        return@openAsync
                    }
                    try {
                        val transport = Ch341I2cTransport(session)
                        config.ch341MfiResetGpio?.let { gpio ->
                            transport.pulseActiveLowReset(gpio)
                            if (!mfiResetLogged) {
                                mfiResetLogged = true
                                debugLog("mfi reset pulse gpio=D$gpio mode=low/high-z")
                            }
                        }
                        val client = MfiRuntime.scan(transport)
                        val probes = mfiCandidateAddresses
                            .associateWith { address -> probeMfiCandidate(transport, address) }
                        for ((address, probe) in probes) {
                            debugLog("mfi probe address=0x${address.toString(16)} ${probe.describe()}")
                        }
                        val selected = preferCertificateBearingAddress(client, transport, probes)
                        debugLog(
                            "mfi coprocessor address=0x${selected.address7Bit.toString(16)} " +
                                "protocolMajor=${selected.protocolMajor()}",
                        )
                        mfiSession = MfiSession(selected, session)
                        debugLog("mfi CH341 session ready")
                        onStatus(CarPlayStatus.MfiReady)
                        startPhone()
                    } catch (error: MfiCoprocessorNotFoundException) {
                        debugLog("mfi CH341 discovery failed: ${error.message}")
                        Log.w(IphoneCarPlayConfiguration.TAG, error.message ?: "MFi discovery failed")
                        session.close()
                        waitForMfi()
                    } catch (error: Throwable) {
                        session.close()
                        fail(error)
                    }
                }
                is Ch341UsbHost.OpenResult.Failed -> when (result.error) {
                    is I2cTransportException.DeviceUnavailable -> waitForMfi()
                    else -> fail(result.error)
                }
            }
        }
    }

    private val mfiCandidateAddresses = listOf(0x10, 0x11)
    private val maxMfiCertificateBytes = 1280

    private data class MfiCandidateProbe(
        val deviceVersion: Int?,
        val firmwareVersion: Int?,
        val protocolMajor: Int?,
        val accessoryCertificateLength: Int?,
        val appleCertificateLength: Int?,
        val failure: String?,
    ) {
        val hasAccessoryCertificate: Boolean
            get() = (accessoryCertificateLength ?: 0) in 1..1280

        fun describe(): String {
            if (failure != null) return failure
            return "deviceVersion=" + hex(deviceVersion) +
                " firmwareVersion=" + hex(firmwareVersion) +
                " protocolMajor=" + hex(protocolMajor) +
                " accessoryCertificateLength=" + accessoryCertificateLength +
                " appleCertificateLength=" + appleCertificateLength
        }

        private fun hex(value: Int?): String =
            if (value == null) "?" else "0x" + value.toString(16).padStart(2, '0')
    }

    private fun probeMfiCandidate(transport: I2cTransport, address7Bit: Int): MfiCandidateProbe = try {
        MfiCandidateProbe(
            deviceVersion = readMfiRegister(transport, address7Bit, 0x00, 1),
            firmwareVersion = readMfiRegister(transport, address7Bit, 0x01, 1),
            protocolMajor = readMfiRegister(transport, address7Bit, 0x02, 1),
            accessoryCertificateLength = readMfiRegister(transport, address7Bit, 0x30, 2),
            appleCertificateLength = readMfiRegister(transport, address7Bit, 0x50, 2),
            failure = null,
        )
    } catch (error: Throwable) {
        MfiCandidateProbe(
            deviceVersion = null,
            firmwareVersion = null,
            protocolMajor = null,
            accessoryCertificateLength = null,
            appleCertificateLength = null,
            failure = "failed: " + error.javaClass.simpleName + ": " + error.message,
        )
    }

    private fun readMfiRegister(
        transport: I2cTransport,
        address7Bit: Int,
        register: Int,
        length: Int,
    ): Int {
        transport.transaction(address7Bit, byteArrayOf(register.toByte()), 0)
        var value = 0
        for (byte in transport.transaction(address7Bit, ByteArray(0), length)) {
            value = (value shl 8) or (byte.toInt() and 0xff)
        }
        return value
    }

    private fun preferCertificateBearingAddress(
        client: MfiAuthenticationClient,
        transport: I2cTransport,
        probes: Map<Int, MfiCandidateProbe>,
    ): MfiAuthenticationClient {
        if (probes[client.address7Bit]?.hasAccessoryCertificate == true) return client
        val alternative = probes.entries.firstOrNull { (address, probe) ->
            address != client.address7Bit && probe.hasAccessoryCertificate
        } ?: return client
        debugLog(
            "mfi address override: 0x" + client.address7Bit.toString(16) +
                " has no accessory certificate; using 0x" + alternative.key.toString(16),
        )
        return MfiAuthenticationClient(transport, alternative.key)
    }

    private fun waitForMfi() {
        if (closed || phase != Phase.MFI) return
        onStatus(CarPlayStatus.WaitingForMfi)
        scheduleAvailabilityPoll(Phase.MFI) {
            when (config.mfiTarget) {
                MfiTarget.USB_CH341 -> ch341Host?.let(::checkCh341Mfi)
                MfiTarget.I2C -> openLinuxMfi()
                MfiTarget.REMOTE, MfiTarget.LOCAL -> Unit
            }
        }
    }

    private fun startPhone() {
        if (config.locationReportingEnabled) {
            val started = try {
                locationProvider?.start() == true
            } catch (error: Throwable) {
                Log.w(
                    IphoneCarPlayConfiguration.TAG,
                    "Could not prewarm the Android location provider",
                    error,
                )
                false
            }
            debugLog("location provider prewarmed=$started")
        }
        if (config.transport == CarPlayTransport.WIRELESS) {
            startWireless()
        } else {
            startIphone()
        }
    }

    private fun startWireless(expectedGeneration: Int? = null) {
        val generation = synchronized(wirelessResourceLock) {
            if (closed || expectedGeneration != null && expectedGeneration != wirelessGeneration.get()) return
            wirelessFailureReported.set(false)
            diagnosticRun.incrementAndGet()
            availabilityPollGeneration.incrementAndGet()
            phase = Phase.WIRELESS
            wirelessHandoffRequested.set(false)
            wirelessTunnelReady.set(false)
            wirelessActiveReported.set(false)
            wirelessHandoffFellBack.set(false)
            val next = wirelessGeneration.incrementAndGet()
            onStatus(CarPlayStatus.StartingHotspot, next)
            next
        }
        executor.execute { runWireless(generation) }
    }

    private fun restartWireless() {
        val generation = synchronized(wirelessResourceLock) {
            firstTcpWatchdog?.terminate()
            wirelessGeneration.incrementAndGet()
        }
        Thread(
            {
                closeWirelessStack(generation = generation)
                startWireless(generation)
            },
            "xcertplay-wireless-restart",
        ).apply {
            isDaemon = true
            start()
        }
    }

    private fun runWireless(generation: Int) {
        try {
            debugLog("wireless bring-up generation=$generation starting")
            closeWirelessStack(generation = generation)
            if (
                closed ||
                phase != Phase.WIRELESS ||
                generation != wirelessGeneration.get()
            ) {
                return
            }

            val listenerIdentity = AirPlayListenerIdentity(generation)
            val watchdog = FirstTcpWatchdog(
                listener = listenerIdentity,
                schedule = { delay, action ->
                    val future = startupTimer.schedule({ action() }, delay, TimeUnit.MILLISECONDS)
                    val cancel: () -> Unit = { future.cancel(false); Unit }
                    cancel
                },
                onTimeout = {
                    if (!closed && generation == wirelessGeneration.get()) {
                        chooseWirelessAddressFamily(generation)
                        fail(WirelessStartupException(WirelessStartupFailure.FIRST_TCP_TIMEOUT,
                            "No AirPlay TCP after CarPlay StartSession"), generation)
                        Thread({ closeWirelessStack(generation = generation) }, "diplay-startup-cleanup")
                            .apply { isDaemon = true; start() }
                    }
                },
                log = { debugLog("wireless startup generation=$generation listener=${listenerIdentity.id} $it") },
            )
            firstTcpWatchdog = watchdog
            val mfi = mfiSession?.client
                ?: throw IOException("MFi coprocessor client is unavailable")
            // Settings → Connection → "Turn on Bluetooth automatically" (#918), off by default.
            if (appContext.getSharedPreferences("xcertplay_airplay", Context.MODE_PRIVATE)
                    .getBoolean("bluetooth_auto_on", false)) {
                BydBluetoothSuspend.turnOnIfOff(appContext, log = { debugLog(it) }) { !isStaleWirelessRun(generation) }
                if (isStaleWirelessRun(generation)) return
            }
            // Wireless CarPlay begins over Bluetooth: a radio that is off is found before the Wi-Fi is changed.
            val initialAdapter = currentBluetoothAdapter()
            if (initialAdapter != null && initialAdapter.state == BluetoothAdapter.STATE_TURNING_ON) {
                awaitBluetoothEnabled(initialAdapter, timeoutMillis = 3_000L)
            }
            val activeAdapter = currentBluetoothAdapter()
            BluetoothRadioCheck.blockerForState(
                adapterPresent = activeAdapter != null,
                state = activeAdapter?.state,
                pausedByDiPlay = BydBluetoothSuspend.isSuspendedByUs(appContext),
            )?.let { throw BluetoothRadioCheck.failure(it) }
            val hotspotInfo = startWirelessHotspot(generation)
            if (isStaleWirelessRun(generation)) {
                return
            }
            pauseWifiScans(hotspotInfo.backend)
            val startedHotspot = hotspot
            wirelessConnectionProof.begin(generation) {
                if (!isStaleWirelessRun(generation)) startedHotspot?.onCarPlayConfirmed()
            }
            wirelessAirPlayHandshake.begin(generation)
            val preferredFamily = HotspotAddressPolicy.parseFamily(
                appContext.getSharedPreferences(WIRELESS_PREFS, Context.MODE_PRIVATE)
                    .getString(HOTSPOT_FAMILY_PREFERENCE_KEY, null),
            )
            val addressRecovery = HotspotAddressRecovery(
                sample = { hotspotCandidates(hotspotInfo, fallbackToSnapshot = false) },
                cancelled = { isStaleWirelessRun(generation) },
                pause = Thread::sleep,
                log = { if (!isStaleWirelessRun(generation)) debugLog(it) },
            )
            val candidates = addressRecovery.awaitCandidates(hotspotCandidates(hotspotInfo), preferredFamily)
            val hostAddress = HotspotAddressPolicy.select(candidates, preferredFamily)
                ?: hotspotInfo.hostAddress
                ?: throw IOException(
                    "Wireless hotspot did not provide a usable host address",
                )
            synchronized(wirelessResourceLock) {
                if (isStaleWirelessRun(generation)) return
                wirelessPublishedAddress = hostAddress
                wirelessAlternateAddress = HotspotAddressPolicy.alternateFamilyCandidate(candidates, hostAddress)
                wirelessAddressRecovery = addressRecovery
                wirelessHotspotInfo = hotspotInfo
            }
            if (
                hostAddress is Inet6Address &&
                (!hostAddress.isLinkLocalAddress || hostAddress.scopeId == 0)
            ) {
                throw IOException(
                    "Wireless hotspot link-local IPv6 address is not scoped",
                )
            }
            val hostAddressText = hostAddressText(hostAddress)
            val deviceIdentifier = hotspotInfo.bssid
                ?.takeUnless { it.equals(ADAPTER_ADDRESS_PLACEHOLDER, ignoreCase = true) }
                ?: airPlayConfig.deviceId
            debugLog(
                "wireless hotspot backend=${hotspotInfo.backend.label} " +
                    "iface=${hotspotInfo.interfaceName ?: "unknown"} " +
                    "family=${if (hostAddress is Inet6Address) "IPv6" else "IPv4"} " +
                    "preference=${preferredFamily ?: "default"} " +
                    "alternate=${wirelessAlternateAddress != null} " +
                    "identitySource=${if (deviceIdentifier == hotspotInfo.bssid) "interface" else "saved"} " +
                    "host=$hostAddressText " +
                    "band=${hotspotInfo.bandLabel} channel=${hotspotInfo.channel} " +
                    "frequency=${hotspotInfo.frequencyMHz?.toString() ?: "unknown"}MHz",
            )
            var startedBonjour: CarPlayBonjour? = null
            val receiveDiagnostics = WirelessReceiveDiagnostics(hotspotInfo.interfaceName)
            val diagnostics = WirelessStartupDiagnostics(
                sample = {
                    "${WirelessInterfaceDiagnostics.snapshot(hotspotInfo.interfaceName)} " +
                        "${startedHotspot?.connectionDiagnosticSnapshot() ?: "association=unknown"} " +
                        (startedBonjour?.diagnosticSnapshot() ?: "bonjour=not_started") + "\n" +
                        receiveDiagnostics.snapshot()
                },
                log = { message -> if (!isStaleWirelessRun(generation)) debugLog(message) },
            )
            wirelessDiagnostics = diagnostics
            onStatus(
                CarPlayStatus.HotspotReady(
                    ssid = hotspotInfo.ssid,
                    band = hotspotInfo.bandLabel,
                    channel = hotspotInfo.channel,
                    bssid = deviceIdentifier,
                    address = hostAddressText,
                    backend = hotspotInfo.backend.label,
                ),
            )
            onStatus(CarPlayStatus.WaitingForPairedIphone)

            val adapter = currentBluetoothAdapter()
                ?: throw BluetoothRadioCheck.failure(BluetoothRadioCheck.NO_ADAPTER)
            val bluetoothRecoveryComplete = BydBluetoothSuspend.resumeAndWait(appContext, adapter)
            if (adapter.state == BluetoothAdapter.STATE_TURNING_ON) {
                awaitBluetoothEnabled(adapter, timeoutMillis = 3_000L)
            }
            if (!adapter.isEnabled) throw IOException(BluetoothRadioCheck.RADIO_OFF)
            if (!bluetoothRecoveryComplete) throw IOException("Bluetooth recovery did not complete before the handshake")
            val device = selectWirelessBluetoothDevice(adapter)
            wirelessIphoneAddress = device.address
            val hostBluetoothMac = accessoryBluetoothMac(adapter)
            debugLog(
                "wireless selected Bluetooth target name=${device.name ?: "unknown"} " +
                    "address=${device.address} localBt=$hostBluetoothMac",
            )
            val wirelessAirPlayConfig = airPlayConfig.copy(
                deviceId = deviceIdentifier,
                btMac = hostBluetoothMac,
            )

            onStatus(CarPlayStatus.AttachingNetwork)
            val service = awaitVpnService()
                ?: throw IOException("Could not bind the CarPlay AirPlay service")
            var publishedHost: InetAddress = hostAddress
            var servedAddresses: List<InetAddress> = listOf(hostAddress)
            synchronized(wirelessResourceLock) {
                if (isStaleWirelessRun(generation)) return
                startedHotspot?.validateReady()
                when (
                    val result = service.attachWireless(
                        bindAddress = hostAddress,
                        config = wirelessAirPlayConfig,
                        identity = identity,
                        pairings = pairings,
                        mfi = mfi,
                        listener = wirelessSessionListener(generation, watchdog),
                        listenerIdentity = watchdog.listener,
                        media = media,
                        additionalBindAddresses = hotspotInfo.hostAddresses.filter { it != hostAddress },
                    )
                ) {
                    CarPlayVpnService.AttachResult.Started -> Unit
                    CarPlayVpnService.AttachResult.AlreadyStarted ->
                        throw IOException("Wireless AirPlay transport is already attached")
                    is CarPlayVpnService.AttachResult.Failed -> {
                        debugLog("wireless AirPlay listener attach failed detail=${service.lastAttachFailure}")
                        throw IOException(result.message)
                    }
                }
                // An address the kernel refused has no listener; publishing it would send the
                // iPhone to a closed port, so discovery and iAP2 follow the served family (#1356).
                servedAddresses = service.servedAddresses().ifEmpty { listOf(hostAddress) }
                publishedHost = HotspotAddressPolicy.publishedAfterBind(hostAddress, servedAddresses)
                    ?: throw IOException("Wireless AirPlay listener has no address an iPhone can reach")
                if (publishedHost != hostAddress) {
                    wirelessPublishedAddress = publishedHost
                    wirelessAlternateAddress = HotspotAddressPolicy.alternateFamilyCandidate(servedAddresses, publishedHost)
                    debugLog(
                        "wireless AirPlay published family switched " +
                            "from=${if (hostAddress is Inet6Address) "IPv6" else "IPv4"} " +
                            "to=${if (publishedHost is Inet6Address) "IPv6" else "IPv4"} reason=listener_address_unusable",
                    )
                }
            }
            val publishedHostText = hostAddressText(publishedHost)
            val listenerPort = service.boundPort() ?: wirelessAirPlayConfig.port
            val advertisedAirPlayConfig = wirelessAirPlayConfig.copy(port = listenerPort)
            debugLog(
                "wireless AirPlay listener attached bind=$publishedHostText " +
                    "families=${servedAddresses.joinToString("+") { if (it is Inet6Address) "IPv6" else "IPv4" }} " +
                    "port=$listenerPort" +
                    (if (listenerPort != airPlayConfig.port) " (preferred ${airPlayConfig.port} in use)" else ""),
            )
            if (isStaleWirelessRun(generation)) {
                return
            }

            val bonjourClient = CarPlayBonjour(
                context = appContext,
                config = advertisedAirPlayConfig,
                identity = identity,
                advertisedHost = publishedHost.hostAddress,
                // Bind discovery and its connect probe to the same AP/address family as AirPlay.
                // The car hotspot previously used system NSD, which could resolve another interface
                // or IPv6 while the listener/probe was bound to the AP's IPv4 address.
                useInterfaceMdns = true,
                onEvent = { event -> debugLog("wireless bonjour: ${event.diagnosticSummary()}") },
                additionalAddresses = servedAddresses.filter { it != publishedHost },
            )
            synchronized(wirelessResourceLock) {
                if (isStaleWirelessRun(generation)) return
                bonjour = bonjourClient
                startedHotspot?.validateReady()
                bonjourClient.start()
            }
            startedBonjour = bonjourClient
            diagnostics.start()
            debugLog("wireless Bonjour services started mode=interface iface=${hotspotInfo.interfaceName ?: "unknown"}")
            if (isStaleWirelessRun(generation)) {
                return
            }

            onStatus(CarPlayStatus.ConnectingBluetooth)
            debugLog(
                "wireless RFCOMM connecting address=${device.address} " +
                    "uuid=$IAP2_IPHONE_UUID",
            )
            val socket = synchronized(wirelessResourceLock) {
                if (isStaleWirelessRun(generation)) return
                device.createRfcommSocketToServiceRecord(UUID.fromString(IAP2_IPHONE_UUID))
                    .also { bluetoothSocket = it }
            }
            logBluetoothConnectionSnapshot(device, "before-connect")
            val bluetoothStarted = System.nanoTime()
            val bluetoothConnectMillis: Long
            try {
                connectBluetoothSocket(socket, device.address)
                bluetoothConnectMillis = elapsedMillis(bluetoothStarted)
                connectionDiagnostic("Bluetooth connect completed elapsedMs=$bluetoothConnectMillis " +
                    "socketReportedConnected=${runCatching { socket.isConnected }.getOrNull() ?: "unknown"}")
            } catch (error: Throwable) {
                connectionDiagnostic(
                    "Bluetooth connect failed elapsedMs=${elapsedMillis(bluetoothStarted)} " +
                        "failureClass=${diagnosticFailureClass(error)}",
                )
                logBluetoothConnectionSnapshot(device, "after-failure")
                throw error
            }
            debugLog("wireless RFCOMM connected address=${device.address}")
            logBluetoothConnectionSnapshot(device, "after-connect")
            if (isStaleWirelessRun(generation)) {
                return
            }
            val bluetoothAdapterKey = BluetoothAdapterProof.key(Build.BOARD, hostBluetoothMac)
            val stream = synchronized(wirelessResourceLock) {
                if (isStaleWirelessRun(generation)) return
                try {
                    BluetoothRfcommDuplexStream(socket, ::connectionDiagnostic) {
                        recordBluetoothAdapterProof(bluetoothAdapterKey)
                    }.also { bluetoothStream = it }
                } finally {
                    // The stream owns the connected socket and also closes it if stream getters
                    // fail. Do not retain a second socket owner in bootstrap teardown.
                    if (bluetoothSocket === socket) bluetoothSocket = null
                }
            }
            if (BluetoothLinkCheck.looksUnreal(bluetoothConnectMillis, 0L)) {
                InstantBluetoothLink(generation, device, stream, bluetoothConnectMillis, bluetoothAdapterKey).also {
                    instantBluetoothLink = it
                    watchForUnrealBluetooth(it)
                }
            }
            val channel = Iap2Session.openWireless(
                stream,
                traceContext = "wireless-rfcomm",
                onTrace = ::debugLog,
                onArtwork = ::onArtworkTransfer,
            )
            synchronized(wirelessResourceLock) {
                if (isStaleWirelessRun(generation)) {
                    channel.close()
                    return
                }
                csm = channel
            }
            debugLog("wireless iAP2 CSM channel opened over RFCOMM")
            if (isStaleWirelessRun(generation)) {
                return
            }
            val wirelessIdentification = Iap2WirelessIdentification(hostBluetoothMac, hotspotInfo.ssid)
            val bootstrapIdentification = config.identification.forWirelessLink(
                Iap2WirelessLinkRole.BLUETOOTH_BOOTSTRAP,
                wirelessIdentification,
            )
            val runtimeIdentification = config.identification.forWirelessLink(
                Iap2WirelessLinkRole.RUNTIME_TUNNEL,
                wirelessIdentification,
            )
            // One family per attempt unless the driver opted in to all of them; then only addresses
            // that have a listener are offered, the published one first (#1356).
            val endpointHosts = startSessionHostAddresses(
                publishedHost, servedAddresses, config.offerAllWirelessAddresses,
            )
            val endpoint = Iap2WirelessCarPlayEndpoint(
                ssid = hotspotInfo.ssid,
                passphrase = hotspotInfo.passphrase,
                channel = hotspotInfo.channel,
                security = hotspotInfo.security,
                ipAddresses = endpointHosts.map(::hostAddressText),
                airPlayPort = listenerPort,
                deviceIdentifier = deviceIdentifier,
                publicKey = identity.publicKeyHex,
                sourceVersion = airPlayConfig.sourceVersion,
                accessPointBssid = hotspotInfo.accessPointBssid,
            )
            wirelessRuntimeIdentification = runtimeIdentification
            wirelessAirPlayEndpoint = endpoint
            debugLog(
                "wireless endpoint " +
                    "${startSessionAddressSummary(endpointHosts, config.offerAllWirelessAddresses)} " +
                    "port=${endpoint.airPlayPort} channel=${endpoint.channel} security=${endpoint.security}",
            )
            media.setIapTunnelHandler(::startWirelessTunnelControl)

            onStatus(CarPlayStatus.RunningWireless)
            debugLog(
                "wireless Bluetooth iAP2 bootstrap starting " +
                    "location=false vehicleStatus=false",
            )
            startedHotspot?.validateReady()
            val result = Iap2WirelessControlClient(
                session = channel,
                mfi = Iap2MfiAuthenticationClient(mfi),
            ).run(
                identification = bootstrapIdentification,
                endpoint = endpoint,
                timeoutMillis = controlLoopTimeoutMillis(),
                keepAliveAfterDeadline = { keepBluetoothControlAlive(generation) },
                beforeStartSession = { startedHotspot?.validateReady() },
                onStartSessionSent = {
                    wirelessAirPlayHandshake.noteStartSession(generation)
                    watchdog.startSessionSent(it.sentAtNanos)
                },
                onIncoming = ::onRouteFrame,
                onProgress = { message ->
                    diagnostics.controlProgress(message)
                    debugLog(message)
                },
            )
            if (isStaleWirelessRun(generation)) {
                return
            }
            when (result.terminal) {
                Iap2WirelessControlTerminal.CHANNEL_CLOSED -> {
                    debugLog(
                        "wireless RFCOMM EOF: iap2State=${result.stage} " +
                            "wirelessCarPlayAvailable=${result.wirelessCarPlayAvailableSeen} " +
                            "transportIdentifier=${result.transportNotificationSeen} " +
                            "carPlayStartSessions=${result.carPlayStartSessionsSent} " +
                            "postTransportConfigs=${result.postTransportWiFiConfigurationsSent} " +
                            "handoffRequested=${wirelessHandoffRequested.get()} " +
                            "tunnelReady=${wirelessTunnelReady.get()} " +
                            "wirelessActive=${wirelessActiveReported.get()}",
                    )
                    if (!wirelessActiveReported.get()) {
                        val handoffInProgress = isWirelessHandoffInProgress(
                            handoffRequested = wirelessHandoffRequested.get(),
                            tunnelActive = wirelessTunnelChannel != null,
                            sessionActive = activeSession != null,
                        )
                        if (!handoffInProgress) {
                            throw IOException(
                                "Wireless CarPlay control channel closed before tunnel iAP2 ready",
                            )
                        }
                        debugLog(
                            "wireless Bluetooth bootstrap closed during handoff; " +
                                "keeping the Wi-Fi AirPlay tunnel alive",
                        )
                    }
                }
                Iap2WirelessControlTerminal.TIMED_OUT ->
                    if (!wirelessActiveReported.get()) {
                        onStatus(CarPlayStatus.ControlEnded)
                    }
            }
        } catch (error: Throwable) {
            if (isStaleWirelessRun(generation)) {
                return
            }
            // EOF throws instead of returning CHANNEL_CLOSED. After a session, a rendered
            // frame, or this generation's deviceID SETUP, keep the Wi-Fi tunnel. wirelessActiveReported
            // stays on its existing post-handoff path, and an early EOF still fails below.
            val sessionActive = activeSession != null
            val frameRendered = wirelessConnectionProof.hasRenderedFrame(generation)
            val airPlaySetupReached = wirelessAirPlayHandshake.reachedSessionSetup(generation)
            if (
                !wirelessActiveReported.get() &&
                isRfcommEofAfterAirPlaySession(
                    error,
                    sessionActive = sessionActive,
                    frameRendered = frameRendered,
                    airPlaySetupReached = airPlaySetupReached,
                )
            ) {
                if (sessionActive || frameRendered) {
                    debugLog(
                        "wireless RFCOMM ended after AirPlay session started; " +
                            "keeping the Wi-Fi AirPlay tunnel alive",
                    )
                } else {
                    debugLog(
                        "wireless RFCOMM ended after AirPlay SETUP; " +
                            "keeping the Wi-Fi AirPlay tunnel alive pending session",
                    )
                    armSetupKeepAlive(generation)
                }
                return
            }
            if (wirelessActiveReported.get() && error !is Error) {
                debugLog("wireless RFCOMM control ended after tunnel handoff: ${error.message}")
            } else {
                debugLog("wireless bring-up failed", error)
                if (error is Error) throw error
                // A link that "connected" at once and failed without a byte may never have been
                // real: say so instead of retrying into the same failure.
                val unreal = instantBluetoothLink?.takeIf { it.generation == generation }
                    ?.let { unrealBluetoothFailure(it, BluetoothLinkCheck.Trigger.FAILURE) }
                fail(unreal ?: error, generation)
                closeWirelessStack(generation = generation)
            }
        }
    }

    private fun startWirelessTunnelControl(stream: BlockingDuplexByteStream): Boolean {
        if (closed || config.transport != CarPlayTransport.WIRELESS) return false
        val identification = wirelessRuntimeIdentification ?: return false
        val endpoint = wirelessAirPlayEndpoint ?: return false
        val mfi = mfiSession?.client ?: return false
        debugLog("wireless type-130 tunnel data stream accepted")
        val channel = try {
            Iap2Session.openTunnel(
                stream,
                traceContext = "wireless-tunnel",
                onTrace = ::debugLog,
                onArtwork = ::onArtworkTransfer,
            )
        } catch (error: Throwable) {
            debugLog("Could not open the tunneled iAP2 link", error)
            return false
        }
        wirelessTunnelChannel = channel
        val generation = wirelessGeneration.get()
        debugLog(
            "wireless iAP2 runtime tunnel control starting " +
                "location=${identification.locationInformationEnabled} " +
                "vehicleStatus=${identification.vehicleStatusEnabled}",
        )
        return try {
            tunnelExecutor.execute {
                try {
                    val result = Iap2WirelessControlClient(
                        session = channel,
                        mfi = Iap2MfiAuthenticationClient(mfi),
                    ).run(
                        identification = identification,
                        endpoint = endpoint,
                        timeoutMillis = Iap2WirelessControlClient.NO_TIMEOUT_MILLIS,
                        locationProvider = locationProvider,
                        vehicleStatusProvider = vehicleStatusProvider,
                        onReady = {
                            onWirelessTunnelReady(generation)
                        },
                        onIncoming = ::onRouteFrame,
                        onProgress = { message -> debugLog("iAP tunnel $message") },
                    )
                    if (closed || generation != wirelessGeneration.get()) return@execute
                    when (result.terminal) {
                        Iap2WirelessControlTerminal.TIMED_OUT ->
                            onStatus(CarPlayStatus.ControlEnded)
                        Iap2WirelessControlTerminal.CHANNEL_CLOSED ->
                            onStatus(CarPlayStatus.Failed("Wireless iAP2 tunnel closed"))
                    }
                } catch (error: Throwable) {
                    if (!closed && generation == wirelessGeneration.get()) {
                        debugLog("tunneled iAP2 control failed", error)
                        onStatus(
                            CarPlayStatus.Failed(
                                error.message ?: error.javaClass.simpleName,
                            ),
                        )
                    }
                } finally {
                    if (wirelessTunnelChannel === channel) wirelessTunnelChannel = null
                }
            }
            true
        } catch (error: Throwable) {
            if (wirelessTunnelChannel === channel) wirelessTunnelChannel = null
            closeBestEffort("tunneled iAP2 link") { channel.close() }
            debugLog("iAP2 tunnel executor rejected the link", error)
            false
        }
    }

    private fun wirelessSessionListener(generation: Int, watchdog: FirstTcpWatchdog): AirPlaySessionListener =
        object : AirPlaySessionListener by sessionListener {
            private var reportedFrameSession: AirPlaySession? = null
            /** One attempt gives one verdict on its address family, however many connections the iPhone opens in it. */
            private val addressFamilyJudged = AtomicBoolean(false)
            @Volatile private var eventConnectionMissing = false

            override fun onTcpAccepted(event: AirPlayTcpAccepted) {
                if (isStaleWirelessRun(generation)) return
                if (watchdog.accepted(event)) {
                    wirelessAirPlayHandshake.noteTcpAccepted(generation)
                    wirelessDiagnostics?.connectionAccepted()
                }
            }

            override fun onDeviceInfo(session: AirPlaySession, info: AirPlayDeviceInfo) {
                if (!isStaleWirelessRun(generation) && info.deviceId.isNotEmpty()) {
                    wirelessAirPlayHandshake.noteSessionSetup(generation)
                }
                sessionListener.onDeviceInfo(session, info)
            }

            override fun onTransportError(message: String) {
                if (isStaleWirelessRun(generation)) return
                watchdog.terminate()
                failSetupKeepAliveIfWaiting(
                    generation,
                    "Wireless CarPlay AirPlay control connection failed: $message",
                )
                sessionListener.onTransportError(message)
            }

            override fun onSessionActive(session: AirPlaySession) {
                if (isStaleWirelessRun(generation) || !watchdog.sessionEstablished()) return
                addressFamilyJudged.set(true)
                cancelSetupKeepAlive()
                wirelessDiagnostics?.let {
                    it.sessionActive()
                    it.close()
                }
                wirelessConnectionProof.activate(generation, session)
                observeWirelessScreen(generation, session)
                // Keep wirelessActiveReported false until maybeCompleteWirelessHandoff() closes
                // the Bluetooth bootstrap after the tunneled iAP2 channel is ready.
                sessionListener.onSessionActive(session)
                rememberWirelessAddressFamily(session, eventConnectionMissing)
            }

            // Not part of onSessionEnded, which also runs while CarPlayVpnService closes its sessions under its own
            // lock. Choosing the family takes wirelessResourceLock, which this controller holds when it calls the service.
            override fun onEventConnectionMissing(session: AirPlaySession) {
                if (isStaleWirelessRun(generation) || !wirelessAirPlayHandshake.reachedSessionSetup(generation)) return
                val connectedOver = HotspotAddressPolicy.familyOf(session.remoteAddress ?: return)
                if (!addressFamilyJudged.compareAndSet(false, true)) return
                eventConnectionMissing = true
                chooseWirelessAddressFamily(generation, connectedOver)
            }

            override fun onSessionEnded(session: AirPlaySession) {
                if (isStaleWirelessRun(generation)) return
                val wasActive = activeSession === session
                wirelessConnectionProof.end(generation, session)
                sessionListener.onSessionEnded(session)
                if (!wasActive) {
                    failSetupKeepAliveIfWaiting(
                        generation,
                        "Wireless CarPlay AirPlay control connection closed before the session",
                    )
                }
            }

            override fun onVideoFrameRendered(session: AirPlaySession) {
                if (isStaleWirelessRun(generation) || activeSession !== session) return
                if (!watchdog.sessionEstablished()) return
                wirelessConnectionProof.rendered(generation, session)
                val firstFrame = synchronized(this) {
                    if (reportedFrameSession === session) false else {
                        reportedFrameSession = session
                        true
                    }
                }
                if (firstFrame) uiListener?.onVideoFrameRendered(session)
            }

            override fun onDebugLog(message: String) {
                if (isStaleWirelessRun(generation)) return
                sessionListener.onDebugLog(message)
            }

            // Passed on explicitly: without these the car's video player never opened over Wi-Fi.
            override fun allowsLargeVideoResources(session: AirPlaySession): Boolean =
                !isStaleWirelessRun(generation) && sessionListener.allowsLargeVideoResources(session)

            override fun onVideoResourceRejected(session: AirPlaySession, streamId: Long, reason: String, bodyBytes: Int) {
                if (!isStaleWirelessRun(generation)) sessionListener.onVideoResourceRejected(session, streamId, reason, bodyBytes)
            }

            override fun onRemoteControlMessage(session: AirPlaySession, streamId: Long, message: Map<String, Any?>) =
                sessionListener.onRemoteControlMessage(session, streamId, message)

            override fun onRemoteControlStreamEnded(session: AirPlaySession, streamId: Long) =
                sessionListener.onRemoteControlStreamEnded(session, streamId)

            override fun onVideoPlaybackUiRequested(session: AirPlaySession) =
                sessionListener.onVideoPlaybackUiRequested(session)
        }

    private fun onWirelessTunnelReady(generation: Int) {
        synchronized(wirelessResourceLock) {
            if (closed || phase != Phase.WIRELESS || generation != wirelessGeneration.get() ||
                wirelessFailureReported.get()) return
            wirelessTunnelReady.set(true)
        }
        wirelessConnectionProof.authenticated(generation)
        debugLog("wireless iAP2 tunnel ready; handoffRequested=${wirelessHandoffRequested.get()}")
        maybeCompleteWirelessHandoff()
    }

    /** One owner releases Bluetooth, including when a rendered-video fallback gains a tunnel later. */
    private fun maybeCompleteWirelessHandoff() {
        val generation = synchronized(wirelessResourceLock) {
            if (closed || phase != Phase.WIRELESS || wirelessFailureReported.get() ||
                !wirelessHandoffRequested.get() || !wirelessTunnelReady.get()) return
            val firstHandoff = wirelessActiveReported.compareAndSet(false, true)
            val promotesFallback = wirelessHandoffFellBack.compareAndSet(true, false)
            if (!firstHandoff && !promotesFallback) return
            wirelessGeneration.get()
        }
        Thread(
            {
                synchronized(wirelessResourceLock) {
                    // A queued completion must not close a replacement generation's bootstrap.
                    if (closed || phase != Phase.WIRELESS || generation != wirelessGeneration.get() ||
                        wirelessFailureReported.get() || !wirelessTunnelReady.get()) return@Thread
                    debugLog("wireless handoff ready; closing Bluetooth bootstrap transport")
                    closeBluetoothBootstrapTransport()
                    onStatus(CarPlayStatus.WirelessActive, generation)
                }
            },
            "xcertplay-wireless-handoff",
        ).apply {
            isDaemon = true
            start()
        }
    }

    private fun keepBluetoothControlAlive(generation: Int): Boolean {
        // Asked before taking the lock: the media sink takes its own locks.
        val screen = mainScreenOutput()
        return synchronized(wirelessResourceLock) {
            !closed && phase == Phase.WIRELESS && generation == wirelessGeneration.get() &&
                !wirelessFailureReported.get() && wirelessSessionUsable(generation, screen)
        }
    }

    /** Not under [wirelessResourceLock]: the media sink takes its own locks. */
    private fun mainScreenOutput(): MainScreenOutput {
        // Count first: an attach after it shows up as attached, or as a changed count next time.
        val attachments = media.mainScreenOutputAttachments()
        return MainScreenOutput(media.hasMainScreenOutput(), attachments)
    }

    /**
     * Notes at [session]'s start whether CarPlay is on screen, so a screen attached and left again
     * before the handoff watchdog fires still counts against audio or unrendered video as proof
     * (see [wirelessSessionUsable]).
     */
    private fun observeWirelessScreen(generation: Int, session: AirPlaySession) {
        wirelessConnectionProof.observeScreen(generation, session, mainScreenOutput())
    }

    /**
     * SETUP arrived and RFCOMM already ended, but RECORD has not. [FirstTcpWatchdog] has already
     * stopped at the TCP accept, and TCP keepalive does not call [fail]. This deadline does.
     */
    private fun armSetupKeepAlive(generation: Int) {
        cancelSetupKeepAlive()
        val watch = SetupKeepAliveWatch(generation)
        watch.arm()
        setupKeepAliveWatch = watch
        val task = Runnable {
            if (setupKeepAliveWatch !== watch) return@Runnable
            val failed = watch.onDeadline(
                currentGeneration = wirelessGeneration.get(),
                sessionActive = activeSession != null,
                frameRendered = wirelessConnectionProof.hasRenderedFrame(generation),
            )
            if (!failed) return@Runnable
            debugLog(
                "wireless AirPlay SETUP did not reach a session within " +
                    "${WirelessStartupPolicy.SETUP_SESSION_WAIT_MILLIS}ms",
            )
            Thread(
                { failSetupKeepAlive(generation, "Wireless CarPlay AirPlay SETUP did not reach a session") },
                "diplay-setup-session-timeout",
            ).apply {
                isDaemon = true
                start()
            }
        }
        setupKeepAliveTask = task
        mainHandler.postDelayed(task, WirelessStartupPolicy.SETUP_SESSION_WAIT_MILLIS)
    }

    private fun cancelSetupKeepAlive() {
        setupKeepAliveTask?.let { mainHandler.removeCallbacks(it) }
        setupKeepAliveTask = null
        setupKeepAliveWatch?.cancel()
        setupKeepAliveWatch = null
    }

    private fun failSetupKeepAliveIfWaiting(generation: Int, message: String) {
        val watch = setupKeepAliveWatch ?: return
        if (setupKeepAliveWatch !== watch) return
        if (!watch.onControlLost(wirelessGeneration.get(), activeSession != null)) return
        cancelSetupKeepAlive()
        failSetupKeepAlive(generation, message)
    }

    private fun failSetupKeepAlive(generation: Int, message: String) {
        if (closed || phase != Phase.WIRELESS || generation != wirelessGeneration.get()) return
        if (activeSession != null || wirelessConnectionProof.hasRenderedFrame(generation)) return
        fail(IOException(message), generation)
        closeWirelessStack(generation = generation)
    }

    private fun armWirelessHandoffWatchdog(generation: Int) {
        mainHandler.postDelayed(
            {
                if (
                    closed ||
                    phase != Phase.WIRELESS ||
                    generation != wirelessGeneration.get() ||
                    !wirelessHandoffRequested.get() ||
                    wirelessActiveReported.get()
                ) {
                    return@postDelayed
                }
                debugLog("wireless handoff timed out waiting for tunnel iAP2 readiness")
                Thread(
                    { handleWirelessHandoffTimeout(generation) },
                    "xcertplay-wireless-handoff-timeout",
                ).apply {
                    isDaemon = true
                    start()
                }
            },
            WIRELESS_HANDOFF_TIMEOUT_MILLIS,
        )
    }

    private fun handleWirelessHandoffTimeout(generation: Int) {
        // Asked before taking the lock: the media sink takes its own locks.
        val screen = mainScreenOutput()
        synchronized(wirelessResourceLock) {
            if (closed || phase != Phase.WIRELESS || generation != wirelessGeneration.get() || wirelessFailureReported.get() ||
                !wirelessHandoffRequested.get() || wirelessActiveReported.get() || wirelessTunnelReady.get()) {
                return
            }
            // Session establishment alone also occurs on black-screen failures. A rendered frame
            // proves that projection is usable when the optional tunneled control is absent; while
            // CarPlay has been hidden all session no frame can render, and audio or main-screen
            // video from the iPhone proves it (#1215).
            val session = activeSession
            if (wirelessSessionUsable(generation, screen)) {
                if (!wirelessActiveReported.compareAndSet(false, true)) return
                wirelessHandoffFellBack.set(true)
                val proof = when {
                    wirelessConnectionProof.hasRenderedFrame(generation) -> "rendered video"
                    session?.hasReceivedMainVideo == true && !session.hasReceivedAudio ->
                        "iPhone video while CarPlay is hidden"
                    else -> "iPhone audio while CarPlay is hidden"
                }
                // The Bluetooth link is the only iAP2 channel here. Closing it would stop NowPlaying,
                // route guidance and call updates for the rest of the session, so keep it until the
                // tunnel really takes over (see maybeCompleteWirelessHandoff).
                debugLog("wireless handoff fallback after $proof; tunnel iAP2 unavailable; " +
                    "preserving AirPlay and keeping the Bluetooth bootstrap for iAP2 control")
                onStatus(CarPlayStatus.WirelessActiveFallback, generation)
            } else {
                debugLog(
                    "wireless handoff found no working session: session=${session != null} " +
                        "renderedFrame=${wirelessConnectionProof.hasRenderedFrame(generation)} " +
                        "audio=${session?.hasReceivedAudio == true} video=${session?.hasReceivedMainVideo == true} " +
                        "screenAttached=${screen.attached} " +
                        "screenAttachedDuringSession=${wirelessConnectionProof.screenShown(generation)}",
                )
                closeWirelessStack(generation = generation)
                fail(IOException("Wireless CarPlay handoff timed out waiting for tunnel iAP2"), generation)
            }
        }
    }

    /** See [WirelessConnectionProof.isUsable]. Call with [wirelessResourceLock] held. */
    private fun wirelessSessionUsable(generation: Int, screen: MainScreenOutput): Boolean {
        val session = activeSession ?: return false
        return wirelessConnectionProof.isUsable(
            generation, session, session.hasReceivedAudio, session.hasReceivedMainVideo, screen,
        )
    }


    /** The user's grace period before Bluetooth is suspended: 5–30 s, 10 s by default. */
    private fun btSuspendDelayMs(prefs: android.content.SharedPreferences): Long =
        when (prefs.getInt("bt_suspend_delay_seconds", 10)) {
            5 -> 5_000L
            15 -> 15_000L
            30 -> 30_000L
            else -> 10_000L
        }

    private fun closeBluetoothBootstrapTransport() {
        val activeCsm = csm
        csm = null
        if (activeCsm != null) closeBestEffort("wireless CSM") { activeCsm.close() }

        val activeStream = bluetoothStream
        bluetoothStream = null
        if (activeStream != null) closeBestEffort("wireless RFCOMM stream") { activeStream.close() }

        val activeSocket = bluetoothSocket
        bluetoothSocket = null
        if (activeSocket != null) closeBestEffort("wireless Bluetooth socket") { activeSocket.close() }
    }

    private fun startIphone() {
        diagnosticRun.incrementAndGet()
        availabilityPollGeneration.incrementAndGet()
        permissionPollGeneration++
        usbAdbGrantAttempts.clear()
        pendingUsbAdbGrants.clear()
        phase = Phase.IPHONE
        reenumerationAttempts = 0
        iphoneWaitStartedAt = null
        onStatus(CarPlayStatus.DiscoveringIphone)
        checkIphoneAvailability()
    }

    private fun checkIphoneAvailability() {
        if (closed || phase != Phase.IPHONE) return
        val device = iphoneHost.discover().firstOrNull()
        if (device == null) {
            reportIphoneMissing()
            val now = SystemClock.elapsedRealtime()
            val waitStarted = iphoneWaitStartedAt ?: now.also { iphoneWaitStartedAt = it }
            onStatus(
                if (now - waitStarted < IPHONE_NOT_LISTED_AFTER_MILLIS) CarPlayStatus.WaitingForIphone
                else CarPlayStatus.IphoneNotListed(iphoneHost.listsNonHubDevice()),
            )
            scheduleAvailabilityPoll(Phase.IPHONE, ::checkIphoneAvailability)
        } else {
            lastIphoneListing = null
            debugLog(
                "wired iPhone discovered vid=0x${device.vendorId.toString(16)} " +
                    "pid=0x${device.productId.toString(16)}",
            )
            availabilityPollGeneration.incrementAndGet()
            requestIphonePermission(device)
        }
    }

    // "iPhone USB device not present" said only that no Apple device was listed. What Android does list shows
    // whether it sees anything on the head unit's port, a USB stick for example, or nothing at all (#763).
    // Each poll reports only a change.
    private fun reportIphoneMissing() {
        val listed = runCatching { iphoneHost.listedDevices().joinToString(", ") }.getOrElse { "unavailable" }
        if (listed == lastIphoneListing) return
        lastIphoneListing = listed
        debugLog("wired iPhone not listed by Android; USB devices=[$listed]")
    }

    private fun requestIphonePermission(device: UsbDevice) {
        mainHandler.post { doRequestIphonePermission(device) }
    }

    private fun doRequestIphonePermission(device: UsbDevice, allowAdbFallback: Boolean = true) {
        if (closed) return
        if (usbAdbGrantKey(device) in pendingUsbAdbGrants) return
        try {
            when (val request = iphoneHost.requestPermission(device, allowAdbFallback)) {
                is IphoneUsbHost.PermissionRequest.AlreadyGranted -> {
                    debugLog("wired iPhone USB permission already granted")
                    permissionGrant.set(false)
                    onIphonePermission(IphoneUsbHost.PermissionResult.Granted(request.device))
                }
                is IphoneUsbHost.PermissionRequest.Requested -> {
                    debugLog(
                        "wired iPhone USB permission requested " +
                            "afterMissingUiAdbFailure=${request.afterMissingUiAdbFailure}",
                    )
                    permissionGrant.set(false)
                    onStatus(CarPlayStatus.RequestingIphonePermission)
                    pollIphonePermission(device, request.afterMissingUiAdbFailure)
                }
                is IphoneUsbHost.PermissionRequest.AdbRequired -> {
                    debugLog("wired iPhone USB permission route=ADB; system permission UI unavailable")
                    permissionGrant.set(false)
                    permissionPollGeneration++
                    onStatus(CarPlayStatus.RequestingIphonePermission)
                    attemptIphoneUsbAdbGrant(request.device)
                }
            }
        } catch (error: Throwable) {
            fail(error)
        }
    }

    private fun usbAdbGrantKey(device: UsbDevice): String =
        "$phase:$reenumerationAttempts:${device.deviceName}:${device.deviceId}"

    private fun attemptIphoneUsbAdbGrant(device: UsbDevice) {
        val key = usbAdbGrantKey(device)
        if (!usbAdbGrantAttempts.add(key)) {
            doRequestIphonePermission(device, allowAdbFallback = false)
            return
        }
        pendingUsbAdbGrants.add(key)
        val grantPhase = phase
        val grantGeneration = permissionPollGeneration
        connectionDiagnostic(
            "USB permission ADB grant starting phase=$phase reenumerationAttempts=$reenumerationAttempts",
        )
        executor.execute {
            val result = runCatching { IphoneUsbAdbGrant.grant(appContext, device) }
                .getOrElse { IphoneUsbAdbGrant.Result(IphoneUsbAdbGrant.Code.ERROR) }
            connectionDiagnostic(
                "USB permission ADB grant result=${result.code} attached=${result.attached} " +
                    "granted=${result.granted}",
            )
            mainHandler.post {
                if (closed || phase != grantPhase || permissionPollGeneration != grantGeneration) return@post
                // A stale grant must not clear the same key owned by a newer reconnect generation.
                pendingUsbAdbGrants.remove(key)
                if (requireUsbManager().hasPermission(device)) {
                    onIphonePermission(IphoneUsbHost.PermissionResult.Granted(device))
                } else {
                    doRequestIphonePermission(device, allowAdbFallback = false)
                }
            }
        }
    }

    private fun onIphonePermission(result: IphoneUsbHost.PermissionResult) {
        when (result) {
            is IphoneUsbHost.PermissionResult.Granted -> {
                // The system broadcast and the polling fallback can both observe the grant.
                if (!permissionGrant.compareAndSet(false, true)) return
                debugLog("wired iPhone USB permission granted")
                permissionPollGeneration++
                when (phase) {
                    Phase.REENUMERATION, Phase.IPHONE -> {
                        val configuration = IphoneCarPlayConfiguration.find(result.device)
                        val carPlayMode = configuration?.let(IphoneCarPlayConfiguration::isCarPlayMode) == true
                        val sessionAlreadyStarted = WiredSessionMemory.startedOn(result.device.deviceName)
                        val action = WiredConfigurationAction.choose(
                            found = configuration != null,
                            carPlayMode = carPlayMode,
                            transitionsTried = reenumerationAttempts,
                            maximumTransitions = MAXIMUM_REENUMERATION_ATTEMPTS,
                            sessionAlreadyStarted = sessionAlreadyStarted,
                        )
                        connectionDiagnostic(
                            "USB configuration ready=${configuration != null} " +
                                "configurationId=${configuration?.id ?: "none"} " +
                                "reenumerationAttempts=$reenumerationAttempts " +
                                (if (sessionAlreadyStarted && carPlayMode) "previousSessionOnThisEnumeration=true " else "") +
                                "action=${action.diagnostic}",
                        )
                        when (action) {
                            WiredConfigurationAction.USE,
                            WiredConfigurationAction.USE_WITHOUT_APPLE_ETHERNET -> openDataPaths(result.device)
                            WiredConfigurationAction.REQUEST_TRANSITION -> beginReenumeration(
                                result.device,
                                WiredConfigurationAction.fallbackAfterRejection(
                                    configuration != null, carPlayMode, sessionAlreadyStarted),
                            )
                            WiredConfigurationAction.REJECT -> fail(
                                IphoneUsbException.Protocol(
                                    "iPhone did not expose a complete CarPlay USB configuration",
                                ),
                            )
                        }
                    }
                    else -> Unit
                }
            }
            is IphoneUsbHost.PermissionResult.Denied -> {
                permissionGrant.set(true)
                onStatus(CarPlayStatus.Failed("iPhone USB permission was denied"))
            }
        }
    }

    /** Some Android builds grant the dialog without delivering the permission broadcast. */
    private fun pollIphonePermission(device: UsbDevice, afterMissingUiAdbFailure: Boolean = false) {
        val generation = ++permissionPollGeneration
        // A custom OEM permission page may still be visible even when the standard AOSP component
        // is absent. Preserve the full user-response window after the ADB fallback fails.
        val deadlineNanos = System.nanoTime() + PERMISSION_POLL_TIMEOUT_MILLIS * 1_000_000L
        val check = object : Runnable {
            override fun run() {
                if (closed || generation != permissionPollGeneration) return
                if (requireUsbManager().hasPermission(device)) {
                    onIphonePermission(IphoneUsbHost.PermissionResult.Granted(device))
                    return
                }
                if (System.nanoTime() >= deadlineNanos) {
                    if (permissionGrant.compareAndSet(false, true)) {
                        onStatus(
                            CarPlayStatus.Failed(
                                if (afterMissingUiAdbFailure) {
                                    "The head unit's standard USB authorization page is unavailable, and neither " +
                                        "approved ADB nor its system permission request granted iPhone access"
                                } else {
                                    "iPhone USB permission was not granted; tap Reconnect iPhone to retry"
                                },
                            ),
                        )
                    }
                    return
                }
                mainHandler.postDelayed(this, PERMISSION_POLL_INTERVAL_MILLIS)
            }
        }
        mainHandler.postDelayed(check, PERMISSION_POLL_INTERVAL_MILLIS)
    }

    /** [fallbackAfterRejection]: the iPhone already offers USBMUX and NCM, so try that if it refuses. */
    private fun beginReenumeration(device: UsbDevice, fallbackAfterRejection: Boolean = false) {
        phase = Phase.REENUMERATION
        reenumerationAttempts += 1
        connectionDiagnostic("USB transition requested count=$reenumerationAttempts")
        onStatus(CarPlayStatus.SelectingConfiguration)
        iphoneHost.requestCarPlayReenumerationAsync(device, executor) { transition ->
            when (transition) {
                IphoneUsbHost.TransitionResult.ReenumerationRequested -> {
                    onStatus(CarPlayStatus.WaitingForReenumeration)
                    mainHandler.post { watchReenumeration(device) }
                }
                is IphoneUsbHost.TransitionResult.Failed -> if (fallbackAfterRejection) {
                    connectionDiagnostic(
                        "USB transition rejected; using the configuration the iPhone offers " +
                            "error=${transition.error.message}",
                    )
                    mainHandler.post {
                        if (!closed && phase == Phase.REENUMERATION) openDataPaths(device)
                    }
                } else {
                    fail(transition.error)
                }
            }
        }
    }

    /**
     * Only a USB attach ended the wait for the iPhone to come back in CarPlay mode, and an iPhone that ignores
     * the request never attaches again: after Save and reconnect an iPhone still in the mode of the ended
     * session left wired CarPlay waiting for minutes (#335). Without an attach the iPhone is looked at again,
     * which uses the mode it already offers, as before the request.
     */
    private fun watchReenumeration(device: UsbDevice) = lookForReenumeratedIphone(device, REENUMERATION_WAIT_MILLIS)

    /**
     * Some head units never broadcast the attach of the iPhone back in CarPlay mode, which left wired CarPlay
     * on "Getting CarPlay ready" for 20 minutes (#1220). An iPhone listed under a new name is taken up as if
     * its attach had arrived, and one still off the bus is looked for again until it returns or attaches.
     */
    private fun lookForReenumeratedIphone(device: UsbDevice, delayMillis: Long) {
        val attempt = reenumerationAttempts
        val generation = availabilityPollGeneration.get()
        mainHandler.postDelayed({
            if (closed || phase != Phase.REENUMERATION || attempt != reenumerationAttempts ||
                generation != availabilityPollGeneration.get()) return@postDelayed
            val iphones = iphoneHost.discover()
            val listed = iphones.firstOrNull { it.deviceName == device.deviceName }
            val returned = iphones.firstOrNull()
            when {
                listed != null -> {
                    connectionDiagnostic(
                        "USB transition unanswered after ${REENUMERATION_WAIT_MILLIS}ms count=$attempt; checking the iPhone again",
                    )
                    requestIphonePermission(listed)
                }
                returned != null -> {
                    connectionDiagnostic(
                        "USB transition: the iPhone is back as ${returned.deviceName} without an attach count=$attempt",
                    )
                    onIphoneAttached(returned)
                }
                else -> {
                    if (delayMillis == REENUMERATION_WAIT_MILLIS) {
                        connectionDiagnostic(
                            "USB transition: no iPhone listed after ${REENUMERATION_WAIT_MILLIS}ms count=$attempt; still looking",
                        )
                    }
                    lookForReenumeratedIphone(device, DEVICE_AVAILABILITY_POLL_INTERVAL_MILLIS)
                }
            }
        }, delayMillis)
    }

    private fun onIphoneAttached(device: UsbDevice) {
        val waiting = phase == Phase.REENUMERATION || phase == Phase.IPHONE
        connectionDiagnostic(
            ConnectionDiagnosticLines.usbIphone(
                attached = true,
                deviceId = device.deviceId,
                attaches = usbIphoneAttaches.incrementAndGet(),
                detaches = usbIphoneDetaches.get(),
                permissionRequested = waiting,
            ),
        )
        if (waiting) {
            availabilityPollGeneration.incrementAndGet()
            requestIphonePermission(device)
        }
    }

    /** Evidence only: a detach changes nothing here, the session's own I/O notices the lost cable. */
    private fun onIphoneDetached(device: UsbDevice) {
        connectionDiagnostic(
            ConnectionDiagnosticLines.usbIphone(
                attached = false,
                deviceId = device.deviceId,
                attaches = usbIphoneAttaches.get(),
                detaches = usbIphoneDetaches.incrementAndGet(),
            ),
        )
    }

    private fun scheduleAvailabilityPoll(phase: Phase, check: () -> Unit) {
        val generation = availabilityPollGeneration.get()
        mainHandler.postDelayed(
            {
                if (
                    !closed &&
                    this.phase == phase &&
                    generation == availabilityPollGeneration.get()
                ) {
                    check()
                }
            },
            DEVICE_AVAILABILITY_POLL_INTERVAL_MILLIS,
        )
    }

    private fun openDataPaths(device: UsbDevice) {
        phase = Phase.DATAPATHS
        wiredDeviceName = device.deviceName
        debugLog("wired opening iPhone USB data paths")
        onStatus(CarPlayStatus.SelectingConfiguration)
        onStatus(CarPlayStatus.OpeningDataPaths)
        iphoneHost.openIap2UsbSessionAsync(device, executor) { result ->
            when (result) {
                is IphoneUsbHost.Iap2SessionResult.Connected -> {
                    try {
                        val ncm = openNcm(device)
                        runStack(result.session, ncm)
                    } catch (error: Throwable) {
                        result.session.close()
                        fail(error)
                    }
                }
                is IphoneUsbHost.Iap2SessionResult.Failed -> fail(result.error)
            }
        }
    }

    private fun openNcm(device: UsbDevice): NcmUsbBridge {
        val configuration = IphoneCarPlayConfiguration.find(device)
            ?: throw IphoneUsbException.Protocol(
                "iPhone exposes no CarPlay configuration for NCM",
            )
        val function = NcmFunctionDiscovery.find(configuration)
            ?: throw IphoneUsbException.Protocol("iPhone configuration does not expose an NCM function")
        debugLog(
            "ncm config=${configuration.id} control=${function.control.id}/${function.control.alternateSetting}" +
                " data=${function.data.id}/${function.data.alternateSetting}" +
                " status=${function.statusIn?.address?.let { "0x${it.toString(16)}" } ?: "none"}" +
                " in=0x${function.bulkIn.address.toString(16)} out=0x${function.bulkOut.address.toString(16)}",
        )
        val connection = requireUsbManager().openDevice(device)
            ?: throw IphoneUsbException.DeviceUnavailable("Could not open the iPhone NCM connection")
        return NcmUsbBridge.open(connection, function, onDiagnostic = ::connectionDiagnostic)
    }

    private fun runStack(usbSession: Iap2UsbSession, ncm: NcmUsbBridge) {
        phase = Phase.CONTROL
        var ncmOwnedLocally = true
        try {
            if (closed) return
            val mux = Iap2UsbMuxHost.open(usbSession, onDiagnostic = ::connectionDiagnostic)
            this.mux = mux
            debugLog("wired USBMUX host opened")
            onStatus(CarPlayStatus.Pairing)
            val pairingClient = LockdownPairingClient(mux)
            val devicePublicKey = try {
                pairingClient.devicePublicKey(config.label, DEVICE_PUBLIC_KEY_TIMEOUT_MILLIS, isCancelled = { closed })
            } catch (error: Exception) {
                if (closed) throw error
                // Releases up to 0.2.22 never sent this lookup. If an iPhone refuses it, wired keeps working the way
                // they did, with the newest record, and only loses the per-iPhone choice.
                debugLog("wired DevicePublicKey lookup failed: ${error.javaClass.simpleName}; using the newest saved Lockdown pair record")
                null
            }
            val savedPairRecord = if (devicePublicKey != null) loadPairRecord(devicePublicKey) else loadNewestPairRecord()
            var pairRecord = savedPairRecord ?: pairNewRecord(pairingClient)
            debugLog(
                if (savedPairRecord != null) {
                    "wired using saved Lockdown pair record"
                } else {
                    "wired created a new Lockdown pair record"
                },
            )
            onStatus(CarPlayStatus.ConnectingControl)
            val carKitClient = LockdownCarKitClient(mux)
            PhoneSyslogCapture.start(
                wanted = Log.isLoggable(TRACE_LOG_TAG, Log.VERBOSE),
                open = { carKitClient.openService(pairRecord, config.label, "com.apple.syslog_relay") },
                isClosed = { closed },
                log = ::debugLog,
            )
            val carkit = try {
                carKitClient.open(pairRecord, config.label)
            } catch (error: Throwable) {
                val rejection = rejectedPairRecordError(error)
                if (savedPairRecord == null || rejection == null) throw error
                debugLog("saved Lockdown pair record rejected by Lockdown error=$rejection; clearing and pairing again")
                clearPairRecord(savedPairRecord.devicePublicKeyPem)
                pairRecord = pairNewRecord(pairingClient)
                carKitClient.open(pairRecord, config.label)
            }
            debugLog("wired com.apple.carkit.service stream opened")
            // Lab transport diagnostics: packet headers only, never certificate or challenge data.
            fun wireSummary(bytes: ByteArray): String {
                if (bytes.size < 9 || bytes[0].toInt() and 0xff != 0xff ||
                    bytes[1].toInt() and 0xff != 0x5a) return "bytes=${bytes.size}"
                fun value(index: Int) = bytes[index].toInt() and 0xff
                return "bytes=${bytes.size} length=${(value(2) shl 8) or value(3)} " +
                    "flags=${value(4)} seq=${value(5)} ack=${value(6)} session=${value(7)}"
            }
            val tracedCarkit = object : com.shilapi.xcertplay.transport.BlockingDuplexByteStream {
                private val io = ConnectionIoDiagnostics(::connectionDiagnostic)
                override fun send(data: ByteArray) {
                    val started = System.nanoTime()
                    var result = ConnectionIoDiagnostics.Result.FAILED
                    try {
                        debugLog("wired link TX begin ${wireSummary(data)}")
                        // Bound each TLS write while diagnosing the stalled certificate transfer.
                        for (offset in data.indices step 256) {
                            carkit.send(data.copyOfRange(offset, minOf(offset + 256, data.size)))
                        }
                        debugLog("wired link TX completed bytes=${data.size}")
                        result = ConnectionIoDiagnostics.Result.COMPLETED
                    } finally {
                        io.record(ConnectionIoDiagnostics.Operation.WRITE, result, elapsedMillis(started))
                    }
                }
                override fun recv(maxBytes: Int, timeoutMillis: Long): ByteArray? {
                    val started = System.nanoTime()
                    var result = ConnectionIoDiagnostics.Result.FAILED
                    try {
                        return carkit.recv(maxBytes, timeoutMillis).also { bytes ->
                            result = when {
                                bytes == null -> ConnectionIoDiagnostics.Result.TIMED_OUT
                                bytes.isEmpty() -> ConnectionIoDiagnostics.Result.ENDED
                                else -> ConnectionIoDiagnostics.Result.COMPLETED
                            }
                            if (bytes != null) debugLog("wired link RX ${wireSummary(bytes)}")
                        }
                    } finally {
                        io.record(ConnectionIoDiagnostics.Operation.READ, result, elapsedMillis(started))
                    }
                }
                override fun close() {
                    try { carkit.close() } finally { io.finish() }
                }
            }
            val csm = Iap2Session.open(
                tracedCarkit,
                traceContext = "wired",
                onTrace = ::debugLog,
                onArtwork = ::onArtworkTransfer,
            )
            this.csm = csm
            debugLog("wired iAP2 CSM channel opened")

            val ncmHostMac = ncm.hostMac ?: config.hostMac
            debugLog("ncm using hostMac=${ncmHostMac.macString()}")
            if (!attachVpn(ncm, ncmHostMac)) {
                throw IphoneUsbException.DeviceUnavailable("Could not attach the NCM/VPN AirPlay transport")
            }
            ncmOwnedLocally = false
            debugLog("wired NCM/VPN AirPlay transport attached")
            if (closed) {
                vpnService?.detach()
                return
            }

            val mfi = mfiSession?.client
                ?: throw IphoneUsbException.DeviceUnavailable("MFi coprocessor client is unavailable")
            val endpoint = Iap2WiredCarPlayEndpoint(
                ipv6Addresses = listOf(config.linkLocal),
                airPlayPort = vpnService?.boundPort() ?: airPlayConfig.port,
                publicKey = identity.publicKeyHex,
                sourceVersion = airPlayConfig.sourceVersion,
                deviceIdentifier = ncmHostMac.macString(),
            )
            onStatus(CarPlayStatus.RunningControl)
            wiredSessionActive = false
            wiredStartSentAtNanos = null
            fun startAgain(): Iap2WiredControlClient.StartAgain {
                val opened = ncm.linkOpenedAtNanos
                return WiredStartAgain.decide(
                    nowNanos = System.nanoTime(),
                    startSentAtNanos = wiredStartSentAtNanos ?: System.nanoTime(),
                    linkOpenedAtNanos = opened,
                    sessionActive = wiredSessionActive,
                    connectionAttemptSinceLinkOpened =
                        opened != null && ncm.connectionAttemptSince(endpoint.airPlayPort, opened),
                )
            }
            // #1338: SYNs reached DiPlay but no session followed. Name where they went and what DiPlay answered.
            val advertisedAddress = runCatching { InetAddress.getByName(config.linkLocal).address }.getOrNull()
            fun logConnectionAttempts() {
                ncm.connectionAttemptSummary(advertisedAddress)?.let {
                    debugLog("wired start: NCM connection attempts $it")
                }
            }
            lateinit var startWatchdog: WiredStartWatchdog
            startWatchdog = WiredStartWatchdog(
                schedule = { delay, action ->
                    val future = runCatching {
                        startupTimer.schedule({ action() }, delay, TimeUnit.MILLISECONDS)
                    }.getOrNull()
                    val cancel: () -> Unit = { future?.cancel(false); Unit }
                    cancel
                },
                onTimeout = {
                    if (!closed && wiredStartWatchdog === startWatchdog) {
                        val waitedSeconds = wiredStartSentAtNanos?.let {
                            TimeUnit.NANOSECONDS.toSeconds(System.nanoTime() - it)
                        }
                        debugLog(
                            "wired start: no AirPlay session $waitedSeconds s " +
                                "after carplay-start-session; NCM ${ncm.trafficSummary(endpoint.airPlayPort)}",
                        )
                        logConnectionAttempts()
                        fail(IphoneUsbException.TimedOut("The iPhone did not open CarPlay over USB in time"))
                    }
                },
                secondRequestCanStillGoOut = { startAgain() != Iap2WiredControlClient.StartAgain.DONE },
                onHold = {
                    debugLog(
                        "wired start: no AirPlay session ${WiredStartWatchdog.TIMEOUT_MILLIS / 1000} s " +
                            "after carplay-start-session; holding the limit until " +
                            "${WiredStartWatchdog.HELD_TIMEOUT_MILLIS / 1000} s for the second request; " +
                            "NCM ${ncm.trafficSummary(endpoint.airPlayPort)}",
                    )
                    logConnectionAttempts()
                },
            )
            wiredStartWatchdog = startWatchdog
            debugLog(
                "wired iAP2 runtime control starting " +
                    "location=${config.identification.locationInformationEnabled} " +
                    "vehicleStatus=${config.identification.vehicleStatusEnabled}",
            )
            val result = Iap2WiredControlClient(csm, Iap2MfiAuthenticationClient(mfi)).run(
                identification = config.identification,
                endpoint = endpoint,
                availableCurrentMilliAmps = config.availableCurrentMilliAmps,
                timeoutMillis = controlLoopTimeoutMillis(),
                locationProvider = locationProvider,
                vehicleStatusProvider = vehicleStatusProvider,
                onIncoming = ::onRouteFrame,
                onProgress = { message ->
                    if (message == Iap2WiredControlClient.START_SESSION_AGAIN_PROGRESS) {
                        startWatchdog.startSessionSentAgain()
                    } else if (message.startsWith(START_SESSION_PROGRESS)) {
                        if (wiredStartSentAtNanos == null) wiredStartSentAtNanos = System.nanoTime()
                        wiredDeviceName?.let(WiredSessionMemory::started)
                        startWatchdog.startSessionSent()
                    }
                    debugLog("wired $message")
                },
                startSessionAgain = ::startAgain,
            )
            onStatus(
                when (result.terminal) {
                    Iap2WiredControlTerminal.TIMED_OUT -> CarPlayStatus.ControlEnded
                    Iap2WiredControlTerminal.CHANNEL_CLOSED ->
                        CarPlayStatus.Failed("CarPlay control channel closed")
                },
            )
        } catch (error: Throwable) {
            debugLog("wired bring-up failed", error)
            if (!ncmOwnedLocally) vpnService?.detach()
            fail(error)
        } finally {
            wiredStartWatchdog?.terminate()
            if (ncmOwnedLocally) ncm.close()
        }
    }

    private fun pairNewRecord(client: LockdownPairingClient): LockdownPairRecord =
        client.pair(
            label = config.label,
            hostId = hostId,
            systemBuid = systemBuid,
            totalTimeoutMillis = PAIR_TIMEOUT_MILLIS,
            isCancelled = { closed },
        ).pairRecord.also(savePairRecord)

    private fun rejectedPairRecordError(error: Throwable): String? {
        var cause: Throwable? = error
        while (cause != null) {
            val message = cause.message.orEmpty()
            if (message.contains("InvalidPairRecord", ignoreCase = true)) return "InvalidPairRecord"
            if (message.contains("InvalidHostID", ignoreCase = true)) return "InvalidHostID"
            cause = cause.cause
        }
        return null
    }

    private fun isBluetoothHandoffCommand(type: String): Boolean =
        type.equals("disableBluetooth", ignoreCase = true) ||
            type.equals("disable-bluetooth", ignoreCase = true)

    // The Wi-Fi Direct feature and manager line goes into the connection diagnostics once per controller.
    @Volatile private var wifiDirectSupportLogged = false

    private fun startWirelessHotspot(generation: Int): WirelessHotspotInfo {
        val readyDeadline = System.nanoTime() + WirelessStartupPolicy.HOTSPOT_READY_MILLIS * 1_000_000
        val hotspotMode = config.wirelessHotspotMode
        if (com.shilapi.xcertplay.network.CarHotspotSettings.shouldEnable(
                appContext, config.transport == CarPlayTransport.WIRELESS, hotspotMode,
            )
        ) {
            val result = com.shilapi.xcertplay.network.CarHotspotTethering.enable(
                appContext,
                isCancelled = { isStaleWirelessRun(generation) ||
                    !com.shilapi.xcertplay.network.CarHotspotSettings.enabled(appContext) },
                timeoutMillis = ((readyDeadline - System.nanoTime()) / 1_000_000).coerceAtLeast(1),
                log = { debugLog("generation=$generation atNs=${System.nanoTime()} $it; awaiting hotspot interface") },
            )
            val manualFallback = result == com.shilapi.xcertplay.network.CarHotspotTethering.Result.UNSUPPORTED &&
                com.shilapi.xcertplay.network.CarHotspotStatus.isEnabled(appContext) == null
            if (result != com.shilapi.xcertplay.network.CarHotspotTethering.Result.READY && !manualFallback) {
                throw WirelessStartupException(
                    if (result == com.shilapi.xcertplay.network.CarHotspotTethering.Result.TIMED_OUT ||
                        result == com.shilapi.xcertplay.network.CarHotspotTethering.Result.FAILED)
                        WirelessStartupFailure.HOTSPOT_NOT_READY else WirelessStartupFailure.HOTSPOT_CONFIGURATION,
                    "${result.diagnostic}. Open the car hotspot settings and connect again.",
                    when (result) {
                        com.shilapi.xcertplay.network.CarHotspotTethering.Result.TIMED_OUT ->
                            ConnectionFailureCause.CAR_HOTSPOT_START_TIMED_OUT
                        com.shilapi.xcertplay.network.CarHotspotTethering.Result.FAILED ->
                            ConnectionFailureCause.CAR_HOTSPOT_START_FAILED
                        else -> null
                    })
            }
        }
        var pastOffReport = false
        if (hotspotMode == WirelessHotspotMode.MANUAL) {
            val state = com.shilapi.xcertplay.network.CarHotspotStatus.isEnabled(appContext)
            if (com.shilapi.xcertplay.network.CarHotspotSettings.reportedOff(appContext, state)) {
                throw WirelessStartupException(WirelessStartupFailure.HOTSPOT_CONFIGURATION,
                    "The car hotspot is off. Turn it on in the car settings and connect again.",
                    ConnectionFailureCause.CAR_HOTSPOT_OFF)
            }
            if (state == false) debugLog("car hotspot: Android reports it off; connecting anyway, as the driver chose")
            pastOffReport = state == false
        }
        val manager: WirelessHotspotManager = when (hotspotMode) {
            WirelessHotspotMode.WIFI_P2P -> {
                if (!wifiDirectSupportLogged) {
                    wifiDirectSupportLogged = true
                    connectionDiagnostic(com.shilapi.xcertplay.network.WifiDirectSupport.diagnostic(appContext))
                }
                // #1256: only a missing manager blocks here; the framework's P2P_UNSUPPORTED is named later.
                if (com.shilapi.xcertplay.network.WifiDirectSupport.available(appContext)) {
                    WifiP2pGroupManager(appContext, ::debugLog, preferredChannel = config.wifiP2pPreferredChannel)
                } else {
                    throw com.shilapi.xcertplay.network.WifiDirectSupport.unsupported()
                }
            }
            WirelessHotspotMode.LOCAL_ONLY_HOTSPOT -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                LocalOnlyHotspotManager(appContext, ::debugLog)
            } else {
                throw WirelessStartupException(WirelessStartupFailure.HOTSPOT_CONFIGURATION,
                    "Android ${Build.VERSION.RELEASE} has no local-only hotspot. Choose Car hotspot or Wi-Fi Direct.")
            }
            WirelessHotspotMode.EXISTING_WIFI -> ExistingWifiManager(
                appContext, config.existingWifiSsid, config.existingWifiPassphrase, ::debugLog,
                onNetworkChanged = { if (!isStaleWirelessRun(generation)) restartWireless() },
                preferredInterface = config.existingWifiInterface,
            )
            WirelessHotspotMode.MANUAL -> ManualHotspotManager(
                context = appContext,
                ssid = config.manualHotspotSsid
                    ?: throw WirelessStartupException(WirelessStartupFailure.HOTSPOT_CONFIGURATION, "Manual hotspot SSID is not configured"),
                passphrase = config.manualHotspotPassphrase.orEmpty(),
                band = config.manualHotspotBand,
                channel = config.manualHotspotChannel,
                security = config.manualHotspotSecurity,
                onDiagnostic = { debugLog("generation=$generation $it") },
                isCancelled = { isStaleWirelessRun(generation) },
                preferredInterface = config.manualHotspotInterface,
            )
        }
        synchronized(wirelessResourceLock) {
            if (isStaleWirelessRun(generation)) {
                manager.close()
                throw java.io.InterruptedIOException("Hotspot startup cancelled")
            }
            hotspot = manager
        }
        val timeoutMillis = if (hotspotMode == WirelessHotspotMode.WIFI_P2P) {
            WIFI_P2P_START_TIMEOUT_MILLIS
        } else if (hotspotMode == WirelessHotspotMode.MANUAL) {
            ((readyDeadline - System.nanoTime()) / 1_000_000).coerceAtLeast(1)
        } else {
            HOTSPOT_START_TIMEOUT_MILLIS
        }
        return try {
            manager.start(timeoutMillis)
        } catch (failure: Exception) {
            if (hotspot === manager) hotspot = null
            closeBestEffort(hotspotMode.name) { manager.close() }
            if (isStaleWirelessRun(generation)) throw failure
            if (pastOffReport && (failure as? WirelessStartupException)?.reason == WirelessStartupFailure.HOTSPOT_NOT_READY &&
                com.shilapi.xcertplay.network.CarHotspotSettings.hotspotNeverCameUp(
                    appContext, com.shilapi.xcertplay.network.CarHotspotStatus.isEnabled(appContext))) {
                debugLog("car hotspot: Android still reports it off and no hotspot came up; the off warning is back")
            }
            throw IOException(
                "Could not establish ${hotspotMode.name} hotspot: " +
                    (failure.message ?: failure.javaClass.simpleName),
                failure,
            )
        }
    }

    private fun isStaleWirelessRun(generation: Int): Boolean =
        closed || phase != Phase.WIRELESS || generation != wirelessGeneration.get() || wirelessFailureReported.get()

    // Kept across reconnects within this controller: resuming between attempts would start a scan.
    // close() sets [closed] under this lock, so a lease is either taken first and released by
    // close, or never taken.
    private fun pauseWifiScans(backend: WirelessHotspotBackend) {
        // Read outside the lock: these are binder calls to the Wi-Fi service, and close() waits on the lock.
        val client = if (backend == WirelessHotspotBackend.MANUAL_HOTSPOT) wifiClientState() else null
        pauseWifiScans(backend, client)
    }

    private fun pauseWifiScans(backend: WirelessHotspotBackend, client: Pair<Boolean, android.net.wifi.SupplicantState?>?) =
        synchronized(wirelessResourceLock) {
            val clientSearching = client != null && WifiScanPause.clientSearching(client.first, client.second)
            if (client != null && wifiScanPause == null) {
                debugLog("Wi-Fi client beside the car hotspot: enabled=${client.first} state=${client.second} " +
                    "searching=$clientSearching")
            }
            if (closed || !WifiScanPause.eligible(backend, clientSearchingBesideHotspot = clientSearching)) return@synchronized
            // Settings → Connection lets a driver keep the car's automatic joining, e.g. for the phone's hotspot (#755).
            if (!appContext.getSharedPreferences("xcertplay_airplay", android.content.Context.MODE_PRIVATE)
                    .getBoolean("wifi_direct_scan_pause", true)) {
                if (wifiScanPause == null) debugLog("Wi-Fi scan pause off in Settings; the car keeps searching and joining networks")
                return@synchronized
            }
            if (clientSearching && wifiScanPause == null) debugLog("Wi-Fi client is on and searching beside the car hotspot; pausing its search")
            (wifiScanPause ?: WifiScanPause(appContext, ::debugLog).also { wifiScanPause = it }).pause()
        }

    /**
     * The car's Wi-Fi client (station): whether it is on, and its supplicant state. Most units turn it off
     * while their hotspot runs; [WifiScanPause.clientSearching] decides from these whether it searches.
     */
    @Suppress("DEPRECATION") // connectionInfo: the supplicant state is not hidden without location access.
    private fun wifiClientState(): Pair<Boolean, android.net.wifi.SupplicantState?>? = try {
        val wifi = appContext.getSystemService(Context.WIFI_SERVICE) as? android.net.wifi.WifiManager
        wifi?.let { it.isWifiEnabled to it.connectionInfo?.supplicantState }
    } catch (error: Exception) {
        // A vendor Wi-Fi service that throws must not fail the CarPlay start: the pause is optional.
        debugLog("Wi-Fi client state unreadable beside the car hotspot: ${error.javaClass.simpleName}")
        null
    }

    private fun selectWirelessBluetoothDevice(adapter: BluetoothAdapter): BluetoothDevice {
        val bonded = adapter.bondedDevices.orEmpty()
        config.wirelessBluetoothDeviceAddress?.let { selected ->
            val saved = bonded.firstOrNull { it.address.equals(selected, ignoreCase = true) }
            connectionDiagnostic(ConnectionDiagnosticLines.savedBluetoothIphone(bonded.size, saved != null))
            return saved
                ?: throw ConnectionFailureException(ConnectionFailureCause.CHOSEN_IPHONE_NOT_PAIRED,
                    "The selected iPhone is no longer paired. Choose it again in DiPlay.")
        }
        val iPhones = bonded.filter { device ->
            device.name?.contains("iPhone", ignoreCase = true) == true
        }
        val directlyConnectedIPhones = iPhones.filter(::isBluetoothDeviceConnected)
        val connectedIPhones = if (directlyConnectedIPhones.isNotEmpty()) {
            directlyConnectedIPhones
        } else {
            val connectedAddresses = connectedBluetoothDevices(adapter).mapTo(mutableSetOf()) {
                it.address
            }
            iPhones.filter { it.address in connectedAddresses }
        }
        // Counts only: which of several iPhones was meant is a question for the driver, not the report.
        connectionDiagnostic(
            ConnectionDiagnosticLines.automaticBluetoothIphone(
                bonded = bonded.size,
                bondedIphones = iPhones.size,
                directlyConnected = directlyConnectedIPhones.size,
                connected = connectedIPhones.size,
            ),
        )
        if (connectedIPhones.size == 1) return connectedIPhones.single()
        if (connectedIPhones.size > 1) {
            throw ConnectionFailureException(ConnectionFailureCause.IPHONE_NOT_CHOSEN,
                "Multiple connected iPhones found: " +
                    connectedIPhones.joinToString { "${it.name ?: "iPhone"} (${it.address})" },
            )
        }
        if (iPhones.size == 1) return iPhones.single()
        if (iPhones.size > 1) {
            throw ConnectionFailureException(ConnectionFailureCause.IPHONE_NOT_CHOSEN,
                "Multiple bonded iPhones found and none is currently connected; " +
                    "connect one iPhone and retry",
            )
        }
        if (bonded.size == 1) return bonded.single()
        throw ConnectionFailureException(
            if (bonded.isEmpty()) ConnectionFailureCause.NO_PAIRED_IPHONE else ConnectionFailureCause.IPHONE_NOT_CHOSEN,
            "No unambiguous bonded iPhone found; pair one iPhone and retry",
        )
    }

    /** An RFCOMM link that came up too fast to have reached a phone, kept for [unrealBluetoothFailure]. */
    private class InstantBluetoothLink(
        val generation: Int,
        val device: BluetoothDevice,
        val stream: BluetoothRfcommDuplexStream,
        val connectMillis: Long,
        /** The [BluetoothAdapterProof] key of the head unit's adapter. */
        val adapter: String,
    )

    /**
     * Some head units answer every RFCOMM connect with success at once and then carry no byte:
     * calls and music run on the maker's own Bluetooth module, and Android's adapter fronts
     * nothing a phone can hear. Some of them leave the link open and silent, others drop it after
     * a few seconds, so the link is put to the test both when it has stayed silent for a while and
     * when the attempt fails without a byte received (see the bring-up failure handler).
     */
    private fun watchForUnrealBluetooth(link: InstantBluetoothLink) {
        Thread({
            try {
                Thread.sleep(BluetoothLinkCheck.SILENCE_MILLIS)
            } catch (_: InterruptedException) {
                return@Thread
            }
            if (isStaleWirelessRun(link.generation)) return@Thread
            val failure = unrealBluetoothFailure(link, BluetoothLinkCheck.Trigger.SILENCE) ?: return@Thread
            if (isStaleWirelessRun(link.generation)) return@Thread
            fail(failure, link.generation)
            closeWirelessStack(generation = link.generation)
        }, "diplay-bluetooth-link-check").apply { isDaemon = true; start() }
    }

    /**
     * The failure to report when [link] was never real, or null when it was or cannot be told.
     * The claim is put to a service no phone offers, which a real stack cannot connect to; only
     * when that "succeeds" at once as well, on an adapter that has never carried a byte, is the
     * link called unreal. A link that has delivered a single byte is not tested at all.
     *
     * On an adapter that has carried bytes before, a silent link ends with a failure that is
     * retried, and a failed attempt keeps its own failure (see [BluetoothLinkCheck.failure]).
     */
    private fun unrealBluetoothFailure(link: InstantBluetoothLink, trigger: BluetoothLinkCheck.Trigger): IOException? {
        val received = link.stream.bytesReceived
        if (!BluetoothLinkCheck.looksUnreal(link.connectMillis, received)) return null
        val proofSource = bluetoothAdapterProof.source(link.adapter, bluetoothAdapterStore())
        val adapterProven = proofSource != null
        val clock = bluetoothLinkCheckNanos
        val started = clock()
        val control = runCatching {
            link.device.createRfcommSocketToServiceRecord(UUID.randomUUID())
                .use { connectBluetoothSocket(it, link.device.address) }
        }
        val controlMillis = ((clock() - started) / 1_000_000L).coerceAtLeast(0)
        val verdict = BluetoothLinkCheck.verdict(control.isSuccess, controlMillis, adapterProven)
        connectionDiagnostic(
            "Bluetooth link check trigger=${trigger.label} connectMs=${link.connectMillis} receivedBytes=$received " +
                "controlConnect=${if (control.isSuccess) "succeeded" else "failed"} " +
                "controlMs=$controlMillis unreal=${verdict == BluetoothLinkCheck.Verdict.UNREAL} " +
                "adapterProven=$adapterProven source=${proofSource?.label ?: "none"} verdict=$verdict",
        )
        if (verdict == BluetoothLinkCheck.Verdict.ADAPTER_PROVEN) {
            debugLog(
                "wireless Bluetooth link check trigger=${trigger.label}: a connection to a service no phone " +
                    "offers succeeded at once, but an earlier RFCOMM link on this adapter carried data, so " +
                    "Bluetooth is not reported unusable and the attempt is retried",
            )
        }
        return BluetoothLinkCheck.failure(verdict, trigger, controlMillis)
    }

    /** Notes that an RFCOMM link on [adapter] has carried data, which keeps [unrealBluetoothFailure] from stopping retries. */
    private fun recordBluetoothAdapterProof(adapter: String) {
        if (bluetoothAdapterProof.record(adapter, bluetoothAdapterStore())) {
            debugLog("wireless Bluetooth adapter carried RFCOMM data; the link check will not call it unreal")
        }
    }

    private fun bluetoothAdapterStore(): BluetoothAdapterProof.Store = object : BluetoothAdapterProof.Store {
        private val prefs get() = appContext.getSharedPreferences(WIRELESS_PREFS, Context.MODE_PRIVATE)
        override fun read(): String? = prefs.getString(PROVEN_BLUETOOTH_ADAPTER_KEY, null)
        override fun write(adapter: String) = prefs.edit().putString(PROVEN_BLUETOOTH_ADAPTER_KEY, adapter).apply()
    }

    private fun connectBluetoothSocket(socket: BluetoothSocket, address: String) {
        val result = AtomicReference<Throwable?>()
        val connected = CountDownLatch(1)
        Thread(
            {
                try {
                    socket.connect()
                } catch (error: Throwable) {
                    result.set(error)
                } finally {
                    connected.countDown()
                }
            },
            "wireless-rfcomm-connect",
        ).apply {
            isDaemon = true
            start()
        }
        val completed = try {
            connected.await(RFCOMM_CONNECT_TIMEOUT_MILLIS, TimeUnit.MILLISECONDS)
        } catch (error: InterruptedException) {
            Thread.currentThread().interrupt()
            runCatching { socket.close() }
            throw IOException("Interrupted while connecting RFCOMM to $address", error)
        }
        if (!completed) {
            debugLog(
                "wireless RFCOMM connect timed out after " +
                    "${RFCOMM_CONNECT_TIMEOUT_MILLIS}ms address=$address",
            )
            runCatching { socket.close() }
            throw IOException(
                "Timed out after ${RFCOMM_CONNECT_TIMEOUT_MILLIS}ms connecting RFCOMM to $address",
            )
        }
        val failure = result.get() ?: return
        if (BluetoothLinkCheck.socketServiceMissing(failure)) {
            connectionDiagnostic("Bluetooth socket manager missing failureClass=${failure.javaClass.simpleName}")
        }
        throw BluetoothLinkCheck.connectFailure(failure, address)
    }

    /** Reads cached service metadata only; it does not start/cancel discovery or require SCAN. */
    private fun logBluetoothConnectionSnapshot(device: BluetoothDevice, point: String) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                appContext.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED
            ) {
                connectionDiagnostic("Bluetooth snapshot point=$point unavailable reason=connect-permission")
                return
            }
            val cachedServices = runCatching { device.uuids }
            val uuids = cachedServices.getOrNull()
            val service = UUID.fromString(IAP2_IPHONE_UUID)
            connectionDiagnostic(
                ConnectionDiagnosticLines.bluetoothSnapshot(
                    point = point,
                    adapterEnabled = currentBluetoothAdapter()?.isEnabled,
                    bondState = device.bondState,
                    cachedServicesReadable = cachedServices.isSuccess,
                    cachedServiceCount = uuids?.size,
                    cachedIap2Service = uuids?.any { it.uuid == service },
                ),
            )
        } catch (error: RuntimeException) {
            connectionDiagnostic("Bluetooth snapshot point=$point unavailable failureClass=${diagnosticFailureClass(error)}")
        }
    }

    private fun closeWirelessStack(service: CarPlayVpnService? = vpnService, generation: Int? = null) =
        synchronized(wirelessResourceLock) {
            if (generation != null && generation != wirelessGeneration.get()) return@synchronized
            val owner = firstTcpWatchdog?.listener
            firstTcpWatchdog?.terminate()
            val diagnostics = wirelessDiagnostics
            wirelessDiagnostics = null
            diagnostics?.close()
            wirelessConnectionProof.clear()
            wirelessAirPlayHandshake.clear()
            cancelSetupKeepAlive()
            media.setIapTunnelHandler(null)
            val activeTunnel = wirelessTunnelChannel
            wirelessTunnelChannel = null
            if (activeTunnel != null) closeBestEffort("tunneled iAP2 link") { activeTunnel.close() }

            closeBluetoothBootstrapTransport()

            val activeBonjour = bonjour
            bonjour = null
            if (activeBonjour != null) closeBestEffort("Bonjour") { activeBonjour.close() }

            val activeHotspot = hotspot
            hotspot = null
            if (activeHotspot != null) closeBestEffort("wireless hotspot") { activeHotspot.close() }
            wirelessRuntimeIdentification = null
            wirelessAirPlayEndpoint = null
            wirelessPublishedAddress = null
            wirelessAlternateAddress = null
            wirelessAddressRecovery = null
            wirelessHotspotInfo = null
            wirelessHandoffRequested.set(false)
            wirelessTunnelReady.set(false)
            wirelessActiveReported.set(false)
            wirelessHandoffFellBack.set(false)

            if (service != null && owner != null) closeBestEffort("AirPlay service") { service.detachWireless(owner) }
        }

    private fun isBluetoothDeviceConnected(device: BluetoothDevice): Boolean = try {
        val method = BluetoothDevice::class.java.getMethod("isConnected")
        method.invoke(device) as? Boolean == true
    } catch (error: ReflectiveOperationException) {
        false
    } catch (error: RuntimeException) {
        Log.w(IphoneCarPlayConfiguration.TAG, "Could not read Bluetooth connection state", error)
        false
    }

    private fun connectedBluetoothDevices(adapter: BluetoothAdapter): Set<BluetoothDevice> =
        buildSet {
            addAll(connectedBluetoothDevices(adapter, BluetoothProfile.HEADSET, BluetoothHeadset::class.java))
            addAll(connectedBluetoothDevices(adapter, BluetoothProfile.A2DP, BluetoothA2dp::class.java))
            // A head unit is the sink side of a phone's audio and calls, so the iPhone shows up under
            // these hidden profiles. Asked only when connected: an absent profile service never
            // answers the proxy request and would cost its full timeout.
            for (profile in intArrayOf(PROFILE_A2DP_SINK, PROFILE_HEADSET_CLIENT)) {
                val connected = try {
                    adapter.getProfileConnectionState(profile) == BluetoothProfile.STATE_CONNECTED
                } catch (error: SecurityException) {
                    Log.w(IphoneCarPlayConfiguration.TAG, "Could not read Bluetooth profile $profile state", error)
                    false
                }
                if (connected) addAll(connectedBluetoothDevices(adapter, profile, BluetoothProfile::class.java))
            }
        }

    private fun <T : BluetoothProfile> connectedBluetoothDevices(
        adapter: BluetoothAdapter,
        profile: Int,
        profileClass: Class<T>,
    ): Set<BluetoothDevice> {
        val latch = CountDownLatch(1)
        val devices = java.util.Collections.synchronizedSet(mutableSetOf<BluetoothDevice>())
        val listener = object : BluetoothProfile.ServiceListener {
            override fun onServiceConnected(profileId: Int, proxy: BluetoothProfile) {
                try {
                    if (profileClass.isInstance(proxy)) {
                        devices.addAll(proxy.connectedDevices.orEmpty())
                    }
                } catch (error: SecurityException) {
                    Log.w(IphoneCarPlayConfiguration.TAG, "Could not read connected Bluetooth devices", error)
                } finally {
                    adapter.closeProfileProxy(profileId, proxy)
                    latch.countDown()
                }
            }

            override fun onServiceDisconnected(profileId: Int) {
                latch.countDown()
            }
        }
        if (!adapter.getProfileProxy(appContext, listener, profile)) return emptySet()
        if (!latch.await(3, TimeUnit.SECONDS)) {
            Log.w(IphoneCarPlayConfiguration.TAG, "Timed out reading Bluetooth profile $profile")
        }
        return synchronized(devices) { devices.toSet() }
    }

    @Suppress("DEPRECATION")
    private fun accessoryBluetoothMac(adapter: BluetoothAdapter): String {
        val address = try {
            adapter.address
        } catch (_: SecurityException) {
            null
        }
        val settingsAddress = try {
            Settings.Secure.getString(appContext.contentResolver, "bluetooth_address")
        } catch (_: SecurityException) {
            null
        }
        return listOfNotNull(address, settingsAddress)
            .firstOrNull {
                BLUETOOTH_ADDRESS.matches(it) &&
                    !it.equals(ADAPTER_ADDRESS_PLACEHOLDER, ignoreCase = true)
            }
            ?: airPlayConfig.btMac
    }

    /**
     * Saves the family the next attempt publishes, see [HotspotAddressPolicy.afterFailedAttempt]. [connectedOver] is
     * null after a first-TCP timeout, else the family over which the iPhone waited for its event connection.
     */
    private fun chooseWirelessAddressFamily(generation: Int, connectedOver: String? = null) =
        synchronized(wirelessResourceLock) {
            if (isStaleWirelessRun(generation)) return@synchronized
            val published = wirelessPublishedAddress
            val alternate = published?.let { wirelessAddressRecovery?.nextFamily(it) }
            val from = published?.let(HotspotAddressPolicy::familyOf)
            if (isStaleWirelessRun(generation)) return@synchronized
            val prefs = appContext.getSharedPreferences(WIRELESS_PREFS, Context.MODE_PRIVATE)
            val info = wirelessHotspotInfo
            val provenKey = info?.let(::provenAddressFamilyKey)
            val proven = ProvenAddressFamily.restore(provenKey?.let { prefs.getString(it, null) }, info?.interfaceName)
            val next = from?.let { HotspotAddressPolicy.afterFailedAttempt(it, alternate, connectedOver, proven) }
            if (from == null || next == null) {
                debugLog(
                    "wireless address family flip skipped published=${from ?: "none"} " +
                        "alternate=${alternate != null} connectedOver=${connectedOver ?: "none"}",
                )
                return@synchronized
            }
            val edit = prefs.edit().putString(HOTSPOT_FAMILY_PREFERENCE_KEY, next.family)
            next.proven?.let { edit.putString(provenKey, it.save()) }
            edit.apply()
            debugLog(
                ConnectionDiagnosticLines.wirelessFamilyAfterFailure(
                    published = from,
                    next = next.family,
                    eventConnectionMissing = connectedOver != null,
                    proven = proven?.family,
                    earlierFailures = proven?.failures ?: 0,
                ),
            )
        }

    /**
     * [session] shows which family works on this hotspot. Its own family counts, not the published one: the
     * listener serves both, and the iPhone can find the other through Bonjour. With [afterMissingEvent]
     * an earlier connection of this attempt has already moved the next one; a session over the published family
     * takes that back.
     */
    private fun rememberWirelessAddressFamily(session: AirPlaySession, afterMissingEvent: Boolean) {
        val info = wirelessHotspotInfo ?: return
        val interfaceName = info.interfaceName ?: return
        val family = HotspotAddressPolicy.familyOf(session.remoteAddress ?: return)
        val published = wirelessPublishedAddress?.let(HotspotAddressPolicy::familyOf)
        val proven = ProvenAddressFamily(interfaceName, family).save()
        val prefs = appContext.getSharedPreferences(WIRELESS_PREFS, Context.MODE_PRIVATE)
        val key = provenAddressFamilyKey(info)
        if (afterMissingEvent && family == published) {
            prefs.edit().putString(HOTSPOT_FAMILY_PREFERENCE_KEY, family).apply()
        }
        if (prefs.getString(key, null) == proven) return
        prefs.edit().putString(key, proven).apply()
        debugLog(ConnectionDiagnosticLines.wirelessFamilyProven(family, published))
    }

    /** One key per backend; the saved value names the interface. */
    private fun provenAddressFamilyKey(info: WirelessHotspotInfo): String =
        "$PROVEN_HOTSPOT_FAMILY_KEY_PREFIX${info.backend.name}"

    private fun hotspotCandidates(info: WirelessHotspotInfo, fallbackToSnapshot: Boolean = true): List<InetAddress> {
        val name = info.interfaceName ?: return info.hostAddresses
        val scanned = try {
            NetworkInterface.getByName(name)?.inetAddresses?.toList().orEmpty()
        } catch (error: Exception) {
            debugLog("wireless interface scan failed iface=$name error=${error.javaClass.simpleName}")
            emptyList()
        }
        return if (scanned.isEmpty() && fallbackToSnapshot) info.hostAddresses else scanned
    }

    private fun hostAddressText(address: InetAddress): String {
        val text = address.hostAddress?.substringBefore('%')
        if (text.isNullOrBlank()) {
            throw IOException("LocalOnlyHotspot host address is unavailable")
        }
        return text
    }

    private fun closeBestEffort(name: String, close: () -> Unit) {
        val started = System.nanoTime()
        var completed = false
        try {
            close()
            completed = true
        } catch (error: Throwable) {
            debugLog("$name teardown failed", error)
        } finally {
            connectionDiagnostic("teardown resource=$name completed=$completed elapsedMs=${elapsedMillis(started)}")
        }
    }

    private fun controlLoopTimeoutMillis(): Long = when {
        config.transport == CarPlayTransport.WIRED -> Iap2WiredControlClient.NO_TIMEOUT_MILLIS
        config.locationReportingEnabled -> LOCATION_CONTROL_LOOP_TIMEOUT_MILLIS
        // Identification/authentication remain bounded. The bootstrap loop can extend this
        // deadline only once this generation's session has shown it works (wirelessSessionUsable).
        else -> CONTROL_LOOP_TIMEOUT_MILLIS
    }

    private fun attachVpn(ncm: NcmUsbBridge, hostMac: ByteArray): Boolean {
        onStatus(CarPlayStatus.AttachingNetwork)
        val service = awaitVpnService() ?: run {
            debugLog("wired VPN service bind failed")
            ncm.close()
            return false
        }
        debugLog("wired VPN service bound; attaching NCM transport")
        val result = try {
            service.attach(
                ncm = ncm,
                linkLocal = config.linkLocal,
                hostMac = hostMac,
                config = airPlayConfig,
                identity = identity,
                pairings = pairings,
                mfi = mfiSession?.client,
                listener = sessionListener,
                media = media,
            )
        } catch (error: Throwable) {
            ncm.close()
            onStatus(CarPlayStatus.Failed(error.message ?: error.javaClass.simpleName))
            return false
        }
        return when (result) {
            CarPlayVpnService.AttachResult.Started -> {
                debugLog("wired VPN/NCM transport attach result=started")
                true
            }
            CarPlayVpnService.AttachResult.AlreadyStarted -> {
                debugLog("wired VPN/NCM transport attach result=already-started")
                ncm.close()
                false
            }
            is CarPlayVpnService.AttachResult.Failed -> {
                debugLog("wired VPN/NCM transport attach result=failed ${result.message} detail=${service.lastAttachFailure}")
                ncm.close()
                onStatus(CarPlayStatus.Failed(result.message))
                false
            }
        }
    }

    private fun ByteArray.macString(): String =
        joinToString(":") { byte -> "%02x".format(byte.toInt() and 0xff) }

    private fun awaitVpnService(): CarPlayVpnService? {
        vpnService?.let { return it }
        bindVpn()
        return try {
            if (vpnLatch.await(VPN_CONNECT_TIMEOUT_MILLIS, TimeUnit.MILLISECONDS)) vpnService else null
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            null
        }
    }

    private fun bindVpn() {
        if (vpnBound) return
        vpnBound = true
        try {
            val intent = Intent(appContext, CarPlayVpnService::class.java)
            if (!appContext.bindService(intent, serviceConnection, Context.BIND_AUTO_CREATE)) {
                vpnBound = false
                vpnLatch.countDown()
            }
        } catch (_: Throwable) {
            vpnBound = false
            vpnLatch.countDown()
        }
    }

    private fun unbindVpn() {
        if (!vpnBound) return
        vpnBound = false
        try {
            appContext.unbindService(serviceConnection)
        } catch (_: Exception) {
            // The service may have already been unbound.
        }
        vpnService = null
    }

    private fun closeReceivers() {
        listOfNotNull(permissionCloseable, attachCloseable, detachCloseable, ch341PermissionCloseable).forEach {
            try {
                it.close()
            } catch (_: Exception) {
                // Receiver is already unregistered.
            }
        }
        permissionCloseable = null
        attachCloseable = null
        detachCloseable = null
        ch341PermissionCloseable = null
    }

    private fun closeMfiSession() {
        val session = mfiSession
        mfiSession = null
        if (session != null) {
            executor.execute {
                try {
                    session.close()
                } catch (_: Exception) {
                    // Best effort.
                }
            }
        }
    }

    private fun requireUsbManager(): UsbManager =
        usbManager ?: throw IOException("USB service is unavailable on this device")

    private fun hasRequiredUsbService(): Boolean {
        if (usbManager != null ||
            config.transport != CarPlayTransport.WIRED && config.mfiTarget != MfiTarget.USB_CH341) return true
        fail(IOException("USB service is unavailable on this device"))
        return false
    }

    private fun fail(error: Throwable, generation: Int? = null) {
        synchronized(wirelessResourceLock) {
            if (closed || generation != null && generation != wirelessGeneration.get()) return
            val wireless = config.transport == CarPlayTransport.WIRELESS
            if (wireless) {
                if (!wirelessFailureReported.compareAndSet(false, true)) return
                firstTcpWatchdog?.terminate()
            }
            val causes = generateSequence(error) { it.cause }.toList()
            onStatus(CarPlayStatus.Failed(error.message ?: error.javaClass.simpleName,
                causes.any { it is com.shilapi.xcertplay.network.P2pResetRequiredException },
                causes.filterIsInstance<WirelessStartupException>().firstOrNull()?.reason,
                causes.firstNotNullOfOrNull {
                    (it as? ConnectionFailureException)?.reason ?: (it as? WirelessStartupException)?.knownCause
                }),
                if (wireless) wirelessGeneration.get() else null)
        }
    }

    private fun debugLog(message: String) {
        Log.i(IphoneCarPlayConfiguration.TAG, message)
        try {
            uiListener?.onDebugLog(afterClose(message))
        } catch (error: Exception) {
            Log.w(IphoneCarPlayConfiguration.TAG, "debug log callback failed", error)
        }
    }

    /**
     * Lines from work that finishes after [close] (a Wi-Fi scan pause or a car Bluetooth pause released on a
     * worker, a teardown failure) go out as connection diagnostics, which the report keeps after the CarPlay
     * screen has gone.
     */
    private fun afterClose(message: String): String =
        if (!closed || message.startsWith("$CONNECTION_DIAGNOSTIC_PREFIX ")) message
        else runCatching { "$CONNECTION_DIAGNOSTIC_PREFIX attempt=$diagnosticAttempt run=${diagnosticRun.get()} phase=${diagnosticPhaseName()} $message" }
            .getOrDefault(message)

    private fun diagnosticPhaseName(): String = if (phase == Phase.IPHONE) "USB_DISCOVERY" else phase.name

    private fun connectionDiagnostic(message: String) {
        try {
            // The redactor reserves "PHONE " for private phone-side log captures (see diagnosticPhaseName).
            debugLog("$CONNECTION_DIAGNOSTIC_PREFIX attempt=$diagnosticAttempt run=${diagnosticRun.get()} phase=${diagnosticPhaseName()} $message")
        } catch (_: Exception) {
            // Optional diagnostics must not change transport or shutdown behavior.
        }
    }

    private fun diagnosticFailureClass(error: Throwable): String =
        error.javaClass.simpleName.take(80).replace(Regex("[^A-Za-z0-9_$]"), "?")

    private fun elapsedMillis(startedNanos: Long): Long =
        ((System.nanoTime() - startedNanos) / 1_000_000L).coerceAtLeast(0)

    private fun debugLog(message: String, error: Throwable) {
        Log.w(IphoneCarPlayConfiguration.TAG, message, error)
        try {
            uiListener?.onDebugLog(afterClose("$message: ${describeThrowable(error)}"))
        } catch (callbackError: Exception) {
            Log.w(IphoneCarPlayConfiguration.TAG, "debug log callback failed", callbackError)
        }
    }

    /**
     * Renders a throwable and its cause chain with the top stack frame of each, so failures that
     * are wrapped (e.g. "USBMUX read failed" hiding the real cause) are diagnosable from the session
     * log alone, without logcat. Bounded in depth; the redactor still runs on the result.
     */
    private fun describeThrowable(error: Throwable): String {
        val builder = StringBuilder()
        var current: Throwable? = error
        var depth = 0
        while (current != null && depth < 5) {
            if (depth > 0) builder.append(" <- ")
            builder.append(current.javaClass.simpleName)
            current.message?.let { builder.append(": ").append(it) }
            current.stackTrace.firstOrNull()?.let { frame ->
                builder.append(" @ ").append(frame.className.substringAfterLast('.'))
                    .append('.').append(frame.methodName)
                    .append('(').append(frame.fileName).append(':').append(frame.lineNumber).append(')')
            }
            current = current.cause
            depth++
        }
        return builder.toString()
    }

    private fun onStatus(status: CarPlayStatus, generation: Int? = null) {
        if (closed) return
        mainHandler.post {
            if (!closed && (generation == null || generation == wirelessGeneration.get()) && status != lastReportedStatus) {
                lastReportedStatus = status
                connectionDiagnostic("stage=${status.javaClass.simpleName}")
                uiListener?.onDebugLog(status.debugLogMessage())
                uiStatusReporter?.invoke(status)
            }
        }
    }

    private fun CarPlayStatus.debugLogMessage(): String = when (this) {
        CarPlayStatus.DiscoveringMfi ->
            "STEP mfi/start: preparing the configured MFi authentication provider"
        CarPlayStatus.WaitingForMfi ->
            "STEP mfi/wait: MFi coprocessor not present; polling"
        CarPlayStatus.RequestingMfiPermission ->
            "STEP mfi/permission: requesting CH341 USB access"
        CarPlayStatus.MfiReady ->
            "STEP mfi/ready: MFi authentication provider is ready"
        CarPlayStatus.StartingHotspot ->
            "STEP wifi/ap: starting the wireless CarPlay access point"
        is CarPlayStatus.HotspotReady ->
            "STEP wifi/ap-ready: backend=$backend ssid=$ssid band=$band " +
                "channel=$channel bssid=$bssid address=$address"
        CarPlayStatus.WaitingForPairedIphone ->
            "STEP bt/select: waiting for a paired or connected iPhone"
        CarPlayStatus.ConnectingBluetooth ->
            "STEP bt/rfcomm: connecting to the iPhone iAP2 RFCOMM service"
        CarPlayStatus.RunningWireless ->
            "STEP iap2/wireless: Bluetooth control loop running"
        CarPlayStatus.WirelessActive ->
            "STEP handoff/complete: tunnel iAP2 ready; Bluetooth bootstrap released"
        CarPlayStatus.WirelessActiveFallback ->
            "STEP handoff/fallback: working AirPlay session preserved; tunnel iAP2 unavailable; Bluetooth bootstrap preserved"
        CarPlayStatus.DiscoveringIphone ->
            "STEP usb/discover: searching for an iPhone USB device"
        CarPlayStatus.WaitingForIphone ->
            "STEP usb/wait: iPhone USB device not present; polling"
        is CarPlayStatus.IphoneNotListed ->
            "STEP usb/wait: wired iPhone not listed after ${IPHONE_NOT_LISTED_AFTER_MILLIS / 1_000} s; " +
                "other USB devices=$nonHubDeviceListed"
        CarPlayStatus.RequestingIphonePermission ->
            "STEP usb/permission: requesting USB access to the iPhone"
        CarPlayStatus.WaitingForReenumeration ->
            "STEP usb/reenum: waiting for the CarPlay USB configuration"
        CarPlayStatus.SelectingConfiguration ->
            "STEP usb/config: selecting the iPhone CarPlay configuration"
        CarPlayStatus.OpeningDataPaths ->
            "STEP usb/data: opening iAP2 and NCM USB data paths"
        CarPlayStatus.Pairing ->
            "STEP lockdown/pair: loading or creating the pairing record"
        CarPlayStatus.ConnectingControl ->
            "STEP lockdown/carkit: opening com.apple.carkit.service"
        CarPlayStatus.AttachingNetwork ->
            "STEP network/attach: attaching the AirPlay network transport"
        CarPlayStatus.RunningControl ->
            "STEP iap2/wired: wired iAP2 control loop running"
        CarPlayStatus.ControlEnded ->
            "STEP control/end: the control window ended"
        is CarPlayStatus.Failed ->
            "ERROR $message"
    }

    companion object {
        const val CONNECTION_DIAGNOSTIC_PREFIX = "CONNECTION_DIAGNOSTIC"
        private const val TRACE_LOG_TAG = "DiPlayTrace"
        // Indices in the telephony HID report (AirPlayHid.telephonyDescriptor).
        private const val TELEPHONY_HOOK_SWITCH = 1
        private const val TELEPHONY_DROP = 3
        private val diagnosticAttempts = AtomicInteger()
        private const val IAP2_IPHONE_UUID = "00000000-deca-fade-deca-deafdecacafe"
        // BluetoothProfile.A2DP_SINK and HEADSET_CLIENT, hidden from the public SDK.
        private const val PROFILE_A2DP_SINK = 11
        private const val PROFILE_HEADSET_CLIENT = 16
        private const val HOTSPOT_START_TIMEOUT_MILLIS = 60_000L
        private const val WIFI_P2P_START_TIMEOUT_MILLIS = 20_000L
        private const val DEVICE_PUBLIC_KEY_TIMEOUT_MILLIS = 10_000L
        private const val PAIR_TIMEOUT_MILLIS = 5 * 60_000L
        private const val VPN_CONNECT_TIMEOUT_MILLIS = 10_000L
        private const val WIRELESS_PREFS = "diplay_wireless"
        private const val HOTSPOT_FAMILY_PREFERENCE_KEY = "hotspot_address_family"
        private const val PROVEN_HOTSPOT_FAMILY_KEY_PREFIX = "proven_hotspot_family_"
        private const val PROVEN_BLUETOOTH_ADAPTER_KEY = "proven_bluetooth_adapter"
        /** Process-wide, so a new controller still knows what an earlier one's links carried. */
        private val bluetoothAdapterProof = BluetoothAdapterProof()
        private const val CONTROL_LOOP_TIMEOUT_MILLIS = 5 * 60_000L
        private const val LOCATION_CONTROL_LOOP_TIMEOUT_MILLIS = 24 * 60 * 60 * 1_000L
        private const val PERMISSION_POLL_INTERVAL_MILLIS = 500L
        private const val PERMISSION_POLL_TIMEOUT_MILLIS = 120_000L
        private const val DEVICE_AVAILABILITY_POLL_INTERVAL_MILLIS = 2_000L
        private const val WIRELESS_HANDOFF_TIMEOUT_MILLIS = 45_000L
        private const val RFCOMM_CONNECT_TIMEOUT_MILLIS = 15_000L
        private const val MAXIMUM_REENUMERATION_ATTEMPTS = 2
        /** An iPhone answers the mode request within about a second; one took six (#335). */
        const val REENUMERATION_WAIT_MILLIS = 10_000L
        private const val IPHONE_NOT_LISTED_AFTER_MILLIS = 20_000L
        private const val START_SESSION_PROGRESS = "iap2 tx=0x4301"
        private const val EXECUTOR_CLOSE_TIMEOUT_MILLIS = 2_000L
        private const val WIRED_EXECUTOR_CLOSE_TIMEOUT_MILLIS = 20_000L
        private const val ADAPTER_ADDRESS_PLACEHOLDER = "02:00:00:00:00:00"
        private val BLUETOOTH_ADDRESS = Regex("^[0-9A-Fa-f]{2}(:[0-9A-Fa-f]{2}){5}$")
    }
}
