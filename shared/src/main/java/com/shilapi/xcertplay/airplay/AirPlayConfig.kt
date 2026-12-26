package com.shilapi.xcertplay.airplay

/** Display insets in pixels, used for CarPlay viewArea and safeArea declarations. */
data class AirPlayInsets(
    val top: Int = 0,
    val bottom: Int = 0,
    val left: Int = 0,
    val right: Int = 0,
)

/** One display advertised to the phone in /info. */
data class AirPlayDisplayConfig(
    val widthPixels: Int,
    val heightPixels: Int,
    val widthPhysicalMm: Int? = null,
    val heightPhysicalMm: Int? = null,
    val fps: Int = 60,
    val primaryInputDevice: Int = 1,
    val viewArea: AirPlayInsets? = null,
    val safeArea: AirPlayInsets? = null,
    val safeAreaDrawOutside: Boolean? = null,
    val initialUrl: String? = null,
    /** Display feature bits; null keeps the main-screen default (high-fidelity touch and knobs). */
    val features: Int? = null,
    /**
     * The view areas CarPlay may use on this display, or null for the whole display as one area. With
     * several, the car moves CarPlay between them with updateViewArea, without reconnecting.
     */
    val viewAreas: List<AirPlayViewArea>? = null,
    /** The area CarPlay starts in, an index into [viewAreas]. */
    val initialViewArea: Int = 0,
    /**
     * When true, CarPlay video stream fills the entire display with right-angled corners.
     * With corner masks advertised, iOS sends an unclipped rectangular video stream alongside
     * corner mask PNG assets for blending. On rectangular vehicle screens, advertising true allows
     * the video stream to fill the entire display as right angles without requiring additional clipping.
     */
    val mainDisplayCornerMasks: Boolean? = null,
    /** Separately opt into iOS's genuine corner-mask PNG stream (not the old square-corner mode). */
    val useIphoneCornerMask: Boolean = false,
    /** When true, do not declare safeArea in viewAreas dictionary to avoid conflict with cornerMasks. */
    val mainDisplayDisableSafeArea: Boolean = (mainDisplayCornerMasks == true),
)

/**
 * A rectangle of the display's stream that CarPlay can draw in, and optionally the edge for its dock
 * ([AirPlayInfoPlist.DOCK_EDGE_DRIVER_SIDE] or [AirPlayInfoPlist.DOCK_EDGE_BOTTOM]; null leaves it to
 * the iPhone).
 */
data class AirPlayViewArea(
    val width: Int,
    val height: Int,
    val originX: Int = 0,
    val originY: Int = 0,
    val dockEdge: Int? = null,
)

/** One OEM homescreen icon. */
data class AirPlayIcon(
    val widthPixels: Int,
    val heightPixels: Int,
    val data: ByteArray,
)

/** Immutable accessory configuration consumed by the AirPlay session server. */
data class AirPlayConfig(
    val deviceName: String,
    val deviceId: String,
    val btMac: String,
    val sourceVersion: String,
    val main: AirPlayDisplayConfig,
    val cluster: AirPlayDisplayConfig? = null,
    val rightHandDrive: Boolean = false,
    val port: Int = 7000,
    val entertainmentSampleRate: Int = 48000,
    val hevc: Boolean = false,
    val disableAudioOutput: Boolean = false,
    /**
     * Media over Bluetooth: the /info declaration omits every media audio format and the media
     * handler declines any media SETUP, so the iPhone keeps music on its A2DP link with the car
     * while navigation prompts, alerts, calls and Siri still stream through CarPlay. Inert when
     * [disableAudioOutput] removes CarPlay audio entirely.
     */
    val mediaOverBluetooth: Boolean = false,
    val microphone: Boolean = false,
    /**
     * Whether to offer Opus alongside PCM for the microphone. Both platform and bundled software
     * encoding count toward [com.shilapi.xcertplay.media.OpusEncoderSupport]; an older Android
     * version or absent MediaCodec encoder alone must not remove the wireless Opus formats.
     */
    val microphoneOpus: Boolean = true,
    val manufacturer: String = "xcertplay",
    val model: String = "xcertplay",
    val oemLabel: String = "xcertplay",
    val icons: List<AirPlayIcon> = emptyList(),
    /** iOS 27 video in car (see [VideoInCar]); video plays only while [VideoInCar.allowed]. */
    val videoInCar: Boolean = false,
    /**
     * CarPlay's main buffered audio (see [BufferedAudioStream]): apps that support it send music
     * ahead of time over TCP, so short Wi-Fi gaps do not interrupt it.
     */
    val mainBufferedAudio: Boolean = false,
    /**
     * Over USB the iPhone sent navigation prompts as 8 kHz PCM, the lowest rate offered for the
     * default stream (#148, #341). When set, 8 and 16 kHz are not offered for default and alert audio.
     */
    val speechWithout8And16Khz: Boolean = false,
    /**
     * Calls arrive as a narrowband vocoder stream (8 kHz on the test car, `vocoderInfo`), which DiPlay otherwise
     * plays through a 48 kHz Opus stream. When set, the call's output offer is PCM at 8, 16, 24 and 32 kHz only,
     * so the iPhone picks the call's own rate, as the stock CarPlay receiver does. The call's microphone offer is
     * restricted the same way, because the iPhone picks one format for both directions.
     */
    val callAtCallRate: Boolean = false,
    /**
     * Declares Fast Forward and Rewind in the media HID device, so a steering-wheel long press can seek
     * ([CarPlayMediaButton.FAST_FORWARD], [CarPlayMediaButton.REWIND]). Off, the media descriptor is the one
     * every earlier version sent. Experimental: whether the iPhone seeks on these usages is untested (#1190).
     */
    val mediaSeekKeys: Boolean = false,
    /**
     * Declare uiAppearanceMode, uiAppearanceSetting, mapAppearanceMode and mapAppearanceSetting (all 0, automatic)
     * on every display in /info. A 2023 Tang (platform 21) needed them to follow the head unit's day/night theme
     * (#346). While they were declared, CarPlay on a 2024 Yuan Plus (iOS 18) did not follow setNightMode, and on a
     * Harman head unit (iOS 26) only the map followed it (#1159, #1021). On by default since 0.2.16; off, the
     * display entries carry no appearance fields, as in 0.2.15.
     */
    val declareAutomaticAppearance: Boolean = true,
    /**
     * Bound the control connections the listener keeps and close one that has not passed pair-verify in time
     * (see [com.shilapi.xcertplay.network.AirPlayConnectionLimits]). Experimental and off by default: it has
     * not run on a car over USB yet, and over Wi-Fi only together with other changes. Off, the listener takes every connection and keeps it
     * until the peer or the session closes it, as every earlier version did.
     */
    val limitControlConnections: Boolean = false,
) {
    val usesCarBluetoothForMusic: Boolean get() = disableAudioOutput || mediaOverBluetooth
}

/** The offer, SETUP and controls must all honor the user's audio-output setting. */
internal val AirPlayConfig.bufferedAudioOutputEnabled: Boolean
    get() = mainBufferedAudio && !usesCarBluetoothForMusic

/**
 * The offer for one session's transport. Calls at the call's own rate apply to wired sessions only: over
 * Wi-Fi the PCM-only call offer made the iPhone keep all CarPlay audio, music and prompts included, on
 * itself, and with the usual offer it opened the music stream at once (docs/BYD_NAVIGATION.md).
 */
fun AirPlayConfig.forTransport(wireless: Boolean): AirPlayConfig =
    if (wireless && callAtCallRate) copy(callAtCallRate = false) else this
