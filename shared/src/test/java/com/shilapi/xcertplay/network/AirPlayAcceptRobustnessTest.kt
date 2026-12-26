package com.shilapi.xcertplay.network

import com.shilapi.xcertplay.airplay.*
import java.io.IOException
import java.net.ConnectException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.net.SocketTimeoutException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.atomic.AtomicInteger
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], manifest = Config.NONE)
class AirPlayAcceptRobustnessTest {
    private val loopback = InetAddress.getByName("127.0.0.1")
    private val clients = mutableListOf<Socket>()
    private val service = Robolectric.buildService(CarPlayVpnService::class.java).create().get()

    @After fun detach() {
        clients.forEach { runCatching { it.close() } }
        service.detach()
    }

    private fun attach(listener: AirPlaySessionListener, limited: Boolean = false) {
        val config = AirPlayConfig("test", "test", "", "1", AirPlayDisplayConfig(800, 480), port = 0,
            limitControlConnections = limited)
        service.attachWireless(loopback, config, AirPlayIdentity(ByteArray(32), ByteArray(32), "test"),
            PairingStore(), null, listener, object : AirPlayMediaHandler {}, listenerIdentity = AirPlayListenerIdentity(1))
    }

    private fun heldSlots(): Int =
        ReflectionHelpers.getField<AirPlayConnectionLimits>(service, "connectionLimits").openCount()

    private fun closedByServer(client: Socket): Boolean {
        client.soTimeout = 3_000
        return try { client.getInputStream().read() == -1 } catch (_: SocketTimeoutException) { false } catch (_: IOException) { true }
    }

    private fun connect(): Socket = Socket(loopback, service.boundPort()!!).also { clients.add(it) }

    /** The listener closes with a reset, which can arrive while the client is still inside connect(). */
    private fun newConnectionIsClosed(): Boolean = try {
        closedByServer(connect())
    } catch (refused: ConnectException) {
        throw refused // Nobody listens any more.
    } catch (_: SocketException) {
        true
    }

    @Test fun aThrowingListenerCallbackDoesNotEndTheAcceptLoop() {
        val calls = AtomicInteger()
        val report = CopyOnWriteArrayList<String>()
        attach(object : AirPlaySessionListener {
            override fun onTcpAccepted(event: AirPlayTcpAccepted) {
                if (calls.incrementAndGet() == 1) throw IllegalStateException("listener failed")
            }
            override fun onDebugLog(message: String) { report.add(message) }
        })
        assertTrue("connection whose callback threw stayed open", newConnectionIsClosed())
        // Nothing else records it: the process no longer ends, so there is no crash record.
        assertTrue(report.toString(), "airplay connection dropped error=IllegalStateException" in report)
        val second = connect()
        val deadline = System.nanoTime() + 3_000_000_000L
        while (calls.get() < 2 && System.nanoTime() < deadline) Thread.sleep(20)
        assertEquals("accept loop stopped after the first failure", 2, calls.get())
        assertTrue(second.isConnected)
    }

    @Test fun aConnectionThatFailsBeforeItHasASessionGivesItsSlotBack() {
        val calls = AtomicInteger()
        attach(object : AirPlaySessionListener {
            override fun onTcpAccepted(event: AirPlayTcpAccepted) {
                calls.incrementAndGet()
                throw IllegalStateException("listener failed")
            }
        }, limited = true)
        assertTrue("connection whose callback threw stayed open", newConnectionIsClosed())
        val deadline = System.nanoTime() + 3_000_000_000L
        while (heldSlots() != 0 && System.nanoTime() < deadline) Thread.sleep(20)
        assertEquals("connections that reached the callback", 1, calls.get())
        assertEquals("slots leaked", 0, heldSlots())
    }

    // The socket options throw when the peer reset its connection before accept. That must not end the listener.
    @Test fun aConnectionThatItsPeerAlreadyResetIsClosedAndTheLoopGoesOn() {
        for (limited in listOf(false, true)) {
            val transportErrors = CopyOnWriteArrayList<String>()
            attach(object : AirPlaySessionListener {
                override fun onTransportError(message: String) { transportErrors.add(message) }
            }, limited)
            val reset = object : Socket() {
                override fun getInetAddress(): InetAddress = loopback
                override fun setTcpNoDelay(on: Boolean) { throw SocketException("Connection reset") }
            }
            val goesOn = service.handleAccepted(ReflectionHelpers.getField(service, "attachGeneration"),
                ReflectionHelpers.getField<ServerSocket>(service, "serverSocket"), reset, System.nanoTime())
            assertTrue("the accept loop would stop, limited=$limited", goesOn)
            assertTrue("the connection stayed open, limited=$limited", reset.isClosed)
            assertEquals("slots leaked, limited=$limited", 0, heldSlots())
            assertTrue(transportErrors.toString(), transportErrors.isEmpty())
            assertTrue(service.isAttached())
        }
    }

    @Test fun aShutDownWatchdogClosesTheConnectionAndKeepsTheLoopAlive() {
        attach(object : AirPlaySessionListener {}, limited = true)
        ReflectionHelpers.getField<ScheduledThreadPoolExecutor>(service, "prePairWatchdog").shutdownNow()
        repeat(2) { assertTrue("connection ${it + 1} stayed open", newConnectionIsClosed()) }
        val deadline = System.nanoTime() + 3_000_000_000L
        while (heldSlots() != 0 && System.nanoTime() < deadline) Thread.sleep(20)
        assertEquals("slots leaked", 0, heldSlots())
    }
}
