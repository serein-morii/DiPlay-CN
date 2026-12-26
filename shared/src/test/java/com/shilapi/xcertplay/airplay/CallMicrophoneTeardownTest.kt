package com.shilapi.xcertplay.airplay

import android.Manifest
import android.media.AudioManager
import com.shilapi.xcertplay.media.AndroidMediaSink
import com.shilapi.xcertplay.media.ShadowAudioModeRequests
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.ByteBuffer
import java.security.SecureRandom
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowAudioRecord

/**
 * A call's first packet starts its microphone, which first waits for the head unit to enter communication mode: about
 * 190 ms on #1442. A call stream that lasted 265 ms there ended in that wait, and its microphone then recorded and
 * sent for at least 36 s with no call.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], manifest = Config.NONE)
class CallMicrophoneTeardownTest {
    private val telephony = AudioStreamId(100, "telephony")

    @Test @Config(shadows = [SlowCallModeAudioManager::class])
    fun aCallThatEndsWhileTheHeadUnitEntersCallModeLeavesNoMicrophoneRecording() {
        SlowCallModeAudioManager.resetChange()
        val context = RuntimeEnvironment.getApplication()
        shadowOf(context).grantPermissions(Manifest.permission.RECORD_AUDIO, Manifest.permission.MODIFY_AUDIO_SETTINGS)
        val diagnostics = CopyOnWriteArrayList<String>()
        ShadowAudioRecord.setSourceProvider { _ ->
            object : ShadowAudioRecord.AudioRecordSource {
                override fun readInByteArray(buffer: ByteArray, offset: Int, size: Int, blocking: Boolean): Int {
                    Thread.sleep(5)
                    return 0
                }
            }
        }
        val sink = AndroidMediaSink(context = context, onAudioDiagnostic = diagnostics::add)
        val engine = CarPlayMediaEngine(sink, microphoneEnabled = true)
        val session = session()
        try {
            val stream = call()
            send(engine.onAudio(session, 100, stream)!!["dataPort"] as Int, key(engine, session, stream))
            assertTrue(SlowCallModeAudioManager.entering.await(10, TimeUnit.SECONDS))
            // TEARDOWN runs on the control thread. The start waits for the mode on the sink's microphone worker, and
            // TEARDOWN only queues the stop behind it, so it is answered while the mode is still being entered (#1172).
            val teardown = Thread { engine.onTeardown(session, 100) }.apply { start() }
            teardown.join(5_000)
            assertFalse("TEARDOWN waited for the microphone start", teardown.isAlive)
            SlowCallModeAudioManager.entered.countDown()

            awaitTrue(diagnostics) { diagnostics.any { it.startsWith("Microphone: start type=telephony ") } }
            awaitTrue(diagnostics) { diagnostics.any { it.startsWith("Microphone: stats ") && it.endsWith("ended=true") } }
            // The capture thread writes its stats line before the worker has released the recorder and restored the mode.
            assertTrue(diagnostics.joinToString("\n"), sink.awaitMicrophoneWork())
            assertEquals(AudioManager.MODE_NORMAL, context.getSystemService(AudioManager::class.java).mode)
        } finally {
            SlowCallModeAudioManager.entered.countDown()
            engine.onSessionClosed(session)
            session.close()
            sink.close()
            ShadowAudioRecord.clearSource()
        }
    }

    @Test fun aFirstPacketStillBeingHandledAtTheTeardownDoesNotStartTheMicrophone() {
        val firstPacket = CountDownLatch(1)
        val tornDown = CountDownLatch(1)
        val handled = CountDownLatch(1)
        val events = CopyOnWriteArrayList<String>()
        val engine = CarPlayMediaEngine(object : MediaSink {
            override fun onAudioStarted(id: AudioStreamId, format: AudioFormat, firstSample: Int) {
                firstPacket.countDown()
                // TEARDOWN interrupts this thread when it closes the stream; opening a track does not stop for that.
                while (tornDown.count > 0) runCatching { tornDown.await() }
            }
            override fun onAudioRtp(id: AudioStreamId, format: AudioFormat, rtp: ByteArray, sample: Int) = handled.countDown()
            override fun onMicrophoneStarted(id: AudioStreamId, config: MicrophoneConfig) { events += "started" }
            override fun onMicrophoneStopped(id: AudioStreamId) { events += "stopped" }
        }, microphoneEnabled = true)
        val session = session()
        try {
            val stream = call()
            send(engine.onAudio(session, 100, stream)!!["dataPort"] as Int, key(engine, session, stream))
            assertTrue(firstPacket.await(10, TimeUnit.SECONDS))
            engine.onTeardown(session, 100)
            tornDown.countDown()
            assertTrue(handled.await(10, TimeUnit.SECONDS))
            assertEquals(listOf("stopped"), events)
        } finally {
            tornDown.countDown()
            engine.onSessionClosed(session)
            session.close()
        }
    }

    @Test fun aFirstPacketStillBeingHandledWhenItsStreamIsSetUpAgainDoesNotStartTheOldMicrophone() {
        val firstPacket = CountDownLatch(1)
        val setUpAgain = CountDownLatch(1)
        val handled = CountDownLatch(1)
        val events = CopyOnWriteArrayList<String>()
        val engine = CarPlayMediaEngine(object : MediaSink {
            override fun onAudioStarted(id: AudioStreamId, format: AudioFormat, firstSample: Int) {
                firstPacket.countDown()
                while (setUpAgain.count > 0) runCatching { setUpAgain.await() }
            }
            override fun onAudioRtp(id: AudioStreamId, format: AudioFormat, rtp: ByteArray, sample: Int) = handled.countDown()
            override fun onMicrophoneStarted(id: AudioStreamId, config: MicrophoneConfig) { events += "started ${config.port}" }
            override fun onMicrophoneStopped(id: AudioStreamId) { events += "stopped" }
        }, microphoneEnabled = true)
        val session = session()
        try {
            val stream = call()
            send(engine.onAudio(session, 100, stream)!!["dataPort"] as Int, key(engine, session, stream))
            assertTrue(firstPacket.await(10, TimeUnit.SECONDS))
            engine.onAudio(session, 100, stream + ("dataPort" to 10))
            setUpAgain.countDown()
            assertTrue(handled.await(10, TimeUnit.SECONDS))
            assertEquals(listOf("stopped"), events)
        } finally {
            setUpAgain.countDown()
            engine.onSessionClosed(session)
            session.close()
        }
    }

    @Test fun aMicrophoneThatStartsWithoutDownlinkOnlyStartsForTheStreamSetUpLast() {
        // Siri: nothing cancels the first stream's timed start when the iPhone sets the stream up again.
        val events = CopyOnWriteArrayList<String>()
        val engine = CarPlayMediaEngine(object : MediaSink {
            override fun onMicrophoneStarted(id: AudioStreamId, config: MicrophoneConfig) { events += "started ${config.port}" }
            override fun onMicrophoneStopped(id: AudioStreamId) { events += "stopped" }
        }, microphoneEnabled = true)
        val session = session()
        try {
            val stream = call() + ("audioType" to "speechrecognition")
            engine.onAudio(session, 100, stream)
            engine.onAudio(session, 100, stream + ("dataPort" to 10))
            awaitTrue(events) { "started 10" in events }
            assertEquals(listOf("stopped", "started 10"), events)
        } finally {
            engine.onSessionClosed(session)
            session.close()
        }
    }

    @Test fun anotherSessionThatClosesLeavesTheCallMicrophoneAlone() {
        val started = CountDownLatch(1)
        val events = CopyOnWriteArrayList<Pair<String, AudioStreamId>>()
        val engine = CarPlayMediaEngine(object : MediaSink {
            override fun onMicrophoneStarted(id: AudioStreamId, config: MicrophoneConfig) {
                events += "started" to id
                started.countDown()
            }
            override fun onMicrophoneStopped(id: AudioStreamId) { events += "stopped" to id }
        }, microphoneEnabled = true)
        val session = session()
        val previous = session()
        try {
            val stream = call()
            val port = engine.onAudio(session, 100, stream)!!["dataPort"] as Int
            engine.onSessionClosed(previous)
            send(port, key(engine, session, stream))
            assertTrue(started.await(10, TimeUnit.SECONDS))
            engine.onTeardown(session, 100)
            assertEquals(listOf("started" to telephony, "stopped" to telephony), events)
        } finally {
            engine.onSessionClosed(session)
            session.close()
            previous.close()
        }
    }

    private fun awaitTrue(diagnostics: List<String> = emptyList(), condition: () -> Boolean) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while (!condition()) {
            if (System.nanoTime() > deadline) throw AssertionError("timed out; diagnostics:\n${diagnostics.joinToString("\n")}")
            Thread.sleep(5)
        }
    }

    private fun call(): Map<String, Any?> = mapOf(
        "audioType" to "telephony",
        "audioFormat" to 0x10L,
        "input" to true,
        "dataPort" to 9,
        "streamConnectionID" to 42L,
    )

    private fun key(engine: CarPlayMediaEngine, session: AirPlaySession, stream: Map<String, Any?>): ByteArray =
        CarPlayMediaEngine::class.java.getDeclaredMethod("outputKey", AirPlaySession::class.java, Map::class.java)
            .apply { isAccessible = true }.invoke(engine, session, stream) as ByteArray

    /** One RTP packet as the iPhone sends it: header, sealed payload, then the 8-byte nonce. */
    private fun send(port: Int, key: ByteArray) {
        val header = ByteBuffer.allocate(12).apply {
            put(0x80.toByte()); put(0x60.toByte()); putShort(1); putInt(1024); putInt(7)
        }.array()
        val tail = ByteBuffer.allocate(8).putLong(1L).array()
        val nonce = ByteArray(12).also { tail.copyInto(it, 4) }
        val sealed = AirPlayCrypto.chachaSeal(key, nonce, ByteArray(16), header.copyOfRange(4, 12))
        val wire = header + sealed + tail
        DatagramSocket().use { it.send(DatagramPacket(wire, wire.size, InetAddress.getLoopbackAddress(), port)) }
    }

    /** The microphone needs the control peer's address. */
    private fun session(): AirPlaySession {
        val socket = ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { Socket(it.inetAddress, it.localPort) }
        val session = AirPlaySession(
            socket = socket,
            config = AirPlayConfig(
                deviceName = "test", deviceId = "02:00:00:00:00:02", btMac = "02:00:00:00:00:01",
                sourceVersion = "1.0", main = AirPlayDisplayConfig(widthPixels = 800, heightPixels = 480),
            ),
            identity = AirPlayIdentity.generate(), pairings = PairingStore(), mfi = null,
            listener = object : AirPlaySessionListener {}, media = object : AirPlayMediaHandler {},
        )
        session.pairVerify.javaClass.getDeclaredField("sharedSecret").apply { isAccessible = true }
            .set(session.pairVerify, ByteArray(32).also(SecureRandom()::nextBytes))
        return session
    }

    /** Stays in the change to communication mode until the test lets it go on. */
    @Implements(AudioManager::class)
    class SlowCallModeAudioManager : ShadowAudioModeRequests() {
        @Implementation override fun setMode(mode: Int) {
            if (mode == AudioManager.MODE_IN_COMMUNICATION) {
                entering.countDown()
                entered.await(10, TimeUnit.SECONDS)
            }
            super.setMode(mode)
        }

        companion object {
            var entering = CountDownLatch(1)
            var entered = CountDownLatch(1)

            fun resetChange() {
                entering = CountDownLatch(1)
                entered = CountDownLatch(1)
            }
        }
    }
}
