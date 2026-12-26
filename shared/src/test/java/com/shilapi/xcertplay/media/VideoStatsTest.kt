package com.shilapi.xcertplay.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * #1177: behind a 360° camera the picture fell to a few frames per second and then caught up. The frame rate
 * alone cannot tell frames that waited on their way from an iPhone that sent few. Nor can it tell frames shown
 * evenly from frames that leave the decoder together (#1447).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], manifest = Config.NONE)
class VideoStatsTest {
    private val ms = 1_000_000L
    private val iphoneClockAhead = 7_000_000_000_000L // the iPhone's frame times against System.nanoTime
    private var clock = 50_000_000_000L
    // A second stream's label keeps these tests away from the touch probe that the main screen shares.
    private val stats = VideoStats(" stream=111") { clock }

    @Before fun resetSharedTouchProbe() { TouchLatencyProbe.maxSendNs = 0 }

    /** A frame that the iPhone stamps now and that arrives [transitMs] later. */
    private fun frame(transitMs: Long) = stats.onReceived(1_000, clock + iphoneClockAhead, clock + transitMs * ms)

    /** One five-second window of [frames] evenly spaced frames, and its report line. */
    private fun window(frames: Int, transitMs: (Int) -> Long): String? {
        repeat(frames) { index ->
            frame(transitMs(index))
            clock += 5_000 * ms / frames
        }
        return stats.logIfDue()
    }

    @Test fun framesOnTimeShowOnlyTheirJitter() {
        val line = window(100) { index -> 8L + index % 4 * 5 }!!
        assertEquals(
            "video stats stream=111 rx=20.0fps shown=0.0fps maxGap=50ms kbps=160 recoveries=0 " +
                "touch2frame avg=-1ms max=0ms n=0 touchSendMax=0ms senderLag min=0ms max=15ms",
            line,
        )
    }

    @Test fun framesThatWaitedShowHowFarBehindTheIphoneTheyArrived() {
        window(100) { 10 }
        // Four frames in the window, each later than the one before, as in the 6.9 s video read of #1177.
        val stalled = window(4) { index -> 10 + 1_700L * (index + 1) }!!
        assertTrue(stalled, stalled.endsWith(" senderLag min=1700ms max=6800ms"))
        // The backlog drains: the first frames are still old, the last ones are on time again.
        val catchingUp = window(100) { index -> maxOf(10L, 6_810L - index * 100) }!!
        assertTrue(catchingUp, catchingUp.endsWith(" senderLag min=0ms max=6800ms"))
    }

    @Test fun fewFramesThatAreOnTimeAreNotReportedAsLag() {
        window(100) { 10 }
        val sparse = window(4) { 12 }!!
        assertTrue(sparse, sparse.contains(" rx=0.8fps "))
        assertTrue(sparse, sparse.endsWith(" senderLag min=2ms max=2ms"))
    }

    @Test fun theFloorIsTheFastestFrameOfTheLastMinuteSoClockDriftDoesNotAddUp() {
        window(100) { 10 }
        // The iPhone's clock runs slow against this one: each window arrives 3 ms "later" than the last.
        val lines = (1..20).map { step -> window(100) { 10 + 3L * step }!! }
        assertTrue(lines[0], lines[0].endsWith(" senderLag min=3ms max=3ms"))
        assertTrue(lines[11], lines[11].endsWith(" senderLag min=36ms max=36ms"))
        // From here the first window is older than a minute, and each window is measured against one twelve back.
        assertTrue(lines[12], lines[12].endsWith(" senderLag min=36ms max=36ms"))
        assertTrue(lines[19], lines[19].endsWith(" senderLag min=36ms max=36ms"))
    }

    @Test fun aMinuteWithoutFramesForgetsTheOldFloor() {
        window(100) { 10 }
        repeat(12) {
            clock += 5_000 * ms
            assertNull(stats.logIfDue())
        }
        val line = window(100) { 900 }!!
        assertTrue(line, line.endsWith(" senderLag min=0ms max=0ms"))
    }

    @Test fun framesWithoutAnIphoneTimeLeaveTheFieldOut() {
        stats.onReceived(1_000)
        stats.onReceived(1_000, senderNanos = 0L, arrivalNanos = clock)
        stats.onReceived(1_000, senderNanos = clock, arrivalNanos = 0L)
        clock += 5_000 * ms
        val line = stats.logIfDue()!!
        assertFalse(line, line.contains("senderLag"))
        assertTrue(line, line.endsWith(" touchSendMax=0ms"))
    }

    /** Hands over one frame that arrives now and is due [dueInMs] from now. */
    private fun shown(dueInMs: Long = 0L) {
        stats.onReceived(1_000)
        stats.onRendered(clock + dueInMs * ms)
    }

    private fun endWindow(): String {
        clock += 5_000 * ms
        return stats.logIfDue()!!
    }

    @Test fun framesShownEvenlyAreNotBunched() {
        repeat(120) { shown(); clock += 16 * ms }
        val line = endWindow()
        assertTrue(line, line.endsWith(" shownGap=16ms bunched=0"))
    }

    @Test fun framesThatLeaveTheDecoderTogetherAfterAWaitAreCountedWithTheWait() {
        shown()
        clock += 50 * ms
        repeat(3) { shown() }
        // Half a refresh later is still the same refresh or nearly; a whole one is not.
        clock += 7 * ms; shown()
        clock += 8 * ms; shown()
        val line = endWindow()
        assertTrue(line, line.endsWith(" shownGap=50ms bunched=3"))
    }

    @Test fun aFrameHandedOverEarlyCountsAtItsDisplayTime() {
        // Smooth video: three frames leave the decoder at once and are due one refresh apart.
        for (dueInMs in listOf(100L, 116L, 132L)) shown(dueInMs)
        // A frame without a display time is due at once, but the display still shows the ones before it first.
        shown()
        clock += 148 * ms
        shown()
        val line = endWindow()
        assertTrue(line, line.endsWith(" shownGap=16ms bunched=1"))
    }

    @Test fun aStillScreenIsNotReportedAsAShownGap() {
        shown()
        clock += 2_000 * ms
        shown()
        clock += 30 * ms
        shown()
        val line = endWindow()
        assertTrue(line, line.endsWith(" shownGap=30ms bunched=0"))
    }

    @Test fun shownTimesStartAgainWithEachWindowAndStayOutWhenNothingWasShown() {
        repeat(4) { shown() }
        clock += 400 * ms
        shown()
        val first = endWindow()
        assertTrue(first, first.endsWith(" shownGap=400ms bunched=3"))
        frame(10)
        val nothingShown = endWindow()
        assertFalse(nothingShown, nothingShown.contains("shownGap"))
        shown()
        clock += 20 * ms
        shown()
        val last = endWindow()
        assertTrue(last, last.endsWith(" shownGap=20ms bunched=0"))
    }

    @Test fun shownTimesComeBeforeTheSenderLag() {
        frame(10)
        stats.onRendered(clock)
        clock += 25 * ms
        frame(10)
        stats.onRendered(clock)
        val line = endWindow()
        assertTrue(line, line.endsWith(" shownGap=25ms bunched=0 senderLag min=0ms max=0ms"))
    }

    @Test fun aJumpOfTheIphoneClockStaysWithinTheReportedRange() {
        window(100) { 10 }
        val line = window(10) { 4_000_000_000L }!!
        assertTrue(line, line.endsWith(" senderLag min=999999ms max=999999ms"))
    }
}
