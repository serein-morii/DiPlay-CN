package com.shilapi.xcertplay.media

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/**
 * Keeps the head unit's audio clock in step with the iPhone's during music (#610).
 *
 * The iPhone sends music at its own 48 kHz and the head unit plays it at its own. A Humax BHCN-T3103C played
 * 0.76 % fast, so the 300 ms start buffer ran dry about every 70 s and music paused while it refilled. After
 * each write the renderer reports how many frames are queued; a slow average of that level over time, as the
 * track drains it between writes, drives a PI controller that, once a second, trims the track's playback rate
 * so the level stays at its target.
 * The trim is bounded by [MAX_TRIM] (26 cents at most) and settles at the head unit's own drift, which is a
 * hardware constant, so the next music stream starts from the trim this one learned.
 * The level music holds once it plays is not the start threshold. Buffered music (#1031) is fed a second ahead of
 * real time, and realtime music over Wi-Fi comes in bursts, so playback starts partway through one and the rest
 * lands on top (#1068). What the writes leave queued does not fall below the start threshold, though, unless music
 * arrives late: on the T507 in #1177 it was late for the first seconds after play(), and a target measured then took
 * the level down to 0.4 s of the 1000 ms buffer.
 */
internal class MediaClockTrim(
    private val sampleRate: Int,
    targetFrames: Long,
    integral: Double = learnedTrim,
    private val measuresTarget: Boolean = false,
) {
    /** The level, in frames, the trim steers to. */
    var targetFrames = targetFrames
        private set
    // Clean once for both phases: a NaN or out-of-range learned trim must never reach
    // roundToInt / setPlaybackRate, whether or not this instance measures the target.
    private var integral = if (integral.isFinite()) integral.coerceIn(-MAX_TRIM, MAX_TRIM) else 0.0

    /** A [mean] level over half a measurement, and the mean of the levels the writes in it left, [afterWrites]. */
    private class Half(val mean: Double, val afterWrites: Double)

    private class Measuring(val halfStartNs: Long? = null, val earlier: Half? = null) {
        var levelFrameNs = 0.0
        var afterWriteFrameNs = 0.0
    }

    private var level: Double? = null
    /** When the level was last sampled. */
    var lastSampleNs = 0L
        private set
    private var lastBuffered = 0L
    private var lastUpdateNs: Long? = null
    private var compressedBacklog = false
    private var measuring: Measuring? = if (measuresTarget) Measuring() else null
    private val startTargetFrames = targetFrames
    /** The most the renderer held when its queue was full and dropped music, or 0 before that happens. */
    private var ceilingFrames = 0L
    /**
     * The target was lowered below what the renderer held when its queue overflowed. Until the level comes down to
     * the target, the waiting packets are the overflow itself, not decoder backpressure, so the integral still learns.
     */
    private var overflowRecovery = false
    /** The measurement began at play(), with the start threshold queued, not after the lag guard cut the queue. */
    private var measuringFromStart = true
    private var lastMeasured: Measured? = null

    /** What a measurement found as it ended, in frames: the target it set and the shortfall added to reach it. */
    class Measured(val targetFrames: Long, val startFrames: Long, val shortfallFrames: Long)

    /** The measurement that ended since the last call, once, for the diagnostic report; null otherwise. */
    fun takeMeasured(): Measured? = lastMeasured.also { lastMeasured = null }

    /**
     * Measure the target again: after play() by default, or [afterCut] when the lag guard cut queued music, which
     * lowers the level for good, so it may then sit below the start threshold.
     */
    fun measureAgain(afterCut: Boolean = false) {
        overflowRecovery = false
        measuringFromStart = !afterCut
        if (measuresTarget) measuring = Measuring()
    }

    /**
     * The renderer's queue was full and dropped music while [bufferedFrames] were queued, in the track and waiting.
     * The level cannot rise above that, so a target there never reads as overfull: a slow trim then kept the queue
     * full and dropped a packet a second for 13 minutes (#1177). The target stays below what the renderer holds.
     */
    fun overflowed(bufferedFrames: Long) {
        ceilingFrames = maxOf(ceilingFrames, bufferedFrames)
        val maxTarget = maxTargetFrames()
        if (targetFrames <= maxTarget) return
        level = level?.let { (targetFrames * (1.0 + it) - maxTarget) / maxTarget }
        targetFrames = maxTarget
        overflowRecovery = true
    }

    private fun maxTargetFrames(): Long =
        if (ceilingFrames <= 0L) Long.MAX_VALUE
        else maxOf((ceilingFrames * MAX_TARGET_OF_CEILING).roundToLong(), startTargetFrames)

    /** The playback rate last asked of the track, in Hz. */
    var rate = sampleRate
        private set

    /**
     * Include compressed packets waiting for decode: those frames are already queued audio. [arrivedFrameNs] sums,
     * over each frame that arrived since [lastSampleNs], how long it has been queued.
     */
    fun sample(queuedFrames: Long, nowNs: Long, compressedFrames: Long = 0L, headMoving: Boolean = true,
        arrivedFrameNs: Double = 0.0) {
        if (targetFrames <= 0L) return
        // Decoder backpressure is not evidence that the head unit's clock runs at a different
        // rate; do not teach the *next* music stream an artificial clock correction. After an overflow lowered the
        // target, a full wired queue alone is above it when the track holds less than a third of the queue (about
        // 220 ms on the T507 in #1177): freezing the integral there kept the slow trim and the full queue.
        compressedBacklog = compressedFrames > targetFrames && !overflowRecovery
        val buffered = queuedFrames.coerceAtLeast(0L) +
            compressedFrames.coerceIn(0L, sampleRate.toLong() * 16L)
        // A clock that jumps backwards is not a negative interval.
        val elapsedNs = (nowNs - lastSampleNs).coerceAtLeast(0L)
        // Samples come only after writes, and over Wi-Fi the writes come in bursts 0.4 s apart: the level
        // just after one is its peak. Average what was queued over the time since the last write, while
        // the track drained it, or a 300 ms target reads as overfull and the trim plays fast (#807).
        // A write that finds the track full blocks while more audio arrives; that audio counts from its
        // arrival, or a full track reads up to 300 ms low and the trim wanders for minutes (#1074).
        val meanSinceLastWrite = drainedMean(lastBuffered.toDouble(), rate * elapsedNs / 1e9) +
            if (elapsedNs > 0) arrivedFrameNs / elapsedNs else 0.0
        val measure = measuring
        if (measure != null) {
            if (!headMoving) return
            addToMeasurement(measure, nowNs, elapsedNs, meanSinceLastWrite, lastBuffered.toDouble())
        } else {
            val previous = level
            level = if (previous == null || elapsedNs > STALE_NS) error(buffered.toDouble())
            else previous + (error(meanSinceLastWrite) - previous) * (1.0 - exp(-elapsedNs.toDouble() / AVERAGE_NS))
        }
        lastBuffered = buffered
        lastSampleNs = nowNs
    }

    private fun addToMeasurement(measure: Measuring, nowNs: Long, elapsedNs: Long, meanSinceLastWrite: Double,
        afterLastWrite: Double) {
        val halfStartNs = measure.halfStartNs
        if (halfStartNs == null) {
            measuring = Measuring(nowNs)
            return
        }
        measure.levelFrameNs += meanSinceLastWrite * elapsedNs
        measure.afterWriteFrameNs += afterLastWrite * elapsedNs
        if (nowNs - halfStartNs < MEASURE_HALF_NS) return
        val half = Half(measure.levelFrameNs / (nowNs - halfStartNs), measure.afterWriteFrameNs / (nowNs - halfStartNs))
        val earlier = measure.earlier
        if (earlier == null || abs(half.mean - earlier.mean) > sampleRate * HALVES_AGREE_SECONDS) {
            measuring = Measuring(nowNs, half)
            return
        }
        // Each write leaves at least the start threshold queued while music arrives on time: playback starts once it
        // is, and over Wi-Fi the rest of the burst lands on top. Only the drain between writes takes the mean below
        // it, by up to half a burst at 300 ms (#807). Writes that leave less mean the music is late, not that the link
        // holds less: on the T507 in #1177 a target measured there was about 0.6 s of the 1000 ms buffer. Steer to the
        // level on-time music would hold instead; the error against it plays slower until the level is back.
        val late = if (measuringFromStart) (startTargetFrames - earlier.afterWrites).coerceAtLeast(0.0) else 0.0
        val measured = (earlier.mean + late).roundToLong()
        targetFrames = minOf(measured, maxTargetFrames())
        if (measured > targetFrames) overflowRecovery = true
        level = error(earlier.mean)
        measuring = null
        lastMeasured = Measured(targetFrames, startTargetFrames, late.roundToLong())
    }

    private fun error(frames: Double): Double = (frames - targetFrames) / targetFrames

    /** The mean of a level that starts at [start] and drains [drained] frames at a steady pace, stopping at 0. */
    private fun drainedMean(start: Double, drained: Double): Double = when {
        drained <= 0.0 -> start
        drained <= start -> start - drained / 2
        else -> start * start / (2 * drained)
    }

    /** The playback rate to set now, or null to keep the current one. */
    fun rateDue(nowNs: Long): Int? {
        if (measuring != null) {
            val learned = (sampleRate * (1.0 + integral)).roundToInt()
            if (learned == rate) return null
            rate = learned
            return learned
        }
        val error = level ?: return null
        // Without new audio the level says nothing about the clocks: keep the trim as it is.
        if (nowNs - lastSampleNs > STALE_NS) return null
        val previousUpdate = lastUpdateNs
        if (previousUpdate != null && nowNs - previousUpdate < UPDATE_NS) return null
        // A pause between updates is not drift: integrate at most one normal step over it.
        val seconds = if (previousUpdate == null) 0.0 else ((nowNs - previousUpdate) / 1e9).coerceAtMost(MAX_STEP_SECONDS)
        lastUpdateNs = nowNs
        if (error <= 0.0) overflowRecovery = false
        // At its bound the output cannot move any further towards the error: integrating there only winds the
        // integral up. After about 50 s at +1.5 % on the T507 in #1177, the level ran a third below its target before
        // the integral came back, and a stream that ended then taught the next one to start 1.5 % fast.
        val output = KP * error + integral
        val atBound = abs(output) >= MAX_TRIM && output * error > 0.0
        if (!compressedBacklog && !atBound) {
            integral = (integral + KI * error * seconds).coerceIn(-MAX_TRIM, MAX_TRIM)
            learnedTrim = integral
        }
        val next = (sampleRate * (1.0 + (KP * error + integral).coerceIn(-MAX_TRIM, MAX_TRIM))).roundToInt()
        if (next == rate) return null
        rate = next
        return next
    }

    internal companion object {
        /** At most 1.5 % slower or faster: 26 cents, above the 0.76 % seen on #610. */
        const val MAX_TRIM = 0.015
        const val KP = 0.03
        /** Per second, per unit of level error. */
        const val KI = 0.001
        const val AVERAGE_NS = 5_000_000_000.0
        const val UPDATE_NS = 1_000_000_000L
        /** Longer than the 0.4 s between the iPhone's bursts over Wi-Fi: a longer silence is a pause or a stall. */
        const val STALE_NS = 1_000_000_000L
        const val MAX_STEP_SECONDS = 2.0
        const val MEASURE_HALF_NS = 1_500_000_000L
        const val HALVES_AGREE_SECONDS = 0.2
        /** At the level that overflowed, a third above the target: the trim plays 1 % faster than it learned. */
        const val MAX_TARGET_OF_CEILING = 0.75

        /** The drift the last music stream settled on. Each process plays to one head unit. */
        @Volatile var learnedTrim = 0.0
    }
}

/** The text of the report line about the level the clock trim holds: numbers and fixed words only. */
object MediaClockTrimLines {
    /**
     * A measurement ended (#1177): the level the trim now steers to, the start threshold, and how far below it the
     * writes left the level, which was added to the target. A shortfall above 0 means music was late as it started.
     */
    fun measured(targetFrames: Long, startFrames: Long, shortfallFrames: Long) =
        "Audio: clock trim measured targetFrames=$targetFrames startFrames=$startFrames shortfallFrames=$shortfallFrames"
}
