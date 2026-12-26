package com.shilapi.xcertplay.media

import android.util.Log

/** Five-second video counters that separate network/iPhone gaps from decoder throughput. */
internal class VideoStats(
    private val label: String = "",
    private val nanoTime: () -> Long = System::nanoTime,
) {
    private var windowStartNs = nanoTime()
    private var lastArrivalNs = 0L
    private var received = 0
    private var rendered = 0
    private var recoveries = 0
    private var bytes = 0L
    private var maxArrivalGapNs = 0L
    private var lastDueNs = 0L
    private var maxShownGapNs = 0L
    private var bunched = 0
    private var touchSamples = 0
    private var touchLatencySumNs = 0L
    private var maxTouchLatencyNs = 0L
    private val decodeMicros = IntArray(1024)
    private var decodeSamples = 0
    private var late = 0
    private var pacingDelayNanos = 0L
    // Arrival minus the iPhone's frame time, per frame. The two clocks share no epoch, so the smallest value of
    // this window and the twelve before it (about a minute) stands for a frame that was not held up.
    private var minTransitNs = Long.MAX_VALUE
    private var maxTransitNs = Long.MIN_VALUE
    private val transitFloors = LongArray(TRANSIT_FLOOR_WINDOWS) { Long.MAX_VALUE }
    private var transitFloorIndex = 0

    /**
     * [senderNanos] is the iPhone's frame time and [arrivalNanos] when the frame finished arriving
     * (System.nanoTime); 0 when unknown.
     */
    @Synchronized fun onReceived(size: Int, senderNanos: Long = 0L, arrivalNanos: Long = 0L) {
        if (senderNanos > 0 && arrivalNanos > 0) {
            val transit = arrivalNanos - senderNanos
            minTransitNs = minOf(minTransitNs, transit)
            maxTransitNs = maxOf(maxTransitNs, transit)
        }
        val now = nanoTime()
        val gap = now - lastArrivalNs
        if (lastArrivalNs != 0L && gap < IDLE_GAP_NS) maxArrivalGapNs = maxOf(maxArrivalGapNs, gap)
        lastArrivalNs = now
        // Touches only change the main screen; a second stream must not consume their samples.
        val touchLatency = if (label.isEmpty()) TouchLatencyProbe.onFrame(now) else -1L
        if (touchLatency >= 0) {
            touchSamples++
            touchLatencySumNs += touchLatency
            maxTouchLatencyNs = maxOf(maxTouchLatencyNs, touchLatency)
        }
        received++
        bytes += size
    }

    /**
     * A decoded frame was handed over for display, due at [dueNanos] (System.nanoTime): at once, or at its display
     * time with smooth video. Frames that leave the decoder together after a wait show as `bunched` and a long
     * `shownGap` (#1447).
     */
    @Synchronized fun onRendered(dueNanos: Long) {
        rendered++
        if (lastDueNs != 0L) {
            // The display takes frames in the order they are handed over, so none is due before the one ahead of it.
            val gap = (dueNanos - lastDueNs).coerceAtLeast(0L)
            if (gap < IDLE_GAP_NS) maxShownGapNs = maxOf(maxShownGapNs, gap)
            if (gap < BUNCHED_NS) bunched++
        }
        lastDueNs = maxOf(lastDueNs, dueNanos)
    }

    @Synchronized fun onRecovery() { recoveries++ }

    /** Time from queueing a frame into the decoder to dequeueing its output. */
    @Synchronized fun onDecodeLatency(ns: Long) {
        if (decodeSamples < decodeMicros.size) decodeMicros[decodeSamples++] = (ns / 1000).coerceIn(0L, Int.MAX_VALUE.toLong()).toInt()
    }

    /** A paced frame left the decoder after its display time and was shown at once. */
    @Synchronized fun onLate() { late++ }

    /** Smooth video's current display delay ([PacingDelay]). */
    @Synchronized fun onPacingDelay(ns: Long) { pacingDelayNanos = ns }

    private fun decodeSummary(): String {
        if (decodeSamples == 0) return ""
        val sorted = decodeMicros.copyOf(decodeSamples).also { it.sort() }
        fun percentileMs(p: Int) = sorted[(decodeSamples - 1) * p / 100] / 1000
        val delay = if (pacingDelayNanos > 0) " delay=%dms".format(pacingDelayNanos / 1_000_000) else ""
        return " decode p50=%dms p90=%dms late=%d".format(percentileMs(50), percentileMs(90), late) + delay
    }

    private fun shownSummary(): String =
        if (rendered == 0) "" else " shownGap=${maxShownGapNs / 1_000_000}ms bunched=$bunched"

    /**
     * How far this window's frames arrived behind the iPhone's frame time: the least and the most delayed frame,
     * each against the fastest frame of the last minute. A picture that waited on its way (#1177) shows as a
     * large `max`; an iPhone that sent few frames, each on time, does not. Call once per window: it also ends
     * the window, so that a minute without frames forgets the old floor instead of letting clock drift into it.
     */
    private fun senderLagSummary(): String {
        val windowMin = minTransitNs
        val windowMax = maxTransitNs
        minTransitNs = Long.MAX_VALUE
        maxTransitNs = Long.MIN_VALUE
        val floor = minOf(windowMin, transitFloors.min())
        transitFloors[transitFloorIndex] = windowMin
        transitFloorIndex = (transitFloorIndex + 1) % transitFloors.size
        if (windowMin == Long.MAX_VALUE) return ""
        fun lagMs(transit: Long) = ((transit - floor) / 1_000_000).coerceIn(0L, MAX_REPORTED_LAG_MS)
        return " senderLag min=${lagMs(windowMin)}ms max=${lagMs(windowMax)}ms"
    }

    @Synchronized fun logIfDue(): String? {
        val now = nanoTime()
        val elapsedNs = now - windowStartNs
        if (elapsedNs < WINDOW_NS) return null
        val seconds = elapsedNs / 1e9
        val senderLag = senderLagSummary()
        if (received == 0 && touchSamples == 0) { windowStartNs = now; return null }
        val touchAvgMs = if (touchSamples == 0) -1 else touchLatencySumNs / touchSamples / 1_000_000
        val line = ("video stats$label rx=%.1ffps shown=%.1ffps maxGap=%dms kbps=%d recoveries=%d " +
            "touch2frame avg=%dms max=%dms n=%d touchSendMax=%dms").format(
            received / seconds, rendered / seconds, maxArrivalGapNs / 1_000_000,
            (bytes * 8 / 1000 / seconds).toLong(), recoveries,
            touchAvgMs, maxTouchLatencyNs / 1_000_000, touchSamples, TouchLatencyProbe.maxSendNs / 1_000_000,
        ) + decodeSummary() + shownSummary() + senderLag
        TouchLatencyProbe.maxSendNs = 0
        Log.i(TAG, line)
        windowStartNs = now
        received = 0; rendered = 0; recoveries = 0; bytes = 0; maxArrivalGapNs = 0
        touchSamples = 0; touchLatencySumNs = 0; maxTouchLatencyNs = 0
        decodeSamples = 0; late = 0
        maxShownGapNs = 0; bunched = 0
        return line
    }

    private companion object {
        const val TAG = "DiPlay-VideoStats"
        const val WINDOW_NS = 5_000_000_000L
        const val IDLE_GAP_NS = 2_000_000_000L // longer gaps are a static screen, not lag
        const val BUNCHED_NS = 8_000_000L // about half a refresh at 60 Hz
        const val TRANSIT_FLOOR_WINDOWS = 12
        const val MAX_REPORTED_LAG_MS = 999_999L
    }
}
