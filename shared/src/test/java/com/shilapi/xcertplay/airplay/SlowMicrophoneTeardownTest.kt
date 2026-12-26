package com.shilapi.xcertplay.airplay

import android.Manifest
import android.media.AudioManager
import android.media.AudioRecord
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
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements

/**
 * #1172: after a call, stopping its recorder and leaving communication mode took about 13 s (recorder about 11 s,
 * mode about 2 s). TEARDOWN waited for both, and the iPhone dropped CarPlay after about 10 s without an answer.
 *
 * These tests hold the recorder's stop, or the mode restore, for as long as they like. TEARDOWN must be answered
 * while the stop is held, and the next call must wait for it: no new recorder before the old one is released, and no
 * communication mode before the old call's mode was given back.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], manifest = Config.NONE,
    shadows = [SlowMicrophoneTeardownTest.HeldAudioRecord::class, SlowMicrophoneTeardownTest.HeldModeAudioManager::class])
class SlowMicrophoneTeardownTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private val diagnostics = CopyOnWriteArrayList<String>()
    private lateinit var sink: AndroidMediaSink
    private lateinit var engine: CarPlayMediaEngine
    private lateinit var session: AirPlaySession

    @Before fun setUp() {
        Held.reset()
        ShadowAudioModeRequests.clearRequests()
        shadowOf(context).grantPermissions(Manifest.permission.RECORD_AUDIO, Manifest.permission.MODIFY_AUDIO_SETTINGS)
        sink = AndroidMediaSink(context = context, onAudioDiagnostic = diagnostics::add)
        // Notes when the engine asks the sink, so a test knows a start is queued.
        engine = CarPlayMediaEngine(object : MediaSink by sink {
            override fun onMicrophoneStarted(id: AudioStreamId, config: MicrophoneConfig) {
                Held.events += "start asked port=${config.port}"
                sink.onMicrophoneStarted(id, config)
            }
            override fun onMicrophoneStopped(id: AudioStreamId) {
                Held.events += "stop asked"
                sink.onMicrophoneStopped(id)
            }
        }, microphoneEnabled = true)
        session = session(engine)
    }

    @After fun tearDown() {
        // The microphone worker is the process's: never leave it held for the next test.
        Held.letGo()
        engine.onSessionClosed(session)
        session.close()
        sink.close()
        sink.awaitMicrophoneWork()
    }

    @Test fun teardownIsAnsweredWhileTheRecorderStopIsHeld() {
        startCall(1)
        Held.holdRecorderStop()

        assertEquals(200, answerTeardown().status)
        assertTrue("the stop never reached the recorder", Held.recorderStopReached.await(5, TimeUnit.SECONDS))
        assertFalse(log(), "record 1 stopped" in Held.events)

        // The rest of the stop still happens, after the answer. #1172's recorder took 11 s; this one takes over 1 s.
        Thread.sleep(1_100)
        Held.letGo()
        assertTrue(log(), sink.awaitMicrophoneWork())
        assertTrue(log(), "record 1 released" in Held.events)
        assertTrue(log(), diagnostics.any { it.startsWith("Microphone: stats ") && it.endsWith("ended=true") })
        assertEquals(AudioManager.MODE_NORMAL, mode())
        val slow = diagnostics.single { it.startsWith("Audio: slow microphone stop") }
        val recorderMs = Regex("recorderMs=(\\d+)").find(slow)?.groupValues?.get(1)?.toLong()
        assertNotNull(slow, recorderMs)
        assertTrue(slow, recorderMs!! >= 1_000)
        assertTrue(slow, Regex("modeMs=\\d+ queuedMs=\\d+ stream=AudioStreamId\\(type=100, audioType=telephony\\)$").containsMatchIn(slow))
    }

    @Test fun teardownIsAnsweredWhileTheModeRestoreIsHeld() {
        startCall(1)
        Held.holdModeRestore()

        assertEquals(200, answerTeardown().status)
        assertTrue("the stop never reached the mode", Held.modeRestoreReached.await(5, TimeUnit.SECONDS))
        assertEquals("the call's mode is still in force", AudioManager.MODE_IN_COMMUNICATION, mode())

        Held.letGo()
        assertTrue(log(), sink.awaitMicrophoneWork())
        assertEquals(AudioManager.MODE_NORMAL, mode())
        assertTrue(log(), "record 1 released" in Held.events)
    }

    @Test fun theNextCallRecordsOnlyAfterThePreviousRecorderIsReleased() {
        startCall(1)
        Held.holdRecorderStop()
        answerTeardown()
        assertTrue(Held.recorderStopReached.await(5, TimeUnit.SECONDS))

        // The iPhone sets up the next call at once; its first packet asks for the microphone.
        askForCall(2)
        Thread.sleep(300)
        assertFalse(log(), Held.events.any { it == "record 2 start" })
        assertEquals(log(), listOf("mode 3"), Held.events.filter { it.startsWith("mode ") })

        Held.letGo()
        awaitTrue { "record 2 start" in Held.events }
        val events = Held.events.toList()
        assertTrue(log(), events.indexOf("record 1 released") < events.indexOf("record 2 start"))
        // A start that ran during the old stop would find the old call's mode still set and not enter it again;
        // the old call's restore would then leave the new call recording in normal mode.
        assertEquals(log(), listOf("mode 3", "mode 0", "mode 3"), events.filter { it.startsWith("mode ") })
        assertEquals("the new call holds the mode", AudioManager.MODE_IN_COMMUNICATION, mode())
    }

    /** The restore holds the sink's audio mode lock while it waits, so that lock keeps this order as well as the queue. */
    @Test fun theNextCallEntersCommunicationModeOnlyAfterThePreviousCallGaveItBack() {
        startCall(1)
        Held.holdModeRestore()
        answerTeardown()
        assertTrue(Held.modeRestoreReached.await(5, TimeUnit.SECONDS))

        askForCall(2)
        Thread.sleep(300)
        assertEquals(log(), listOf("mode 3"), Held.events.filter { it.startsWith("mode ") })
        assertFalse(log(), Held.events.any { it == "record 2 start" })

        Held.letGo()
        awaitTrue { "record 2 start" in Held.events }
        // A restore that ran after the new call entered the mode would leave the new call without it.
        assertEquals(log(), listOf("mode 3", "mode 0", "mode 3"), Held.events.filter { it.startsWith("mode ") })
        assertEquals(AudioManager.MODE_IN_COMMUNICATION, mode())
    }

    @Test fun aSinkClosedBehindAHeldStopReturnsAndNeverStartsTheQueuedCall() {
        startCall(1)
        Held.holdRecorderStop()
        answerTeardown()
        assertTrue(Held.recorderStopReached.await(5, TimeUnit.SECONDS))
        askForCall(2)

        val closing = Thread { sink.close() }.apply { start() }
        closing.join(5_000)
        assertFalse("close() waited for the held stop", closing.isAlive)

        Held.letGo()
        assertTrue(sink.awaitMicrophoneWork())
        assertFalse(log(), Held.events.any { it == "record 2 start" })
        assertTrue(log(), "record 1 released" in Held.events)
        assertEquals(AudioManager.MODE_NORMAL, mode())
    }

    /** SETUP of a call stream, and the first downlink packet that starts its microphone. */
    private fun startCall(number: Int) {
        askForCall(number)
        awaitTrue { "record $number start" in Held.events }
    }

    private fun askForCall(number: Int) {
        val asked = "start asked port=${9 + number}"
        // With test JVMs of other checkouts running on the same machine, the first packet sometimes never reached
        // its stream. SETUP again, as the iPhone could, gets a new port; the stop it asks for changes nothing here.
        repeat(SETUP_ATTEMPTS) {
            val stream = call(dataPort = 9 + number)
            send(engine.onAudio(session, 100, stream)!!["dataPort"] as Int, key(stream))
            session.activeStreams.add(100)
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2)
            while (System.nanoTime() < deadline) {
                if (asked in Held.events) return
                Thread.sleep(5)
            }
        }
        throw AssertionError("no microphone start for call $number; ${log()}")
    }

    /** TEARDOWN of the call stream, through the session's handler, on a thread standing for the control thread. */
    private fun answerTeardown(): RtspMessage.Response {
        val request = RtspMessage.Request("TEARDOWN", "*", "RTSP/1.0", emptyMap(),
            BplistCodec.encode(mapOf("streams" to listOf(mapOf("type" to 100L)))))
        val handler = AirPlaySession::class.java.getDeclaredMethod("handleTeardown", RtspMessage.Request::class.java)
            .apply { isAccessible = true }
        val stops = Held.events.count { it == "stop asked" }
        val answer = AtomicReference<RtspMessage.Response>()
        val control = Thread { answer.set(handler.invoke(session, request) as RtspMessage.Response) }.apply { start() }
        control.join(TEARDOWN_ANSWER_MILLIS)
        assertFalse("TEARDOWN is still waiting for the microphone\n${log()}", control.isAlive)
        assertEquals(log(), stops + 1, Held.events.count { it == "stop asked" })
        return answer.get()
    }

    private fun mode() = context.getSystemService(AudioManager::class.java).mode

    private fun log() = "events=${Held.events}\n${diagnostics.joinToString("\n")}"

    private fun awaitTrue(condition: () -> Boolean) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
        while (!condition()) {
            if (System.nanoTime() > deadline) throw AssertionError("timed out; ${log()}")
            Thread.sleep(5)
        }
    }

    private fun call(dataPort: Int): Map<String, Any?> = mapOf(
        "audioType" to "telephony",
        "audioFormat" to 0x10L,
        "input" to true,
        "dataPort" to dataPort,
        "streamConnectionID" to 42L,
    )

    private fun key(stream: Map<String, Any?>): ByteArray =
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
    private fun session(media: AirPlayMediaHandler): AirPlaySession {
        val socket = ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { Socket(it.inetAddress, it.localPort) }
        val session = AirPlaySession(
            socket = socket,
            config = AirPlayConfig(
                deviceName = "test", deviceId = "02:00:00:00:00:02", btMac = "02:00:00:00:00:01",
                sourceVersion = "1.0", main = AirPlayDisplayConfig(widthPixels = 800, heightPixels = 480),
            ),
            identity = AirPlayIdentity.generate(), pairings = PairingStore(), mfi = null,
            listener = object : AirPlaySessionListener {}, media = media,
        )
        session.pairVerify.javaClass.getDeclaredField("sharedSecret").apply { isAccessible = true }
            .set(session.pairVerify, ByteArray(32).also(SecureRandom()::nextBytes))
        return session
    }

    /** What the recorders and the audio mode did, in order, and the gates that hold their stop. */
    object Held {
        val events = CopyOnWriteArrayList<String>()
        val records = AtomicInteger()
        @Volatile var recorderStop: CountDownLatch? = null
        @Volatile var modeRestore: CountDownLatch? = null
        @Volatile var recorderStopReached = CountDownLatch(1)
        @Volatile var modeRestoreReached = CountDownLatch(1)

        fun reset() {
            letGo()
            events.clear()
            records.set(0)
            recorderStopReached = CountDownLatch(1)
            modeRestoreReached = CountDownLatch(1)
            recorderStop = null
            modeRestore = null
        }

        fun holdRecorderStop() { recorderStop = CountDownLatch(1) }

        fun holdModeRestore() { modeRestore = CountDownLatch(1) }

        fun letGo() {
            recorderStop?.countDown()
            modeRestore?.countDown()
        }

        /** Like a platform call, the wait does not end at an interrupt; it keeps the interrupt for later. */
        fun pass(gate: CountDownLatch?, reached: CountDownLatch) {
            gate ?: return
            reached.countDown()
            var interrupted = false
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30)
            while (gate.count > 0 && System.nanoTime() < deadline) {
                try {
                    gate.await(50, TimeUnit.MILLISECONDS)
                } catch (_: InterruptedException) {
                    interrupted = true
                }
            }
            if (interrupted) Thread.currentThread().interrupt()
        }
    }

    /** A recorder that records sound faster than real time, and whose stop waits at [Held.recorderStop]. */
    @Implements(AudioRecord::class)
    class HeldAudioRecord {
        private val number = Held.records.incrementAndGet()

        @Implementation protected fun native_start(syncEvent: Int, sessionId: Int): Int {
            Held.events += "record $number start"
            return AudioRecord.SUCCESS
        }

        @Implementation protected fun native_stop() {
            Held.pass(Held.recorderStop, Held.recorderStopReached)
            if ("record $number stopped" !in Held.events) Held.events += "record $number stopped"
        }

        @Implementation protected fun native_release() {
            Held.events += "record $number released"
        }

        @Implementation protected fun native_read_in_byte_array(data: ByteArray, offset: Int, size: Int, blocking: Boolean): Int {
            try {
                Thread.sleep(5)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                return 0
            }
            data.fill(0x10, offset, offset + size)
            return size
        }

        companion object {
            @Implementation @JvmStatic
            fun native_get_min_buff_size(sampleRate: Int, channelCount: Int, audioFormat: Int): Int = 3_840
        }
    }

    /** The audio mode as [ShadowAudioModeRequests] keeps it; a restore to normal waits at [Held.modeRestore]. */
    @Implements(AudioManager::class)
    class HeldModeAudioManager : ShadowAudioModeRequests() {
        @Implementation override fun setMode(mode: Int) {
            if (mode == AudioManager.MODE_NORMAL) Held.pass(Held.modeRestore, Held.modeRestoreReached)
            super.setMode(mode)
            Held.events += "mode $mode"
        }
    }

    private companion object {
        /** Far below the 10 s the iPhone waited on #1172, and far above what queueing the stop takes. */
        const val TEARDOWN_ANSWER_MILLIS = 3_000L
        const val SETUP_ATTEMPTS = 3
    }
}
