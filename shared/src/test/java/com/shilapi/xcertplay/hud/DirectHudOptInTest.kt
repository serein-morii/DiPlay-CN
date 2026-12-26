package com.shilapi.xcertplay.hud

import android.app.Application
import android.content.Context
import android.os.Build
import com.shilapi.xcertplay.DiLink51Firmware
import com.shilapi.xcertplay.iap2.message.Iap2Messages
import com.shilapi.xcertplay.iap2.wire.Iap2Frame
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowBuild
import org.robolectric.util.ReflectionHelpers

/** #1320: on the Tang L the stock HUD receiver replaces the usual HUD and dashboard outputs only when asked to. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], manifest = Config.NONE)
class DirectHudOptInTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val originalFingerprint = Build.FINGERPRINT
    private lateinit var originalCheck: (Context) -> Boolean

    @Before fun setUp() {
        app.getSharedPreferences("diplay_byd_outputs", Context.MODE_PRIVATE).edit().clear().commit()
        originalCheck = BydStandaloneHudOutput.receiverCheck
        // A car whose receiver passed the version and certificate check; the real firmware lists still decide.
        BydStandaloneHudOutput.receiverCheck = { true }
    }

    @After fun tearDown() {
        BydStandaloneHudOutput.receiverCheck = originalCheck
        ShadowBuild.setFingerprint(originalFingerprint)
        ReflectionHelpers.setField(BydNavigationOutputs, "useStandalone", false)
        for (field in listOf("context", "output", "shown")) ReflectionHelpers.setField(BydStandaloneNavigationBridge, field, null)
    }

    @Test fun theTangLKeepsItsUsualOutputsUntilTheDriverTurnsItOn() {
        ShadowBuild.setFingerprint(DiLink51Firmware.TANG_L_FINGERPRINT)
        assertTrue(BydOutputSettings.directHudOffered(app))
        assertFalse(BydOutputSettings.directHud(app))
        assertFalse(BydStandaloneHudOutput.available(app))
        assertFalse(BydOutputSettings.navigationReceivers(app).contains(BydStandaloneHudOutput.RECEIVER_PACKAGE))
        assertFalse(standaloneAfterStart())
        assertTrue(BydStandaloneHudOutput.diagnostics(app).contains("directHud=false receiverVerified=true"))

        BydOutputSettings.setDirectHud(app, true)
        assertTrue(BydStandaloneHudOutput.available(app))
        assertTrue(standaloneAfterStart())
        assertTrue(BydStandaloneHudOutput.diagnostics(app).contains("directHud=true receiverVerified=true"))

        BydOutputSettings.setDirectHud(app, false)
        assertFalse(standaloneAfterStart())
    }

    @Test fun theMeasuredBuildUsesItsReceiverWithoutASwitchAndOtherCarsNeverDo() {
        ShadowBuild.setFingerprint(DiLink51Firmware.FINGERPRINT)
        assertTrue(BydStandaloneHudOutput.available(app))
        assertFalse(BydOutputSettings.directHudOffered(app))
        assertFalse(BydStandaloneHudOutput.diagnostics(app).contains("directHud="))

        BydOutputSettings.setDirectHud(app, true)
        for (other in listOf(DiLink51Firmware.LEOPARD5_FINGERPRINT, "BYD-AUTO/DiLink5.0/DiLink5.0:12/test") +
            DiLink51Firmware.DENZA_N9_FINGERPRINTS) {
            ShadowBuild.setFingerprint(other)
            assertFalse(other, BydOutputSettings.directHudOffered(app))
            assertFalse(other, BydStandaloneHudOutput.available(app))
        }
    }

    @Test fun turningItOffClearsTheHudAtOnce() {
        ShadowBuild.setFingerprint(DiLink51Firmware.TANG_L_FINGERPRINT)
        BydOutputSettings.setDirectHud(app, true)
        val bridge = BydStandaloneNavigationBridge
        bridge.clear()
        ReflectionHelpers.setField(bridge, "context", app)
        ReflectionHelpers.setField(bridge, "output", BydStandaloneHudOutput.create(app))
        bridge.onFrame(Iap2Frame(BydHudRouteState.ROUTE_GUIDANCE_MANEUVER_UPDATE, tlv(0x01, 0, 7) + tlv(0x03, 1)))
        bridge.onFrame(Iap2Frame(BydHudRouteState.ROUTE_GUIDANCE_UPDATE,
            tlv(0x01, 1) + tlv(0x0a, 0, 0, 0, 150) + tlv(0x0d, 0, 7)))
        ReflectionHelpers.callInstanceMethod<Unit>(bridge, "tick")
        assertTrue(sent().contains(BydStandalonePackets.start()))
        assertFalse(sent().last() == BydStandalonePackets.clear())

        BydOutputSettings.setDirectHud(app, false)
        ReflectionHelpers.callInstanceMethod<Unit>(bridge, "tick")
        assertEquals(BydStandalonePackets.clear(), sent().last())
        val packets = sent().size
        ReflectionHelpers.callInstanceMethod<Unit>(bridge, "tick")
        assertEquals(packets, sent().size)
        bridge.clear()
    }

    @Test fun theSwitchNeedsTheVerifiedReceiver() {
        ShadowBuild.setFingerprint(DiLink51Firmware.TANG_L_FINGERPRINT)
        BydStandaloneHudOutput.receiverCheck = { false }
        BydOutputSettings.setDirectHud(app, true)
        assertFalse(BydOutputSettings.directHudOffered(app))
        assertFalse(BydStandaloneHudOutput.available(app))
        assertFalse(standaloneAfterStart())
        assertTrue(BydStandaloneHudOutput.diagnostics(app).contains("directHud=true receiverVerified=false"))
    }

    @Test fun turningItOffTakesTheSongOffTheHudToo() {
        ShadowBuild.setFingerprint(DiLink51Firmware.TANG_L_FINGERPRINT)
        BydOutputSettings.setDirectHud(app, true)
        BydOutputSettings.setHudSong(app, true)
        BydClusterSong.attach(app)
        val bridge = BydStandaloneNavigationBridge
        try {
            BydClusterSong.onFrame(Iap2Messages.buildRaw(ClusterSongState.NOW_PLAYING_UPDATE) {
                group(0) { string(1, "Track"); string(12, "Artist") }
            })
            BydClusterSong.onFrame(Iap2Messages.buildRaw(ClusterSongState.NOW_PLAYING_UPDATE) {
                group(1) { u8(0, 1) }
            })
            assertEquals(true, BydClusterSong.current()?.playing)
            bridge.clear()
            ReflectionHelpers.setField(bridge, "context", app)
            ReflectionHelpers.setField(bridge, "output", BydStandaloneHudOutput.create(app))
            ReflectionHelpers.callInstanceMethod<Unit>(bridge, "tick")
            assertTrue(sent().isNotEmpty())
            assertFalse(sent().last() == BydStandalonePackets.clear())

            BydOutputSettings.setDirectHud(app, false)
            ReflectionHelpers.callInstanceMethod<Unit>(bridge, "tick")
            assertEquals(BydStandalonePackets.clear(), sent().last())
        } finally {
            bridge.clear()
            BydClusterSong.end()
        }
    }

    @Test fun turningItOnDuringASessionWaitsForTheNextConnection() {
        ShadowBuild.setFingerprint(DiLink51Firmware.TANG_L_FINGERPRINT)
        BydNavigationOutputs.start(app) // A session on the usual outputs, guidance showing.
        BydOutputSettings.setDirectHud(app, true)
        // Settings opened again while CarPlay runs: the route the iPhone already sent stays where it is.
        BydNavigationOutputs.onAppOpened(app)
        assertFalse(useStandalone())
        assertTrue(worker("hud").running)
        assertTrue(worker("cluster").running)
        BydNavigationOutputs.endNow()

        // With no session, opening the app still starts the receiver, which clears what a crash left on it.
        BydNavigationOutputs.onAppOpened(app)
        assertTrue(useStandalone())
        BydNavigationOutputs.endNow()
        assertTrue(standaloneAfterStart())
    }

    @Test fun aRouteChangeStopsTheOutputsLeftBehind() {
        ShadowBuild.setFingerprint(DiLink51Firmware.TANG_L_FINGERPRINT)
        BydNavigationOutputs.start(app)
        assertTrue(worker("hud").running)
        assertTrue(worker("cluster").running)

        BydOutputSettings.setDirectHud(app, true)
        BydNavigationOutputs.start(app)
        assertFalse(worker("hud").running)
        assertFalse(worker("cluster").running)
        assertTrue(worker("standalone").running)

        BydOutputSettings.setDirectHud(app, false)
        BydNavigationOutputs.start(app)
        assertFalse(worker("standalone").running)
        assertTrue(worker("hud").running)
        BydNavigationOutputs.endNow()
    }

    private fun useStandalone(): Boolean = ReflectionHelpers.getField(BydNavigationOutputs, "useStandalone")

    private fun worker(name: String): NavigationOutputWorker = ReflectionHelpers.getField(BydNavigationOutputs, name)

    /** What a new CarPlay connection picks. The workers are stopped again, so nothing keeps running. */
    private fun standaloneAfterStart(): Boolean {
        BydNavigationOutputs.start(app)
        return ReflectionHelpers.getField<Boolean>(BydNavigationOutputs, "useStandalone")
            .also { BydNavigationOutputs.endNow() }
    }

    private fun sent(): List<String> = shadowOf(app).broadcastIntents
        .filter { it.action == "byd.hud.NAVIGATION" }.map { it.getStringExtra("normal")!! }

    private fun tlv(type: Int, vararg bytes: Int): ByteArray =
        byteArrayOf(0, (bytes.size + 4).toByte(), (type ushr 8).toByte(), type.toByte()) +
            bytes.map(Int::toByte).toByteArray()
}
