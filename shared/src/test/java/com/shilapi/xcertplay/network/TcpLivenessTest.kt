package com.shilapi.xcertplay.network

import android.os.Build
import android.system.ErrnoException
import java.io.FileDescriptor
import java.lang.reflect.InvocationTargetException
import java.net.Socket
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class TcpLivenessTest {
    @Test
    fun `Android 9 control socket gets peer health tuning`() {
        val lines = mutableListOf<String>()

        TcpLiveness.configure(AndroidSocket()) { lines += it }

        assertEquals(listOf(ENABLED), lines)
    }

    @Test
    fun `Android 9 does not use the Android 7 setter`() {
        val lines = mutableListOf<String>()
        var lookups = 0

        TcpLiveness.configure(AndroidSocket(), { lines += it }) {
            lookups++
            TcpLiveness.IntSocketOption { _, _, _, _ -> throw AssertionError("Android 7 setter used on API 28") }
        }

        assertEquals(listOf(ENABLED), lines)
        assertEquals(0, lookups)
    }

    @Test
    fun `Android 9 failure line is unchanged`() {
        val lines = mutableListOf<String>()
        val socket = Socket() // The JVM's Socket has no getFileDescriptor$ accessor.

        TcpLiveness.configure(socket) { lines += it }

        assertEquals(listOf("TCP peer health tuning unavailable: NoSuchMethodException"), lines)
        assertTrue(socket.keepAlive)
    }

    /** No seam: the lookup by name must find the real setter in the Android 7.1 platform classes. */
    @Test
    @Config(sdk = [25])
    fun `Android 7 control socket gets peer health tuning through the platform setter`() {
        val lines = mutableListOf<String>()

        TcpLiveness.configure(AndroidSocket()) { lines += it }

        assertEquals(listOf(ENABLED), lines)
    }

    @Test
    @Config(sdk = [25])
    fun `Android 7_1 sets the Linux keepalive and user timeout options on the socket descriptor`() {
        assertAndroid7Tuning()
    }

    @Test
    @Config(sdk = [25])
    fun `Android 7_0 sets the Linux keepalive and user timeout options on the socket descriptor`() {
        withSdkInt(24) { assertAndroid7Tuning() }
    }

    @Test
    @Config(sdk = [25])
    fun `Android 7 without the platform setter keeps plain keepalive and reports why`() {
        val lines = mutableListOf<String>()
        val socket = AndroidSocket()

        TcpLiveness.configure(socket, { lines += it }) { throw NoSuchMethodException("setsockoptInt") }

        assertEquals(
            listOf("TCP peer health tuning unavailable: API 25 NoSuchMethodException at setsockoptInt"),
            lines,
        )
        assertTrue(socket.keepAlive)
    }

    @Test
    @Config(sdk = [25])
    fun `Android 7_0 failure line names its own API level`() {
        val lines = mutableListOf<String>()

        withSdkInt(24) {
            TcpLiveness.configure(AndroidSocket(), { lines += it }) { throw IllegalAccessException() }
        }

        assertEquals(
            listOf("TCP peer health tuning unavailable: API 24 IllegalAccessException at setsockoptInt"),
            lines,
        )
    }

    @Test
    @Config(sdk = [25])
    fun `Android 7 kernel refusal reports the errno and the option`() {
        val lines = mutableListOf<String>()
        val socket = AndroidSocket()
        val options = mutableListOf<Int>()

        TcpLiveness.configure(socket, { lines += it }) {
            TcpLiveness.IntSocketOption { _, _, option, _ ->
                options += option
                // What Method.invoke throws when the platform setter fails.
                if (option == 18) throw InvocationTargetException(ErrnoException("setsockopt", 92))
            }
        }

        assertEquals(
            listOf("TCP peer health tuning unavailable: API 25 ErrnoException errno=92 at TCP_USER_TIMEOUT"),
            lines,
        )
        assertEquals(listOf(4, 5, 6, 18), options)
        assertTrue(socket.keepAlive)
    }

    @Test
    @Config(sdk = [25])
    fun `Android 7 socket without a descriptor accessor keeps plain keepalive and reports why`() {
        val lines = mutableListOf<String>()
        val socket = Socket()
        var lookups = 0

        TcpLiveness.configure(socket, { lines += it }) {
            lookups++
            TcpLiveness.IntSocketOption { _, _, _, _ -> }
        }

        assertEquals(
            listOf("TCP peer health tuning unavailable: API 25 NoSuchMethodException at descriptor"),
            lines,
        )
        assertEquals(0, lookups)
        assertTrue(socket.keepAlive)
    }

    private fun assertAndroid7Tuning() {
        val lines = mutableListOf<String>()
        val socket = AndroidSocket()
        val calls = mutableListOf<List<Int>>()
        val descriptors = mutableListOf<FileDescriptor>()

        TcpLiveness.configure(socket, { lines += it }) {
            TcpLiveness.IntSocketOption { fd, level, option, value ->
                descriptors += fd
                calls += listOf(level, option, value)
            }
        }

        // IPPROTO_TCP=6 with TCP_KEEPIDLE=4, TCP_KEEPINTVL=5, TCP_KEEPCNT=6 and TCP_USER_TIMEOUT=18.
        assertEquals(listOf(listOf(6, 4, 10), listOf(6, 5, 3), listOf(6, 6, 3), listOf(6, 18, 20_000)), calls)
        descriptors.forEach { assertSame(socket.descriptor, it) }
        assertEquals(listOf(ENABLED), lines)
        assertTrue(socket.keepAlive)
    }

    /** The Android 7.0 platform classes are not needed: only the reported level and the branch depend on it. */
    private fun withSdkInt(sdkInt: Int, block: () -> Unit) {
        val original = Build.VERSION.SDK_INT
        ReflectionHelpers.setStaticField(Build.VERSION::class.java, "SDK_INT", sdkInt)
        try {
            block()
        } finally {
            ReflectionHelpers.setStaticField(Build.VERSION::class.java, "SDK_INT", original)
        }
    }

    /** Android's java.net.Socket exposes its own descriptor this way; the JVM's Socket does not. */
    private class AndroidSocket : Socket() {
        val descriptor = FileDescriptor()

        @Suppress("unused")
        fun `getFileDescriptor$`(): FileDescriptor = descriptor
    }

    private companion object {
        const val ENABLED =
            "TCP peer health enabled idle=10s interval=3s count=3 deadline=20000ms; no video-idle timeout"
    }
}
