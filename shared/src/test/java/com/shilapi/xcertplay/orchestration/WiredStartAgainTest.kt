package com.shilapi.xcertplay.orchestration

import com.shilapi.xcertplay.transport.Iap2WiredControlClient.StartAgain
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

// #889, #610: an iPhone that still held an ended DiPlay's session opened the USB network 15–26 s after the
// start request, after it had stopped trying DiPlay's AirPlay listener.
class WiredStartAgainTest {
    private val second = 1_000_000_000L

    private fun decide(now: Long, opened: Long?, active: Boolean = false, tried: Boolean = false, sent: Long = 0) =
        WiredStartAgain.decide(now, sent, opened, active, tried)

    @Test fun nothingHappensWhileTheIphoneKeepsTheLinkClosed() {
        assertEquals(StartAgain.WAIT, decide(now = 40 * second, opened = null))
    }

    @Test fun anIphoneThatStaysSilentOnTheOpenedLinkIsAskedAgain() {
        assertEquals(StartAgain.WAIT, decide(now = 21 * second, opened = 20 * second))
        assertEquals(StartAgain.SEND, decide(now = 22 * second, opened = 20 * second))
    }

    @Test fun anIphoneThatConnectsAfterTheLinkOpensIsLeftAlone() {
        assertEquals(StartAgain.DONE, decide(now = 22 * second, opened = 20 * second, tried = true))
    }

    // #888, #890: the link was open before the request, so the iPhone's own attempt gets through.
    @Test fun aLinkOpenBeforeTheRequestLeavesTheIphoneItsOwnAttempt() {
        assertEquals(StartAgain.WAIT, decide(now = 5 * second, opened = 3 * second, sent = 5 * second))
        assertEquals(StartAgain.WAIT, decide(now = 14 * second, opened = 3 * second, sent = 5 * second))
        assertEquals(StartAgain.DONE, decide(now = 6 * second, opened = 3 * second, sent = 5 * second, tried = true))
        assertEquals(StartAgain.DONE, decide(now = 30 * second, opened = 3 * second, sent = 5 * second, tried = true))
        assertEquals(StartAgain.DONE, decide(now = 30 * second, opened = 3 * second, sent = 5 * second, active = true))
    }

    // #889, #610: 12 starts in the reports connected only through the second request. An early link must not end it.
    @Test fun anIphoneThatStaysSilentOnALinkThatWasOpenFirstIsAskedAgainAfterItsOwnAttempts() {
        assertEquals(StartAgain.SEND, decide(now = 15 * second, opened = 3 * second, sent = 5 * second))
        // It has to go out before the first limit ends the attempt.
        assertTrue(WiredStartAgain.OPEN_LINK_QUIET_MILLIS < WiredStartWatchdog.TIMEOUT_MILLIS)
    }

    @Test fun anActiveSessionEndsTheQuestion() {
        assertEquals(StartAgain.DONE, decide(now = 22 * second, opened = 20 * second, active = true))
        assertEquals(StartAgain.DONE, decide(now = 5 * second, opened = null, active = true))
    }
}
