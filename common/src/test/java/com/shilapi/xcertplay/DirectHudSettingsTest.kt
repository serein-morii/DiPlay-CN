package com.shilapi.xcertplay

import android.content.Context
import android.os.Build
import android.view.Surface
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.Switch
import com.shilapi.xcertplay.host.R
import com.shilapi.xcertplay.hud.BydOutputSettings
import com.shilapi.xcertplay.media.AndroidMediaSink
import com.shilapi.xcertplay.orchestration.CarPlayController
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
import org.robolectric.shadows.ShadowBuild
import org.robolectric.util.ReflectionHelpers

/** #1320: the Tang L's switch for the car's own HUD receiver. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "en", manifest = Config.NONE)
class DirectHudSettingsTest {
    private val output = Class.forName("com.shilapi.xcertplay.hud.BydStandaloneHudOutput")
    private val originalCheck = ReflectionHelpers.getStaticField<Any>(output, "receiverCheck")
    private val originalFingerprint = Build.FINGERPRINT
    private lateinit var activity: DiPlayActivity

    @Before fun setUp() {
        RuntimeEnvironment.getApplication().getSharedPreferences("diplay_byd_outputs", 0).edit().clear().commit()
        // Tests cannot install a receiver signed with the stock certificate; the real firmware lists still decide.
        val check: (Context) -> Boolean = { true }
        ReflectionHelpers.setStaticField(output, "receiverCheck", check)
        activity = Robolectric.buildActivity(DiPlayActivity::class.java).get()
        activity.setTheme(android.R.style.Theme_Material_NoActionBar)
        ReflectionHelpers.setField(activity, "settingsSectionFilter", setOf(SettingsSection.BYD_NAVIGATION))
    }

    @After fun tearDown() {
        ReflectionHelpers.setStaticField(output, "receiverCheck", originalCheck)
        ShadowBuild.setFingerprint(originalFingerprint)
    }

    @Test fun theTangLGetsTheSwitchOffAndTheSongSwitchFollowsIt() {
        ShadowBuild.setFingerprint(DiLink51Firmware.TANG_L_FINGERPRINT)
        val direct = switches().single { it.contentDescription == activity.getString(R.string.settings_direct_hud) }
        assertFalse(direct.isChecked)
        assertFalse(titles().contains(activity.getString(R.string.song_on_hud)))

        direct.isChecked = true
        assertTrue(BydOutputSettings.directHud(activity))
        assertTrue(titles().contains(activity.getString(R.string.song_on_hud)))
    }

    @Test fun theSwitchAppliesAtTheNextConnectionWithoutDroppingTheSession() {
        ShadowBuild.setFingerprint(DiLink51Firmware.TANG_L_FINGERPRINT)
        val session = mock(CarPlayController::class.java)
        var stops = 0
        CarPlayBackgroundSession.store(session, mock(AndroidMediaSink::class.java), 800, 480, Any(),
            CarPlaySessionDisplay(800, 480, Surface.ROTATION_0, false, false, 800, 480)) { stops++ }
        CarPlayBackgroundSession.active = true
        try {
            PendingReconnect.clear()
            switches().single { it.contentDescription == activity.getString(R.string.settings_direct_hud) }.isChecked = true
            assertTrue(BydOutputSettings.directHud(activity))
            assertTrue(PendingReconnect.isPending(session))
            assertSame(session, CarPlayBackgroundSession.snapshot()?.controller)
            assertEquals(0, stops)
        } finally {
            CarPlayBackgroundSession.clear()
            PendingReconnect.clear()
        }
    }

    @Test fun noOtherCarGetsTheSwitch() {
        for (fingerprint in DiLink51Firmware.FINGERPRINTS - DiLink51Firmware.TANG_L_FINGERPRINT + originalFingerprint) {
            ShadowBuild.setFingerprint(fingerprint)
            assertFalse(fingerprint, titles().contains(activity.getString(R.string.settings_direct_hud)))
            assertEquals(fingerprint, fingerprint == DiLink51Firmware.FINGERPRINT,
                titles().contains(activity.getString(R.string.song_on_hud)))
        }
    }

    private fun titles() = switches().map { it.contentDescription }

    private fun switches(): List<Switch> {
        val content = LinearLayout(activity)
        ReflectionHelpers.callInstanceMethod<Unit>(activity, "allSettingsSections",
            ReflectionHelpers.ClassParameter.from(LinearLayout::class.java, content))
        return descendants(content).filterIsInstance<Switch>()
    }

    private fun descendants(view: View): List<View> = buildList {
        add(view)
        if (view is ViewGroup) for (index in 0 until view.childCount) addAll(descendants(view.getChildAt(index)))
    }
}
