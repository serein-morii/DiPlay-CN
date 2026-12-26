package com.shilapi.xcertplay.transport

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** #1177: the report needs to show where wired traffic waited while the picture fell behind. */
class NcmLinkStatsTest {
    private var clock = 1_000_000_000L
    private val lines = mutableListOf<String>()
    private val stats = NcmLinkStats(lines::add) { clock }

    private fun passMs(millis: Long) { clock += millis * 1_000_000L }

    private fun write(bytes: Int, tookMs: Long, delivered: Boolean = true) {
        val started = stats.now()
        passMs(tookMs)
        stats.wrote(bytes, started, delivered)
    }

    @Test fun oneLineCountsBothPipesAndTheNextWindowStartsFromZero() {
        write(86, tookMs = 3)
        stats.read(1_000)
        stats.frameRead()
        stats.frameRead()
        passMs(40)
        stats.read(500)
        stats.frameRead()
        write(86, tookMs = 12)
        write(90, tookMs = 2_000, delivered = false)
        assertTrue("no line before the window is over", lines.isEmpty())
        passMs(2_945)
        stats.read(200)
        assertEquals(
            listOf(
                "NCM link stats outFrames=2 outBytes=172 outDropped=1 outWriteMaxMs=2000 outWriteTotalMs=2015 " +
                    "inReads=3 inBytes=1700 inFrames=3 inGapMaxMs=4957 windowMs=5000",
            ),
            lines,
        )
        passMs(5_000)
        write(60, tookMs = 1)
        assertEquals(
            "NCM link stats outFrames=1 outBytes=60 outDropped=0 outWriteMaxMs=1 outWriteTotalMs=1 " +
                "inReads=0 inBytes=0 inFrames=0 inGapMaxMs=0 windowMs=5001",
            lines.last(),
        )
        assertEquals(2, lines.size)
    }

    @Test fun nothingIsCountedUntilTheLinkTakesItsFirstFrame() {
        repeat(3) { write(90, tookMs = 20, delivered = false) }
        stats.read(1_000)
        stats.frameRead()
        passMs(10_000)
        stats.read(1_000)
        assertTrue("the iPhone still NAKs the pipe", lines.isEmpty())
        write(86, tookMs = 2)
        stats.read(700)
        stats.frameRead()
        passMs(4_998)
        write(86, tookMs = 0)
        assertEquals(
            listOf(
                "NCM link stats outFrames=2 outBytes=172 outDropped=0 outWriteMaxMs=2 outWriteTotalMs=2 " +
                    "inReads=1 inBytes=700 inFrames=1 inGapMaxMs=0 windowMs=5000",
            ),
            lines,
        )
    }

    @Test fun aStalledPipeShowsInTheLineThatFollowsItAndInItsWindowLength() {
        write(86, tookMs = 0)
        repeat(200) {
            stats.read(1_400)
            passMs(10)
        }
        passMs(6_890)
        stats.read(1_400)
        assertEquals(
            listOf(
                "NCM link stats outFrames=1 outBytes=86 outDropped=0 outWriteMaxMs=0 outWriteTotalMs=0 " +
                    "inReads=201 inBytes=281400 inFrames=0 inGapMaxMs=6900 windowMs=8890",
            ),
            lines,
        )
    }

    @Test fun aWaitAcrossAWindowBoundaryCountsInTheWindowWhereItEnds() {
        write(60, tookMs = 0)
        stats.read(100)
        passMs(4_999)
        write(60, tookMs = 1)
        passMs(2_000)
        stats.read(100)
        passMs(2_999)
        write(60, tookMs = 1)
        assertEquals(2, lines.size)
        assertTrue(lines[0], lines[0].endsWith(" inReads=1 inBytes=100 inFrames=0 inGapMaxMs=0 windowMs=5000"))
        assertTrue(lines[1], lines[1].endsWith(" inReads=1 inBytes=100 inFrames=0 inGapMaxMs=7000 windowMs=5000"))
    }

    @Test fun theFirstWindowStartsWithTheFirstTransferAndAQuietLinkWritesNothing() {
        passMs(60_000)
        write(60, tookMs = 1)
        passMs(4_998)
        stats.read(10)
        assertTrue(lines.isEmpty())
        passMs(1)
        stats.read(10)
        assertTrue(lines.single(), lines.single().endsWith(" windowMs=5000"))
        passMs(60_000)
        assertEquals(1, lines.size)
    }

    @Test fun aFailingReportCallbackDoesNotReachTheTransfer() {
        var reports = 0
        val failing = NcmLinkStats({ reports++; error("report closed") }) { clock }
        failing.wrote(60, failing.now(), delivered = true)
        passMs(5_000)
        failing.read(10)
        val started = failing.now()
        passMs(5_000)
        failing.wrote(60, started, delivered = true)
        assertEquals(2, reports)
    }
}
