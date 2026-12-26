package com.shilapi.xcertplay.media

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import kotlin.random.Random

class MediaClockTrimTest {
    @Before fun forgetLearnedTrim() { MediaClockTrim.learnedTrim = 0.0 }
    @After fun cleanUp() { MediaClockTrim.learnedTrim = 0.0 }

    /**
     * A head unit whose audio clock runs [drift] fast: the iPhone sends 352-frame packets at 48 kHz, with
     * gaps of 50–150 ms followed by a catch-up burst; the head unit plays 1024-frame periods.
     */
    private class Drive(val drift: Double, val trimmed: Boolean, seed: Int = 7) {
        val target = 14_400L // 300 ms at 48 kHz, as #610's music track started
        val trim = MediaClockTrim(48_000, target)
        val random = Random(seed)
        var queued = target.toDouble()
        var starved = 0
        var lowest = queued
        val rates = mutableListOf<Int>()

        fun run(seconds: Int) {
            var rate = 48_000
            var nextPacketMs = 0.0
            var pending = 0
            var gapUntilMs = -1.0
            var played = 0.0
            for (ms in 0 until seconds * 1000) {
                val nowNs = ms * 1_000_000L
                if (random.nextDouble() < 0.4 / 1000) gapUntilMs = ms + 50 + random.nextDouble() * 100
                while (nextPacketMs <= ms) { pending += 352; nextPacketMs += 352 / 48.0 }
                if (ms >= gapUntilMs && pending > 0) {
                    queued += pending
                    pending = 0
                    if (trimmed) {
                        trim.sample(queued.toLong(), nowNs)
                        trim.rateDue(nowNs)?.let { rate = it; rates += it }
                    }
                }
                played += rate * (1 + drift) / 1000.0
                while (played >= 1024) {
                    played -= 1024
                    if (queued >= 1024) queued -= 1024 else { starved++; queued = 0.0 }
                }
                lowest = minOf(lowest, queued)
            }
        }
    }

    /**
     * Wireless CarPlay: the iPhone sends about 0.4 s of music at once, every 0.4 s by its clock give or take
     * 30 ms (#807, #976). The head unit's clock is accurate; playback starts once the target, and at least one
     * burst, is queued, or [queuedAtStart]. With [measures] the trim measures its target, as the renderer's does.
     * A Wi-Fi hole loses [lostFrames] from the bursts due from [lossAtMs] on.
     */
    private class BurstDrive(targetMs: Int, seed: Int = 7, measures: Boolean = false, queuedAtStart: Long = 0L,
        private var lostFrames: Int = 0, private val lossAtMs: Int = 60_000) {
        val target = 48L * targetMs
        val trim = MediaClockTrim(48_000, target, measuresTarget = measures)
        val random = Random(seed)
        var queued = maxOf(target, 19_200L, queuedAtStart).toDouble()
        val starvedSeconds = mutableListOf<Int>()
        val ratesAfterAMinute = mutableListOf<Int>()
        val rateEachSecond = mutableListOf<Int>()

        fun run(seconds: Int) {
            var rate = 48_000
            var burst = 1
            var nextBurstMs = 400.0
            var played = 0.0
            for (ms in 0 until seconds * 1000) {
                val nowNs = ms * 1_000_000L
                if (ms >= nextBurstMs) {
                    val lost = if (ms >= lossAtMs) minOf(lostFrames, 19_200) else 0
                    lostFrames -= lost
                    queued += 19_200 - lost
                    burst++
                    nextBurstMs = burst * 400 + (random.nextDouble() - 0.5) * 60
                    trim.sample(queued.toLong(), nowNs)
                    trim.rateDue(nowNs)?.let { rate = it }
                    if (ms >= 60_000) ratesAfterAMinute += rate
                }
                if (ms % 1000 == 0) rateEachSecond += rate
                played += rate / 1000.0
                while (played >= 1024) {
                    played -= 1024
                    if (queued >= 1024) queued -= 1024 else { starvedSeconds += ms / 1000; queued = 0.0 }
                }
            }
        }
    }

    /**
     * Wired CarPlay on the QUAD-CORE T507 in #1177. The iPhone sends a 355-frame LPCM packet every 7.4 ms, the
     * renderer queues at most 192 of them (1.4 s) and writes them into a track of [trackMs], and the head unit's
     * clock is accurate. Playback has just restarted after a camera stall: the refill burst left 185 packets queued
     * and the trim still plays at the slow rate it learned while the track ran dry. With [measureOnDrop] each drop
     * measures the target again, as 0.2.22's renderer did; otherwise the trim hears that the queue overflowed.
     * The head unit plays [halChunkFrames] at a time: a HAL that takes large chunks blocks writes for that long.
     */
    private class WiredDrive(trackMs: Int, startMs: Int, learned: Double, val measureOnDrop: Boolean = false,
        private val halChunkFrames: Int = 256) {
        val trim: MediaClockTrim
        private val trackCapacity = 48.0 * trackMs
        private var trackQueued = trackCapacity
        private val queue = ArrayDeque<Pair<Int, Long>>() // RTP sample, arrival
        private var newestSample = 0
        val dropSeconds = mutableListOf<Int>()
        val ratesAfterAMinute = mutableListOf<Int>()

        init {
            MediaClockTrim.learnedTrim = learned
            trim = MediaClockTrim(48_000, 48L * startMs, measuresTarget = true)
            repeat(185) { arrive(0L) }
        }

        private fun arrive(nowNs: Long) {
            newestSample += PACKET_FRAMES
            if (queue.size < 192) queue.addLast(newestSample to nowNs) else dropSeconds += (nowNs / 1_000_000_000L).toInt()
        }

        fun run(seconds: Int) {
            var rate = trim.rate
            var nextPacketMs = 0.0
            var played = 0.0
            var droppedAtLastWrite = dropSeconds.size
            var lastWriteNs = 0L
            for (ms in 0 until seconds * 1000) {
                val nowNs = ms * 1_000_000L
                while (nextPacketMs <= ms) { arrive(nowNs); nextPacketMs += PACKET_FRAMES / 48.0 }
                while (queue.isNotEmpty() && trackQueued + PACKET_FRAMES <= trackCapacity) {
                    queue.removeFirst()
                    trackQueued += PACKET_FRAMES
                    // What AudioRenderer.trimClock reads after each write.
                    val waiting = queue.firstOrNull()?.let { (newestSample - it.first).toLong() } ?: 0L
                    val arrivedFrameNs = queue.drop(1).filter { it.second > lastWriteNs }
                        .sumOf { PACKET_FRAMES.toDouble() * (nowNs - it.second) }
                    if (dropSeconds.size != droppedAtLastWrite) {
                        droppedAtLastWrite = dropSeconds.size
                        if (measureOnDrop) trim.measureAgain() else trim.overflowed(trackQueued.toLong() + waiting)
                    }
                    trim.sample(trackQueued.toLong(), nowNs, waiting, arrivedFrameNs = arrivedFrameNs)
                    lastWriteNs = nowNs
                    trim.rateDue(nowNs)?.let { rate = it }
                }
                if (ms >= 60_000 && ms % 1000 == 0) ratesAfterAMinute += rate
                played += rate / 1000.0
                while (played >= halChunkFrames) {
                    played -= halChunkFrames
                    trackQueued = (trackQueued - halChunkFrames).coerceAtLeast(0.0)
                }
            }
        }

        companion object { const val PACKET_FRAMES = 355 }
    }

    /**
     * Wired CarPlay on the QUAD-CORE T507 in #1177 with the 1000 ms music buffer. Playback starts once the start level,
     * 48 000 frames, is in the 1200 ms track, and the iPhone then sends a 355-frame packet every 7.4 ms as it plays
     * them. Each of [stalls] holds the iPhone's music back, as opening or closing the 360° camera did: nothing arrives
     * for [Stall.forMs], music then arrives as it is played but that much late for [Stall.lateForMs], and then the
     * late music arrives at once. The head unit's clock is accurate.
     */
    private class WiredStartDrive(private val stalls: List<Stall>, private val halChunkFrames: Int = 256) {
        class Stall(val atMs: Int, val forMs: Int, val lateForMs: Int)

        val trim = MediaClockTrim(48_000, START_FRAMES, measuresTarget = true)
        private val trackCapacity = 57_600.0
        private var trackQueued = START_FRAMES.toDouble()
        private val queue = ArrayDeque<Pair<Int, Long>>() // RTP sample, arrival
        private var newestSample = 0
        private var sentPackets = 0
        var dropped = 0
        val underrunSeconds = mutableListOf<Int>()
        val levelEachSecond = mutableListOf<Long>()
        val rateEachSecond = mutableListOf<Int>()

        /** How far into the iPhone's music, in ms after playback started, the audio that has arrived by [ms] goes. */
        private fun arrivedUpToMs(ms: Int): Double {
            val stall = stalls.firstOrNull { ms >= it.atMs && ms < it.atMs + it.forMs + it.lateForMs } ?: return ms.toDouble()
            return if (ms < stall.atMs + stall.forMs) stall.atMs.toDouble() else (ms - stall.forMs).toDouble()
        }

        fun run(seconds: Int) {
            var rate = trim.rate
            var played = 0.0
            var lastWriteNs = 0L
            for (ms in 0 until seconds * 1000) {
                val nowNs = ms * 1_000_000L
                val arrivedUpTo = arrivedUpToMs(ms)
                while ((sentPackets + 1) * PACKET_FRAMES / 48.0 <= arrivedUpTo) {
                    sentPackets++
                    newestSample += PACKET_FRAMES
                    if (queue.size < 192) queue.addLast(newestSample to nowNs) else dropped++
                }
                while (queue.isNotEmpty() && trackQueued + PACKET_FRAMES <= trackCapacity) {
                    queue.removeFirst()
                    trackQueued += PACKET_FRAMES
                    // What AudioRenderer.trimClock reads after each write.
                    val waiting = queue.firstOrNull()?.let { (newestSample - it.first).toLong() } ?: 0L
                    val arrivedFrameNs = queue.drop(1).filter { it.second > lastWriteNs }
                        .sumOf { PACKET_FRAMES.toDouble() * (nowNs - it.second) }
                    trim.sample(trackQueued.toLong(), nowNs, waiting, arrivedFrameNs = arrivedFrameNs)
                    lastWriteNs = nowNs
                    trim.rateDue(nowNs)?.let { rate = it }
                }
                if (ms % 1000 == 0) {
                    levelEachSecond += trackQueued.toLong() + queue.size * PACKET_FRAMES.toLong()
                    rateEachSecond += rate
                }
                played += rate / 1000.0
                while (played >= halChunkFrames) {
                    played -= halChunkFrames
                    if (trackQueued < halChunkFrames) underrunSeconds += ms / 1000
                    trackQueued = (trackQueued - halChunkFrames).coerceAtLeast(0.0)
                }
            }
        }

        companion object {
            const val PACKET_FRAMES = 355
            const val START_FRAMES = 48_000L
        }
    }

    @Test fun aStallAsWiredMusicStartsDoesNotLowerTheLevelTheTrimHolds() {
        // 11-17 10:41:47 in #1177: the 360° camera opened as music started, and the music that arrived over the next
        // seconds was late. The target measured there was about 0.6 s of the 1000 ms buffer. Once the late music came,
        // the trim played 1.5 % fast for 50 s and ran the level down to 0.4 s, so music cut out when closing the camera
        // at 10:43:25 held it back by about half a second.
        for (stallAtMs in listOf(500, 1000, 1500)) for (stallMs in listOf(300, 600)) for (chunk in listOf(256, 13_440)) {
            MediaClockTrim.learnedTrim = 0.0
            val case = "a $stallMs ms stall $stallAtMs ms after play(), $chunk-frame chunks"
            val drive = WiredStartDrive(listOf(WiredStartDrive.Stall(stallAtMs, stallMs, lateForMs = 5_000),
                WiredStartDrive.Stall(98_000, 500, lateForMs = 0)), chunk)
            drive.run(180)
            assertEquals("$case: target", 48_000.0, drive.trim.targetFrames.toDouble(), 2_400.0)
            assertEquals("$case: seconds at +1.5 %", 0, drive.rateEachSecond.count { it >= 48_720 })
            assertEquals("$case: music ran dry at", emptyList<Int>(), drive.underrunSeconds.distinct())
            assertEquals("$case: packets dropped", 0, drive.dropped)
        }
    }

    @Test fun onlyALagGuardCutLetsTheTargetFallBelowTheStartThreshold() {
        // Each write leaves 24 000 frames, half the 1000 ms start threshold, and 4 800 drain before the next.
        fun targetAfter(measureAgain: MediaClockTrim.() -> Unit): Long {
            val trim = MediaClockTrim(48_000, 48_000, measuresTarget = true).apply(measureAgain)
            for (step in 0..40) {
                val nowNs = step * 100_000_000L
                trim.sample(24_000, nowNs)
                trim.rateDue(nowNs)
            }
            return trim.targetFrames
        }
        // After play() that is late music: the target is the start threshold, less the drain between writes.
        assertEquals(45_600L, targetAfter { measureAgain() })
        // The lag guard cut queued music, so the level left is what the link holds now.
        assertEquals(21_600L, targetAfter { measureAgain(afterCut = true) })
    }

    @Test fun aMeasurementThatEndsSaysOnceWhatItFound() {
        // As above: each write leaves half the 1000 ms start threshold, and 4 800 frames drain before the next.
        fun measuredAfter(measureAgain: MediaClockTrim.() -> Unit): List<MediaClockTrim.Measured> {
            val trim = MediaClockTrim(48_000, 48_000, measuresTarget = true).apply(measureAgain)
            val found = mutableListOf<MediaClockTrim.Measured>()
            for (step in 0..40) {
                val nowNs = step * 100_000_000L
                trim.sample(24_000, nowNs)
                trim.takeMeasured()?.let {
                    // Two halves of 1.5 s after the first sample.
                    assertEquals(30, step)
                    assertEquals(trim.targetFrames, it.targetFrames)
                    found += it
                }
                trim.rateDue(nowNs)
            }
            return found
        }
        val late = measuredAfter { measureAgain() }.single()
        assertEquals(listOf(45_600L, 48_000L, 24_000L), listOf(late.targetFrames, late.startFrames, late.shortfallFrames))
        val cut = measuredAfter { measureAgain(afterCut = true) }.single()
        assertEquals(listOf(21_600L, 48_000L, 0L), listOf(cut.targetFrames, cut.startFrames, cut.shortfallFrames))
        // A trim with a fixed target measures nothing.
        val fixed = MediaClockTrim(48_000, 48_000)
        for (step in 0..40) fixed.sample(24_000, step * 100_000_000L)
        assertNull(fixed.takeMeasured())
        assertEquals("Audio: clock trim measured targetFrames=45600 startFrames=48000 shortfallFrames=24000",
            MediaClockTrimLines.measured(late.targetFrames, late.startFrames, late.shortfallFrames))
    }

    @Test fun overWiFiAMeasuredLevelBelowTheStartThresholdIsKept() {
        // Playback started near the end of a burst, so the drained mean of the 0.4 s bursts sits below the 300 ms start
        // threshold, but each burst leaves more than that queued (#807, #1068). That is the level the link holds:
        // steering above it would play the music slow.
        for (seed in 1..3) {
            MediaClockTrim.learnedTrim = 0.0
            val drive = BurstDrive(300, seed, measures = true, queuedAtStart = 22_000)
            drive.run(300)
            assertTrue("seed $seed target ${drive.trim.targetFrames}", drive.trim.targetFrames < 13_000)
            assertEquals("seed $seed", 48_000.0, drive.ratesAfterAMinute.average(), 20.0)
            assertEquals("seed $seed starved at", emptyList<Int>(), drive.starvedSeconds)
        }
    }

    @Test fun atItsBoundTheTrimTeachesTheNextStreamNothing() {
        val trim = MediaClockTrim(48_000, 14_400)
        // Nothing queued for a minute: the trim plays as slowly as it may, and more integral could not slow it more.
        for (second in 0..60) {
            val nowNs = second * 1_000_000_000L
            trim.sample(0, nowNs)
            trim.rateDue(nowNs)
        }
        assertEquals(47_280, trim.rate)
        assertEquals(0.0, MediaClockTrim.learnedTrim, 1e-9)
        val next = MediaClockTrim(48_000, 14_400)
        next.sample(14_400, 0)
        assertNull("the next stream starts at the iPhone's rate", next.rateDue(0))
    }

    @Test fun afterAWiFiHoleTheTrimLeavesTheFloorSoonerAndOvershootsLess() {
        // #1260's Geely Monjaro: a 1000 ms wireless buffer, an exact clock, and a Wi-Fi hole that lost 42 AAC packets.
        // The level fell to a quarter and the trim played 1.5 % slow. Integrating there took the integral to -1.5 %, so
        // the trim held 47 280 Hz for a minute after the level was back and then overshot to about 48 310 Hz. Here
        // that took 40-44 s at 47 280 Hz and up to 48 298 Hz.
        for (seed in 1..3) {
            MediaClockTrim.learnedTrim = 0.0
            val drive = BurstDrive(1000, seed, measures = true, lostFrames = 42 * 1024)
            drive.run(400)
            val afterTheHole = drive.rateEachSecond.drop(60)
            assertTrue("seed $seed: ${afterTheHole.count { it == 47_280 }} s at 47 280 Hz", afterTheHole.count { it == 47_280 } < 30)
            assertTrue("seed $seed: up to ${afterTheHole.max()} Hz", afterTheHole.max() < 48_250)
            assertEquals("seed $seed", 48_000.0, afterTheHole.takeLast(30).average(), 30.0)
        }
    }

    @Test fun measuringAgainAtEveryDropHeldTheSlowRateAndTheFullQueue() {
        // The 47 597 Hz of the #1177 report, and a packet dropped about every second for as long as music plays.
        val drive = WiredDrive(trackMs = 500, startMs = 300, learned = -0.0084, measureOnDrop = true)
        drive.run(300)
        assertEquals(47_597, drive.trim.rate)
        assertTrue("dropped ${drive.dropSeconds.size}", drive.dropSeconds.size > 300)
        assertTrue("last drop at ${drive.dropSeconds.last()} s", drive.dropSeconds.last() >= 295)
    }

    @Test fun aFullQueueSpeedsUpTheSlowTrimLearnedInAStall() {
        // The 300 ms and 1000 ms wired music buffers.
        for (trackMs in listOf(500, 1200)) {
            val drive = WiredDrive(trackMs, startMs = trackMs - 200, learned = -0.0084)
            drive.run(300)
            assertTrue("$trackMs ms track dropped at ${drive.dropSeconds} s", drive.dropSeconds.all { it < 10 })
            assertEquals("$trackMs ms track", 48_000.0, drive.trim.rate.toDouble(), 60.0)
            assertEquals("$trackMs ms track", 0.0, MediaClockTrim.learnedTrim, 0.002)
            assertTrue("$trackMs ms track max ${drive.ratesAfterAMinute.max()}", drive.ratesAfterAMinute.max() < 48_600)
        }
    }

    @Test fun evenFromTheSlowestTrimAFullQueueStopsDroppingWithinHalfAMinute() {
        for (trackMs in listOf(500, 1200)) {
            val drive = WiredDrive(trackMs, startMs = trackMs - 200, learned = -MediaClockTrim.MAX_TRIM)
            drive.run(300)
            assertTrue("$trackMs ms track dropped at ${drive.dropSeconds} s", drive.dropSeconds.all { it < 30 })
            assertTrue("$trackMs ms track dropped ${drive.dropSeconds.size}", drive.dropSeconds.size < 20)
        }
    }

    @Test fun atTheTrackFillOfTheReportAFullQueueStillLetsTheSlowTrimRelearn() {
        // In the #1177 report the T507's track held about 10 600 frames at the 300 ms setting and 14 700 at 500 ms,
        // and writes blocked for up to 280 ms. The full queue alone is then above the lowered target; the trim must
        // still learn from it, or it keeps the slow rate, parks the queue near full and teaches the next stream.
        val cases = listOf(
            Triple(220, 300, 256), Triple(220, 300, 8_000), Triple(310, 500, 256), Triple(310, 500, 13_440))
        for ((trackMs, startMs, chunk) in cases) for (learned in listOf(-0.0084, -MediaClockTrim.MAX_TRIM)) {
            val case = "$trackMs ms track, $chunk-frame chunks, learned $learned"
            val drive = WiredDrive(trackMs, startMs, learned, halChunkFrames = chunk)
            drive.run(300)
            // From the slowest trim with 280 ms chunks the integral needs about 70 s to climb back.
            val lastDropBy = if (learned < -0.01 && chunk > 10_000) 90 else 60
            assertTrue("$case dropped at ${drive.dropSeconds} s", drive.dropSeconds.all { it < lastDropBy })
            assertEquals(case, 0.0, MediaClockTrim.learnedTrim, 0.002)
            assertEquals(case, 48_000.0, drive.trim.rate.toDouble(), 60.0)
        }
    }

    @Test fun anOverflowWithRoomAboveTheTargetLeavesTheTrimAlone() {
        val kept = MediaClockTrim(48_000, 14_400)
        // A burst after a gap overflowed the queue with four times the target queued, and a queue whose
        // timestamps restarted read almost nothing: neither lowers the target below where it is.
        val overflowed = listOf(57_600L, 1_000L).map { MediaClockTrim(48_000, 14_400).apply { overflowed(it) } }
        val rates = mutableSetOf<Int>()
        for (step in 0..300) {
            val nowNs = step * 100_000_000L
            val level = if (step < 150) 21_600L else 9_600L
            for (trim in overflowed + kept) {
                trim.sample(level, nowNs)
                trim.rateDue(nowNs)
            }
            for (trim in overflowed) assertEquals("at ${step * 100} ms", kept.rate, trim.rate)
            rates += kept.rate
        }
        assertTrue("rates $rates", rates.size > 5)
    }

    @Test fun overWiFiTheDefaultBufferIsNotPlayedFast() {
        for (seed in 1..3) {
            MediaClockTrim.learnedTrim = 0.0
            val drive = BurstDrive(300, seed)
            drive.run(300)
            assertEquals("seed $seed starved at ${drive.starvedSeconds}", 0, drive.starvedSeconds.count { it >= 60 })
            assertEquals("seed $seed", 48_000.0, drive.ratesAfterAMinute.average(), 20.0)
            assertTrue("seed $seed max ${drive.ratesAfterAMinute.max()}", drive.ratesAfterAMinute.max() < 48_200)
        }
    }

    @Test fun overWiFiALongerBufferAlsoSettlesAtTheIphonesClock() {
        val drive = BurstDrive(1000)
        drive.run(300)
        assertEquals(emptyList<Int>(), drive.starvedSeconds)
        assertEquals(48_000.0, drive.ratesAfterAMinute.average(), 20.0)
    }

    @Test fun withoutTheTrimA076PercentFastHeadUnitRunsDryEveryMinuteOrSo() {
        val drive = Drive(0.0076, trimmed = false)
        drive.run(300)
        assertTrue("starved ${drive.starved}", drive.starved >= 3)
    }

    @Test fun theTrimSettlesAtTheHeadUnitsDriftAndMusicNeverRunsDry() {
        val drive = Drive(0.0076, trimmed = true)
        drive.run(300)
        assertEquals(0, drive.starved)
        assertTrue("lowest ${drive.lowest}", drive.lowest > 0.2 * drive.target)
        // 48000 / 1.0076: the track plays that much slower, so the fast clock consumes 48 kHz.
        assertEquals(47_638.0, drive.trim.rate.toDouble(), 15.0)
        assertEquals(-0.0075, MediaClockTrim.learnedTrim, 0.0003)
    }

    @Test fun aSlowHeadUnitIsTrimmedTheOtherWay() {
        val drive = Drive(-0.0076, trimmed = true)
        drive.run(300)
        assertEquals(0, drive.starved)
        assertEquals(48_368.0, drive.trim.rate.toDouble(), 15.0)
    }

    @Test fun anAccurateClockIsLeftAlone() {
        val drive = Drive(0.0, trimmed = true)
        drive.run(300)
        assertEquals(0, drive.starved)
        assertEquals(48_000.0, drive.trim.rate.toDouble(), 5.0)
    }

    @Test fun theTrimStaysWithinOnePointFivePercent() {
        val trim = MediaClockTrim(48_000, 14_400)
        // Nothing queued for minutes: the trim stops at its bound.
        for (second in 0..600) {
            val nowNs = second * 1_000_000_000L
            trim.sample(0, nowNs)
            trim.rateDue(nowNs)
        }
        assertEquals(47_280, trim.rate)
    }

    @Test fun withoutNewAudioTheTrimHolds() {
        val trim = MediaClockTrim(48_000, 14_400)
        trim.sample(7_200, 0)
        assertEquals(47_280, trim.rateDue(0))
        // The iPhone paused: no write for 2 s, so no update even though the last level was low.
        assertNull(trim.rateDue(2_000_000_000L))
        assertEquals(47_280, trim.rate)
        // Music resumes at the target level: the average restarts there.
        trim.sample(14_400, 2_100_000_000L)
        assertEquals(48_000, trim.rateDue(2_100_000_000L))
    }

    @Test fun aLongPauseDoesNotCountAsDrift() {
        val trim = MediaClockTrim(48_000, 14_400)
        trim.sample(14_400, 0)
        trim.rateDue(0)
        // Five minutes later music resumes with a short first burst: one step, not 300 s, is integrated.
        val resumeNs = 300_000_000_000L
        trim.sample(10_080, resumeNs)
        assertEquals(47_539, trim.rateDue(resumeNs))
        assertEquals(-0.0006, MediaClockTrim.learnedTrim, 1e-9)
    }

    @Test fun aNewStreamStartsFromTheLearnedTrim() {
        MediaClockTrim.learnedTrim = -0.0075
        val trim = MediaClockTrim(48_000, 14_400)
        trim.sample(14_400, 0)
        assertEquals(47_640, trim.rateDue(0))
    }

    @Test fun updatesComeAtMostOnceASecond() {
        val trim = MediaClockTrim(48_000, 14_400)
        trim.sample(7_200, 0)
        assertEquals(47_280, trim.rateDue(0))
        trim.sample(14_400, 500_000_000L)
        assertNull(trim.rateDue(500_000_000L))
    }

    @Test fun aLargeCompressedQueueMustNotTrickClockControlIntoSlowingDownFurther() {
        val trim = MediaClockTrim(48_000, 14_400)
        // The #806 recording had 150-192 pending AAC packets while Android's track writes
        // reported a small hardware PCM queue. Those packets are not 'missing' music.
        for (second in 1..12) {
            trim.sample(4_800, second * 1_000_000_000L, compressedFrames = 96 * 1024L)
            trim.rateDue(second * 1_000_000_000L)
        }
        assertTrue("slow playback grows a 2-second packet backlog; rate=${trim.rate}", trim.rate >= 48_000)
        // Decoder congestion is not a characteristic of the vehicle's playback clock. A future
        // song should not inherit a +1.5% learned pitch error caused by a temporary stall.
        assertEquals(0.0, MediaClockTrim.learnedTrim, 1e-8)
    }

    @Test fun aNonFiniteLearnedTrimIsCleanedForBothPhases() {
        MediaClockTrim.learnedTrim = Double.NaN
        val trim = MediaClockTrim(48_000, 14_400)
        trim.sample(14_400, 0)
        assertNull(trim.rateDue(0))
        assertTrue(MediaClockTrim.learnedTrim.isFinite())
    }

    @Test fun anOutOfRangeIntegralCannotGiveTheMeasuringPhaseAnAbsurdRate() {
        val high = MediaClockTrim(48_000, 14_400, integral = 100.0, measuresTarget = true).rateDue(0)
        assertTrue("rate=$high", (high ?: Int.MAX_VALUE) <= 48_720)
        val low = MediaClockTrim(48_000, 14_400, integral = -2.0, measuresTarget = true).rateDue(0)
        assertTrue("rate=$low", (low ?: Int.MIN_VALUE) >= 47_280)
    }

    @Test fun aBackwardsClockCannotCorruptTheLevelIntoNaN() {
        val trim = MediaClockTrim(48_000, 14_400)
        trim.sample(14_400, 0L)
        val backwards = -4_000_000_000_000L
        trim.sample(14_400, backwards)
        trim.rateDue(backwards)
        assertEquals(48_000, trim.rate)
    }
}
