package com.shilapi.xcertplay.media

import android.util.Log
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/**
 * Runs microphone starts and stops, and the audio mode changes that go with them, one at a time and in the order they
 * were asked for, on a thread of their own (#1172). The thread that asks only queues the work.
 *
 * A stop is asked for on the AirPlay control thread while it answers TEARDOWN. On #1172 stopping a call's recorder and
 * leaving communication mode took about 13 s; the iPhone waited about 10 s for the answer and dropped CarPlay. A start
 * is asked for on a downlink thread inside the engine's pending-microphone bin, and a slow one held that bin, so the
 * SETUP or TEARDOWN of another stream in it waited too.
 *
 * Queued work keeps the order the platform needs. A call's microphone starts only after the stop asked for before it
 * has released the previous recorder, and it enters communication mode only after that stop has restored the mode.
 * There is one worker for the process, not one per sink, because the audio mode belongs to the process: the next
 * connection's sink queues behind the previous one's stops as well.
 */
internal object MicrophoneLifecycleWorker {
    private const val TAG = "xcertplay-usb"
    private const val THREAD_NAME = "carplay-mic-lifecycle"
    private const val IDLE_SECONDS = 30L

    private val onWorker = ThreadLocal<Boolean>()
    private val executor = ThreadPoolExecutor(1, 1, IDLE_SECONDS, TimeUnit.SECONDS, LinkedBlockingQueue()) { task ->
        Thread(task, THREAD_NAME).apply { isDaemon = true }
    }.apply { allowCoreThreadTimeOut(true) }

    /** Queues [task] behind everything asked for before it. A failure is logged and never stops later work. */
    fun execute(task: () -> Unit) {
        executor.execute {
            onWorker.set(true)
            try {
                task()
            } catch (error: Throwable) {
                Log.w(TAG, "microphone work failed", error)
            } finally {
                onWorker.remove()
            }
        }
    }

    /**
     * Queues [task] like [execute] and waits at most [timeoutMillis] for it; true when it ran in time. Called from
     * queued work, it runs [task] at once: the worker cannot wait for itself. An interrupt ends the wait and is kept.
     */
    fun runAndWait(timeoutMillis: Long, task: () -> Unit = {}): Boolean {
        if (onWorker.get() == true) {
            task()
            return true
        }
        val done = CountDownLatch(1)
        execute {
            try {
                task()
            } finally {
                done.countDown()
            }
        }
        return try {
            done.await(timeoutMillis, TimeUnit.MILLISECONDS)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            false
        }
    }
}
