package com.shilapi.xcertplay

import android.content.Context
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "en")
class NavigationWidgetDistanceTest {
    private val context: Context = RuntimeEnvironment.getApplication()

    private fun distance(meters: Long) = NavigationWidgetUpdater.distance(context, meters)

    @Test fun distancesKeepTheirUsualForm() {
        assertEquals("0 m", distance(0))
        assertEquals("990 m", distance(994))
        assertEquals("1.5 km", distance(1_530))
        assertEquals("9.9 km", distance(9_949))
        assertEquals("12 km", distance(12_345))
    }

    @Test fun aDistanceThatRoundsToOneKilometerIsShownInKilometers() {
        assertEquals("1.0 km", distance(995))
        assertEquals("1.0 km", distance(999))
    }

    @Test fun aDistanceThatRoundsToTenKilometersIsShownInWholeKilometers() {
        assertEquals("10 km", distance(9_950))
        assertEquals("10 km", distance(9_999))
    }
}
