package com.shilapi.xcertplay

import android.content.ComponentName
import android.media.session.MediaSession
import android.os.Build
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Asking the car's own Bluetooth player to take audio focus back (#1450): it is prepared through its browser
 * service, the connection is always let go, and each request writes one report line that says how far it got.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28, 33], manifest = Config.NONE)
class CarBluetoothPlayerFocusTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val sessions = mutableListOf<MediaSession>()
    private val fake = FakePlayer()

    @After fun releaseSessions() = sessions.forEach(MediaSession::release)

    @Test fun aConnectedPlayerIsPreparedAndLetGo() {
        val player = fake.player(sdk = Build.VERSION_CODES.Q)
        val reports = mutableListOf<String>()

        player.ask("iphone-playing", reports::add)
        fake.browsers.single().callbacks.connected()

        assertEquals(listOf(fake.browsers.single().session), fake.prepared)
        assertEquals(1, fake.browsers.single().disconnects)
        assertEquals(
            listOf("${CarBluetoothPlayerFocus.PREFIX} reason=iphone-playing service=BluetoothMediaBrowserService " +
                "result=prepare sent"),
            reports,
        )
    }

    @Test fun androidsOwnPlayerIsTheOneAsked() {
        assertEquals(
            ComponentName("com.android.bluetooth", "com.android.bluetooth.avrcpcontroller.BluetoothMediaBrowserService"),
            CarBluetoothPlayerFocus.component(Build.VERSION_CODES.Q),
        )
        assertEquals(
            ComponentName("com.android.bluetooth", "com.android.bluetooth.a2dpsink.mbs.A2dpMediaBrowserService"),
            CarBluetoothPlayerFocus.component(Build.VERSION_CODES.P),
        )
        val player = fake.player(sdk = Build.VERSION_CODES.P)
        player.ask("screen-back") {}
        assertEquals(CarBluetoothPlayerFocus.component(Build.VERSION_CODES.P), fake.browsers.single().component)
    }

    @Test fun aMissingPlayerIsReportedAndNeverPrepared() {
        val player = fake.player()
        val reports = mutableListOf<String>()

        player.ask("screen-back", reports::add)
        fake.browsers.single().callbacks.failed("service unavailable")

        assertTrue(fake.prepared.isEmpty())
        assertEquals(1, fake.browsers.single().disconnects)
        assertTrue(reports.single(), reports.single().endsWith("reason=screen-back service=BluetoothMediaBrowserService " +
            "result=service unavailable"))
    }

    @Test fun aPlayerThatNeverAnswersIsLetGoAndALateAnswerPreparesNothing() {
        val player = fake.player()
        val reports = mutableListOf<String>()

        player.ask("iphone-playing", reports::add)
        assertEquals(CarBluetoothPlayerFocus.ANSWER_TIMEOUT_MILLIS, fake.timeouts.single().first)
        fake.timeouts.single().second()
        fake.browsers.single().callbacks.connected()

        assertTrue(fake.prepared.isEmpty())
        assertEquals(1, fake.browsers.single().disconnects)
        assertTrue(reports.single(), reports.single().endsWith("result=no answer within 5s"))
    }

    @Test fun aRequestWaitingForItsAnswerIsNotDoubled() {
        val player = fake.player()

        player.ask("iphone-playing") {}
        player.ask("screen-back") {}
        assertEquals(1, fake.browsers.size)

        fake.browsers.single().callbacks.connected()
        // An answer, or the timeout after it, does not end the next request.
        fake.timeouts.first().second()
        player.ask("screen-back") {}
        assertEquals(2, fake.browsers.size)
    }

    @Test fun aSessionlessOrFailingPlayerIsReported() {
        val reports = mutableListOf<String>()
        val noSession = FakePlayer(withSession = false)
        noSession.player().ask("iphone-playing", reports::add)
        noSession.browsers.single().callbacks.connected()
        val refused = FakePlayer(prepareFails = true)
        refused.player().ask("iphone-playing", reports::add)
        refused.browsers.single().callbacks.connected()
        val unbound = FakePlayer(connectFails = true)
        unbound.player().ask("iphone-playing", reports::add)

        assertEquals(
            listOf("connected without a session", "prepare failed SecurityException", "connect failed IllegalStateException"),
            reports.map { it.substringAfter("result=") },
        )
        assertTrue(noSession.prepared.isEmpty())
        assertEquals(1, noSession.browsers.single().disconnects)
        assertEquals(1, refused.browsers.single().disconnects)
        assertTrue(unbound.timeouts.isEmpty())
    }

    @Test fun everyResultLineReachesTheReport() {
        val results = listOf("prepare sent", "service unavailable", "connection lost", "connected without a session",
            "no answer within 5s", "prepare failed SecurityException", "connect failed IllegalStateException")
        for (reason in listOf("iphone-playing", "screen-back")) for (result in results) {
            val line = "${CarBluetoothPlayerFocus.PREFIX} reason=$reason service=BluetoothMediaBrowserService result=$result"
            assertNotNull(line, DiagnosticRedactor.redact(line))
            assertEquals(line, DiagnosticRedactor.redact(line))
        }
    }

    private inner class FakePlayer(
        private val withSession: Boolean = true,
        private val prepareFails: Boolean = false,
        private val connectFails: Boolean = false,
    ) {
        val browsers = mutableListOf<FakeBrowser>()
        val prepared = mutableListOf<MediaSession.Token>()
        val timeouts = mutableListOf<Pair<Long, () -> Unit>>()

        fun player(sdk: Int = Build.VERSION_CODES.Q) = CarBluetoothPlayerFocus(
            openBrowser = { component, callbacks -> FakeBrowser(component, callbacks).also(browsers::add) },
            prepare = { session ->
                if (prepareFails) throw SecurityException("refused")
                prepared += session
            },
            after = { delayMillis, action -> timeouts += delayMillis to action },
            sdk = sdk,
        )

        inner class FakeBrowser(
            val component: ComponentName,
            val callbacks: CarBluetoothPlayerFocus.Callbacks,
        ) : CarBluetoothPlayerFocus.Browser {
            val session: MediaSession.Token? =
                if (withSession) MediaSession(app, "car bluetooth").also(sessions::add).sessionToken else null
            var disconnects = 0

            override fun connect() {
                if (connectFails) throw IllegalStateException("connect() called while not disconnected")
            }

            override fun disconnect() {
                disconnects++
            }

            override fun session(): MediaSession.Token? = session
        }
    }
}
