package com.shilapi.xcertplay.network

import android.os.Process
import com.shilapi.xcertplay.transport.EthernetIpv6Codec
import java.io.ByteArrayOutputStream
import java.io.PipedInputStream
import java.io.PipedOutputStream
import java.net.InetAddress
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], manifest = Config.NONE)
class Ipv6NcmBridgeTest {
    private val host = InetAddress.getByName("fe80::2").address
    private val peer = InetAddress.getByName("fe80::1234").address
    private val hostMac = byteArrayOf(2, 0, 0, 0, 0, 2)
    private val peerMac = byteArrayOf(2, 0, 0, 0, 0, 3)

    @Test fun solicitationIsAnsweredOnUsbWithoutForwardingToTun() {
        val transport = FakeTransport(true)
        withBridge(transport) { tun ->
            transport.inbound.put(frame())
            assertTrue(transport.advertised.await(2, TimeUnit.SECONDS))
            val response = transport.advertisement!!
            assertArrayEquals(peerMac, response.copyOfRange(0, 6))
            assertEquals(136, response[14 + 40].toInt() and 255)
            assertEquals(50, transport.advertisementTimeout)
            assertEquals(0, tun.fromBridge.size())
        }
    }

    @Test fun unacceptedAdvertisementForwardsOriginalSolicitationToTun() {
        val transport = FakeTransport(false)
        withBridge(transport) { tun ->
            val solicitation = solicitation()
            transport.inbound.put(EthernetIpv6Codec.build(peerMac, hostMac, solicitation))
            assertTrue(transport.advertised.await(2, TimeUnit.SECONDS))
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2)
            while (tun.fromBridge.size() < solicitation.size && System.nanoTime() < deadline) Thread.sleep(5)
            assertArrayEquals(solicitation, tun.fromBridge.toByteArray())
        }
    }

    @Test fun closeWaitsForActiveTunWriterBeforeClosingNcm() {
        val transport = FakeTransport(true, blockWriter = true)
        withBridge(transport) { tun ->
            tun.toBridge.write(solicitation())
            tun.toBridge.flush()
            assertTrue(transport.writerStarted.await(2, TimeUnit.SECONDS))
            // withBridge closes after this callback; a helper releases the writer shortly after.
            Thread {
                Thread.sleep(100)
                transport.closedWhileWriter = transport.closed
                transport.releaseWriter.countDown()
            }.start()
        }
        assertFalse("NCM must remain open while TUN writer is in send", transport.closedWhileWriter)
        assertTrue(transport.closed)
        assertTrue(transport.writerFinished)
    }

    // #1177: at the default priority both pumps ran below the audio threads that wait for their packets.
    @Test fun bothPumpThreadsRunAtAudioPriority() {
        val transport = FakeTransport(true)
        val report = PumpReport()
        withBridge(transport, onDiagnostic = report.sink) {
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2)
            var priorities = pumpPriorities()
            while (priorities != expectedPumpPriorities && System.nanoTime() < deadline) {
                Thread.sleep(5)
                priorities = pumpPriorities()
            }
            assertEquals(expectedPumpPriorities, priorities)
            // The report says so too, with the value Android gives back for each thread.
            assertEquals(
                listOf("NCM pump priority pump=in nice=-16", "NCM pump priority pump=out nice=-16"),
                report.lines(),
            )
        }
    }

    // The reporter of #1177 owns the only such unit: the report must say what each thread really got.
    @Test fun eachPumpThreadReportsThePriorityReadBackOnThatThread() {
        val report = PumpReport()
        val readBack = { if (Thread.currentThread().name == "ncm-ipv6-in") -16 else -4 }
        withBridge(FakeTransport(true), raisePumpPriority = {}, pumpPriority = readBack, onDiagnostic = report.sink) {
            assertEquals(
                listOf("NCM pump priority pump=in nice=-16", "NCM pump priority pump=out nice=-4"),
                report.lines(),
            )
        }
    }

    @Test fun eachPumpThreadRaisesItsOwnPriorityOnce() {
        val raisedOn = mutableListOf<String>()
        val raised = CountDownLatch(2)
        val raise = {
            synchronized(raisedOn) { raisedOn.add(Thread.currentThread().name) }
            raised.countDown()
        }
        withBridge(FakeTransport(true), raise) { assertTrue(raised.await(2, TimeUnit.SECONDS)) }
        assertEquals(listOf("ncm-ipv6-in", "ncm-ipv6-out"), synchronized(raisedOn) { raisedOn.sorted() })
    }

    @Test fun aRefusedPriorityChangeIsReportedAndLeavesBothPumpsMovingPackets() {
        val transport = FakeTransport(true)
        val report = PumpReport()
        withBridge(transport, { throw SecurityException("priority refused") }, onDiagnostic = report.sink) { tun ->
            transport.inbound.put(frame())
            assertTrue(transport.advertised.await(2, TimeUnit.SECONDS))
            tun.toBridge.write(solicitation())
            tun.toBridge.flush()
            assertTrue(transport.writerStarted.await(2, TimeUnit.SECONDS))
            assertEquals(
                listOf(
                    "NCM pump priority pump=in nice=0 refused=SecurityException",
                    "NCM pump priority pump=out nice=0 refused=SecurityException",
                ),
                report.lines(),
            )
        }
    }

    @Test fun aRefusalWithoutAClassNameIsStillReported() {
        val report = PumpReport()
        val anonymous = { throw object : RuntimeException("priority refused") {} }
        withBridge(FakeTransport(true), anonymous, onDiagnostic = report.sink) {
            assertEquals(
                listOf(
                    "NCM pump priority pump=in nice=0 refused=Throwable",
                    "NCM pump priority pump=out nice=0 refused=Throwable",
                ),
                report.lines(),
            )
        }
    }

    @Test fun aPriorityThatCannotBeReadOrReportedLeavesBothPumpsMovingPackets() {
        val transport = FakeTransport(true)
        val report = PumpReport()
        val failingSink = { line: String -> report.sink(line); throw IllegalStateException("report failed") }
        withBridge(transport, {}, { throw IllegalArgumentException("no such thread") }, failingSink) { tun ->
            transport.inbound.put(frame())
            assertTrue(transport.advertised.await(2, TimeUnit.SECONDS))
            tun.toBridge.write(solicitation())
            tun.toBridge.flush()
            assertTrue(transport.writerStarted.await(2, TimeUnit.SECONDS))
            assertEquals(
                listOf("NCM pump priority pump=in nice=unknown", "NCM pump priority pump=out nice=unknown"),
                report.lines(),
            )
        }
    }

    private val expectedPumpPriorities = mapOf(
        "ncm-ipv6-in" to Process.THREAD_PRIORITY_AUDIO,
        "ncm-ipv6-out" to Process.THREAD_PRIORITY_AUDIO,
    )

    /** Robolectric keeps each thread's priority under its Java thread id. */
    private fun pumpPriorities(): Map<String, Int> = Thread.getAllStackTraces().keys
        .filter { it.isAlive && it.name.startsWith("ncm-ipv6-") }
        .associate { it.name to Process.getThreadPriority(it.id.toInt()) }

    /** Collects the line each pump thread writes when it starts. */
    private class PumpReport {
        private val written = mutableListOf<String>()
        private val both = CountDownLatch(2)
        val sink: (String) -> Unit = { line ->
            synchronized(written) { written.add(line) }
            both.countDown()
        }
        fun lines(): List<String> {
            val complete = both.await(2, TimeUnit.SECONDS)
            val lines = synchronized(written) { written.sorted() }
            assertTrue("both pumps must write a priority line, got $lines", complete)
            return lines
        }
    }

    /** Without [raisePumpPriority] the bridge keeps both production calls; without [pumpPriority], the production read. */
    private fun withBridge(
        transport: FakeTransport,
        raisePumpPriority: (() -> Unit)? = null,
        pumpPriority: (() -> Int)? = null,
        onDiagnostic: (String) -> Unit = {},
        block: (FakeTun) -> Unit,
    ) {
        val tun = FakeTun()
        val errors = mutableListOf<Throwable>()
        val onError = { error: Throwable -> synchronized(errors) { errors.add(error) }; Unit }
        val bridge = when {
            raisePumpPriority == null ->
                Ipv6NcmBridge(transport, tun, hostMac, host, onDiagnostic = onDiagnostic, onError = onError)
            pumpPriority == null ->
                Ipv6NcmBridge(transport, tun, hostMac, host, raisePumpPriority, onDiagnostic = onDiagnostic, onError = onError)
            else -> Ipv6NcmBridge(transport, tun, hostMac, host, raisePumpPriority, pumpPriority, onDiagnostic, onError)
        }
        bridge.start()
        try { block(tun) } finally { bridge.close() }
        assertTrue("unexpected bridge errors: $errors", errors.isEmpty())
    }

    private class FakeTun : Ipv6Tun {
        private val input = PipedInputStream()
        val toBridge = PipedOutputStream(input)
        val fromBridge = ByteArrayOutputStream()
        override fun input() = input
        override fun output() = fromBridge
        override fun close() { toBridge.close(); input.close() }
    }

    private fun frame() = EthernetIpv6Codec.build(peerMac, hostMac, solicitation())

    private fun solicitation(): ByteArray = ByteArray(64).also { packet ->
        packet[0] = 0x60; packet[5] = 24; packet[6] = 58; packet[7] = 255.toByte()
        peer.copyInto(packet, 8)
        InetAddress.getByName("ff02::1:ff00:2").address.copyInto(packet, 24)
        packet[40] = 135.toByte(); host.copyInto(packet, 48)
        val pseudo = packet.copyOfRange(8, 40) + byteArrayOf(0, 0, 0, 24, 0, 0, 0, 58) + packet.copyOfRange(40, 64)
        var sum = 0L
        for (i in pseudo.indices step 2) sum += (pseudo[i].toInt() and 255) * 256 + (pseudo[i + 1].toInt() and 255)
        while (sum > 65535) sum = (sum and 65535) + (sum ushr 16)
        val checksum = sum.toInt().inv() and 65535
        packet[42] = (checksum ushr 8).toByte(); packet[43] = checksum.toByte()
    }

    private class FakeTransport(private val accept: Boolean, private val blockWriter: Boolean = false) : Ipv6NcmTransport {
        val inbound = LinkedBlockingQueue<ByteArray>()
        val advertised = CountDownLatch(1)
        val writerStarted = CountDownLatch(1)
        val releaseWriter = CountDownLatch(1)
        @Volatile var advertisement: ByteArray? = null
        @Volatile var advertisementTimeout = 0
        @Volatile var closed = false
        @Volatile var writerFinished = false
        @Volatile var closedWhileWriter = false
        override fun recv(timeoutMillis: Long) = inbound.poll(timeoutMillis, TimeUnit.MILLISECONDS)
        override fun trySendAdvertisement(frame: ByteArray, timeoutMillis: Int): Boolean {
            advertisement = frame; advertisementTimeout = timeoutMillis; advertised.countDown(); return accept
        }
        override fun send(frame: ByteArray, timeoutMillis: Int): Boolean {
            writerStarted.countDown()
            if (blockWriter) check(releaseWriter.await(2, TimeUnit.SECONDS))
            writerFinished = true
            return true
        }
        override fun close() { closed = true }
    }
}
