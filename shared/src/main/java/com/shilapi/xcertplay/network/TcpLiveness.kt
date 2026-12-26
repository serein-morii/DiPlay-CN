package com.shilapi.xcertplay.network

import android.os.Build
import android.os.ParcelFileDescriptor
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import androidx.annotation.RequiresApi
import java.io.FileDescriptor
import java.lang.reflect.InvocationTargetException
import java.net.Socket

/** Detect a vanished peer, without treating a legitimately idle CarPlay screen as a failure. */
internal object TcpLiveness {
    // Linux UAPI <linux/tcp.h>; Android's SDK omits these three OsConstants fields.
    private const val TCP_KEEPIDLE = 4
    private const val TCP_KEEPINTVL = 5
    private const val TCP_KEEPCNT = 6

    // Linux UAPI <linux/in.h> and <linux/tcp.h>, the same on every Android ABI. Only the Android 7 path uses
    // them: OsConstants.TCP_USER_TIMEOUT is API 26.
    private const val LINUX_IPPROTO_TCP = 6
    private const val LINUX_TCP_USER_TIMEOUT = 18

    private const val IDLE_SECONDS = 10
    private const val INTERVAL_SECONDS = 3
    private const val PROBE_COUNT = 3
    private const val USER_TIMEOUT_MS = 20_000

    private const val ENABLED =
        "TCP peer health enabled idle=10s interval=3s count=3 deadline=20000ms; no video-idle timeout"

    /** One int socket option; `android.system.Os.setsockoptInt` has this shape. */
    internal fun interface IntSocketOption {
        @Throws(Exception::class)
        fun set(fd: FileDescriptor, level: Int, option: Int, value: Int)
    }

    fun configure(socket: Socket, diagnostic: (String) -> Unit) =
        configure(socket, diagnostic, ::platformSetsockoptInt)

    /** [findAndroid7Setter] is a parameter for tests. Only API 24-25 calls it. */
    internal fun configure(
        socket: Socket,
        diagnostic: (String) -> Unit,
        findAndroid7Setter: () -> IntSocketOption,
    ) {
        socket.keepAlive = true
        if (Build.VERSION.SDK_INT < 26) {
            diagnostic(tuneAndroid7(socket, findAndroid7Setter))
            return
        }
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                ParcelFileDescriptor.fromSocket(socket).use { duplicate -> tune(duplicate.fileDescriptor) }
            } else {
                // Before 29, fromSocket wraps the socket's own descriptor rather than a duplicate, and closing,
                // detaching or finalizing that wrapper closes or clears it, so tune the descriptor unwrapped.
                tune(ownDescriptor(socket))
            }
            diagnostic(ENABLED)
        } catch (failure: Exception) {
            diagnostic("TCP peer health tuning unavailable: ${failure.javaClass.simpleName}")
        }
    }

    @RequiresApi(26)
    private fun tune(fd: FileDescriptor) {
        Os.setsockoptInt(fd, OsConstants.IPPROTO_TCP, TCP_KEEPIDLE, IDLE_SECONDS)
        Os.setsockoptInt(fd, OsConstants.IPPROTO_TCP, TCP_KEEPINTVL, INTERVAL_SECONDS)
        Os.setsockoptInt(fd, OsConstants.IPPROTO_TCP, TCP_KEEPCNT, PROBE_COUNT)
        Os.setsockoptInt(fd, OsConstants.IPPROTO_TCP, OsConstants.TCP_USER_TIMEOUT, USER_TIMEOUT_MS)
    }

    /**
     * The same tuning on Android 7. The setter is not in the SDK before API 26, so [findAndroid7Setter] looks it
     * up by name. When the descriptor, the lookup or the first option fails, the socket keeps SO_KEEPALIVE with
     * the kernel's default timing (about two hours), which is all Android 7 had before this path existed. Options
     * set before a later one fails stay set. The report line then starts with the text those units always logged
     * ("unavailable: API 25") and adds the failure and the step it happened at.
     */
    private fun tuneAndroid7(socket: Socket, findAndroid7Setter: () -> IntSocketOption): String {
        var step = "descriptor"
        return try {
            val fd = ownDescriptor(socket)
            step = "setsockoptInt"
            val setter = findAndroid7Setter()
            step = "TCP_KEEPIDLE"
            setter.set(fd, LINUX_IPPROTO_TCP, TCP_KEEPIDLE, IDLE_SECONDS)
            step = "TCP_KEEPINTVL"
            setter.set(fd, LINUX_IPPROTO_TCP, TCP_KEEPINTVL, INTERVAL_SECONDS)
            step = "TCP_KEEPCNT"
            setter.set(fd, LINUX_IPPROTO_TCP, TCP_KEEPCNT, PROBE_COUNT)
            step = "TCP_USER_TIMEOUT"
            setter.set(fd, LINUX_IPPROTO_TCP, LINUX_TCP_USER_TIMEOUT, USER_TIMEOUT_MS)
            ENABLED
        } catch (failure: Exception) {
            val cause = (failure as? InvocationTargetException)?.targetException ?: failure
            val errno = (cause as? ErrnoException)?.let { " errno=${it.errno}" }.orEmpty()
            "TCP peer health tuning unavailable: API ${Build.VERSION.SDK_INT} " +
                "${cause.javaClass.simpleName}$errno at $step"
        }
    }

    /** Android's java.net.Socket has this accessor, but the SDK does not list it. Used below API 29 only. */
    private fun ownDescriptor(socket: Socket): FileDescriptor =
        socket.javaClass.getMethod("getFileDescriptor\$").invoke(socket) as FileDescriptor

    /**
     * `android.system.Os.setsockoptInt(FileDescriptor, int, int, int)` is public and static in the platform from
     * Android 5, but joined the SDK only in API 26. Hidden-API enforcement starts at API 28, so on API 24-25 a
     * lookup by name reaches it.
     */
    private fun platformSetsockoptInt(): IntSocketOption {
        val int = Int::class.javaPrimitiveType
        val method = Os::class.java.getMethod("setsockoptInt", FileDescriptor::class.java, int, int, int)
        return IntSocketOption { fd, level, option, value -> method.invoke(null, fd, level, option, value) }
    }
}
