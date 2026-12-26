package com.shilapi.xcertplay.airplay

import android.util.Log
import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

enum class VideoCodec { H264, H265 }

/**
 * Receives one CarPlay screen stream on a TCP data port.
 *
 * Each message is a 128-byte AirPlayScreenHeader followed by a body: a clear VideoConfig
 * (avcC/hvcC) or a ChaCha20-Poly1305 sealed VideoFrame. The key is the DataStream output key
 * and the per-frame nonce is an 8-byte little-endian counter.
 */
class ScreenStream(
    private val key: ByteArray,
    private val expectedPeer: InetAddress,
    private val onDiagnostic: (String) -> Unit = {},
) : Closeable {
    interface Listener {
        fun onCodec(codec: VideoCodec) {}
        fun onConfig(codecData: ByteArray) {}
        fun onFrame(naluBytes: ByteArray) {}
        /**
         * A frame with the iPhone's frame time ([senderNanos], from the header) and when its body finished
         * arriving ([arrivalNanos], System.nanoTime). Listeners that do not pace frames ignore both.
         */
        fun onFrame(naluBytes: ByteArray, senderNanos: Long, arrivalNanos: Long) = onFrame(naluBytes)
        fun onClosed(cause: Throwable?) {}
    }

    private val closed = AtomicBoolean(false)
    private val frameCounter = AtomicLong(0)
    private val firstFrameLogged = AtomicBoolean(false)
    private var server: ServerSocket? = null
    private var socket: Socket? = null
    private var thread: Thread? = null
    @Volatile private var listener: Listener = object : Listener {}

    /**
     * Why the stream ended, for the diagnostic report: one of the [StreamEndDiagnostics] screen
     * reasons. Set just before [Listener.onClosed]; null while the stream runs and when DiPlay closed it.
     */
    @Volatile var endReason: String? = null
        private set

    fun listen(listener: Listener): Int {
        this.listener = listener
        val bound = ServerSocket()
        bound.reuseAddress = true
        bound.bind(InetSocketAddress(InetAddress.getByName("::"), 0))
        server = bound
        thread = Thread({ accept(bound) }, "airplay-screen").apply { isDaemon = true; start() }
        return bound.localPort
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        safeClose(socket)
        safeClose(server)
        thread?.interrupt()
    }

    private fun accept(bound: ServerSocket) {
        try {
            val accepted = bound.acceptFrom(expectedPeer) { onDiagnostic("Video: rejected sender outside the control session") }
            socket = accepted
            run(accepted)
        } catch (error: Exception) {
            if (!closed.get()) {
                // run() has already given the reason when this is its own onClosed call throwing.
                if (endReason == null) endReason = StreamEndDiagnostics.screenAcceptFailed(error)
                listener.onClosed(error)
            }
        }
    }

    private fun run(sock: Socket) {
        var failure: Throwable? = null
        var reason = StreamEndDiagnostics.screenPeerEof()
        val stats = StreamReceiveStats("video", onDiagnostic)
        try {
            val input = sock.getInputStream()
            while (!closed.get()) {
                stats.reading()
                val header = ByteArray(HEADER_LEN)
                val headerBytes = readFully(input, header)
                if (headerBytes < HEADER_LEN) {
                    if (headerBytes > 0) reason = StreamEndDiagnostics.screenPeerEofInside("header", headerBytes, HEADER_LEN)
                    break
                }
                val bodySize = readU32Le(header, 0)
                // A size of 2 GiB or more reads as negative.
                if (bodySize < 0 || bodySize > MAX_BODY) {
                    reason = StreamEndDiagnostics.screenBodySizeOutOfRange(bodySize, MAX_BODY)
                    break
                }
                val body = ByteArray(bodySize)
                val bodyBytes = readFully(input, body)
                if (bodyBytes < bodySize) {
                    reason = StreamEndDiagnostics.screenPeerEofInside("body", bodyBytes, bodySize)
                    break
                }
                val arrivalNanos = System.nanoTime()
                stats.received(HEADER_LEN + bodySize)
                onMessage(header, body, stats, arrivalNanos)
                stats.processed()
            }
        } catch (error: FrameDecryptException) {
            failure = error.error
            reason = StreamEndDiagnostics.screenDecryptFailed(error.frame, error.bodySize, error.error)
        } catch (error: IOException) {
            failure = error
            reason = StreamEndDiagnostics.screenSocketError(error)
        } catch (error: Exception) {
            failure = error
            reason = StreamEndDiagnostics.screenReceiveError(error)
        } catch (error: Throwable) {
            // An Error (out of memory for a large body, or one thrown inside the sink) is not the iPhone's EOF.
            failure = error
            reason = StreamEndDiagnostics.screenReceiveError(error)
            throw error
        } finally {
            stats.flush(ended = true)
            if (socket === sock) socket = null
            safeClose(sock)
            if (!closed.get()) {
                endReason = reason
                listener.onClosed(failure)
            }
        }
    }

    private fun onMessage(header: ByteArray, body: ByteArray, stats: StreamReceiveStats, arrivalNanos: Long) {
        when (header[OPCODE_OFFSET].toInt() and 0xff) {
            OP_VIDEO_FRAME -> {
                if (body.size < ScreenCodec.TAG_SIZE) return
                val start = System.nanoTime()
                val counter = frameCounter.get()
                val payload = try {
                    ScreenCodec.decryptFrame(key, counter, header, body)
                } catch (error: Exception) {
                    throw FrameDecryptException(counter, body.size, error)
                }
                stats.decrypted(System.nanoTime() - start, body.size)
                frameCounter.incrementAndGet()
                if (firstFrameLogged.compareAndSet(false, true)) {
                    Log.i(
                        TAG,
                        "video first decrypted frame sealed=${body.size} plain=${payload.size} " +
                        "head=${payload.hexPrefix(16)} chacha=${AirPlayCrypto.chachaImplementation}",
                    )
                    // The line above stays in logcat; the report says which cipher its decrypt times measure (#1177).
                    onDiagnostic("Video: decryption chacha=${AirPlayCrypto.chachaImplementation}")
                }
                listener.onFrame(ScreenCodec.lengthPrefixedToAnnexB(payload), ScreenCodec.senderNanos(header), arrivalNanos)
            }
            OP_VIDEO_CONFIG -> {
                val (codec, codecData) = ScreenCodec.detectConfig(body)
                Log.i(TAG, "video codec config codec=$codec body=${body.size} data=${codecData.size}")
                listener.onCodec(codec)
                listener.onConfig(codecData)
            }
        }
    }

    /** Fills [output]; returns how many bytes arrived, fewer than its size when the peer closed the stream. */
    private fun readFully(input: InputStream, output: ByteArray): Int {
        var offset = 0
        while (offset < output.size) {
            val read = input.read(output, offset, output.size - offset)
            if (read < 0) break
            offset += read
        }
        return offset
    }

    /** A sealed frame that did not open, with what the report may show about it: no contents. */
    private class FrameDecryptException(val frame: Long, val bodySize: Int, val error: Exception) : Exception(error)

    private companion object {
        const val TAG = "xcertplay-usb"
        const val HEADER_LEN = 128
        const val OPCODE_OFFSET = 4
        const val OP_VIDEO_FRAME = 0
        const val OP_VIDEO_CONFIG = 1
        const val MAX_BODY = 8 * 1024 * 1024
    }
}

private fun ByteArray.hexPrefix(length: Int): String =
    take(length).joinToString("") { "%02x".format(it.toInt() and 0xff) }

/** Extracts the avcC/hvcC codec-data record from a VideoConfig payload. */
object ScreenCodec {
    /**
     * The frame time in a screen header: bytes 8..15, a little-endian NTP 32.32 value, in nanoseconds.
     * On a Tang with iOS 27 consecutive main-screen frames are exactly 1/60 s apart (1/30 s on the
     * cluster stream), and skipped frames leave whole multiples.
     */
    fun senderNanos(header: ByteArray): Long {
        if (header.size < SENDER_TIME_OFFSET + 8) return 0L
        var raw = 0L
        for (index in 7 downTo 0) raw = (raw shl 8) or (header[SENDER_TIME_OFFSET + index].toLong() and 0xff)
        return (raw ushr 32) * 1_000_000_000L + ((raw and 0xffff_ffffL) * 1_000_000_000L ushr 32)
    }

    private const val SENDER_TIME_OFFSET = 8

    fun decryptFrame(key: ByteArray, counter: Long, header: ByteArray, body: ByteArray): ByteArray =
        AirPlayCrypto.chachaOpen(key, AirPlayCrypto.nonce64(counter), body, header)

    /**
     * Replaces each four-byte NAL length with an Annex B start code in place.
     *
     * The payload is left untouched unless every length-prefixed NAL is valid, so malformed
     * input keeps its original bytes for the normal decoder error path.
     */
    fun lengthPrefixedToAnnexB(payload: ByteArray): ByteArray {
        if (payload.size < 4 || payload.startsWithStartCode()) return payload

        var offset = 0
        while (offset <= payload.size - 4) {
            val length = readU32Be(payload, offset)
            offset += 4
            // Subtraction avoids Int overflow: `offset + length` wraps for lengths like 0x7FFFFFFF.
            // A valid length also keeps offset + length (and 4 + length later) within payload.size.
            if (length <= 0 || length > payload.size - offset) return payload
            offset += length
        }
        if (offset != payload.size) return payload

        offset = 0
        while (offset <= payload.size - 4) {
            val length = readU32Be(payload, offset)
            payload[offset] = 0
            payload[offset + 1] = 0
            payload[offset + 2] = 0
            payload[offset + 3] = 1
            // 4 + length <= payload.size - offset after validation, so this addition is safe.
            offset += 4 + length
        }
        return payload
    }

    fun detectConfig(payload: ByteArray): Pair<VideoCodec, ByteArray> {
        for (index in 4..payload.size - 4) {
            val fourcc = String(payload, index, 4, Charsets.US_ASCII)
            when (fourcc) {
                "hvcC" -> return VideoCodec.H265 to payload.copyOfRange(index + 4, payload.size)
                "avcC" -> return VideoCodec.H264 to payload.copyOfRange(index + 4, payload.size)
            }
        }
        return if (looksLikeAvcC(payload)) VideoCodec.H264 to payload else VideoCodec.H265 to payload
    }

    private fun looksLikeAvcC(payload: ByteArray): Boolean {
        if (payload.size < 9) return false
        if ((payload[5].toInt() and 0x1f) < 1) return false
        val spsLength = readU16Be(payload, 6)
        if (8 + spsLength > payload.size) return false
        return (payload[8].toInt() and 0x1f) == 7
    }

    private fun readU16Be(source: ByteArray, offset: Int): Int =
        ((source[offset].toInt() and 0xff) shl 8) or (source[offset + 1].toInt() and 0xff)

    const val TAG_SIZE = 16
}

private fun ByteArray.startsWithStartCode(): Boolean =
    size >= 4 &&
        this[0] == 0.toByte() &&
        this[1] == 0.toByte() &&
        this[2] == 0.toByte() &&
        this[3] == 1.toByte()

private fun readU32Be(source: ByteArray, offset: Int): Int =
    ((source[offset].toInt() and 0xff) shl 24) or
        ((source[offset + 1].toInt() and 0xff) shl 16) or
        ((source[offset + 2].toInt() and 0xff) shl 8) or
        (source[offset + 3].toInt() and 0xff)

private fun readU32Le(source: ByteArray, offset: Int): Int =
    (source[offset].toInt() and 0xff) or
        ((source[offset + 1].toInt() and 0xff) shl 8) or
        ((source[offset + 2].toInt() and 0xff) shl 16) or
        ((source[offset + 3].toInt() and 0xff) shl 24)
