package com.shilapi.xcertplay

import android.app.AlertDialog
import android.content.Context
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Looper
import android.view.Display
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.Switch
import com.shilapi.xcertplay.airplay.CarPlayClusterDisplay
import com.shilapi.xcertplay.host.R
import com.shilapi.xcertplay.hud.BydOutputSettings
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlertDialog
import org.robolectric.shadows.ShadowBuild
import org.robolectric.shadows.ShadowDisplayManager
import org.robolectric.util.ReflectionHelpers

/**
 * #1320: a car that gets the DiLink 5.1 layout with a DiPlay update (the Tang L now) has no Dashboard shows,
 * Small and Full navi pause or wheel zoom offered any more. Saved on before, each still acts, so it stays
 * reachable until it is turned off.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "en", manifest = Config.NONE)
class DiLink51SavedDashboardOptionsTest {
    private val originalFingerprint = Build.FINGERPRINT
    private lateinit var activity: DiPlayActivity
    private var side = 0

    @Before fun setUp() {
        val app = RuntimeEnvironment.getApplication()
        for (name in listOf("diplay_byd_outputs", "xcertplay_airplay", "diplay_wheel_map_zoom")) {
            app.getSharedPreferences(name, Context.MODE_PRIVATE).edit().clear().commit()
        }
        ShadowBuild.setFingerprint(DiLink51Firmware.TANG_L_FINGERPRINT)
        // Display.TYPE_VIRTUAL (5) is hidden from the public Android SDK.
        side = ShadowDisplayManager.addDisplay("w1920dp-h720dp-mdpi", 5)
        shadowOf(app.getSystemService(DisplayManager::class.java).getDisplay(side)).apply {
            setName(DiLink51ClusterLayout.SIDE)
            setFlags(Display.FLAG_PRESENTATION)
        }
        activity = Robolectric.buildActivity(DiPlayActivity::class.java).get()
        activity.setTheme(android.R.style.Theme_Material_NoActionBar)
        AirPlayPersistence.saveClusterMapEnabled(activity, true)
        ReflectionHelpers.setField(activity, "settingsSectionFilter", setOf(SettingsSection.CLUSTER_MAP))
    }

    @After fun tearDown() {
        ShadowDisplayManager.removeDisplay(side)
        ShadowBuild.setFingerprint(originalFingerprint)
    }

    @Test fun nothingExtraShowsWhenNoneWasSaved() {
        val card = clusterCard()
        assertTrue(buttons(card).any { it.startsWith(activity.getString(R.string.instrument_contrast)) })
        assertFalse(buttons(card).any { it.startsWith(activity.getString(R.string.dashboard_shows)) })
        assertFalse(switchTitles(card).contains(activity.getString(R.string.dashboard_map_only_in_small_and_full_navi)))
        assertFalse(switchTitles(wheelControls()).contains(activity.getString(R.string.wheel_map_zoom)))
    }

    @Test fun aSavedNaviPauseStaysUntilItIsTurnedOff() {
        BydOutputSettings.setClusterStreamPause(activity, true)
        val pause = switches(clusterCard()).single {
            it.contentDescription == activity.getString(R.string.dashboard_map_only_in_small_and_full_navi)
        }
        assertTrue(pause.isChecked)

        pause.isChecked = false
        assertFalse(BydOutputSettings.clusterStreamPause(activity))
        assertFalse(switchTitles(clusterCard()).contains(activity.getString(R.string.dashboard_map_only_in_small_and_full_navi)))
    }

    @Test fun aSavedCustomTurnCardCanBeRemoved() {
        AirPlayPersistence.saveClusterContent(activity, CarPlayClusterDisplay.Content.MAP_WITH_CUSTOM_CARD)
        val title = activity.getString(R.string.dashboard_shows)
        val shows = descendants(clusterCard()).filterIsInstance<Button>().single { it.text.startsWith(title) }
        assertEquals("$title · ${activity.getString(R.string.dashboard_content_map_with_custom_turn_card)}", shows.text.toString())

        shows.performClick()
        val dialog = requireNotNull(ShadowAlertDialog.getLatestAlertDialog())
        assertEquals(2, dialog.listView.adapter.count)
        dialog.listView.performItemClick(null, 0, dialog.listView.adapter.getItemId(0))
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals(CarPlayClusterDisplay.Content.MAP, AirPlayPersistence.loadClusterContent(activity))
        assertFalse(buttons(clusterCard()).any { it.startsWith(title) })
    }

    @Test fun aSavedWheelZoomStaysUntilItIsTurnedOff() {
        WheelZoomSettings.setEnabled(activity, true)
        val zoom = switches(wheelControls()).single { it.contentDescription == activity.getString(R.string.wheel_map_zoom) }
        assertTrue(zoom.isChecked)

        zoom.performClick()
        assertFalse(WheelZoomSettings.enabled(activity))
        assertFalse(switchTitles(wheelControls()).contains(activity.getString(R.string.wheel_map_zoom)))
    }

    private fun clusterCard(): View = LinearLayout(activity).also {
        ReflectionHelpers.callInstanceMethod<Unit>(activity, "allSettingsSections",
            ReflectionHelpers.ClassParameter.from(LinearLayout::class.java, it))
    }

    private fun wheelControls(): View = LinearLayout(activity).also {
        ReflectionHelpers.callInstanceMethod<Unit>(activity, "wheelKeysSettings",
            ReflectionHelpers.ClassParameter.from(LinearLayout::class.java, it))
    }

    private fun buttons(view: View) = descendants(view).filterIsInstance<Button>().map { it.text.toString() }

    private fun switches(view: View) = descendants(view).filterIsInstance<Switch>()

    private fun switchTitles(view: View) = switches(view).map { it.contentDescription }

    private fun descendants(view: View): List<View> = buildList {
        add(view)
        if (view is ViewGroup) for (index in 0 until view.childCount) addAll(descendants(view.getChildAt(index)))
    }
}
