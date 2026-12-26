package com.shilapi.xcertplay.media

import android.graphics.SurfaceTexture
import android.media.MediaCrypto
import android.media.MediaFormat
import android.view.Surface
import java.nio.ByteBuffer
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowMediaCodec

/**
 * #1447: the stats line measures frames at the time they are due on the screen. That is when they leave the decoder,
 * unless smooth video is on: then it hands several over at once for later refreshes, which is not a bunch.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], manifest = Config.NONE)
class VideoShownTimesTest {
    private val sps = byteArrayOf(0x67, 0x42, 0xC0.toByte(), 0x1E)
    private val pps = byteArrayOf(0x68, 0xCE.toByte())
    private val avcC = byteArrayOf(1, 0x42, 0xC0.toByte(), 0x1E, 0xFF.toByte(), 0xE1.toByte(), 0, sps.size.toByte()) +
        sps + byteArrayOf(1, 0, pps.size.toByte()) + pps
    private val idr = byteArrayOf(0, 0, 0, 1, 0x65, 0x88.toByte(), 0x84.toByte(), 0x21)
    private val reports = LinkedBlockingQueue<String>()

    private object PassThroughCodec : ShadowMediaCodec.CodecConfig.Codec {
        override fun process(input: ByteBuffer, output: ByteBuffer) = Unit
        override fun onConfigured(format: MediaFormat?, surface: Surface?, crypto: MediaCrypto?, flags: Int) = Unit
    }

    @Before fun setUp() =
        ShadowMediaCodec.addDecoder(MediaFormat.MIMETYPE_VIDEO_AVC, ShadowMediaCodec.CodecConfig(64 * 1024, 64 * 1024, PassThroughCodec))

    @After fun tearDown() = ShadowMediaCodec.clearCodecs()

    @Test fun framesPacedOntoTheirOwnRefreshesAreNotBunched() {
        val line = statsLine(videoPacingDelayMillis = 200, frames = 6) { sink ->
            // Five frames handed over at once whose display times start about 0.9 s from now, 20 ms apart.
            val first = System.nanoTime() / 1000 * 1000 + 700 * MS
            repeat(5) { sink.onVideoFrame(MAIN, idr, SENDER + it * 20 * MS, first + it * 20 * MS) }
        }
        // Only the frame before them, which had no iPhone time, was shown at once.
        assertTrue(line, line.contains(" late=1 "))
        assertTrue(line, line.contains(" bunched=0"))
    }

    @Test fun withoutSmoothVideoFramesCountWhenTheyLeaveTheDecoder() {
        val line = statsLine(videoPacingDelayMillis = 0, frames = 2) { sink ->
            // The first frame has already been shown, so the second is due at least this much later.
            Thread.sleep(300)
            sink.onVideoFrame(MAIN, idr, SENDER, System.nanoTime())
        }
        val shownGapMs = checkNotNull(Regex(" shownGap=([0-9]+)ms bunched=0\\b").find(line)) { line }.groupValues[1].toInt()
        assertTrue(line, shownGapMs >= 300)
    }

    /** The stats line of a stream that showed one frame before [send], and [frames] of them in all. */
    private fun statsLine(videoPacingDelayMillis: Int, frames: Int, send: (AndroidMediaSink) -> Unit): String {
        val sink = AndroidMediaSink(surface = null, videoPacingDelayMillis = videoPacingDelayMillis)
        try {
            sink.setVideoDiagnosticHandler(MAIN) { reports += it }
            sink.setSurface(MAIN, Surface(SurfaceTexture(0)))
            sink.onVideoConfig(MAIN, avcC)
            sink.onVideoFrame(MAIN, idr)
            next { it == "first frame rendered" }
            send(sink)

            val stats = checkNotNull(sink.field<Map<Int, Any>>("videoDecoders")[MAIN]).field<VideoStats>("stats")
            val deadline = System.nanoTime() + 10_000 * MS
            while (stats.field<Int>("rendered") < frames && System.nanoTime() < deadline) Thread.sleep(5)
            assertEquals(frames, stats.field<Int>("rendered"))

            // End the five-second window now instead of waiting for it.
            synchronized(stats) {
                VideoStats::class.java.getDeclaredField("windowStartNs").apply { isAccessible = true }
                    .setLong(stats, System.nanoTime() - 6_000 * MS)
            }
            return next { it.startsWith("video stats ") }
        } finally {
            sink.close()
            sink.awaitVideoReleased(5_000)
        }
    }

    private fun next(wanted: (String) -> Boolean): String {
        while (true) {
            val report = reports.poll(10, TimeUnit.SECONDS)
            assertNotNull("no such line", report)
            if (wanted(report!!)) return report
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> Any.field(name: String): T =
        javaClass.getDeclaredField(name).apply { isAccessible = true }.get(this) as T

    private companion object {
        const val MAIN = 110
        const val MS = 1_000_000L
        const val SENDER = 7_000_000_000_000L
    }
}
