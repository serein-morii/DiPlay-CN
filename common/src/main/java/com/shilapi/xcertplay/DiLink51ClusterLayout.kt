package com.shilapi.xcertplay

import android.content.Context
import android.os.Build
import com.shilapi.xcertplay.airplay.AirPlayDisplayConfig
import com.shilapi.xcertplay.airplay.CarPlayClusterDisplay

/** Geometry measured against the stock full-map and right-hand side-card layers on this firmware. */
internal object DiLink51ClusterLayout {
    // The builds live in shared, next to the separate and smaller set the standalone HUD output uses.
    const val FINGERPRINT = DiLink51Firmware.FINGERPRINT
    const val LEOPARD5_FINGERPRINT = DiLink51Firmware.LEOPARD5_FINGERPRINT
    const val DENZA_N9_FINGERPRINT = DiLink51Firmware.DENZA_N9_FINGERPRINT
    const val DENZA_N9_V19_FINGERPRINT = DiLink51Firmware.DENZA_N9_V19_FINGERPRINT
    const val DENZA_N9_2609152_FINGERPRINT = DiLink51Firmware.DENZA_N9_2609152_FINGERPRINT
    val DENZA_N9_FINGERPRINTS = DiLink51Firmware.DENZA_N9_FINGERPRINTS
    const val TANG_L_FINGERPRINT = DiLink51Firmware.TANG_L_FINGERPRINT
    const val BASE = "fission_bg_XDJAScreenProjection"
    const val FULL = "shared_${BASE}_0"
    const val SIDE = "shared_${BASE}_1"
    private const val PREFS = "diplay_cluster_layout"

    enum class Theme(val label: String) {
        SCENARIO("Scenario · side map"), MAP("Map · full map"), SIMPLE("Simple · side map")
    }
    enum class Contrast(val label: String) {
        DEFAULT("Theme default"), LIGHT("Light background · dark instruments"), DARK("Dark background · light instruments")
    }
    data class Plan(
        val left: Int, val top: Int, val width: Int, val height: Int, val fullMap: Boolean,
        val streamWidth: Int = STREAM_WIDTH, val streamHeight: Int = STREAM_HEIGHT,
    ) {
        // Crop at native pixel scale around the centered car marker, retaining the bottom
        // of the map. The iPhone's stream size never changes when the driver changes themes.
        val sourceLeft: Int get() = (streamWidth - width) / 2
        val sourceTop: Int get() = streamHeight - height
    }
    const val STREAM_WIDTH = 1920
    const val STREAM_HEIGHT = 720
    // The N9 cluster is wider; its stream matches the cluster so the crop stays at native scale.
    const val N9_STREAM_WIDTH = 2560

    /**
     * The stock side map is 600x720 against the cluster's right edge on both widths, not scaled with the
     * cluster: measured at x=1320 on the 1920x720 cluster, and at x=1960 on the Denza N9 (#301). The N9's
     * launchermap dumps (OTA V1.8 and V1.9) show `MeterSmallScreenActivity` filling the 2560x720 cluster,
     * with its `MapSurfaceView` at x=1960..2560, full height. Its 720 px `mask_layout` from x=1900 is most
     * likely the stock map's faded edge. DiPlay draws no fade, as on the 1920 cluster.
     */
    const val SIDE_WIDTH = 600
    // DiLink 5.1 retains its measured native-size stream and bottom-centered crop.
    // DiLink 5's marker safe area and scale controls must not alter this profile.
    fun streamConfig(width: Int = STREAM_WIDTH, height: Int = STREAM_HEIGHT): AirPlayDisplayConfig =
        CarPlayClusterDisplay.config(width, height, scalePercent = 100).copy(safeArea = null)

    fun supported(fingerprint: String = Build.FINGERPRINT): Boolean = DiLink51Firmware.supported(fingerprint)

    /**
     * The stream size for this firmware's cluster layers, known before the cluster display appears: CarPlay
     * negotiates the cluster stream ahead of the display (#981), and the N9's layers are 2560x720 (#301).
     */
    fun streamSize(fingerprint: String = Build.FINGERPRINT): Pair<Int, Int> =
        if (fingerprint in DENZA_N9_FINGERPRINTS) N9_STREAM_WIDTH to STREAM_HEIGHT else STREAM_WIDTH to STREAM_HEIGHT
    fun theme(context: Context): Theme = Theme.entries.firstOrNull {
        it.name == context.getSharedPreferences(PREFS, 0).getString("theme", null)
    } ?: Theme.SCENARIO
    fun saveTheme(context: Context, theme: Theme) {
        context.getSharedPreferences(PREFS, 0).edit().putString("theme", theme.name).apply()
    }
    fun automatic(context: Context): Boolean = supported() && context.getSharedPreferences(PREFS, 0).getBoolean("automatic", false)
    fun saveAutomatic(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS, 0).edit().putBoolean("automatic", enabled).apply()
    }
    fun contrast(context: Context): Contrast = Contrast.entries.firstOrNull {
        it.name == context.getSharedPreferences(PREFS, 0).getString("contrast", null)
    } ?: Contrast.DEFAULT
    fun saveContrast(context: Context, contrast: Contrast) {
        context.getSharedPreferences(PREFS, 0).edit().putString("contrast", contrast.name).apply()
    }
    fun dark(context: Context, theme: Theme = theme(context)): Boolean = when (contrast(context)) {
        Contrast.DEFAULT -> theme == Theme.SIMPLE
        Contrast.LIGHT -> false
        Contrast.DARK -> true
    }

    fun displayName(names: List<String>, fingerprint: String, theme: Theme): String? {
        if (supported(fingerprint)) {
            // Never substitute the full layer for a missing side layer: that hides Scenario/Simple.
            return (if (theme == Theme.MAP) FULL else SIDE).takeIf { it in names }
        }
        // Preserve PR #5's selection order on DiLink 5 and all unverified firmware.
        return names.firstOrNull { it == BASE }
            ?: names.firstOrNull { it.contains(BASE) && it.endsWith("_0") }
            ?: names.firstOrNull { it.contains(BASE) }
    }

    fun plan(width: Int, height: Int, theme: Theme): Plan? {
        if (height != STREAM_HEIGHT || (width != STREAM_WIDTH && width != N9_STREAM_WIDTH)) return null
        return if (theme == Theme.MAP) {
            // Protect speed/status and gear/range. Bottom-aligned cropping keeps the car marker
            // inside this viewport even when the phone app ignores safe-area insets. The N9 uses
            // the same bands across its wider cluster.
            Plan(0, 144, width, 480, true, width, height)
        } else Plan(width - SIDE_WIDTH, 0, SIDE_WIDTH, height, false, width, height)
    }
}
