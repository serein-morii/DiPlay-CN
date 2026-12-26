package com.shilapi.xcertplay.turncamera.sideview.adb

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream

class SideViewAdbPacketTest {
    @Test fun payloadRejectsStallsAndEarlyEof() {
        val packet = AdbPacket(AdbPacket.WRTE, 1, 2, byteArrayOf(3)).encode()
        for (result in listOf(0, -1)) {
            val source = object : ByteArrayInputStream(packet) {
                var calls = 0
                override fun read(b: ByteArray, off: Int, len: Int): Int {
                    check(++calls <= 2)
                    return if (calls == 1) super.read(b, off, len) else result
                }
            }
            assertTrue(runCatching { AdbPacket.read(source) }.exceptionOrNull() is IOException)
        }
    }

    @Test fun aPacketRoundTrips() {
        val payload = byteArrayOf(1, 2, 3)
        val decoded = AdbPacket.read(ByteArrayInputStream(AdbPacket(AdbPacket.CNXN, 1, 2, payload).encode()))
        assertEquals(AdbPacket.CNXN, decoded.command)
        assertEquals(1, decoded.arg0)
        assertEquals(2, decoded.arg1)
        assertArrayEquals(payload, decoded.payload)
    }

    @Test(timeout = 2_000) fun aStreamThatNeverMakesProgressIsRejected() {
        val stalled = object : InputStream() {
            override fun read(): Int = 0
            override fun read(destination: ByteArray, offset: Int, length: Int): Int = 0
        }
        val error = runCatching { AdbPacket.read(stalled) }.exceptionOrNull()
        assertTrue("expected an IOException, got $error", error is IOException)
    }
}
