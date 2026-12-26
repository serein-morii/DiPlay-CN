package com.shilapi.xcertplay.media

import com.shilapi.xcertplay.airplay.AudioStreamId
import com.shilapi.xcertplay.airplay.MicrophoneConfig
import org.junit.Assert.assertTrue

/*
 * The sink queues microphone starts and stops on MicrophoneLifecycleWorker (#1172). Tests of what a start or a stop
 * does, rather than of when, ask for it the same way and then wait until the worker has run it.
 */

internal fun AndroidMediaSink.startMicrophoneAndWait(id: AudioStreamId, config: MicrophoneConfig) {
    onMicrophoneStarted(id, config)
    assertTrue("the microphone start is still queued", awaitMicrophoneWork())
}

internal fun AndroidMediaSink.stopMicrophoneAndWait(id: AudioStreamId) {
    onMicrophoneStopped(id)
    assertTrue("the microphone stop is still queued", awaitMicrophoneWork())
}
