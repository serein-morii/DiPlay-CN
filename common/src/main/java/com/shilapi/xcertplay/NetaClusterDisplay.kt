package com.shilapi.xcertplay

import android.os.Build
import android.view.Display
import com.shilapi.xcertplay.airplay.AirPlayDisplayConfig
import com.shilapi.xcertplay.airplay.AirPlayInsets
import com.shilapi.xcertplay.airplay.CarPlayClusterDisplay
import com.shilapi.xcertplay.airplay.SafeAreaRect

/**
 * Neta U (EP31H / hzep31, SA8155P, Android 9) instrument cluster:
 * DisplayId 2 (local:7), 1920x720, FLAG_PRESENTATION.
 * QNX renders the left/center cluster (speed, PRND, ADAS) and leaves a right-side card
 * area where Android Display 2 is visible through a transparent fullscreen window.
 */
internal object NetaClusterDisplay {
    const val PANEL_WIDTH = 1920
    const val PANEL_HEIGHT = 720

    // Right-side map card viewport on the 1920x720 cluster panel (multiple of 8 for H.264).
    const val CARD_LEFT = 1220
    const val CARD_TOP = 120
    const val CARD_WIDTH = 624
    const val CARD_HEIGHT = 480

    fun supported(
        device: String = Build.DEVICE,
        product: String = Build.PRODUCT,
        model: String = Build.MODEL,
    ): Boolean = device.contains("hzep31", ignoreCase = true) ||
        product.contains("hzep31", ignoreCase = true) ||
        model.contains("hzep31", ignoreCase = true)

    fun matches(displayId: Int, width: Int, height: Int, flags: Int): Boolean =
        displayId != Display.DEFAULT_DISPLAY &&
            (flags and Display.FLAG_PRESENTATION) != 0 &&
            width == PANEL_WIDTH && height == PANEL_HEIGHT

    fun matches(display: Display, width: Int, height: Int): Boolean =
        matches(display.displayId, width, height, display.flags)

    fun streamConfig(
        content: CarPlayClusterDisplay.Content,
        @Suppress("UNUSED_PARAMETER") safeAreaRect: SafeAreaRect? = null,
        markerXPercent: Int? = null,
        markerYPercent: Int? = null,
    ): AirPlayDisplayConfig = CarPlayClusterDisplay.config(
        CARD_WIDTH,
        CARD_HEIGHT,
        scalePercent = 100,
        horizontalStep = 0,
        verticalStep = 0,
        content = content,
        markerXPercent = markerXPercent,
        markerYPercent = markerYPercent,
        baseSafeArea = AirPlayInsets(top = 8, bottom = 8, left = 8, right = 8),
    )
}
