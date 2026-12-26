package com.shilapi.xcertplay.hud

import android.content.Context
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit

/**
 * The long-running dashboard writer is experimental and off by default: Dashboard song keeps the one-shot
 * writer it has used since 0.2.9 (source 0x33F00030), and nothing of the new writer runs. These tests stop
 * before any ADB contact: a failure here would otherwise reach the new writer's ADB connection.
 */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [29])
class BydClusterSongWriterChoiceTest {
    private val type = BydClusterSong::class.java
    private fun field(name: String) = type.getDeclaredField(name).apply { isAccessible = true }
    private fun get(name: String) = field(name).get(BydClusterSong)
    private fun set(name: String, value: Any?) = field(name).set(BydClusterSong, value)
    private fun call(name: String, app: Context, vararg args: Any): Any? {
        val types = arrayOf<Class<*>>(Context::class.java) + args.map { it.javaClass }
        return type.getDeclaredMethod(name, *types).apply { isAccessible = true }.invoke(BydClusterSong, app, *args)
    }
    private fun worker() = get("worker") as ClusterSongWorkerClient
    private val song = ClusterSong("Track — Artist", true, "Track")

    private fun withWriterBlocked(check: (Context) -> Unit) {
        val app = RuntimeEnvironment.getApplication()
        val writer = get("writer") as ScheduledExecutorService
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        writer.execute { entered.countDown(); release.await() }
        assertTrue(entered.await(5, TimeUnit.SECONDS))
        try {
            BydClusterSong.attach(app)
            BydOutputSettings.setClusterSong(app, true)
            set("workerMode", false)
            set("wanted", null)
            set("shown", null)
            check(app)
        } finally {
            set("wanted", null)
            set("shown", null)
            set("workerMode", false)
            set("context", null)
            BydOutputSettings.setClusterSong(app, false)
            BydOutputSettings.setClusterSongWorker(app, false)
            release.countDown()
            writer.submit {}.get(5, TimeUnit.SECONDS)
        }
    }

    @Test fun theExperimentalWriterIsOffByDefault() {
        assertFalse(BydOutputSettings.clusterSongWorker(RuntimeEnvironment.getApplication()))
    }

    // The 5-second timer is the new writer's keep-alive. With the switch off it must not ping, start or
    // refresh anything, even with a song on the card whose source the new writer never confirmed.
    @Test fun theRenewalTimerDoesNothingWhileTheExperimentalWriterIsOff() = withWriterBlocked { app ->
        set("wanted", song)
        set("shown", song)
        type.getDeclaredMethod("renew").apply { isAccessible = true }.invoke(BydClusterSong)
        assertSame(song, get("shown"))
        assertFalse(get("workerMode") as Boolean)
        assertNull(worker().lastAccess)
        assertNull(worker().lastFailure)
    }

    // The new writer writes a song again until the car confirms its source; the default writer, like main,
    // writes a song once.
    @Test fun theDefaultWriterDoesNotRewriteASongAlreadyShown() = withWriterBlocked { app ->
        set("wanted", song)
        set("shown", song)
        call("write", app, song)
        assertSame(song, get("shown"))
        assertNull(worker().lastAccess)
    }

    // Wheel notes go through the same writer. Without Dashboard song they stay on the default writer even
    // when the experimental switch is on.
    @Test fun theExperimentalWriterServesOnlyDashboardSong() = withWriterBlocked { app ->
        val useWorker = type.getDeclaredMethod("useWorker", Context::class.java).apply { isAccessible = true }
        BydOutputSettings.setClusterSongWorker(app, true)
        BydOutputSettings.setClusterSong(app, false)
        assertEquals(false, useWorker.invoke(BydClusterSong, app))
        BydOutputSettings.setClusterSong(app, true)
        set("shown", song)
        assertEquals(true, useWorker.invoke(BydClusterSong, app))
        // The new writer writes the card again itself, with its own source.
        assertNull(get("shown"))
        assertTrue(get("workerMode") as Boolean)
        // Switching it off hands the card back to the default writer, which writes it again.
        set("shown", song)
        BydOutputSettings.setClusterSongWorker(app, false)
        assertEquals(false, useWorker.invoke(BydClusterSong, app))
        assertNull(get("shown"))
        assertFalse(get("workerMode") as Boolean)
        // Choosing a writer does not connect to ADB by itself.
        assertNull(worker().lastAccess)
    }
}
