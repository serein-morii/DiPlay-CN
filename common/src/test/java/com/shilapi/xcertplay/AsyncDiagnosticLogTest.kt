package com.shilapi.xcertplay

import com.shilapi.xcertplay.orchestration.ConnectionDiagnosticLines
import com.shilapi.xcertplay.transport.NcmUsbBridge
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Test

class AsyncDiagnosticLogTest {
    @Test fun queuedEvidenceIsRedactedAndTimestampedBeforeUsingItsCapturedFileTarget() {
        val folder = Files.createTempDirectory("diplay-async-log").toFile()
        val old = SessionLogFile(folder.resolve("old.log"))
        val current = SessionLogFile(folder.resolve("current.log"))
        try {
            old.reset("old session"); current.reset("current session")
            AsyncDiagnosticLog.append(old, "CONNECTION_DIAGNOSTIC attempt=1 teardown end elapsedMs=117", 0)
            AsyncDiagnosticLog.append(old, "Microphone: start type=telephony codec=OPUS peer=192.168.49.1", 0)
            AsyncDiagnosticLog.append(old, "CONNECTION_DIAGNOSTIC token=private-token", 0)
            AsyncDiagnosticLog.append(old, "Microphone: payload=private-audio", 0)
            assertTrue(AsyncDiagnosticLog.awaitIdle(2_000))
            val evidence = old.file.readText()
            assertTrue(evidence.contains("teardown end elapsedMs=117"))
            assertTrue(evidence.contains("Microphone: start type=telephony codec=OPUS peer=[ip]"))
            assertFalse(evidence.contains("192.168.49.1"))
            assertFalse(evidence.contains("private-token")); assertFalse(evidence.contains("private-audio"))
            assertFalse(current.file.readText().contains("teardown end"))
            assertEquals(4, evidence.lineSequence().count())
        } finally {
            old.close(); current.close(); folder.deleteRecursively()
        }
    }

    @Test fun teardownEvidenceThatArrivesAfterTheLogClosedIsStillWritten() {
        // E.g. a Wi-Fi scan pause released, or a car Bluetooth link handed back, after the CarPlay screen closed.
        val folder = Files.createTempDirectory("diplay-async-late").toFile()
        val log = SessionLogFile(folder.resolve("diplay.log"))
        try {
            log.reset("session")
            log.close()
            AsyncDiagnosticLog.append(log, "CONNECTION_DIAGNOSTIC attempt=3 Wi-Fi scan pause lease released", 0,
                afterClose = true)
            AsyncDiagnosticLog.append(log, "Microphone: stop type=telephony", 0)
            assertTrue(AsyncDiagnosticLog.awaitIdle(2_000))
            val evidence = log.file.readText()
            assertTrue(evidence.contains("Wi-Fi scan pause lease released"))
            // Everything else still stops at close.
            assertFalse(evidence.contains("Microphone: stop"))
        } finally {
            folder.deleteRecursively()
        }
    }

    // #1177: a wired session that outlives its CarPlay screen writes a link stats line every five seconds.
    @Test fun wiredLinkStatsAfterTheLogClosedDoNotUseUpTheLinesKeptForTeardownEvidence() {
        val folder = Files.createTempDirectory("diplay-async-link-stats").toFile()
        val log = SessionLogFile(folder.resolve("diplay.log"))
        val prefix = "CONNECTION_DIAGNOSTIC attempt=1 run=1 phase=CONTROL "
        val linkStats = prefix + ConnectionDiagnosticLines.ncmLinkStats(
            outFrames = 400, outBytes = 28_000, outDropped = 0, outWriteMaxMs = 3, outWriteTotalMs = 120,
            inReads = 2_000, inBytes = 2_500_000, inFrames = 2_400, inGapMaxMs = 40, windowMs = 5_001,
        )
        // The ten-second line of the wired iAP2 link and the bridge's line at close keep their place.
        val wiredIo = prefix + "wired io operation=READ result=TIMED_OUT elapsedMs=100 readCalls=100 writeCalls=0 " +
            "readTimeouts=100 ends=0 failures=0 maxReadMs=100 maxWriteMs=0"
        val totals = prefix + NcmUsbBridge.resyncTotals(resyncs = 0, skippedBytes = 0, inBytes = 2_500_000)
        fun written() = log.file.readLines().map { it.substringAfter("  ") }
        try {
            log.reset("session")
            AsyncDiagnosticLog.append(log, linkStats, 0, afterClose = true)
            assertTrue(AsyncDiagnosticLog.awaitIdle(2_000))
            assertEquals("while the log is open the line is written", listOf("session", linkStats), written())
            log.close()
            repeat(300) { index ->
                AsyncDiagnosticLog.append(log, linkStats, 0, afterClose = true)
                // The queue holds 64 entries and discards the oldest beyond that.
                if (index % 50 == 49) assertTrue(AsyncDiagnosticLog.awaitIdle(2_000))
            }
            AsyncDiagnosticLog.append(log, wiredIo, 0, afterClose = true)
            AsyncDiagnosticLog.append(log, totals, 0, afterClose = true)
            assertTrue(AsyncDiagnosticLog.awaitIdle(2_000))
            assertEquals(listOf("session", linkStats, wiredIo, totals), written())
        } finally {
            folder.deleteRecursively()
        }
    }

    @Test fun aLateLineNeverRotatesOrTruncatesTheLogANewerScreenStarted() {
        val folder = Files.createTempDirectory("diplay-async-shared").toFile()
        val path = folder.resolve("diplay.log")
        val old = SessionLogFile(path)
        val current = SessionLogFile(path)
        try {
            old.reset("old session")
            old.close()
            current.reset("current session")
            current.appendNow("current line")
            AsyncDiagnosticLog.append(old, "CONNECTION_DIAGNOSTIC attempt=1 teardown end", 0, afterClose = true)
            assertTrue(AsyncDiagnosticLog.awaitIdle(2_000))
            val text = path.readText()
            assertTrue(text.contains("current session")); assertTrue(text.contains("current line"))
            assertTrue(text.contains("teardown end"))
        } finally {
            current.close(); folder.deleteRecursively()
        }
    }
}
