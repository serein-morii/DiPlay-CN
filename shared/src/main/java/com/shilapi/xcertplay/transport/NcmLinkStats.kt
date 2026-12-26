package com.shilapi.xcertplay.transport

import com.shilapi.xcertplay.orchestration.ConnectionDiagnosticLines

/**
 * Five-second counters for the two NCM bulk pipes, so a report shows where wired traffic waits when the
 * picture falls behind while audio keeps arriving (#1177): in a bulk OUT write (the iPhone or the USB host
 * takes DiPlay's frames slowly, TCP acknowledgements among them), in frames the link did not take, or in a
 * bulk IN pipe that brings less. Counts and times only; no frame is read. Free of Android types for JVM tests.
 *
 * The times are wall time on the pump threads. A write lasts from just before the transfer until the thread
 * runs again after it. A read gap runs from one reaped completion to the next and includes handing the
 * frames in between to the tunnel, because the single IN request is queued again only after that. A pump
 * that waits for the CPU therefore shows as a long write or a long gap, the same as a slow link.
 *
 * Counting starts with the first frame the link takes. Until then the iPhone NAKs the pipe, and
 * [NcmUsbBridge] reports the frames it drops on its own line.
 *
 * A window ends with the first transfer at least [WINDOW_NANOS] after it began, so a line follows a stall as
 * soon as traffic returns and its `windowMs` covers the stall. A link without traffic writes nothing.
 */
internal class NcmLinkStats(
    private val report: (String) -> Unit,
    private val nanoTime: () -> Long = System::nanoTime,
) {
    private var windowStart = 0L
    private var started = false
    private var outFrames = 0
    private var outBytes = 0L
    private var outDropped = 0
    private var outWriteMaxNanos = 0L
    private var outWriteTotalNanos = 0L
    private var inReads = 0
    private var inBytes = 0L
    private var inFrames = 0
    private var inGapMaxNanos = 0L
    private var lastReadNanos = 0L
    private var hasRead = false

    /** The time to hand to [wrote] as the start of a write, read just before the transfer. */
    fun now(): Long = nanoTime()

    /**
     * One bulk OUT write of a [frameBytes] Ethernet frame that began at [startNanos] and has just returned.
     * [delivered] is false when the link did not take the whole frame: the write timed out or failed.
     */
    fun wrote(frameBytes: Int, startNanos: Long, delivered: Boolean) {
        val now = nanoTime()
        emit(synchronized(this) {
            if (!started) {
                if (!delivered) return@synchronized null
                started = true
                windowStart = startNanos
            }
            val duration = (now - startNanos).coerceAtLeast(0)
            outWriteMaxNanos = maxOf(outWriteMaxNanos, duration)
            outWriteTotalNanos += duration
            if (delivered) {
                outFrames++
                outBytes += frameBytes
            } else {
                outDropped++
            }
            lineIfDue(now)
        })
    }

    /** One bulk IN completion that brought [bytes]. */
    fun read(bytes: Int) {
        val now = nanoTime()
        emit(synchronized(this) {
            if (!started) return@synchronized null
            if (hasRead) inGapMaxNanos = maxOf(inGapMaxNanos, now - lastReadNanos)
            hasRead = true
            lastReadNanos = now
            inReads++
            inBytes += bytes
            lineIfDue(now)
        })
    }

    /** One Ethernet frame from the iPhone handed to the tunnel pump. */
    @Synchronized fun frameRead() {
        if (started) inFrames++
    }

    private fun lineIfDue(now: Long): String? {
        val elapsed = now - windowStart
        if (elapsed < WINDOW_NANOS) return null
        val line = ConnectionDiagnosticLines.ncmLinkStats(
            outFrames = outFrames,
            outBytes = outBytes,
            outDropped = outDropped,
            outWriteMaxMs = outWriteMaxNanos / NANOS_PER_MILLI,
            outWriteTotalMs = outWriteTotalNanos / NANOS_PER_MILLI,
            inReads = inReads,
            inBytes = inBytes,
            inFrames = inFrames,
            inGapMaxMs = inGapMaxNanos / NANOS_PER_MILLI,
            windowMs = elapsed / NANOS_PER_MILLI,
        )
        windowStart = now
        outFrames = 0
        outBytes = 0
        outDropped = 0
        outWriteMaxNanos = 0
        outWriteTotalNanos = 0
        inReads = 0
        inBytes = 0
        inFrames = 0
        inGapMaxNanos = 0
        return line
    }

    /** Outside the monitor: a diagnostic callback must not hold up the other pipe or change transport behavior. */
    private fun emit(line: String?) {
        if (line != null) runCatching { report(line) }
    }

    private companion object {
        const val WINDOW_NANOS = 5_000_000_000L
        const val NANOS_PER_MILLI = 1_000_000L
    }
}
