package com.shilapi.xcertplay

import android.content.ComponentName
import android.media.AudioManager
import android.media.session.MediaSession
import android.os.Looper
import com.shilapi.xcertplay.media.CarPlayNowPlaying
import com.shilapi.xcertplay.orchestration.CarPlayController
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.ArgumentCaptor
import org.mockito.ArgumentMatchers.anyInt
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import org.robolectric.util.ReflectionHelpers

/**
 * #1450: with "CarPlay audio over the car's Bluetooth" the iPhone's music plays through the car's own Bluetooth
 * player, which does not take audio focus back from the radio when the iPhone plays on. With the opt-in switch,
 * DiPlay asks that player to when the iPhone starts playing and when the CarPlay screen comes back while it plays.
 * DiPlay itself still takes no focus and sends the iPhone nothing; without the switch nothing changes.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [25, 28, 33], manifest = Config.NONE)
@LooperMode(LooperMode.Mode.PAUSED)
class CarBluetoothMusicFocusTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val controllers = mutableListOf<CarPlayController>()
    private val asked = mutableListOf<ComponentName>()
    private val prepared = mutableListOf<MediaSession.Token>()
    private val reports = mutableListOf<String>()
    private val sessions = mutableListOf<MediaSession>()
    private val song = CarPlayNowPlaying(title = "Blue in Green", artist = "Miles Davis", elapsedMillis = 1_000, playing = true)

    @Before fun carBluetoothAudioWithTheSwitchOn() {
        AirPlayPersistence.saveCarBluetoothAudio(app, true)
        AirPlayPersistence.saveCarBluetoothMusicFocus(app, true)
        CarPlayMediaKeys.carBluetoothPlayerFocus = CarBluetoothPlayerFocus(
            openBrowser = { component, callbacks ->
                asked += component
                val session = MediaSession(app, "car bluetooth").also(sessions::add).sessionToken
                object : CarBluetoothPlayerFocus.Browser {
                    // The car's player answers at once.
                    override fun connect() = callbacks.connected()
                    override fun disconnect() = Unit
                    override fun session(): MediaSession.Token = session
                }
            },
            prepare = { prepared += it },
            after = { _, _ -> },
        )
    }

    @After fun cleanup() {
        controllers.forEach(CarPlayMediaKeys::detach)
        CarPlayMediaKeys.carBluetoothPlayerFocus = null
        AirPlayPersistence.saveCarBluetoothAudio(app, false)
        AirPlayPersistence.saveCarBluetoothMusicFocus(app, false)
        shadowOf(Looper.getMainLooper()).idle()
        sessions.forEach(MediaSession::release)
    }

    @Test fun theIphoneStartingToPlayAsksTheCarsBluetoothPlayerToTakeTheSoundBack() {
        val (controller, playing) = attach(song.copy(playing = false))

        playing(true)

        assertEquals(1, prepared.size)
        assertEquals(listOf(CarBluetoothPlayerFocus.component(android.os.Build.VERSION.SDK_INT)), asked)
        assertTrue(reports.single(), reports.single().startsWith(CarBluetoothPlayerFocus.PREFIX))
        assertTrue(reports.single(), reports.single().contains("reason=iphone-playing"))
        assertTrue(reports.single(), reports.single().endsWith("result=prepare sent"))
        assertDiPlayStaysOutOfTheWay(controller)
    }

    @Test fun comingBackToCarPlayWhileTheIphonePlaysAsksAgain() {
        val (controller, _) = attach(song)

        CarPlayMediaKeys.onCarPlayScreenShown()

        assertEquals(1, prepared.size)
        assertTrue(reports.single(), reports.single().contains("reason=screen-back"))
        assertDiPlayStaysOutOfTheWay(controller)
    }

    @Test fun comingBackWhileTheIphoneIsPausedOrStoppingAsksNothing() {
        val (_, playing) = attach(song.copy(playing = false))

        CarPlayMediaKeys.onCarPlayScreenShown()
        playing(false)

        assertTrue(asked.isEmpty())
    }

    @Test fun offByDefaultNothingIsAsked() {
        AirPlayPersistence.saveCarBluetoothMusicFocus(app, false)
        val (_, playing) = attach(song)

        playing(true)
        CarPlayMediaKeys.onCarPlayScreenShown()

        assertTrue(asked.isEmpty())
        assertTrue(reports.isEmpty())
    }

    @Test fun whenDiPlayPlaysTheMusicItselfTheCarsPlayerIsLeftAlone() {
        // Without car Bluetooth audio DiPlay plays CarPlay music and takes focus itself.
        AirPlayPersistence.saveCarBluetoothAudio(app, false)
        val (_, playing) = attach(song)

        playing(true)
        CarPlayMediaKeys.onCarPlayScreenShown()

        assertTrue(asked.isEmpty())
    }

    @Test fun theSwitchAppliesWithoutReconnecting() {
        AirPlayPersistence.saveCarBluetoothMusicFocus(app, false)
        val (_, playing) = attach(song.copy(playing = false))
        playing(true)
        assertTrue(asked.isEmpty())

        AirPlayPersistence.saveCarBluetoothMusicFocus(app, true)
        playing(true)

        assertEquals(1, asked.size)
    }

    @Test fun anEndedSessionAsksNothing() {
        val (controller, _) = attach(song)

        CarPlayMediaKeys.detach(controller)
        CarPlayMediaKeys.onCarPlayScreenShown()

        assertTrue(asked.isEmpty())
    }

    /** The real listener the session installs on its controller, and a way to tell it the iPhone plays or stops. */
    private fun attach(nowPlaying: CarPlayNowPlaying): Pair<CarPlayController, (Boolean) -> Unit> {
        val controller = mock(CarPlayController::class.java).also(controllers::add)
        `when`(controller.nowPlayingSnapshot()).thenReturn(nowPlaying)
        CarPlayMediaKeys.attach(app, controller, reports::add)
        shadowOf(Looper.getMainLooper()).idle()
        @Suppress("UNCHECKED_CAST")
        val listener = ArgumentCaptor.forClass(Function1::class.java) as ArgumentCaptor<(Boolean) -> Unit>
        verify(controller).playbackListener = listener.capture()
        return controller to { playing: Boolean ->
            listener.value(playing)
            shadowOf(Looper.getMainLooper()).idle()
        }
    }

    /** DiPlay requests no audio focus of its own and sends the iPhone no key. */
    private fun assertDiPlayStaysOutOfTheWay(controller: CarPlayController) {
        verify(controller, never()).sendMediaButton(anyInt())
        assertNull(ReflectionHelpers.getField<Any?>(CarPlayMediaKeys, "focusRequest"))
        assertFalse(ReflectionHelpers.getField(CarPlayMediaKeys, "focusHeld"))
        assertNull(shadowOf(app.getSystemService(AudioManager::class.java)).lastAudioFocusRequest)
    }
}
