package com.shilapi.xcertplay.transport

import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbRequest
import android.os.ParcelFileDescriptor
import com.shilapi.xcertplay.network.Ipv6NcmBridge
import java.io.File
import java.util.ArrayDeque
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.util.ReflectionHelpers
import org.robolectric.util.ReflectionHelpers.ClassParameter

/** The bridge's own bulk OUT writes and bulk IN completions reach the five-second report line (#1177). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], manifest = Config.NONE,
    shadows = [NcmLinkStatsConnectionShadow::class, NcmFramingRequestShadow::class])
class NcmUsbBridgeLinkStatsTest {
    @Before fun reset() {
        NcmLinkStatsReplay.reset()
        NcmFramingReplay.reset()
    }

    @Test fun acceptedWritesTimeoutsAndReadsMakeOneLine() {
        val block = Ntb16Codec.build(frame, 1)
        NcmFramingReplay.chunks.add(block)
        NcmLinkStatsReplay.writes.addAll(listOf(20L to false, 1L to true, 2_000L to false, 4L to true))
        val diagnostics = withBridge { ncm ->
            // The phone still NAKs the pipe: this frame belongs to "ready after 1 dropped frames".
            assertFalse(ncm.send(frame, 2_000))
            assertTrue(ncm.send(frame, 2_000))
            assertFalse(ncm.send(frame, 2_000))
            assertArrayEquals(frame, ncm.recv(50))
            NcmLinkStatsReplay.clock += 3_000_000_000L
            assertTrue(ncm.send(frame, 2_000))
        }
        assertEquals(
            listOf(
                "NCM bulk-out ready after 1 dropped frames",
                "NCM link stats outFrames=2 outBytes=${2 * frame.size} outDropped=1 outWriteMaxMs=2000 " +
                    "outWriteTotalMs=2005 inReads=1 inBytes=${block.size} inFrames=1 inGapMaxMs=0 windowMs=5005",
                // The session's own totals, written when the bridge closes.
                NcmUsbBridge.resyncTotals(resyncs = 0, skippedBytes = 0, inBytes = block.size.toLong()),
            ),
            diagnostics,
        )
    }

    @Test fun aSessionShorterThanOneWindowAddsNoLine() {
        NcmLinkStatsReplay.writes.addAll(listOf(1L to true, 1L to true))
        val diagnostics = withBridge { ncm -> repeat(2) { assertTrue(ncm.send(frame, 2_000)) } }
        assertEquals(
            listOf("NCM bulk-out ready after 0 dropped frames", NcmUsbBridge.resyncTotals(0, 0, 0)),
            diagnostics,
        )
    }

    // The tunnel bridge that production builds on this bridge must hand its pump priority lines to the report.
    @Test fun theTunnelPumpsReportTheirPriorityThroughThisBridge() {
        val diagnostics = CopyOnWriteArrayList<String>()
        fun pumpLines() = diagnostics.filter { it.startsWith("NCM pump priority ") }.sorted()
        val tunFile = File.createTempFile("diplay-ncm-tun", null)
        try {
            // An empty file: the out pump reads its end at once and stops. The in pump polls the USB shadow, which has
            // nothing for it, until the bridge closes.
            val tun = ParcelFileDescriptor.open(tunFile, ParcelFileDescriptor.MODE_READ_WRITE)
            withBridge(diagnostics) { ncm ->
                val pumps = Ipv6NcmBridge(ncm, tun, ByteArray(6), ByteArray(16)) {}
                pumps.start()
                try {
                    val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2)
                    while (pumpLines().size < 2 && System.nanoTime() < deadline) Thread.sleep(5)
                } finally { pumps.close() }
            }
        } finally { tunFile.delete() }
        assertEquals(
            listOf("NCM pump priority pump=in nice=-16", "NCM pump priority pump=out nice=-16"),
            pumpLines(),
        )
    }

    private fun withBridge(diagnostics: MutableList<String> = mutableListOf(), block: (NcmUsbBridge) -> Unit): List<String> {
        val connection = ReflectionHelpers.callConstructor(UsbDeviceConnection::class.java,
            ClassParameter.from(UsbDevice::class.java, null))
        fun endpoint(address: Int): UsbEndpoint = ReflectionHelpers.callConstructor(UsbEndpoint::class.java,
            ClassParameter.from(Int::class.javaPrimitiveType, address),
            ClassParameter.from(Int::class.javaPrimitiveType, 2),
            ClassParameter.from(Int::class.javaPrimitiveType, 512),
            ClassParameter.from(Int::class.javaPrimitiveType, 0))
        val ncm = NcmUsbBridge(connection, endpoint(0x06), endpoint(0x85), null, emptyList(), null, diagnostics::add) {
            NcmLinkStatsReplay.clock
        }
        try { block(ncm) } finally { ncm.close() }
        return diagnostics
    }

    private companion object {
        val frame = byteArrayOf(0x33, 0x33, 0, 0, 0, 1, 0x86.toByte(), 0xdd.toByte())
    }
}

object NcmLinkStatsReplay {
    var clock = 0L
    /** One entry per bulkTransfer: how many milliseconds it takes, and whether the link takes the frame. */
    val writes = ArrayDeque<Pair<Long, Boolean>>()
    fun reset() { clock = 1_000_000_000L; writes.clear() }
}

@Implements(UsbDeviceConnection::class)
class NcmLinkStatsConnectionShadow {
    @Implementation fun bulkTransfer(endpoint: UsbEndpoint, buffer: ByteArray, length: Int, timeout: Int): Int {
        val (tookMs, taken) = NcmLinkStatsReplay.writes.removeFirst()
        NcmLinkStatsReplay.clock += tookMs * 1_000_000L
        return if (taken) length else -1
    }
    @Implementation fun requestWait(timeoutMillis: Long): UsbRequest {
        val chunk = NcmFramingReplay.chunks.pollFirst() ?: throw TimeoutException()
        NcmFramingReplay.buffer!!.put(chunk)
        return NcmFramingReplay.request!!
    }
    @Implementation fun close() = Unit
}
