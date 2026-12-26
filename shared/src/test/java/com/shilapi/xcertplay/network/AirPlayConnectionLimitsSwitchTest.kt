package com.shilapi.xcertplay.network

import com.shilapi.xcertplay.airplay.*
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.ScheduledThreadPoolExecutor
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers

/**
 * The connection limits are opt-in ([AirPlayConfig.limitControlConnections]). Off, the listener must treat
 * connections as it did before the limits existed. On, a paired iPhone must not lose its connection to them.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], manifest = Config.NONE)
class AirPlayConnectionLimitsSwitchTest {
    private val loopback = InetAddress.getByName("127.0.0.1")
    private val accepted = CopyOnWriteArrayList<AirPlayTcpAccepted>()
    private val report = CopyOnWriteArrayList<String>()
    private val clients = CopyOnWriteArrayList<Socket>()
    private val active = CopyOnWriteArrayList<AirPlaySession>()
    private val ended = CopyOnWriteArrayList<AirPlaySession>()
    private val accessory = AirPlayIdentity.generate()
    private val pairings = PairingStore()
    private val service = Robolectric.buildService(CarPlayVpnService::class.java).create().get()

    @After fun detach() {
        clients.forEach { runCatching { it.close() } }
        service.detach()
    }

    /** With an owner the loopback clients count as DiPlay's own probes, and the app is not told about their sessions. */
    private fun attach(limited: Boolean, owner: AirPlayListenerIdentity? = AirPlayListenerIdentity(1)) {
        // Without the argument this is the configuration of a driver who never opens Settings.
        val default = AirPlayConfig("test", "test", "", "1", AirPlayDisplayConfig(800, 480), port = 0)
        val config = if (limited) default.copy(limitControlConnections = true) else default
        assertEquals(CarPlayVpnService.AttachResult.Started, service.attachWireless(loopback, config, accessory,
            pairings, null,
            object : AirPlaySessionListener {
                override fun onTcpAccepted(event: AirPlayTcpAccepted) { accepted.add(event) }
                override fun onDebugLog(message: String) { report.add(message) }
                override fun onSessionActive(session: AirPlaySession) { active.add(session) }
                override fun onSessionEnded(session: AirPlaySession) { ended.add(session) }
            }, object : AirPlayMediaHandler {}, listenerIdentity = owner))
    }

    private fun connect(count: Int) = repeat(count) {
        clients.add(Socket(loopback, service.boundPort()!!))
    }

    /** A real connection that the listener takes for one of a phone. Only its address, a documentation one, is made up. */
    private fun connectFromAnotherDevice() {
        val socket = object : Socket() {
            override fun getInetAddress(): InetAddress = InetAddress.getByName("192.0.2.77")
        }
        object : ServerSocket(0, 1, loopback) {
            fun acceptInto(accepted: Socket) = implAccept(accepted)
        }.use { server ->
            clients.add(Socket(loopback, server.localPort))
            server.acceptInto(socket)
        }
        assertTrue(service.handleAccepted(ReflectionHelpers.getField(service, "attachGeneration"),
            ReflectionHelpers.getField(service, "serverSocket"), socket, System.nanoTime()))
    }

    private fun heldSlots(): Int =
        ReflectionHelpers.getField<AirPlayConnectionLimits>(service, "connectionLimits").openCount()

    private fun watchdog(): ScheduledThreadPoolExecutor = ReflectionHelpers.getField(service, "prePairWatchdog")

    private fun waitFor(timeoutMillis: Long = 5_000, condition: () -> Boolean) {
        val deadline = System.nanoTime() + timeoutMillis * 1_000_000L
        while (!condition() && System.nanoTime() < deadline) Thread.sleep(20)
    }

    private fun isClosedByServer(client: Socket, timeoutMillis: Int = 100): Boolean {
        client.soTimeout = timeoutMillis
        return try { client.getInputStream().read() == -1 } catch (_: SocketTimeoutException) { false } catch (_: IOException) { true }
    }

    private fun limitLines() = report.filter { "limitEvents=" in it }

    @Test fun offNoConnectionIsCountedRefusedOrTimed() {
        attach(limited = false)
        // More idle connections from one address than the per-peer cap, all inside the grace: with the limits
        // on, the listener refuses the last four.
        connect(AirPlayConnectionLimits.MAX_PER_PEER + 4)
        waitFor { accepted.size == clients.size }
        assertEquals(clients.size, accepted.size)
        Thread.sleep(300)
        assertEquals("connections closed by the listener", 0, clients.count { isClosedByServer(it) })
        assertEquals("connections counted", 0, heldSlots())
        assertEquals("watchdog tasks queued", 0, watchdog().queue.size)
        assertTrue(report.toString(), limitLines().isEmpty())
    }

    @Test fun onTheReportSaysWhenALimitActedWithoutAnAddress() {
        attach(limited = true)
        connect(AirPlayConnectionLimits.MAX_PER_PEER + 1)
        waitFor { limitLines().isNotEmpty() }
        // Refused inside the grace. On a machine that stalled for longer than the grace, the oldest was dropped instead.
        val first = limitLines().firstOrNull().orEmpty()
        assertTrue(report.toString(),
            Regex("airplay connection (refused|dropped) reason=connection_limit limitEvents=1").matches(first))

        waitFor { watchdog().queue.isNotEmpty() }
        (watchdog().queue.peek() as Runnable).run()
        assertTrue(report.toString(),
            "airplay connection closed reason=no_pair_verify afterMs=30000 limitEvents=2" in report)
        assertTrue(report.toString(), limitLines().none { "127.0.0.1" in it })
    }

    // One start after another uses the same service. The count must not carry over, or a later start's report can
    // miss the only event it had.
    @Test fun onTheReportNamesEveryDoublingAndStartsAgainWithTheNextListener() {
        attach(limited = true)
        connect(AirPlayConnectionLimits.MAX_PER_PEER + 5)
        waitFor { limitLines().size == 3 }
        Thread.sleep(300)
        assertEquals(report.toString(), listOf(1, 2, 4), limitLines().map { it.substringAfter("limitEvents=").toInt() }.sorted())

        repeat(2) {
            report.clear()
            attach(limited = true)
            connect(AirPlayConnectionLimits.MAX_PER_PEER + 1)
            waitFor { limitLines().isNotEmpty() }
            assertTrue(report.toString(), limitLines().firstOrNull().orEmpty().endsWith(" limitEvents=1"))
        }
    }

    @Test fun onAPairedIphoneOutlivesTheWatchdogAndIsNotDroppedForANewConnection() {
        attach(limited = true)
        val controller = AirPlayCrypto.ed25519Generate()
        pairings.save(CONTROLLER_ID, controller.publicKey)
        val iphone = Socket(loopback, service.boundPort()!!).also { clients.add(it) }
        pairVerify(iphone, controller)

        // The delay is pinned by AirPlayPrePairWatchdogTest; run the only queued task now instead of waiting it out.
        waitFor { watchdog().queue.size == 1 }
        (watchdog().queue.peek() as Runnable).run()
        assertFalse("the watchdog closed a paired connection", isClosedByServer(iphone))
        assertTrue(report.toString(), limitLines().isEmpty())

        // Fill the per-peer cap behind the iPhone, wait out the grace, then open one more connection.
        connect(AirPlayConnectionLimits.MAX_PER_PEER - 1)
        waitFor { accepted.size == AirPlayConnectionLimits.MAX_PER_PEER }
        Thread.sleep(AirPlayConnectionLimits.GRACE_MILLIS + 500)
        connect(1)
        waitFor { accepted.size == AirPlayConnectionLimits.MAX_PER_PEER + 1 }
        assertEquals("the new connection was refused", AirPlayConnectionLimits.MAX_PER_PEER + 1, accepted.size)
        assertTrue("the oldest idle connection was kept", isClosedByServer(clients[1], timeoutMillis = 3_000))
        assertFalse("the paired connection, the oldest of all, was dropped", isClosedByServer(iphone))
        waitFor { limitLines().isNotEmpty() }
        assertEquals(report.toString(),
            listOf("airplay connection dropped reason=connection_limit limitEvents=1"), limitLines())
    }

    // While no session is active, the app takes the end of any connection for a lost session and starts CarPlay
    // over. A stranger's idle connection must not cause that while the iPhone is still connecting on another one.
    @Test fun onAConnectionThatALimitEndedIsNotReportedWhileAnotherOneIsOpen() {
        attach(limited = true, owner = null)
        connect(2)
        waitFor { watchdog().queue.size == 2 }
        (watchdog().queue.peek() as Runnable).run()
        waitFor { heldSlots() == 1 }
        assertEquals("connections the watchdog kept", 1, heldSlots())
        assertEquals("connections reported as ended by the watchdog", 0, ended.size)

        connect(AirPlayConnectionLimits.MAX_PER_PEER - 1)
        waitFor { heldSlots() == AirPlayConnectionLimits.MAX_PER_PEER }
        Thread.sleep(AirPlayConnectionLimits.GRACE_MILLIS + 500)
        connect(1)
        waitFor { report.any { "dropped reason=connection_limit" in it } }
        assertTrue(report.toString(), report.any { "dropped reason=connection_limit" in it })
        // The report line comes just before the app would be told.
        Thread.sleep(300)
        assertEquals("connections reported as ended by the cap", 0, ended.size)

        // A connection that its peer closes is still reported, as without the limits, and it is the only one.
        clients.last().close()
        waitFor { ended.isNotEmpty() }
        assertEquals("connections reported as ended", 1, ended.size)
    }

    // A start whose only connection stalls before pair-verify has no other time limit left: the first TCP connection
    // ended that one. The app has to hear that the connection is gone, or it would wait for ever.
    @Test fun onTheOnlyConnectionIsReportedWhenTheWatchdogEndsIt() {
        attach(limited = true, owner = null)
        connect(1)
        waitFor { watchdog().queue.size == 1 }
        (watchdog().queue.peek() as Runnable).run()
        waitFor { ended.isNotEmpty() }
        assertEquals("connections reported as ended", 1, ended.size)
    }

    // On a wireless listener the app never hears of the head unit's own connections. One of them must not count as the
    // other connection that is still open, or nobody would tell the app that the iPhone's stalled start is gone.
    @Test fun onAConnectionOfTheHeadUnitItselfDoesNotHideTheEndOfTheIphonesOnlyOne() {
        attach(limited = true)
        connectFromAnotherDevice()
        waitFor { watchdog().queue.size == 1 }
        connect(1)
        waitFor { watchdog().queue.size == 2 }
        assertEquals("one connection from outside and one of the head unit", listOf(false, true), accepted.map { it.internal })

        // The oldest task comes first: the connection from outside.
        (watchdog().queue.peek() as Runnable).run()
        assertEquals("connections still open", 1, heldSlots())
        assertEquals("connections reported as ended", 1, ended.size)

        (watchdog().queue.peek() as Runnable).run()
        assertEquals("connections still open", 0, heldSlots())
        assertEquals("the head unit's own connection was reported", 1, ended.size)
    }

    @Test fun onAnActiveSessionThatALimitEndedIsStillReported() {
        attach(limited = true, owner = null)
        val controller = AirPlayCrypto.ed25519Generate()
        pairings.save(CONTROLLER_ID, controller.publicKey)
        // The iPhone vanished without a reset: its connections are paired, and the oldest one is the session.
        val shared = Socket(loopback, service.boundPort()!!).also { clients.add(it) }.let { pairVerify(it, controller) }
        val toAccessory = AirPlayCrypto.hkdfSha512(shared, "Control-Salt".toByteArray(), "Control-Write-Encryption-Key".toByteArray())
        val toIphone = AirPlayCrypto.hkdfSha512(shared, "Control-Salt".toByteArray(), "Control-Read-Encryption-Key".toByteArray())
        clients.single().getOutputStream().apply {
            write(ControlCipher(readKey = toIphone, writeKey = toAccessory).encrypt("RECORD * RTSP/1.0\r\nCSeq: 3\r\n\r\n".toByteArray()))
            flush()
        }
        waitFor { active.isNotEmpty() }
        assertEquals("sessions active", 1, active.size)
        repeat(AirPlayConnectionLimits.MAX_PER_PEER - 1) {
            pairVerify(Socket(loopback, service.boundPort()!!).also { clients.add(it) }, controller)
        }

        connect(1)
        waitFor { ended.isNotEmpty() }
        assertEquals(active.toList(), ended.toList())
    }

    /** The iPhone's half of pair-verify, sent in the clear as on every new control connection. Returns the shared secret. */
    private fun pairVerify(socket: Socket, controller: AirPlayCrypto.Ed25519KeyPair): ByteArray {
        val ephemeral = AirPlayCrypto.x25519Generate()
        val m2 = Tlv8Codec.decode(post(socket, 1, Tlv8Codec.encode(listOf(
            Tlv8Item(TLV_STATE, byteArrayOf(1)), Tlv8Item(TLV_PUBLIC_KEY, ephemeral.publicKey)))))
        val accessoryKey = m2.getValue(TLV_PUBLIC_KEY)
        val shared = AirPlayCrypto.x25519Shared(ephemeral.privateKey, accessoryKey)
        val sealKey = AirPlayCrypto.hkdfSha512(shared, "Pair-Verify-Encrypt-Salt".toByteArray(),
            "Pair-Verify-Encrypt-Info".toByteArray())
        val id = CONTROLLER_ID.toByteArray()
        val signature = AirPlayCrypto.ed25519Sign(controller.privateKey, ephemeral.publicKey + id + accessoryKey)
        val sealed = AirPlayCrypto.chachaSeal(sealKey, AirPlayCrypto.nonceLabel("PV-Msg03"),
            Tlv8Codec.encode(listOf(Tlv8Item(TLV_IDENTIFIER, id), Tlv8Item(TLV_SIGNATURE, signature))))
        val m4 = Tlv8Codec.decode(post(socket, 2, Tlv8Codec.encode(listOf(
            Tlv8Item(TLV_STATE, byteArrayOf(3)), Tlv8Item(TLV_ENCRYPTED_DATA, sealed)))))
        assertNull("pair-verify was refused", m4[TLV_ERROR])
        assertEquals("pair-verify M4 state", 4, m4.getValue(TLV_STATE).single().toInt())
        return shared
    }

    /** One pair-verify request and the body of its response. */
    private fun post(socket: Socket, cseq: Int, body: ByteArray): ByteArray {
        val head = "POST /pair-verify RTSP/1.0\r\nCSeq: $cseq\r\nContent-Type: application/octet-stream\r\n" +
            "Content-Length: ${body.size}\r\n\r\n"
        socket.getOutputStream().apply {
            write(head.toByteArray(Charsets.US_ASCII) + body)
            flush()
        }
        socket.soTimeout = 10_000
        val input = socket.getInputStream()
        val header = ByteArrayOutputStream()
        while (!header.toString("US-ASCII").endsWith("\r\n\r\n")) {
            val next = input.read()
            if (next < 0) throw IOException("control connection closed during pair-verify")
            header.write(next)
        }
        val length = Regex("(?i)content-length: *(\\d+)").find(header.toString("US-ASCII"))!!.groupValues[1].toInt()
        val response = ByteArray(length)
        var filled = 0
        while (filled < length) {
            val count = input.read(response, filled, length - filled)
            if (count < 0) throw IOException("control connection closed during pair-verify")
            filled += count
        }
        return response
    }

    private companion object {
        const val CONTROLLER_ID = "11111111-2222-3333-4444-555555555555"
        const val TLV_IDENTIFIER = 0x01
        const val TLV_PUBLIC_KEY = 0x03
        const val TLV_ENCRYPTED_DATA = 0x05
        const val TLV_STATE = 0x06
        const val TLV_ERROR = 0x07
        const val TLV_SIGNATURE = 0x0a
    }
}
