package com.shilapi.xcertplay

import android.view.Surface
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CarPlayFrontWindowTest {
    private val front = CarPlayFrontWindow(1920, 1080, Surface.ROTATION_0, hideTopBar = true, hideBottomBar = true)

    // #1219: the system bars came back for the app in front.
    @Test fun aWindowShrunkByTheBarsTakesTheFrontWindow() {
        assertTrue(front.replaces(1920, 952, Surface.ROTATION_0, true, true))
        assertTrue(front.replaces(1800, 1080, Surface.ROTATION_0, true, true))
    }

    @Test fun theSameWindowNeedsNothing() {
        assertFalse(front.replaces(1920, 1080, Surface.ROTATION_0, true, true))
    }

    // #643: a reversing camera that hides the status bar grows the window; that case has its own handling.
    @Test fun aWindowThatGrewKeepsItsSize() {
        assertFalse(front.replaces(1920, 1120, Surface.ROTATION_0, true, true))
        assertFalse(front.replaces(2000, 952, Surface.ROTATION_0, true, true))
    }

    @Test fun aTurnedScreenKeepsItsWindow() {
        assertFalse(front.replaces(1920, 952, Surface.ROTATION_180, true, true))
        assertFalse(front.replaces(1080, 1080, Surface.ROTATION_90, true, true))
    }

    // Another bar setting changes the full window itself.
    @Test fun otherSavedBarsKeepTheWindow() {
        assertFalse(front.replaces(1920, 952, Surface.ROTATION_0, false, true))
        assertFalse(front.replaces(1920, 952, Surface.ROTATION_0, true, false))
    }

    @Test fun anUnmeasuredWindowIsLeftAlone() {
        assertFalse(front.replaces(0, 952, Surface.ROTATION_0, true, true))
        assertFalse(front.replaces(1920, 0, Surface.ROTATION_0, true, true))
    }
}
