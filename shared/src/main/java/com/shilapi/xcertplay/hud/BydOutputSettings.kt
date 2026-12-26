package com.shilapi.xcertplay.hud

import android.content.Context
import com.shilapi.xcertplay.DiLink51Firmware
import com.shilapi.xcertplay.transport.EvChargingConnectors

/**
 * One user switch for BYD navigation output. On the tested car the windshield HUD mirrors what the
 * instrument cluster receives, so separate HUD/cluster switches cannot behave independently.
 */
object BydOutputSettings {
    private const val PREFS = "diplay_byd_outputs"
    private const val KEY_ENABLED = "navigation_enabled"
    private const val KEY_CLUSTER_STREAM_PAUSE = "cluster_stream_pause"
    private const val KEY_CLUSTER_PROJECTION_SHAPE = "cluster_projection_shape"
    private const val KEY_BATTERY_TO_IPHONE = "battery_to_iphone"
    private const val KEY_LOW_CHARGE_PERCENT = "low_charge_percent"
    private const val KEY_CHARGING_CONNECTORS = "charging_connectors"
    private const val KEY_WHEEL_SPEED_TO_IPHONE = "wheel_speed_to_iphone"
    private const val KEY_VIDEO_WHILE_PARKED = "video_while_parked"
    private const val KEY_CLUSTER_SONG = "cluster_song"
    private const val KEY_CLUSTER_SONG_ON_CHANGE = "cluster_song_on_change"
    private const val KEY_CLUSTER_SONG_GATE = "cluster_song_gate"
    private const val KEY_CLUSTER_SONG_ARTIST = "cluster_song_artist"
    private const val KEY_CLUSTER_SONG_WORKER = "cluster_song_worker_experimental"
    private const val KEY_HUD_SONG = "hud_song"
    private const val KEY_CARPLAY_CALLS = "carplay_calls"
    private const val KEY_CARPLAY_CALL_CONTROLS = "carplay_call_controls_experimental"
    private const val KEY_PHONE_AUDIO_ROUTE = "phone_audio_route_experimental"
    private const val KEY_PHONE_AUDIO_ROUTE_APPS = "phone_audio_route_apps_experimental"
    private const val KEY_FCE_CLUSTER = "fce_cluster_guidance_experimental"
    private const val KEY_OEM_CLUSTER_HOLD = "oem_cluster_hold"
    private const val KEY_DIRECT_HUD = "direct_hud_experimental"
    private const val KEY_LEGACY_VEHICLE_PROBE = "legacy_vehicle_probe"
    const val DEFAULT_LOW_CHARGE_PERCENT = 20
    val lowChargePresets = listOf(10, 15, 20, 25, 30)

    fun enabled(context: Context): Boolean = prefs(context).getBoolean(KEY_ENABLED, true)

    fun setEnabled(context: Context, enabled: Boolean) = prefs(context).edit().putBoolean(KEY_ENABLED, enabled).apply()

    /** Ask the iPhone to stop drawing the cluster map while the cluster hides it (needs ADB over network). */
    fun clusterStreamPause(context: Context): Boolean = prefs(context).getBoolean(KEY_CLUSTER_STREAM_PAUSE, false)

    fun setClusterStreamPause(context: Context, enabled: Boolean) =
        prefs(context).edit().putBoolean(KEY_CLUSTER_STREAM_PAUSE, enabled).apply()

    /**
     * How the CarPlay map is projected on the cluster: half screen (default) keeps the cluster's own
     * speed and status readouts beside the map, full screen lets the map fill it.
     *
     * DiPlay switches the cluster to half screen whenever the map appears, which overrides the shape
     * picked on the car, so the choice lives here. The setting is not DiLink 3 specific: a DiLink 4.0
     * cluster asks for the same one (#728).
     */
    fun clusterProjectionShape(context: Context): BydClusterProjectionShape {
        val saved = prefs(context).getString(KEY_CLUSTER_PROJECTION_SHAPE, null)
        return BydClusterProjectionShape.entries.firstOrNull { it.key == saved } ?: BydClusterProjectionShape.HALF
    }

    fun setClusterProjectionShape(context: Context, shape: BydClusterProjectionShape) =
        prefs(context).edit().putString(KEY_CLUSTER_PROJECTION_SHAPE, shape.key).apply()

    /** Head units whose cluster shape DiPlay can set today: DiLink 3 takes the AutoContainer commands. */
    fun projectionShapeAvailable(context: Context): Boolean =
        BydAmapAdapter.find { packageName -> installed(context, packageName) } == BydAmapAdapter.DILINK3

    /** Tell the iPhone the car's charge and range (needs ADB over network); applies on the next connection. */
    fun batteryToIphone(context: Context): Boolean = prefs(context).getBoolean(KEY_BATTERY_TO_IPHONE, false)

    fun setBatteryToIphone(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_BATTERY_TO_IPHONE, enabled).commit()
    }

    /** Default mode uses the DiLink 5.0 addresses; legacy mode exposes only fields its saved probe confirmed. */
    fun batteryToIphoneActive(context: Context): Boolean =
        batteryToIphone(context) && supportedInSelectedMode(context) { it.batterySupported }

    /** The charging inlets the iPhone is told about; applies on the next connection. */
    fun chargingConnectors(context: Context): EvChargingConnectors =
        prefs(context).getString(KEY_CHARGING_CONNECTORS, null)
            ?.let { saved -> EvChargingConnectors.entries.firstOrNull { it.name == saved } }
            ?: EvChargingConnectors.CCS2_TYPE2

    fun setChargingConnectors(context: Context, connectors: EvChargingConnectors) {
        prefs(context).edit().putString(KEY_CHARGING_CONNECTORS, connectors.name).commit()
    }

    /** Send wheel speed and gear with the car's GPS (needs ADB over network); applies on the next connection. */
    fun wheelSpeedToIphone(context: Context): Boolean = prefs(context).getBoolean(KEY_WHEEL_SPEED_TO_IPHONE, false)

    fun setWheelSpeedToIphone(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_WHEEL_SPEED_TO_IPHONE, enabled).commit()
    }

    fun wheelSpeedToIphoneActive(context: Context): Boolean =
        wheelSpeedToIphone(context) && supportedInSelectedMode(context) { it.motionSupported }
    /** Offer iOS 27 video in car, played only while the gear reads P (needs ADB over network). */
    fun videoWhileParked(context: Context): Boolean = prefs(context).getBoolean(KEY_VIDEO_WHILE_PARKED, false)

    fun setVideoWhileParked(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_VIDEO_WHILE_PARKED, enabled).commit()
    }

    /** Show the CarPlay song in the dashboard's music card (needs ADB over network); applies at once. */
    fun clusterSong(context: Context): Boolean = prefs(context).getBoolean(KEY_CLUSTER_SONG, false)

    fun setClusterSong(context: Context, enabled: Boolean) =
        prefs(context).edit().putBoolean(KEY_CLUSTER_SONG, enabled).apply()

    /**
     * Open the gate so the dashboard music card appears. DiPlay writes the song to the instrument
     * cluster (device 1007), but BYD's card stays hidden until the car's media stack has been opened
     * once; opening the gate launches the media app, which briefly covers the screen and then returns
     * to DiPlay. Off keeps the write but the card may stay hidden unless the media stack was already
     * active. Applies at once. Defaults on so the song keeps showing as before.
     */
    fun clusterSongGate(context: Context): Boolean = prefs(context).getBoolean(KEY_CLUSTER_SONG_GATE, false)

    fun setClusterSongGate(context: Context, enabled: Boolean) =
        prefs(context).edit().putBoolean(KEY_CLUSTER_SONG_GATE, enabled).apply()

    /** Show CarPlay calls on the dashboard and HUD like BYD's CarPlay app (needs ADB over network); applies at once. */
    fun carPlayCalls(context: Context): Boolean = prefs(context).getBoolean(KEY_CARPLAY_CALLS, false)

    fun setCarPlayCalls(context: Context, enabled: Boolean) =
        prefs(context).edit().putBoolean(KEY_CARPLAY_CALLS, enabled).apply()

    /** Unverified DiLink 3 call/voice/media key handling requires a separate explicit opt-in. */
    fun carPlayCallControls(context: Context): Boolean =
        prefs(context).getBoolean(KEY_CARPLAY_CALL_CONTROLS, false)

    fun setCarPlayCallControls(context: Context, enabled: Boolean) =
        prefs(context).edit().putBoolean(KEY_CARPLAY_CALL_CONTROLS, enabled).apply()

    /**
     * Hold a Telecom call during CarPlay calls so the car's own phone audio state, and its echo canceller,
     * handle the call. Replaces DiPlay's own canceller for those calls; applies at the next call.
     */
    fun phoneAudioRoute(context: Context): Boolean = prefs(context).getBoolean(KEY_PHONE_AUDIO_ROUTE, false)

    fun setPhoneAudioRoute(context: Context, enabled: Boolean) =
        prefs(context).edit().putBoolean(KEY_PHONE_AUDIO_ROUTE, enabled).apply()

    /** The same for voice-over-IP calls in other apps; only calls that record from VOICE_COMMUNICATION qualify. */
    fun phoneAudioRouteApps(context: Context): Boolean = prefs(context).getBoolean(KEY_PHONE_AUDIO_ROUTE_APPS, false)

    fun setPhoneAudioRouteApps(context: Context, enabled: Boolean) =
        prefs(context).edit().putBoolean(KEY_PHONE_AUDIO_ROUTE_APPS, enabled).apply()

    /** "Title — Artist" on the dashboard's music card (the default), or the title alone; the HUD line is unchanged. */
    fun clusterSongArtist(context: Context): Boolean = prefs(context).getBoolean(KEY_CLUSTER_SONG_ARTIST, true)
    fun setClusterSongArtist(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_CLUSTER_SONG_ARTIST, enabled).apply()
    }

    /**
     * Experimental, off by default: Dashboard song writes through one long-running ADB writer and takes the
     * music-source ID from the car's SDK. Off keeps the one-shot writer with the source ID used since 0.2.9.
     */
    fun clusterSongWorker(context: Context): Boolean = prefs(context).getBoolean(KEY_CLUSTER_SONG_WORKER, false)
    fun setClusterSongWorker(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_CLUSTER_SONG_WORKER, enabled).apply()
    }

    /** Show a new song on the dashboard for a few seconds only, then an empty card. */
    fun clusterSongOnChange(context: Context): Boolean = prefs(context).getBoolean(KEY_CLUSTER_SONG_ON_CHANGE, false)

    fun setClusterSongOnChange(context: Context, enabled: Boolean) =
        prefs(context).edit().putBoolean(KEY_CLUSTER_SONG_ON_CHANGE, enabled).apply()

    fun videoWhileParkedActive(context: Context): Boolean =
        videoWhileParked(context) && supportedInSelectedMode(context) { it.gearSupported }

    /**
     * Use addresses saved by the legacy head-unit probe. Existing installations with a saved probe
     * migrate to this mode; a fresh installation stays on the default DiLink 5.0 path.
     */
    fun legacyVehicleProbe(context: Context): Boolean {
        val settings = prefs(context)
        return if (settings.contains(KEY_LEGACY_VEHICLE_PROBE)) {
            settings.getBoolean(KEY_LEGACY_VEHICLE_PROBE, false)
        } else {
            BydVehicleFieldStore.load(context) != null
        }
    }

    fun setLegacyVehicleProbe(context: Context, enabled: Boolean) {
        check(prefs(context).edit().putBoolean(KEY_LEGACY_VEHICLE_PROBE, enabled).commit()) {
            "Could not persist BYD vehicle-data mode"
        }
    }

    /** Optional title/lyrics when navigation is absent; only the verified HUD output can send it. */
    fun hudSong(context: Context): Boolean = prefs(context).getBoolean(KEY_HUD_SONG, false)
    fun setHudSong(context: Context, enabled: Boolean) =
        prefs(context).edit().putBoolean(KEY_HUD_SONG, enabled).apply()

    /** OEM changes require an explicit selection; fresh installations leave the stock map alone. */
    fun oemClusterHold(context: Context): BydOemClusterHold {
        val settings = prefs(context)
        BydOemClusterHold.fromName(settings.getString(KEY_OEM_CLUSTER_HOLD, null))?.let { return it }
        return if (settings.getBoolean("oem_cluster_freeze", false)) BydOemClusterHold.PACKAGE
            else BydOemClusterHold.OFF
    }
    fun setOemClusterHold(context: Context, hold: BydOemClusterHold) =
        prefs(context).edit().putString(KEY_OEM_CLUSTER_HOLD, hold.name).apply()

    /** At or below this charge the iPhone gets the low-range warning. */
    fun lowChargePercent(context: Context): Int = prefs(context).getInt(KEY_LOW_CHARGE_PERCENT, DEFAULT_LOW_CHARGE_PERCENT)

    fun setLowChargePercent(context: Context, percent: Int) =
        prefs(context).edit().putInt(KEY_LOW_CHARGE_PERCENT, percent).apply()

    fun standaloneHudAvailable(context: Context): Boolean = BydStandaloneHudOutput.available(context)

    /** Whether this car has the verified HUD receiver but needs [directHud] before DiPlay uses it. */
    fun directHudOffered(context: Context): Boolean =
        DiLink51Firmware.hudReceiverNeedsOptIn() && BydStandaloneHudOutput.supported(context)

    /**
     * Opt-in for the stock HUD receiver on [DiLink51Firmware.HUD_RECEIVER_OPT_IN_FINGERPRINTS]. It replaces the
     * usual HUD and dashboard outputs; turning it on applies at the next connection.
     */
    fun directHud(context: Context): Boolean = prefs(context).getBoolean(KEY_DIRECT_HUD, false)

    fun setDirectHud(context: Context, enabled: Boolean) =
        prefs(context).edit().putBoolean(KEY_DIRECT_HUD, enabled).apply()

    /** False only where the receiver needs [directHud] and it is off. Says nothing about the receiver itself. */
    internal fun standaloneHudAllowed(context: Context): Boolean =
        !DiLink51Firmware.hudReceiverNeedsOptIn() || directHud(context)

    fun standaloneHudDiagnosticReport(context: Context): String = BydStandaloneHudOutput.diagnostics(context)

    /** The report's "Dashboard song:" line: these settings, the gate, ADB access and the last write (#1110). */
    fun clusterSongDiagnosticReport(context: Context): String = BydClusterSong.report(context.applicationContext)

    /** Whether the head unit has a BYD navigation receiver. This says nothing about ADB vehicle data. */
    fun navigationAvailable(context: Context): Boolean = navigationReceivers(context).isNotEmpty()

    /**
     * The navigation receivers this head unit has, by package (#1196): the standalone HUD receiver on its
     * tested firmware, the AMap cluster adapters (com.byd.amapservice, com.example.amapservice) and the
     * SOME/IP gateway that feeds the windshield HUD.
     */
    fun navigationReceivers(context: Context): List<String> = buildList {
        if (BydStandaloneHudOutput.available(context)) add(BydStandaloneHudOutput.RECEIVER_PACKAGE)
        BydAmapAdapter.entries.filter { installed(context, it.packageName) }.forEach { add(it.packageName) }
        if (installed(context, NavigationOutputLines.SOMEIP_PACKAGE)) add(NavigationOutputLines.SOMEIP_PACKAGE)
    }

    /** Whether the head unit has the FCE vehicle-property service that feeds its cluster's navigation view. */
    fun fceClusterAvailable(): Boolean = FceClusterBridge.available()

    /**
     * Opt-in for [FceClusterBridge]: it writes vendor vehicle properties whose meaning was confirmed on one
     * car only, and another head unit with the same service could read them differently.
     */
    fun fceCluster(context: Context): Boolean = prefs(context).getBoolean(KEY_FCE_CLUSTER, false)

    fun setFceCluster(context: Context, enabled: Boolean) =
        prefs(context).edit().putBoolean(KEY_FCE_CLUSTER, enabled).apply()

    /** Whether the head unit has a BYD navigation receiver or is a BYD head unit, so settings can show navigation/map options. */
    fun available(context: Context): Boolean =
        navigationAvailable(context) ||
            installed(context, "com.byd.carsettings") ||
            installed(context, "com.byd.appmgr") ||
            installed(context, "com.byd.deviceinfo") ||
            installed(context, "com.byd.service") ||
            android.os.Build.FINGERPRINT.contains("BYD", ignoreCase = true) ||
            android.os.Build.BRAND.contains("BYD", ignoreCase = true) ||
            android.os.Build.MANUFACTURER.contains("BYD", ignoreCase = true) ||
            android.os.Build.PRODUCT.contains("BYD", ignoreCase = true) ||
            android.os.Build.DEVICE.contains("BYD", ignoreCase = true)

    private fun installed(context: Context, pkg: String): Boolean =
        runCatching { context.packageManager.getPackageInfo(pkg, 0) }.isSuccess

    private fun supportedInSelectedMode(
        context: Context,
        supported: (BydVehicleCapabilities) -> Boolean,
    ): Boolean = !legacyVehicleProbe(context) || BydVehicleFieldStore.load(context)?.let(supported) == true

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
