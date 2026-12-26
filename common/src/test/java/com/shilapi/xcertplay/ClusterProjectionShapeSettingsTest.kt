package com.shilapi.xcertplay

import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.hardware.display.DisplayManager
import android.view.Display
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.shilapi.xcertplay.host.R
import com.shilapi.xcertplay.hud.BydClusterProjectionShape
import com.shilapi.xcertplay.hud.BydOutputSettings
import com.shilapi.xcertplay.setup.DiLinkGeneration
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDisplayManager
import org.robolectric.util.ReflectionHelpers

/**
 * "Dashboard map shape" is offered wherever DiPlay switches the cluster: a DiLink 3 receiver and no saved DiLink 4
 * route, whatever the panel's size. On 1920x720 clusters it was hidden while DiPlay still forced half screen (#1406).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], qualifiers = "en", manifest = Config.NONE)
class ClusterProjectionShapeSettingsTest {
    private lateinit var controller: ActivityController<DiPlayActivity>
    private lateinit var activity: DiPlayActivity
    private lateinit var page: LinearLayout
    private val displays = mutableListOf<Int>()

    @Before fun setUp() {
        controller = Robolectric.buildActivity(DiPlayActivity::class.java)
        activity = controller.get()
        activity.setTheme(android.R.style.Theme_Material_NoActionBar)
        activity.getSharedPreferences("xcertplay_airplay", 0).edit().clear().commit()
        activity.getSharedPreferences("diplay_byd_outputs", 0).edit().clear().commit()
        CarPlayBackgroundSession.clear()
        controller.setup().visible()
        AirPlayPersistence.saveClusterMapEnabled(activity, true)
        DiLinkGeneration.save(activity, DiLinkGeneration.DILINK_3)
    }

    @After fun tearDown() {
        controller.pause().stop().destroy()
        displays.forEach(ShadowDisplayManager::removeDisplay)
        CarPlayBackgroundSession.clear()
    }

    @Test fun aDiLink3ClusterOffersTheShapeAtBothPanelSizes() {
        receiver(DILINK3_RECEIVER)
        for ((spec, fullPanel) in listOf("w1920dp-h720dp-mdpi" to true, "w1280dp-h480dp-mdpi" to false)) {
            val id = projectionDisplay(spec)
            renderNavigation()
            // The default stays half screen, what these cars get today.
            assertTrue(spec, hasText(shape(R.string.cluster_projection_shape_half)))
            assertTrue(spec, hasText(text(R.string.cluster_projection_shape_description)))
            // The other controls of the block keep their own rule.
            assertEquals(spec, !fullPanel, hasText(text(R.string.dashboard_map_only_in_small_and_full_navi)))
            ShadowDisplayManager.removeDisplay(id)
            displays.remove(id)
        }
    }

    @Test fun theSavedShapeIsShownOnTheFullPanel() {
        receiver(DILINK3_RECEIVER)
        projectionDisplay("w1920dp-h720dp-mdpi")
        BydOutputSettings.setClusterProjectionShape(activity, BydClusterProjectionShape.FULL)
        renderNavigation()
        assertTrue(hasText(shape(R.string.cluster_projection_shape_full)))
    }

    @Test fun aSavedDiLink4RouteHidesTheShapeBecauseDiPlayThenSetsNone() {
        receiver(DILINK3_RECEIVER)
        for (spec in listOf("w1920dp-h720dp-mdpi", "w1280dp-h480dp-mdpi")) {
            val id = projectionDisplay(spec)
            for (save in listOf(AirPlayPersistence::saveAdbClusterEnabled, AirPlayPersistence::saveLegacyClusterEnabled)) {
                save(activity, true)
                renderNavigation()
                assertTrue(spec, hasChoice(R.string.dashboard_shows))
                assertFalse(spec, hasChoice(R.string.cluster_projection_shape))
                save(activity, false)
            }
            ShadowDisplayManager.removeDisplay(id)
            displays.remove(id)
        }
    }

    @Test fun otherReceiversGetNoShapeOnTheSamePanel() {
        projectionDisplay("w1920dp-h720dp-mdpi")
        renderNavigation()
        assertTrue(hasChoice(R.string.dashboard_shows))
        assertFalse("no receiver", hasChoice(R.string.cluster_projection_shape))

        receiver("com.byd.amapservice")
        renderNavigation()
        assertFalse("DiLink 4 and 5 receiver", hasChoice(R.string.cluster_projection_shape))
    }

    private fun receiver(name: String) = shadowOf(activity.packageManager).installPackage(PackageInfo().apply {
        packageName = name
        applicationInfo = ApplicationInfo().apply { packageName = name }
    })

    private fun projectionDisplay(spec: String): Int = ShadowDisplayManager.addDisplay(spec, 5).also { id ->
        displays += id
        shadowOf(activity.getSystemService(DisplayManager::class.java).getDisplay(id)).apply {
            setName(DiLink4ClusterDisplay.NAME)
            setFlags(Display.FLAG_PRESENTATION)
        }
    }

    private fun renderNavigation() {
        ReflectionHelpers.setField(activity, "page", "settings")
        ReflectionHelpers.setField(activity, "settingsCategory", SettingsCategory.NAVIGATION)
        ReflectionHelpers.callInstanceMethod<Unit>(activity, "render")
        page = ReflectionHelpers.getField<ScrollView>(activity, "rootScroll").getChildAt(0) as LinearLayout
    }

    private fun text(id: Int) = activity.getString(id)
    private fun shape(id: Int) = "${text(R.string.cluster_projection_shape)} · ${text(id)}"
    private fun hasText(value: String) = value in texts()
    private fun hasChoice(title: Int) = texts().any { it.startsWith("${text(title)} · ") }
    private fun texts() = views(page).filterIsInstance<TextView>().map { it.text.toString() }.toList()

    private fun views(view: View): Sequence<View> = sequence {
        yield(view)
        if (view is ViewGroup) for (index in 0 until view.childCount) yieldAll(views(view.getChildAt(index)))
    }

    private companion object {
        const val DILINK3_RECEIVER = "com.example.amapservice"
    }
}
