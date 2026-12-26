package com.shilapi.xcertplay

import android.content.Context
import android.view.Surface
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.Switch
import com.shilapi.xcertplay.host.R
import com.shilapi.xcertplay.media.AndroidMediaSink
import com.shilapi.xcertplay.orchestration.CarPlayController
import com.shilapi.xcertplay.orchestration.CarPlayRuntimeConfig
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito.mock
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers

/**
 * Sending the iPhone every address in the wireless start changes how each wireless session begins,
 * and no car has confirmed it. It stays off until the driver turns it on in Advanced.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], qualifiers = "en", manifest = Config.NONE)
class ExperimentalConnectionSettingsTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val prefs get() = app.getSharedPreferences("xcertplay_airplay", Context.MODE_PRIVATE)

    @Before fun setUp() {
        prefs.edit().clear().commit()
    }

    @After fun tearDown() {
        CarPlayBackgroundSession.clear()
        PendingReconnect.clear()
        prefs.edit().clear().commit()
    }

    @Test fun theSwitchIsOffByDefaultAndTurningItOnAsksForAReconnectWithoutDroppingCarPlay() {
        assertFalse(AirPlayPersistence.loadWirelessOfferAllAddresses(app))
        val activity = Robolectric.buildActivity(DiPlayActivity::class.java).get()
        activity.setTheme(android.R.style.Theme_Material_NoActionBar)
        val session = mock(CarPlayController::class.java)
        var stops = 0
        CarPlayBackgroundSession.store(session, mock(AndroidMediaSink::class.java), 800, 480, Any(),
            CarPlaySessionDisplay(800, 480, Surface.ROTATION_0, false, false, 800, 480)) { stops++ }
        CarPlayBackgroundSession.active = true
        PendingReconnect.clear()

        val setting = switches(card(activity))
            .single { it.contentDescription == activity.getString(R.string.settings_wireless_offer_all_addresses) }
        assertFalse(setting.isChecked)
        val before = prefs.all.toMap()

        setting.isChecked = true

        assertEquals(before + ("wireless_offer_all_addresses" to true), prefs.all)
        assertTrue(AirPlayPersistence.loadWirelessOfferAllAddresses(app))
        assertTrue(PendingReconnect.isPending(session))
        assertSame(session, CarPlayBackgroundSession.snapshot()?.controller)
        assertEquals(0, stops)

        setting.isChecked = false

        assertFalse(AirPlayPersistence.loadWirelessOfferAllAddresses(app))
        assertEquals(0, stops)
    }

    @Test fun theCardBelongsToAdvancedAndShowsItsExperimentalTitle() {
        val homes = SettingsInformationArchitecture.sectionsByCategory
            .filterValues { SettingsSection.EXPERIMENTAL_CONNECTION in it }.keys
        assertEquals(setOf(SettingsCategory.ADVANCED), homes)

        val activity = Robolectric.buildActivity(DiPlayActivity::class.java).get()
        activity.setTheme(android.R.style.Theme_Material_NoActionBar)
        val shown = texts(card(activity))
        assertTrue(activity.getString(R.string.settings_experimental_connection) in shown)
        assertTrue(activity.getString(R.string.settings_wireless_offer_all_addresses_description) in shown)
        // No other card draws this switch: with every other section rendered it is absent.
        val others = switches(sections(activity, SettingsSection.entries.toSet() - SettingsSection.EXPERIMENTAL_CONNECTION))
        assertTrue(others.isNotEmpty())
        assertTrue(others.none {
            it.contentDescription == activity.getString(R.string.settings_wireless_offer_all_addresses)
        })
    }

    @Test fun theNextWirelessStartOffersEveryAddressOnlyAfterTheDriverTurnedItOn() {
        val host = Robolectric.buildActivity(CarPlayHostActivity::class.java).get()
        assertFalse(runtimeConfig(host).offerAllWirelessAddresses)

        AirPlayPersistence.saveWirelessOfferAllAddresses(app, true)
        assertTrue(runtimeConfig(host).offerAllWirelessAddresses)

        AirPlayPersistence.saveWirelessOfferAllAddresses(app, false)
        assertFalse(runtimeConfig(host).offerAllWirelessAddresses)
    }

    private fun card(activity: DiPlayActivity) = sections(activity, setOf(SettingsSection.EXPERIMENTAL_CONNECTION))

    private fun sections(activity: DiPlayActivity, filter: Set<SettingsSection>): LinearLayout {
        ReflectionHelpers.setField(activity, "settingsSectionFilter", filter)
        val content = LinearLayout(activity)
        ReflectionHelpers.callInstanceMethod<Unit>(activity, "allSettingsSections",
            ReflectionHelpers.ClassParameter.from(LinearLayout::class.java, content))
        return content
    }

    private fun runtimeConfig(host: CarPlayHostActivity): CarPlayRuntimeConfig {
        CarPlayHostActivity::class.java.getDeclaredField("airPlayIdentity").apply { isAccessible = true }
            .set(host, AirPlayPersistence.loadIdentity(host))
        return CarPlayHostActivity::class.java.getDeclaredMethod("createRuntimeConfig")
            .apply { isAccessible = true }.invoke(host) as CarPlayRuntimeConfig
    }

    private fun switches(view: View): List<Switch> = when (view) {
        is Switch -> listOf(view)
        is ViewGroup -> (0 until view.childCount).flatMap { switches(view.getChildAt(it)) }
        else -> emptyList()
    }

    private fun texts(view: View): List<String> = when (view) {
        is android.widget.TextView -> listOf(view.text.toString())
        is ViewGroup -> (0 until view.childCount).flatMap { texts(view.getChildAt(it)) }
        else -> emptyList()
    }
}
