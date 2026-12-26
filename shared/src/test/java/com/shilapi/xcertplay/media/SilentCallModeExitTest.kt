package com.shilapi.xcertplay.media

import android.Manifest
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import com.shilapi.xcertplay.airplay.AudioCodecKind
import com.shilapi.xcertplay.airplay.AudioFormat
import com.shilapi.xcertplay.airplay.AudioStreamId
import com.shilapi.xcertplay.airplay.MicrophoneConfig
import java.net.InetAddress
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
import org.robolectric.shadows.AudioDeviceInfoBuilder
import org.robolectric.shadows.ShadowAudioRecord
import org.robolectric.util.ReflectionHelpers

/**
 * A head unit whose call microphone only records silence in communication mode (#1172) leaves the mode during the
 * call, when that mode is the call's own. [SlowCallMicrophoneTest] covers when the microphone asks for it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], manifest = Config.NONE, shadows = [ShadowAudioModeRequests::class])
class SilentCallModeExitTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private val telephony = AudioStreamId(100, "telephony")
    private val diagnostics = CopyOnWriteArrayList<String>()
    private val recorded = CopyOnWriteArrayList<AudioRecord>()
    private var speakerphone = false
    private lateinit var manager: AudioManager
    private lateinit var sink: AndroidMediaSink

    @Before fun setUp() {
        ShadowAudioModeRequests.clearRequests()
        RefusingAudioManager.refuse = false
        shadowOf(context).grantPermissions(Manifest.permission.RECORD_AUDIO, Manifest.permission.MODIFY_AUDIO_SETTINGS)
        manager = context.getSystemService(AudioManager::class.java)
        ShadowAudioRecord.setSourceProvider { record ->
            recorded.addIfAbsent(record)
            val silent = manager.mode == AudioManager.MODE_IN_COMMUNICATION
            object : ShadowAudioRecord.AudioRecordSource {
                override fun readInByteArray(buffer: ByteArray, offset: Int, size: Int, blocking: Boolean): Int {
                    // 16 kHz mono is 32 bytes a millisecond; in communication mode this unit delivers a sixth of it.
                    Thread.sleep(size / 32L * (if (silent) 6 else 1))
                    buffer.fill(if (silent) 0 else 10, offset, offset + size)
                    return size
                }
            }
        }
        sink = AndroidMediaSink(context = context, onAudioDiagnostic = diagnostics::add, callSpeakerphone = { speakerphone })
    }

    @After fun tearDown() {
        sink.close()
        ShadowAudioRecord.clearSource()
    }

    @Test fun aCallThatOnlyRecordsSilenceGoesOnFromMicInNormalMode() {
        startCall()
        val deadline = System.nanoTime() + 30_000_000_000L
        while (recorded.none { it.audioSource == MediaRecorder.AudioSource.MIC }) {
            if (System.nanoTime() > deadline) throw AssertionError(log())
            Thread.sleep(10)
        }

        assertEquals(AudioManager.MODE_NORMAL, manager.mode)
        assertEquals(listOf(MediaRecorder.AudioSource.VOICE_COMMUNICATION, MediaRecorder.AudioSource.VOICE_RECOGNITION,
            MediaRecorder.AudioSource.MIC), recorded.map { it.audioSource })
        val restored = diagnostics.indexOf("Audio: mode restored requested=0 now=0 stream=$telephony")
        assertTrue(log(), restored >= 0)
        assertEquals(LEFT, diagnostics[restored + 1])
        val check = diagnostics[restored + 2]
        assertTrue(check, check.startsWith("Microphone: capture check type=telephony source=VOICE_RECOGNITION "))
        assertTrue(check, check.endsWith("peakDbfs=silent audioMode=3 verdict=slow-capture " +
            "action=rebuild nextSource=MIC nextCaptureRate=16000"))

        sink.stopMicrophoneAndWait(telephony)
        assertEquals("the mode is given back once", 1, diagnostics.count { it.startsWith("Audio: mode restored") })
        assertEquals(AudioRecord.STATE_UNINITIALIZED, recorded.last().state)
    }

    @Test fun aModeThatWasOnBeforeTheCallIsKept() {
        // Such as a call on the car's own phone: DiPlay's part would not bring the head unit out of the mode.
        ShadowAudioModeRequests.otherProcess(AudioManager.MODE_IN_COMMUNICATION)
        startCall()

        assertFalse(leave())
        ShadowAudioModeRequests.otherProcess(AudioManager.MODE_NORMAL)
        assertEquals("DiPlay still asks for the mode", AudioManager.MODE_IN_COMMUNICATION, manager.mode)
        assertTrue(log(), diagnostics.none { it.startsWith("Audio: mode restored") })
    }

    @Test fun aModeAnotherProcessTookDuringTheCallIsReportedAsNotLeft() {
        startCall()
        ShadowAudioModeRequests.otherProcess(AudioManager.MODE_IN_COMMUNICATION)

        assertFalse(leave())
        assertTrue(log(), diagnostics.contains("Audio: mode restored requested=0 now=3 stream=$telephony"))
        assertEquals(LEFT.replace("left=true", "left=false"), diagnostics.last { it.startsWith("Audio: ") })
        sink.stopMicrophoneAndWait(telephony)
        ShadowAudioModeRequests.otherProcess(AudioManager.MODE_NORMAL)
        assertEquals(AudioManager.MODE_NORMAL, manager.mode)
    }

    @Test @Config(shadows = [RefusingAudioManager::class])
    fun aModeAndroidRefusedToLeaveIsStillGivenBackAfterTheCall() {
        startCall()
        RefusingAudioManager.refuse = true
        assertFalse(leave())
        assertEquals(AudioManager.MODE_IN_COMMUNICATION, manager.mode)

        RefusingAudioManager.refuse = false
        sink.stopMicrophoneAndWait(telephony)
        assertEquals(AudioManager.MODE_NORMAL, manager.mode)
    }

    @Test fun aDeviceThatPlaysCallsOnItsLoudspeakerKeepsTheMode() {
        speakerphone = true
        startCall()

        assertFalse(leave())
        assertEquals(AudioManager.MODE_IN_COMMUNICATION, manager.mode)
    }

    @Test @Config(sdk = [30])
    fun aCallMovedOffTheEarpieceKeepsTheMode() {
        startCall()
        val renderer = AndroidMediaSink::class.java
            .getDeclaredMethod("audioRenderer", AudioStreamId::class.java, AudioFormat::class.java)
            .apply { isAccessible = true }
            .invoke(sink, telephony, AudioFormat(AudioCodecKind.LPCM, 16_000, 1, 100, "telephony"))!!
        renderer.javaClass.getDeclaredMethod("checkCallRoute", AudioDeviceInfo::class.java)
            .apply { isAccessible = true }
            .invoke(renderer, AudioDeviceInfoBuilder.newBuilder().setType(AudioDeviceInfo.TYPE_BUILTIN_EARPIECE).build())
        assertTrue(log(), diagnostics.any { it.startsWith("Audio: call routed to the earpiece") })

        assertFalse(leave())
        assertEquals(AudioManager.MODE_IN_COMMUNICATION, manager.mode)
    }

    @Test fun aCaptureThreadThatOutlivesItsCallLeavesTheNextCallsModeAlone() {
        startCall()
        val previous = uplink()
        sink.stopMicrophoneAndWait(telephony)
        startCall()

        assertFalse(leave(previous))
        assertEquals(AudioManager.MODE_IN_COMMUNICATION, manager.mode)
        assertTrue(leave())
        assertEquals(AudioManager.MODE_NORMAL, manager.mode)
    }

    private fun log() = diagnostics.joinToString("\n")

    private fun startCall() = sink.startMicrophoneAndWait(telephony, MicrophoneConfig(
        audioType = "telephony",
        sampleRate = 16_000,
        channels = 1,
        payloadType = 100,
        frameMillis = 20,
        host = InetAddress.getLoopbackAddress(),
        port = 9,
        key = ByteArray(32),
    ))

    private fun uplink(): MicrophoneUplink =
        ReflectionHelpers.getField<Map<AudioStreamId, MicrophoneUplink>>(sink, "microphoneUplinks").getValue(telephony)

    /** What [microphone]'s capture thread does once its last step applies. */
    private fun leave(microphone: MicrophoneUplink = uplink()): Boolean {
        val running = ReflectionHelpers.getField<AtomicBoolean>(microphone, "running")
        val leaveCommunicationMode =
            ReflectionHelpers.getField<(() -> Boolean) -> Boolean>(microphone, "leaveCommunicationMode")
        return leaveCommunicationMode(running::get)
    }

    @Implements(AudioManager::class)
    class RefusingAudioManager : ShadowAudioModeRequests() {
        @Implementation override fun setMode(mode: Int) {
            if (refuse) throw SecurityException("Mode change denied")
            super.setMode(mode)
        }

        companion object {
            @Volatile var refuse = false
        }
    }

    private companion object {
        const val LEFT = "Audio: call microphone silent, communication mode left=true " +
            "stream=AudioStreamId(type=100, audioType=telephony)"
    }
}
