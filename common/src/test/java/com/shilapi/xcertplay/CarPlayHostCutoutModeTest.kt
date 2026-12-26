package com.shilapi.xcertplay

import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.SeekBar
import android.widget.Switch
import com.shilapi.xcertplay.host.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode

// #1224: on Android 9 to 14 the CarPlay window stayed out of the notch strip, which showed black even with
// "Fit around notch and rounded corners" on.
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
@LooperMode(LooperMode.Mode.PAUSED)
class CarPlayHostCutoutModeTest {
    @Test fun withTheFitOnAFullScreenWindowFillsTheNotchStrip() {
        val activity = activity(fit = true)
        applyFullscreenMode(activity)
        assertEquals(WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES, cutoutMode(activity))
    }

    @Test fun withTheFitOffTheWindowStaysOutOfTheNotch() {
        val activity = activity(fit = false)
        applyFullscreenMode(activity)
        assertEquals(WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_DEFAULT, cutoutMode(activity))
    }

    @Test fun aShownSystemBarTakesTheWindowOutOfTheNotch() {
        assertLeavesTheNotch { set(it, "hideTopBar", false) }
    }

    // Both send CarPlay no safe area, so its dock and buttons would sit under the notch.
    @Test fun squareCornersTakeTheWindowOutOfTheNotch() {
        assertLeavesTheNotch { set(it, "mainDisplayDisableSafeArea", true) }
    }

    @Test fun theIphoneCornerMaskTakesTheWindowOutOfTheNotch() {
        assertLeavesTheNotch { set(it, "blackCornerRadiusDp", CarPlayBlackCornerOverlay.IPHONE_MASK) }
    }

    // Settings → Advanced → Display (experimental) → Turn CarPlay with the screen without reconnecting: its
    // square canvas has no room for the safe area either.
    @Test fun turningWithTheScreenTakesTheWindowOutOfTheNotch() {
        assertLeavesTheNotch { CarPlayRotation.setEnabled(it, true) }
    }

    @Test fun turningWithTheScreenOffLetsTheWindowFillTheNotchStripAgain() {
        val activity = activity(fit = true)
        CarPlayRotation.setEnabled(activity, true)
        applyFullscreenMode(activity)
        assertEquals(WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_DEFAULT, cutoutMode(activity))
        CarPlayRotation.setEnabled(activity, false)
        applyFullscreenMode(activity)
        assertEquals(WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES, cutoutMode(activity))
    }

    // A decoder that rejects the square leaves the session on the plain canvas, which still gets the fitted safe
    // area: on Android 15+ the window is in the notch strip whatever this window asks for.
    @Test fun turningWithTheScreenLeavesTheFittedSafeAreaToThePlainCanvas() {
        val activity = activity(fit = true)
        CarPlayRotation.setEnabled(activity, true)
        assertTrue(fitsScreenShape(activity))
    }

    // Harman full screen returns before the bars are looked at, so it must not keep the mode it found: later
    // changes (square corners, the mask, turning with the screen) would no longer take the window back out.
    @Test fun harmanFullScreenTakesTheWindowOutOfTheNotch() {
        assertLeavesTheNotch { set(it, "harmanFullscreenEnabled", true) }
    }

    private fun assertLeavesTheNotch(change: (CarPlayHostActivity) -> Unit) {
        val activity = activity(fit = true)
        applyFullscreenMode(activity)
        assertEquals(WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES, cutoutMode(activity))
        change(activity)
        applyFullscreenMode(activity)
        assertEquals(WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_DEFAULT, cutoutMode(activity))
    }

    @Test fun turningTheFitOffTakesTheWindowOutOfTheNotchAgain() {
        val activity = activity(fit = true)
        applyFullscreenMode(activity)
        AirPlayPersistence.saveFitScreenShape(activity, false)
        applyFullscreenMode(activity)
        assertEquals(WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_DEFAULT, cutoutMode(activity))
    }

    // The in-session menu moves the window as soon as the fit rule flips, so its size has settled before Save and
    // Save reconnects once. Cancel must put the window back.
    @Test fun squareCornersInTheMenuMoveTheWindowAtOnceAndCancelPutsItBack() {
        val activity = activity(fit = true)
        val section = openSafeAreaSection(activity)
        val squareCorners = views(section).filterIsInstance<Switch>()
            .single { it.contentDescription == activity.getString(R.string.rect_fill_disable_safe_area_description) }

        squareCorners.performClick()
        assertEquals(WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_DEFAULT, cutoutMode(activity))
        squareCorners.performClick()
        assertEquals(WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES, cutoutMode(activity))

        squareCorners.performClick()
        invoke(activity, "restoreSettingsBaseline")
        assertEquals(WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES, cutoutMode(activity))
    }

    @Test fun theIphoneMaskInTheMenuMovesTheWindowAtOnceAndCancelPutsItBack() {
        val activity = activity(fit = true)
        val corners = views(openSafeAreaSection(activity)).filterIsInstance<SeekBar>()
            .single { it.max == CarPlayBlackCornerOverlay.RADII_DP.lastIndex }
        fun choose(radius: Int) = shadowOf(corners).onSeekBarChangeListener
            .onProgressChanged(corners, CarPlayBlackCornerOverlay.RADII_DP.indexOf(radius), true)

        choose(CarPlayBlackCornerOverlay.IPHONE_MASK)
        assertEquals(WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_DEFAULT, cutoutMode(activity))
        choose(24)
        assertEquals(WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES, cutoutMode(activity))

        choose(CarPlayBlackCornerOverlay.IPHONE_MASK)
        invoke(activity, "restoreSettingsBaseline")
        assertEquals(WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES, cutoutMode(activity))
    }

    /** The menu's Safe area section, opened on a window that already fills the notch strip. */
    private fun openSafeAreaSection(activity: CarPlayHostActivity): View {
        invoke(activity, "loadPersistedSettings")
        applyFullscreenMode(activity)
        assertEquals(WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES, cutoutMode(activity))
        set(activity, "settingsBaseline", invoke(activity, "captureSettingsBaseline")!!)
        return invoke(activity, "buildSafeAreaSection") as View
    }

    private fun views(view: View): Sequence<View> = sequence {
        yield(view)
        if (view is ViewGroup) for (index in 0 until view.childCount) yieldAll(views(view.getChildAt(index)))
    }

    private fun activity(fit: Boolean): CarPlayHostActivity =
        Robolectric.buildActivity(CarPlayHostActivity::class.java).get().also {
            AirPlayPersistence.saveFitScreenShape(it, fit)
        }

    private fun invoke(activity: CarPlayHostActivity, name: String): Any? =
        CarPlayHostActivity::class.java.getDeclaredMethod(name).apply { isAccessible = true }.invoke(activity)

    private fun applyFullscreenMode(activity: CarPlayHostActivity) {
        invoke(activity, "applyFullscreenMode")
    }

    private fun fitsScreenShape(activity: CarPlayHostActivity): Boolean = invoke(activity, "fitsScreenShape") as Boolean

    private fun cutoutMode(activity: CarPlayHostActivity): Int = activity.window.attributes.layoutInDisplayCutoutMode

    private fun set(activity: CarPlayHostActivity, name: String, value: Any) {
        CarPlayHostActivity::class.java.getDeclaredField(name).apply { isAccessible = true }.set(activity, value)
    }
}
