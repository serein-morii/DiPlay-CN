package com.shilapi.xcertplay

import android.os.Build

/**
 * Firmware builds whose cluster fission layers match the DiLink 5.1 layout in `common`.
 * Standalone HUD receiver compatibility is gated separately below.
 */
object DiLink51Firmware {
    /** The measured build: three 1920x720 fission layers. */
    const val FINGERPRINT = "BYD-AUTO/IVI/IVI:13/TP1A.220624.014/eng.build20260722.221155:user/release-keys"
    // Leopard 5 Ultra 2025, system 34.1.23.2604176.1: the same three 1920x720 fission layers, and its own
    // navigation switches between a full and a side map on the cluster (#301).
    const val LEOPARD5_FINGERPRINT = "BYD-AUTO/IVI/IVI:13/TP1A.220624.014/eng.build20260705.021352:user/release-keys"
    // Denza N9 2025: the same three fission layers, but 2560x720 (#301). The HUD's arrival-time field
    // (BydHudArrival) is enabled for the same firmware.
    const val DENZA_N9_FINGERPRINT = "BYD-AUTO/IVI/IVI:13/TP1A.220624.014/eng.build20260705.011226:user/release-keys" // OTA V1.8
    const val DENZA_N9_V19_FINGERPRINT = "BYD-AUTO/IVI/IVI:13/TP1A.220624.014/eng.build20260902.221210:user/release-keys" // OTA V1.9
    const val DENZA_N9_2609152_FINGERPRINT = "BYD-AUTO/IVI/IVI:13/TP1A.220624.014/eng.build20261115.181121:user/release-keys" // system 34.1.33.2609152.1
    val DENZA_N9_FINGERPRINTS: Set<String> = setOf(DENZA_N9_FINGERPRINT, DENZA_N9_V19_FINGERPRINT, DENZA_N9_2609152_FINGERPRINT)
    // BYD Tang L: a 2026-04-23 build on the same TP1A.220624.014 base, with the same three 1920x720
    // fission layers and the same verified receiver build 10601004 (0.2.21 diagnostic report).
    const val TANG_L_FINGERPRINT = "BYD-AUTO/IVI/IVI:13/TP1A.220624.014/eng.build20260423.233011:user/release-keys"

    /**
     * Builds whose cluster layers/layout are known to match.
     *
     * Exact builds only. Each OTA changes the build, and the car then gets the unknown-firmware path: the
     * plain layer, a stream sized for it and no Instrument theme. The N9 did on V1.9 (#301; its report
     * requested 2136x600 on the 2560x720 plain layer), and the other entries have the same limit. No display
     * dump from the N9's third build, 34.1.33.2609152.1, exists yet: if the shared layers are gone there,
     * DiLink51ClusterLayout.displayName finds none and nothing is drawn, which looks the same as the plain layer. Matching
     * the 2560x720 shared layers instead would need them to exist before the cluster stream is negotiated
     * (#981), which no N9 report shows yet.
     */
    val FINGERPRINTS: Set<String> = setOf(FINGERPRINT, LEOPARD5_FINGERPRINT, TANG_L_FINGERPRINT) + DENZA_N9_FINGERPRINTS

    /** Builds with a report or physical validation for the exact stock HUD receiver. */
    val HUD_RECEIVER_FINGERPRINTS: Set<String> = setOf(FINGERPRINT, TANG_L_FINGERPRINT)

    /**
     * The HUD receiver builds where the driver has to turn it on first. It replaces the usual HUD and dashboard
     * route, and no drive report from the Tang L shows yet that arrows and street names arrive that way (#1320).
     */
    val HUD_RECEIVER_OPT_IN_FINGERPRINTS: Set<String> = setOf(TANG_L_FINGERPRINT)

    /**
     * Builds that keep DiPlay's cluster layers while the iPhone sends no map; every other car gets its
     * cluster back after 15 s (#883). The Tang L had the hand-back before it had this layout and keeps it:
     * nothing has shown that its cluster recovers without it.
     */
    val CLUSTER_KEPT_WHEN_IDLE_FINGERPRINTS: Set<String> =
        setOf(FINGERPRINT, LEOPARD5_FINGERPRINT) + DENZA_N9_FINGERPRINTS

    fun supported(fingerprint: String = Build.FINGERPRINT): Boolean = fingerprint in FINGERPRINTS

    fun hudReceiverSupported(fingerprint: String = Build.FINGERPRINT): Boolean =
        fingerprint in HUD_RECEIVER_FINGERPRINTS

    fun hudReceiverNeedsOptIn(fingerprint: String = Build.FINGERPRINT): Boolean =
        fingerprint in HUD_RECEIVER_OPT_IN_FINGERPRINTS

    fun keepsClusterWhenIdle(fingerprint: String = Build.FINGERPRINT): Boolean =
        fingerprint in CLUSTER_KEPT_WHEN_IDLE_FINGERPRINTS
}
