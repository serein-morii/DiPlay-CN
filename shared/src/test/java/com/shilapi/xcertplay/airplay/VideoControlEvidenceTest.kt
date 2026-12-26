package com.shilapi.xcertplay.airplay

import org.junit.Assert.*
import org.junit.Test

class VideoControlEvidenceTest {
    // The iPhone asks for these about once a second while a video plays, and once per loaded segment.
    @Test fun polledMessagesWriteNoLine() {
        for (type in listOf("playbackInfo", "property", "unhandledURL")) {
            assertNull(type, VideoControlEvidence.received(3, mapOf("type" to type, "kind" to "request", "messageID" to 1L)))
        }
        for (type in listOf("insertPlayQueueItem", "removePlayQueueItem", "setRate", "seek", "stop")) {
            assertNotNull(type, VideoControlEvidence.received(3, mapOf("type" to type)))
        }
    }

    // An unsalted hash of a known id would be the same in every report.
    @Test fun fingerprintsCannotBeLookedUpFromAKnownValue() {
        val unsalted = java.security.MessageDigest.getInstance("SHA-256").digest(byteArrayOf(1) + "item".toByteArray())
            .take(8).joinToString("") { "%02x".format(it.toInt() and 255) }
        assertNotEquals(unsalted, VideoControlEvidence.fingerprint("item"))
        assertEquals(VideoControlEvidence.fingerprint("item"), VideoControlEvidence.fingerprint("item"))
    }

    @Test fun evidenceNeverPrintsUrlsIdentifiersTitlesOrCredentials() {
        val message = mapOf("type" to "insertPlayQueueItem", "kind" to "request", "messageID" to "private-request",
            "item" to mapOf("uuid" to "private-item", "Content-Location" to "https://private.invalid/movie?token=secret",
                "playerLoggingID" to "private-player", "playerItemLoggingID" to byteArrayOf(1, 2, 3),
                "playbackRestrictions" to mapOf("canSeek" to true, "authToken" to "secret", "password" to 1234),
                "referenceRestrictions" to 7L, "audioMode" to "private-audio"),
            "metadata" to mapOf("title" to "private-title", "duration" to 10L, "storeID" to 987654321L, "secret" to "private-secret"))
        val line = VideoControlEvidence.received(3, message)!!
        for (value in listOf("private-", "secret", "authToken", "password", "1234", "987654321", "https://")) assertFalse(line.contains(value))
        assertTrue(line.contains("canSeek:true"))
        assertTrue(line.contains("referenceRules=7"))
        assertTrue(line.contains("metadataFields=[duration,storeID,title]"))
        assertFalse(line.contains("name="))
    }

    @Test fun fingerprintsRemainComparableAcrossStreamsAndUnsupportedStringsAreOpaque() {
        val item = mapOf("uuid" to "item", "playerLoggingID" to "player", "playerItemLoggingID" to "entry")
        val first = VideoControlEvidence.received(3, mapOf("type" to "insertPlayQueueItem", "item" to item))!!
        val second = VideoControlEvidence.received(8, mapOf("type" to "insertPlayQueueItem", "item" to item))!!
        assertEquals(first.substringAfter("fields="), second.substringAfter("fields="))
        assertEquals("other", VideoControlEvidence.operation(mapOf("type" to "https://private.invalid")))
    }

    @Test fun setupMetadataUsesFingerprintsAndProtocolFlagsOnly() {
        val line = VideoControlEvidence.setup(mapOf("clientUUID" to "private-client", "channelID" to "private-channel",
            "wantsDedicatedSocket" to false, "sendMessageAsIs" to true), mapOf("streamID" to 9L))
        assertTrue(line.contains("stream=9"))
        assertTrue(line.contains("dedicated=false asIs=true"))
        assertFalse(line.contains("private-"))
    }
}
