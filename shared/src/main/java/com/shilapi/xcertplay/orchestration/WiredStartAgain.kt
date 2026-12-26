package com.shilapi.xcertplay.orchestration

import com.shilapi.xcertplay.transport.Iap2WiredControlClient.StartAgain

/**
 * Whether DiPlay sends `carplay-start-session` again on USB.
 *
 * The iPhone tries DiPlay's AirPlay listener right after the request, for about 7 s, and does not try again on its
 * own. While it still holds the CarPlay session of a DiPlay that ended without closing it (DiPlay stopped or
 * replaced while connected), it keeps the NCM link NAKed 15–26 s after the request: every SYN-ACK is dropped and
 * the attempt fails at [WiredStartWatchdog.TIMEOUT_MILLIS] (#889, #610). Once the link opens, a second request
 * makes it connect at once. A link that was open before the request lets the iPhone's own attempt through, as on head
 * units where it opens first (#888, #890), so there the request is repeated only once that attempt must be over
 * ([OPEN_LINK_QUIET_MILLIS]). Since DiPlay reads the iPhone's network notifications in time, the link should usually
 * open first (see NcmUsbBridge.drainStatus).
 */
internal object WiredStartAgain {
    /** How long the iPhone may stay silent on the opened link before the request is repeated. */
    const val QUIET_MILLIS = 2_000L

    /** How long it may stay silent after the request on a link that was open first: past its own 7 s of attempts. */
    const val OPEN_LINK_QUIET_MILLIS = 10_000L

    fun decide(
        nowNanos: Long,
        startSentAtNanos: Long,
        linkOpenedAtNanos: Long?,
        sessionActive: Boolean,
        connectionAttemptSinceLinkOpened: Boolean,
    ): StartAgain = when {
        sessionActive || connectionAttemptSinceLinkOpened -> StartAgain.DONE
        linkOpenedAtNanos == null -> StartAgain.WAIT
        linkOpenedAtNanos - startSentAtNanos < 0 -> askAfter(nowNanos - startSentAtNanos, OPEN_LINK_QUIET_MILLIS)
        else -> askAfter(nowNanos - linkOpenedAtNanos, QUIET_MILLIS)
    }

    private fun askAfter(silentNanos: Long, quietMillis: Long): StartAgain =
        if (silentNanos < quietMillis * NANOS_PER_MILLI) StartAgain.WAIT else StartAgain.SEND

    private const val NANOS_PER_MILLI = 1_000_000L
}
