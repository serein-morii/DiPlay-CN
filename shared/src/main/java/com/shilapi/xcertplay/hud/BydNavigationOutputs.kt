package com.shilapi.xcertplay.hud

import android.content.Context
import com.shilapi.xcertplay.iap2.wire.Iap2Frame

/** Nonblocking boundary between phone control messages and vendor services. */
object BydNavigationOutputs {
    /** Recover a journaled interrupted output when the app opens, even before a phone reconnects. */
    fun onAppOpened(context: Context) {
        BydBluetoothSuspend.onAppOpened(context)
        CarMusicLinkDrop.restoreIfNeeded(context)
        BydOemClusterNavi.restoreIfNeeded(context)
        BydDiLink3ClusterOutput.restoreIfNeeded(context)
        com.shilapi.xcertplay.network.WifiScanPause.restoreIfNeeded(context)
        // A session that runs on the usual outputs keeps them: the Tang L's opt-in waits for the next connection.
        if (BydStandaloneHudOutput.available(context) && !hud.running && !cluster.running) start(context)
        // Read the battery early, so a reading is ready when CarPlay identifies (see batteryStatus).
        if (BydOutputSettings.batteryToIphoneActive(context)) BydBatteryStatus.start(context)
        // DiLink 3 creates its cluster map display only once the cluster has projected.
        if (BydOutputSettings.enabled(context)) BydClusterBridge.prepareProjectionDisplay(context.applicationContext)
    }
    fun setDiagnosticHold(hold: Boolean) { BydStandaloneHudOutput.syntheticHold = hold }
    @Volatile private var useStandalone = false
    @Volatile private var overlayListener: ((ClusterTurnGuidance?) -> Unit)? = null
    private val overlayLock = Any()
    private var publishedOverlay: ClusterTurnGuidance? = null
    private val overlayRoute = BydHudRouteState(
        staleRouteNs = 120_000_000_000L,
        emptyListHideNs = 8_000_000_000L,
        keepAcrossNoRoute = true,
    )
    private val standalone = NavigationOutputWorker("diplay-standalone-output", BydStandaloneNavigationBridge::clear)
    private val hud = NavigationOutputWorker("diplay-hud-output", BydHudBridge::clear)
    private val cluster = NavigationOutputWorker("diplay-cluster-output", BydClusterBridge::clear)
    private val fceCluster = NavigationOutputWorker("diplay-fce-cluster-output", FceClusterBridge::clear)

    /**
     * The host reports whether its CarPlay map window is on the cluster, and whether a centre-screen
     * copy (the centre card or an embedded launcher map) also draws that stream. A copy only stops
     * the stream pause ([BydClusterMapPause]); the cluster keeps its projection mode.
     */
    fun setClusterMapShown(shown: Boolean, mirrored: Boolean) {
        BydClusterMapPause.clusterMapShown = shown && !mirrored
        BydClusterBridge.setMapShown(shown)
    }

    /** What the host passes to [setClusterMapShown]. */
    data class ClusterMapSignal(val shown: Boolean, val mirrored: Boolean)

    /**
     * The host's report, from its presentation, its confirmed ADB cluster route and surface, and
     * whether any centre-screen copy is up. A copy goes only into [ClusterMapSignal.mirrored] and
     * never clears [ClusterMapSignal.shown]: the map is still on the cluster, and on DiLink 3 a false
     * `shown` switches the cluster back to its stock view (AutoContainer 18). In player mode the
     * copies get no map frames, so they do not count as mirrored.
     */
    fun clusterMapSignal(
        presentation: Boolean,
        confirmedRoute: Boolean,
        clusterSurface: Boolean,
        mirrors: Boolean,
        player: Boolean,
    ) = ClusterMapSignal(
        shown = presentation || (confirmedRoute && clusterSurface),
        mirrored = mirrors && !player,
    )

    /** The running CarPlay session: told every second whether the cluster currently shows the map. */
    fun setClusterStreamControl(control: (Boolean) -> Unit) { BydClusterMapPause.streamControl = control }

    /** Latest ADB wheel-menu navi mode, or null when it cannot be read. */
    fun clusterNaviMode(): BydClusterNaviMode? = BydClusterMapPause.lastNaviMode

    /** Called whenever the ADB navi mode changes. Pass null to stop following. */
    fun setClusterNaviModeListener(listener: ((BydClusterNaviMode?) -> Unit)?) {
        BydClusterMapPause.onNaviMode = listener
        listener?.invoke(BydClusterMapPause.lastNaviMode)
    }

    fun clearClusterStreamControl(control: (Boolean) -> Unit) {
        if (BydClusterMapPause.streamControl == control) BydClusterMapPause.streamControl = null
    }

    /**
     * The car's battery for the iPhone's vehicle status; starts reading it over adb. The electric
     * vehicle is declared only once a reading is there (see withVehicleStatusFrom).
     */
    fun batteryStatus(context: Context): com.shilapi.xcertplay.transport.VehicleStatusProvider =
        BydBatteryStatus.also { it.start(context) }

    /** The car's wheel speed and gear for the iPhone's dead reckoning; read over adb while asked for. */
    fun wheelSpeed(context: Context): com.shilapi.xcertplay.transport.VehicleSpeedSource =
        BydWheelSpeedSource.attach(context)
    /** Whether the car is in P (read over adb), or null when it cannot tell. Blocking. */
    fun parked(context: Context): Boolean? = BydParkedState.parked(context.applicationContext)

    /** Why the latest [parked] returned null (#1180), or null after a read that worked. */
    fun gearUnreadable(): GearUnreadable? = BydParkedState.lastUnreadable

    fun start(context: Context) {
        val app = context.applicationContext
        val direct = BydStandaloneHudOutput.available(app)
        // The opt-in can change the route while guidance shows; the outputs left behind get no more frames.
        if (direct && !useStandalone) { hud.clear(); cluster.clear() }
        if (!direct && useStandalone) standalone.clear()
        useStandalone = direct
        if (useStandalone) standalone.start { BydStandaloneNavigationBridge.initialize(app) }
        else {
            hud.start { BydHudBridge.initialize(app) }
            cluster.start { BydClusterBridge.initialize(app) }
        }
        if (FceClusterBridge.available()) fceCluster.start { FceClusterBridge.initialize(app) }
        BydClusterMapPause.initialize(app)
        BydClusterSong.attach(app)
        BydCarPlayCall.attach(app)
    }

    internal fun onFrame(frame: Iap2Frame) {
        if (frame.messageId == ClusterSongState.NOW_PLAYING_UPDATE) {
            BydClusterSong.onFrame(frame)
            return
        }
        if (frame.messageId == CarPlayCallState.CALL_STATE_UPDATE) {
            BydCarPlayCall.onFrame(frame)
            return
        }
        if (frame.messageId != BydHudRouteState.ROUTE_GUIDANCE_UPDATE &&
            frame.messageId != BydHudRouteState.ROUTE_GUIDANCE_MANEUVER_UPDATE &&
            frame.messageId != BydHudRouteState.LANE_GUIDANCE_UPDATE) return
        val owned = frame // Iap2Frame is immutable and defensively copies its payload.
        updateOverlay(owned)
        fceCluster.submit { FceClusterBridge.onFrame(owned) }
        if (useStandalone) standalone.submit { BydStandaloneNavigationBridge.onFrame(owned) }
        else {
            hud.submit { BydHudBridge.onFrame(owned) }
            cluster.submit { BydClusterBridge.onFrame(owned) }
        }
    }

    /** Live next-turn state for the dashboard overlay. Called from the iAP2 thread. */
    fun setTurnOverlayListener(listener: ((ClusterTurnGuidance?) -> Unit)?) {
        overlayListener = listener
        val next = currentOverlay()
        synchronized(overlayLock) { publishedOverlay = next }
        listener?.invoke(next)
    }

    private fun updateOverlay(frame: Iap2Frame) {
        val change = synchronized(overlayLock) { overlayRoute.accept(frame.messageId, frame.payload) }
        if (change != BydHudRouteChange.NONE) refreshTurnOverlay()
    }

    /** Called every second while the presentation owner lives, even without incoming frames. */
    fun refreshTurnOverlay() {
        val next = synchronized(overlayLock) {
            val current = currentOverlay()
            if (current == publishedOverlay) return
            publishedOverlay = current
            current
        }
        overlayListener?.invoke(next)
    }

    private fun currentOverlay(): ClusterTurnGuidance? = synchronized(overlayLock) {
        overlayRoute.currentApple()?.let { apple ->
            // The following-turn preview: same icon mapping as the primary, no straight fallback
            // (0 = "not sent yet", and the card hides the block then).
            val second = apple.second
            val secondIcon = second?.let {
                BydClusterFrame.iconFor(it.type, it.drivingSide == 1)
            }?.takeIf { it != 0 } ?: 0
            val secondExit = second?.type?.takeIf { type -> type in 28..46 }?.let { type -> type - 27 } ?: 0
            ClusterTurnGuidance.from(BydClusterFrame.from(apple)).copy(
                arrivalEpochSeconds = apple.arrivalEpochSeconds,
                remainingSeconds = apple.remainingSeconds,
                remainingMeters = apple.remainingMeters,
                laneHighlight = apple.laneHighlight,
                lanes = apple.lanes,
                secondIcon = secondIcon,
                secondExit = secondExit,
            )
        }
    }

    /** The dashboard song setting changed; applies at once. */
    fun clusterSongChanged(enabled: Boolean) = BydClusterSong.settingChanged(enabled)

    /** The CarPlay call setting changed; applies at once. */
    fun carPlayCallsChanged(enabled: Boolean) = BydCarPlayCall.settingChanged(enabled)

    /** A CarPlay session became active; ready the call card so calls show without the watcher's start delay. */
    fun carPlaySessionStarted() = BydCarPlayCall.sessionStarted()

    /** The iPhone's current call, for the steering wheel's call keys. */
    fun carPlayCall(): CarPlayCallCard? = BydCarPlayCall.current()

    /** The dashboard song's "only when it changes" setting changed; applies at once. */
    fun clusterSongOnChangeChanged() = BydClusterSong.onChangeSettingChanged()

    /** A short note where the song shows on the dashboard; needs the same ADB access as the song. */
    fun dashboardNote(text: String, source: Int? = null) = BydClusterSong.note(text, source)

    /** Best effort while alive; Android does not guarantee callbacks before force-stop. */
    fun endNow(preserveTurnOverlay: Boolean = false) {
        standalone.clear(); hud.clear(); cluster.clear(); fceCluster.clear(); BydClusterSong.end(); BydCarPlayCall.end()
        // Only a wireless session replacement retains the card. Explicit controller close
        // and wired disconnect still clear it immediately.
        if (!preserveTurnOverlay) {
            synchronized(overlayLock) { overlayRoute.clear() }
            refreshTurnOverlay()
        } else {
            synchronized(overlayLock) { overlayRoute.holdAcrossDrop() }
        }
    }
}
