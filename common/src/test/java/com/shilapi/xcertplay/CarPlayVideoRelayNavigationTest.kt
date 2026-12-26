package com.shilapi.xcertplay

import android.os.Looper
import com.shilapi.xcertplay.airplay.VideoInCar
import com.shilapi.xcertplay.airplay.VideoResourceStore
import com.shilapi.xcertplay.orchestration.CarPlayController
import java.lang.ref.WeakReference
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicReference
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito.inOrder
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import org.robolectric.util.ReflectionHelpers

/**
 * Loads through the iPhone (#1243) together with the player navigation (#1322): a kept player, Back, a pause
 * and a stop must leave the iPhone loads and the report as #1243 has them.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
@LooperMode(LooperMode.Mode.PAUSED)
class CarPlayVideoRelayNavigationTest {
    private lateinit var host: CarPlayHostActivity
    private val report = CopyOnWriteArrayList<String>()

    @Before fun setUp() {
        CarPlayVideo.activity = null
        CarPlayVideo.onVideoSessionEnded()
        idle()
        CarPlayVideo.attach(RuntimeEnvironment.getApplication(), mock(CarPlayController::class.java), report::add)
        VideoInCar.allowed = true
        host = Robolectric.buildActivity(CarPlayHostActivity::class.java).get()
        ReflectionHelpers.setField(CarPlayScreen, "open", WeakReference(host))
    }

    @After fun tearDown() {
        endSession()
        VideoInCar.allowed = false
        ReflectionHelpers.setField(CarPlayScreen, "open", null)
    }

    // The player is kept when the same source is queued again. It goes on loading with the data source of its
    // first load, and with the relay on that source holds the relay generation of that load.
    @Test fun aKeptPlayerKeepsItsRelayGenerationAndOnlyLosesTheLoadsInFlight() {
        val player = openPlayer()
        val generation = CarPlayVideo.relayItemGeneration
        val playback = CarPlayVideo.playbackGeneration
        for (relay in listOf(true, false)) {
            val (first, firstResult) = load("https://example.com/segment1.ts", generation, relay)
            assertEquals(1, pending().size)
            send(8, mapOf("type" to "insertPlayQueueItem", "item" to mapOf("uuid" to "again-$relay",
                "Content-Location" to SOURCE, "mediaType" to "streaming")))
            first.join(WAIT_MILLIS)
            assertFalse("the load in flight ends at once, not at its timeout", first.isAlive)
            assertNull(firstResult.get())
            assertEquals(generation, CarPlayVideo.relayItemGeneration)
            assertEquals(playback, CarPlayVideo.playbackGeneration)
            verify(player, never()).load()

            val (second, secondResult) = load("https://example.com/segment2.ts", generation, relay)
            val id = pending().keys.single()
            send(8, mapOf("type" to "unhandledURL", "kind" to "response", "response" to mapOf(
                "FCUP_Response_RequestID" to id, "FCUP_Response_StatusCode" to 200, "FCUP_Response_Data" to ByteArray(4))))
            second.join(WAIT_MILLIS)
            assertEquals(200, (secondResult.get() as? CarPlayVideo.LoadedUrl)?.status)
        }
        assertEquals(2, report.count { it.contains("action=retain_player_source") })
        assertFalse(report.toString(), report.any { it.contains("reason=playback_ended") })
    }

    @Test fun anotherSourceStartsANewRelayGenerationAndEndsTheLoadsOfTheOldOne() {
        val player = openPlayer()
        val generation = CarPlayVideo.relayItemGeneration
        send(3, mapOf("type" to "insertPlayQueueItem", "item" to mapOf("uuid" to "other",
            "Content-Location" to "https://example.com/other.m3u8", "mediaType" to "streaming")))
        assertTrue(CarPlayVideo.relayItemGeneration > generation)
        verify(player).load()
        val (old, oldResult) = load("https://example.com/segment1.ts", generation, relay = true)
        old.join(WAIT_MILLIS)
        assertNull(oldResult.get())
        assertTrue(report.toString(), report.any { it.contains("event=load_cancelled") && it.contains("reason=playback_ended") })
    }

    // An answer can carry a cache file that only its load or onUrlLoaded closes, so the gate that drops playback
    // commands posted before a Back must let it through.
    @Test fun anIphoneAnswerDeliveredAfterBackStillGivesItsFileBack() {
        openPlayer()
        val file = VideoResourceStore.shared(RuntimeEnvironment.getApplication().cacheDir).save(byteArrayOf(1, 2, 3))
        assertTrue(file.file.exists())
        CarPlayVideo.onVideoMessage(3, mapOf("type" to "unhandledURL", "kind" to "response", "response" to mapOf(
            "FCUP_Response_RequestID" to 4242L, "FCUP_Response_StatusCode" to 200, "FCUP_Response_Data" to file)))
        CarPlayVideo.onVideoMessage(3, mapOf("type" to "setRate", "rate" to 1.0))
        CarPlayVideo.dismissPlayer(1_000)
        idle()
        assertFalse(file.file.exists())
        assertEquals(1, report.count { it.contains("reason=closed_before_delivery") })
    }

    @Test fun backCancelsTheLoadsInFlightForALiveOrOnDemandItemPlayingOrPaused() {
        for (live in listOf(false, true)) for (paused in listOf(false, true)) {
            endSession()
            openPlayer()
            if (paused) send(3, mapOf("type" to "setRate", "rate" to 0.0))
            assertEquals(!paused, CarPlayVideo.playing)
            val (loader, result) = load("myapp://token/key", CarPlayVideo.relayItemGeneration, relay = false)
            assertEquals(1, pending().size)
            CarPlayVideo.dismissPlayer(if (live) null else 1_000, isLive = live)
            loader.join(WAIT_MILLIS)
            assertFalse("live=$live paused=$paused", loader.isAlive)
            assertNull(result.get())
            assertTrue(pending().isEmpty())
        }
    }

    @Test fun aPauseCancelsTheLoadsInFlightAndAStopReleasesThePlayerBeforeItsItemEnds() {
        val player = openPlayer()
        for (pause in listOf<() -> Unit>({ CarPlayVideo.setPlaying(false) },
            { send(3, mapOf("type" to "setRate", "rate" to 0.0)) })) {
            if (!CarPlayVideo.playing) send(3, mapOf("type" to "setRate", "rate" to 1.0))
            assertTrue(CarPlayVideo.playing)
            val (loader, result) = load("myapp://token/key", CarPlayVideo.relayItemGeneration, relay = false)
            assertEquals(1, pending().size)
            pause()
            loader.join(WAIT_MILLIS)
            assertFalse(loader.isAlive)
            assertNull(result.get())
        }
        val generation = CarPlayVideo.relayItemGeneration
        send(3, mapOf("type" to "removePlayQueueItem"))
        assertNull(CarPlayVideo.url)
        assertTrue(CarPlayVideo.relayItemGeneration > generation)
        val order = inOrder(player)
        order.verify(player).releasePlaybackResources()
        order.verify(player).finish()
    }

    // Reports get posted publicly, so #1243 took the app out of them: no bundle ID and nothing derived from one.
    @Test fun theQueueLinesAreTheSameWhicheverAppQueuedTheItem() {
        val lines = listOf("com.example.Video", "com.example.Other").map { app ->
            endSession()
            report.clear()
            send(3, mapOf("type" to "insertPlayQueueItem", "item" to mapOf("uuid" to "u", "clientBundleID" to app,
                "Content-Location" to SOURCE, "mediaType" to "streaming")))
            assertFalse(report.toString(), report.any { it.contains(app) })
            report.filter { it.startsWith("Video: queue item identity ") || it.startsWith("Video: queue item scheme=") }
        }
        assertEquals(lines.toString(), 2, lines[0].size)
        assertEquals(lines[0], lines[1])
    }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()
    private fun send(stream: Long, value: Map<String, Any?>) { CarPlayVideo.onVideoMessage(stream, value); idle() }
    private fun pending() = ReflectionHelpers.getField<Map<Long, *>>(CarPlayVideo, "pendingUrls")

    private fun endSession() {
        CarPlayVideo.activity = null
        CarPlayVideo.onVideoSessionEnded()
        idle()
    }

    private fun openPlayer(): CarPlayVideoActivity {
        send(3, mapOf("type" to "insertPlayQueueItem", "item" to mapOf("uuid" to "first",
            "Content-Location" to SOURCE, "mediaType" to "streaming")))
        send(3, mapOf("type" to "setRate", "rate" to 1.0))
        shadowOf(host).nextStartedActivity
        return mock(CarPlayVideoActivity::class.java).also {
            `when`(it.ownsCurrentItem()).thenReturn(true)
            `when`(it.isLiveItem()).thenReturn(false)
            `when`(it.state()).thenReturn(VideoInCar.PlayerState(true, true, 12.0, 90.0, 20.0))
            CarPlayVideo.activity = it
        }
    }

    /** Starts a load on its own thread and returns once its request is waiting for the iPhone, or it has ended. */
    private fun load(url: String, generation: Long, relay: Boolean): Pair<Thread, AtomicReference<Any?>> {
        val result = AtomicReference<Any?>("unset")
        val before = pending().keys.toSet()
        val thread = Thread { result.set(runCatching { CarPlayVideo.resolveOnIphone(url, generation, relay) }.getOrElse { it }) }
        thread.start()
        val deadline = System.nanoTime() + WAIT_MILLIS * 1_000_000
        while (pending().keys.toSet() == before && thread.isAlive && System.nanoTime() < deadline) Thread.sleep(2)
        return thread to result
    }

    private companion object {
        const val SOURCE = "https://example.com/first.m3u8"
        // Below the 10 s a load waits for an answer, so a load that was not cancelled is still alive after it.
        const val WAIT_MILLIS = 5_000L
    }
}
