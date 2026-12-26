package com.shilapi.xcertplay.transport

import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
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

/** The iPhone's USB network notifications must be read before the link opens, or it stays closed (#889). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], manifest = Config.NONE, shadows = [NcmStatusConnectionShadow::class])
class NcmUsbBridgeStatusReadTest {
    @Before fun reset() { NcmStatusReplay.reset() }

    @Test fun statusReadsSpanAPollUntilThePhoneTakesAFrameAndAreShortAfterIt() {
        withBridge { ncm ->
            assertEquals(NcmUsbBridge.STATUS_START_READ_TIMEOUT_MILLIS, nextRead().timeout)
            // A frame the iPhone did not take leaves the link closed, so the next read is long too.
            NcmStatusReplay.linkTakesFrames = false
            assertFalse(ncm.send(frame, 2_000))
            NcmStatusReplay.results.add(speedChange)
            assertEquals(NcmUsbBridge.STATUS_START_READ_TIMEOUT_MILLIS, nextRead().timeout)
            NcmStatusReplay.linkTakesFrames = true
            assertTrue(ncm.send(frame, 2_000))
            NcmStatusReplay.results.add(connected)
            assertEquals(NcmUsbBridge.STATUS_POLL_TIMEOUT_MILLIS, nextRead().timeout)
            NcmStatusReplay.results.add(connected)
            assertEquals(NcmUsbBridge.STATUS_POLL_TIMEOUT_MILLIS, nextRead().timeout)
        }
        // The polling interval of the endpoint was 128 ms: the long read has to cover more than one of them.
        assertTrue(NcmUsbBridge.STATUS_START_READ_TIMEOUT_MILLIS > 2 * 128)
        assertEquals(20, NcmUsbBridge.STATUS_POLL_TIMEOUT_MILLIS)
    }

    /** bulkTransfer() pins its array for the whole read; ART never moves one of 12 KB, so pinning it costs nothing. */
    @Test fun aWaitingStatusReadDoesNotHoldUpTheGarbageCollector() {
        withBridge {
            val read = nextRead()
            assertTrue("buffer of ${read.bufferSize} bytes", read.bufferSize >= 12 * 1024)
            assertEquals("the USB request asks for one packet", NcmStatusReplay.PACKET_BYTES, read.length)
        }
    }

    @Test fun closeWaitsForALongStatusRead() {
        withBridge {
            nextRead()
            // The read now runs into its timeout, as on an endpoint with nothing to say.
            NcmStatusReplay.results.add(NcmStatusReplay.TIMES_OUT)
            NcmStatusReplay.awaitWaiting()
        }
        assertTrue(NcmStatusReplay.closed)
        assertFalse("the connection closed under a pending status read", NcmStatusReplay.closedDuringRead)
    }

    /** The controller interrupts its worker while that closes a start the driver cancelled. */
    @Test fun anInterruptedCloseStillWaitsForALongStatusRead() {
        withBridge {
            nextRead()
            NcmStatusReplay.results.add(NcmStatusReplay.TIMES_OUT)
            NcmStatusReplay.awaitWaiting()
            Thread.currentThread().interrupt()
        }
        assertTrue("the interrupt was lost", Thread.interrupted())
        assertTrue(NcmStatusReplay.closed)
        assertFalse("the connection closed under a pending status read", NcmStatusReplay.closedDuringRead)
    }

    @Test fun theReportSaysWhenNotificationsCameAndWhenTheLinkOpened() {
        val diagnostics = withBridge { ncm ->
            nextRead()
            NcmStatusReplay.clock += 130 * MILLI
            NcmStatusReplay.results.add(speedChange)
            nextRead()
            NcmStatusReplay.clock += 128 * MILLI
            NcmStatusReplay.results.add(connected)
            nextRead()
            NcmStatusReplay.clock += 200 * MILLI
            assertTrue(ncm.send(frame, 2_000))
        }
        assertEquals(
            listOf(
                "NCM status notification number=1 bytes=16 code=0x2a value=0 sinceBridgeMs=130",
                "NCM status notification number=2 bytes=8 code=0x0 value=1 sinceBridgeMs=258",
                "NCM bulk-out ready after 0 dropped frames",
                "NCM bulk-out opened=true sinceBridgeMs=458 droppedFrames=0 statusReads=2 statusNotifications=2 " +
                    "statusInterval=11",
                NcmUsbBridge.resyncTotals(0, 0, 0),
            ),
            diagnostics,
        )
    }

    @Test fun aLinkThatNeverOpenedIsReportedAtClose() {
        val diagnostics = withBridge { ncm ->
            nextRead()
            NcmStatusReplay.linkTakesFrames = false
            assertFalse(ncm.send(frame, 2_000))
            NcmStatusReplay.clock += 30_000 * MILLI
        }
        assertEquals(
            listOf(
                "NCM bulk-out opened=false sinceBridgeMs=30000 droppedFrames=1 statusReads=1 statusNotifications=0 " +
                    "statusInterval=11",
                NcmUsbBridge.resyncTotals(0, 0, 0),
            ),
            diagnostics,
        )
    }

    @Test fun onlyTheFirstNotificationsAreReportedAndAShortOneHasNoCode() {
        val diagnostics = withBridge {
            repeat(6) { number ->
                nextRead()
                NcmStatusReplay.results.add(if (number == 0) byteArrayOf(0xa1.toByte()) else connected)
            }
            nextRead()
        }.filter { it.startsWith("NCM status notification ") }
        assertEquals(
            listOf("NCM status notification number=1 bytes=1 code=unknown value=unknown sinceBridgeMs=0") +
                (2..4).map { "NCM status notification number=$it bytes=8 code=0x0 value=1 sinceBridgeMs=0" },
            diagnostics,
        )
    }

    private fun nextRead(): NcmStatusReplay.Read {
        val read = NcmStatusReplay.reads.poll(10, TimeUnit.SECONDS)
        assertNotNull("no status read was pending", read)
        return read!!
    }

    private fun withBridge(block: (NcmUsbBridge) -> Unit): List<String> {
        val connection = ReflectionHelpers.callConstructor(UsbDeviceConnection::class.java,
            ClassParameter.from(UsbDevice::class.java, null))
        fun endpoint(address: Int, type: Int, maxPacket: Int, interval: Int): UsbEndpoint =
            ReflectionHelpers.callConstructor(UsbEndpoint::class.java,
                ClassParameter.from(Int::class.javaPrimitiveType, address),
                ClassParameter.from(Int::class.javaPrimitiveType, type),
                ClassParameter.from(Int::class.javaPrimitiveType, maxPacket),
                ClassParameter.from(Int::class.javaPrimitiveType, interval))
        val diagnostics = CopyOnWriteArrayList<String>()
        val ncm = NcmUsbBridge(connection, endpoint(0x06, 2, 512, 0), endpoint(0x88, 2, 512, 0),
            endpoint(NcmStatusReplay.STATUS_ENDPOINT, 3, NcmStatusReplay.PACKET_BYTES, 11), emptyList(), null,
            diagnostics::add) {
            NcmStatusReplay.clock
        }
        try { block(ncm) } finally {
            // A read that is still held back ends without data, as a cancelled one does.
            NcmStatusReplay.results.add(NcmStatusReplay.ENDS)
            ncm.close()
        }
        return diagnostics
    }

    private companion object {
        const val MILLI = 1_000_000L
        val frame = byteArrayOf(0x33, 0x33, 0, 0, 0, 1, 0x86.toByte(), 0xdd.toByte())
        /** CDC ConnectionSpeedChange and NetworkConnection(1), in the order a device sends them. */
        val speedChange = byteArrayOf(0xa1.toByte(), 0x2a, 0, 0, 3, 0, 8, 0, 0, 0, 0, 0, 0, 0, 0, 0)
        val connected = byteArrayOf(0xa1.toByte(), 0, 1, 0, 3, 0, 0, 0)
    }
}

object NcmStatusReplay {
    class Read(val timeout: Int, val length: Int, val bufferSize: Int)

    const val STATUS_ENDPOINT = 0x87
    /** The size of a ConnectionSpeedChange notification, which therefore fills a packet. */
    const val PACKET_BYTES = 16
    /** The read lasts its whole timeout and brings nothing. */
    val TIMES_OUT = ByteArray(0)
    /** The read ends at once and brings nothing. */
    val ENDS = ByteArray(0)

    /** Every status read, as soon as it is pending. */
    val reads = LinkedBlockingQueue<Read>()
    /** The packets for the pending status read, or how it ends without one; it waits until there is an entry. */
    val results = LinkedBlockingQueue<ByteArray>()
    @Volatile var linkTakesFrames = true
    @Volatile var clock = 0L
    @Volatile var closed = false
    @Volatile var closedDuringRead = false
    @Volatile private var pending = false
    @Volatile private var waiting = false

    fun reset() {
        reads.clear()
        results.clear()
        linkTakesFrames = true
        clock = 1_000_000_000L
        closed = false
        closedDuringRead = false
        pending = false
        waiting = false
    }

    fun awaitWaiting() {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
        while (!waiting && System.nanoTime() < deadline) Thread.sleep(1)
        assertTrue("the status read did not start waiting", waiting)
    }

    fun read(buffer: ByteArray, length: Int, timeout: Int): Int {
        pending = true
        try {
            reads.add(Read(timeout, length, buffer.size))
            var received = 0
            while (true) {
                val packet = uninterruptibly { results.take() }
                if (packet === TIMES_OUT) {
                    waiting = true
                    val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeout.toLong())
                    uninterruptibly {
                        while (true) {
                            val left = deadline - System.nanoTime()
                            if (left <= 0) break
                            TimeUnit.NANOSECONDS.sleep(left)
                        }
                    }
                }
                // Linux returns an error for a read that did not end by itself, also when it had taken a packet.
                if (packet.isEmpty()) return -1
                packet.copyInto(buffer, received)
                received += packet.size
                // As on the bus: a full packet does not end a read that asked for more.
                if (packet.size < PACKET_BYTES || received >= length) return received
            }
        } finally { pending = false }
    }

    fun close() {
        closedDuringRead = pending
        closed = true
    }

    /** Android's bulkTransfer() waits in the kernel and does not notice Thread.interrupt(). */
    private fun <T> uninterruptibly(action: () -> T): T {
        var interrupted = false
        try {
            while (true) {
                try { return action() } catch (_: InterruptedException) { interrupted = true }
            }
        } finally { if (interrupted) Thread.currentThread().interrupt() }
    }
}

@Implements(UsbDeviceConnection::class)
class NcmStatusConnectionShadow {
    @Implementation fun bulkTransfer(endpoint: UsbEndpoint, buffer: ByteArray, length: Int, timeout: Int): Int = when {
        endpoint.address == NcmStatusReplay.STATUS_ENDPOINT -> NcmStatusReplay.read(buffer, length, timeout)
        NcmStatusReplay.linkTakesFrames -> length
        else -> -1
    }
    @Implementation fun close() = NcmStatusReplay.close()
}
