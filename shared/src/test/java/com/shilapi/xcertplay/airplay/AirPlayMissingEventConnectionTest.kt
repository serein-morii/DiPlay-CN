package com.shilapi.xcertplay.airplay

import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** #1408: the iPhone reaches SETUP, but a head unit firewall drops its connection to the event port. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], manifest = Config.NONE)
class AirPlayMissingEventConnectionTest {
    private val loopback = InetAddress.getByName("127.0.0.1")
    private val logs = CopyOnWriteArrayList<String>()
    private val calls = CopyOnWriteArrayList<String>()
    private val ended = CountDownLatch(1)

    @Test fun theIphoneGivingUpAfterSetupIsReportedBeforeTheSessionEnds() = withIphone { iphone, _ ->
        val ports = iphone.setup()
        assertEquals(listOf("airplay SETUP ports event=${ports["eventPort"]} timing=${ports["timingPort"]} " +
            "keepAlive=${ports["keepAlivePort"]}"), logs.filter { it.startsWith("airplay SETUP ports") })
        iphone.waitForEventConnection()
        iphone.close()
        awaitEnd()
        assertEquals(listOf("missing", "ended"), calls)
        val line = missingLines().single()
        assertTrue(line, line.startsWith(
            "airplay control ended without an event connection eventPort=${ports["eventPort"]} waitedMs=3"))
    }

    /** Seen in no report. Whatever makes an iPhone close at once, it did not wait for a dropped event connection. */
    @Test fun anIphoneThatClosesSoonAfterSetupOnlyLeavesTheLine() = withIphone { iphone, _ ->
        iphone.setup()
        iphone.close()
        awaitEnd()
        assertEquals(listOf("ended"), calls)
        assertEquals(1, missingLines().size)
    }

    @Test fun aSessionWhoseEventConnectionArrivedIsNotReported() = withIphone { iphone, session ->
        // The event keys come from pair-verify, which TestIphone does not run.
        session.pairVerify.javaClass.getDeclaredField("sharedSecret").apply { isAccessible = true }
            .set(session.pairVerify, ByteArray(32) { it.toByte() })
        val port = (iphone.setup()["eventPort"] as Number).toInt()
        Socket(loopback, port).use {
            await { logs.any { it.startsWith("airplay video event ready") } }
            iphone.waitForEventConnection()
            iphone.close()
            awaitEnd()
        }
        assertTrue(logs.toString(), logs.any { it.startsWith("airplay control closing reason=peer EOF") })
        assertEquals(listOf("ended"), calls)
        assertTrue(missingLines().isEmpty())
    }

    @Test fun aConnectionThatNeverSentSetupIsNotReported() = withIphone { iphone, _ ->
        iphone.request("OPTIONS")
        iphone.close()
        awaitEnd()
        assertEquals(listOf("ended"), calls)
        assertTrue(missingLines().isEmpty())
    }

    @Test fun aSessionDiPlayClosesItselfIsNotReported() = withIphone { iphone, session ->
        iphone.setup()
        iphone.waitForEventConnection()
        session.close()
        awaitEnd()
        await { logs.any { it.startsWith("airplay control closing") } }
        Thread.sleep(100) // Past the line above, the control thread has nothing left to wait for.
        assertEquals(listOf("ended"), calls)
        assertTrue(missingLines().isEmpty())
    }

    @Test fun aBrokenControlConnectionOnlyLeavesTheLine() = withIphone { iphone, _ ->
        iphone.setup()
        iphone.waitForEventConnection()
        iphone.socket.setSoLinger(true, 0) // Closing now resets the connection: the network broke, the iPhone did not give up.
        iphone.close()
        awaitEnd()
        assertEquals(listOf("ended"), calls)
        assertEquals(1, missingLines().size)
    }

    private fun missingLines() = logs.filter { it.startsWith("airplay control ended without an event connection") }

    private fun withIphone(block: (TestIphone, AirPlaySession) -> Unit) {
        ServerSocket(0, 1, loopback).use { server ->
            val socket = Socket(loopback, server.localPort)
            val session = AirPlaySession(
                socket = server.accept(),
                config = AirPlayConfig("test", "02:00:00:00:00:02", "02:00:00:00:00:01", "1.0",
                    main = AirPlayDisplayConfig(800, 480)),
                identity = AirPlayIdentity.generate(), pairings = PairingStore(), mfi = null,
                listener = object : AirPlaySessionListener {
                    override fun onEventConnectionMissing(session: AirPlaySession) { calls += "missing" }
                    override fun onSessionEnded(session: AirPlaySession) { calls += "ended"; ended.countDown() }
                    override fun onDebugLog(message: String) { logs += message }
                },
                media = object : AirPlayMediaHandler {},
            )
            val iphone = TestIphone(socket, session)
            try {
                session.start()
                block(iphone, session)
            } finally {
                iphone.close()
                session.close()
            }
        }
    }

    private fun awaitEnd() = assertTrue("the session did not end: $logs", ended.await(10, TimeUnit.SECONDS))

    private fun await(condition: () -> Boolean) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
        while (!condition() && System.nanoTime() < deadline) Thread.sleep(5)
        assertTrue(logs.toString(), condition())
    }
}
