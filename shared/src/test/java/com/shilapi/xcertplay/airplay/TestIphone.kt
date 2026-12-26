package com.shilapi.xcertplay.airplay

import java.io.Closeable
import java.io.EOFException
import java.net.Socket
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals

/**
 * The iPhone's end of [session]'s control connection, past pair-verify: instead of running it, both ends get
 * fixed keys, so every request arrives encrypted as a real iPhone sends it.
 */
internal class TestIphone(val socket: Socket, private val session: AirPlaySession) : Closeable {
    private val cipher = ControlCipher(ByteArray(32) { 2 }, ByteArray(32) { 1 })
    private var encrypted = ByteArray(0)

    init {
        session.cipher = ControlCipher(ByteArray(32) { 1 }, ByteArray(32) { 2 })
        socket.soTimeout = 10_000
    }

    /** The session-level SETUP that comes first; returns DiPlay's answer, which names the ports. */
    fun setup(): Map<*, *> = BplistCodec.decode(request("SETUP", BplistCodec.encode(mapOf(
        "deviceID" to "02:00:00:00:00:03", "model" to "iPhone19,7", "timingPort" to 0L, "keepAliveLowPower" to true,
    )))) as Map<*, *>

    /** Lets 30 s pass since [setup] without waiting for them: an iPhone gives up on its event connection after that. */
    fun waitForEventConnection() {
        val openedAt = AirPlaySession::class.java.getDeclaredField("eventPortOpenedNanos").apply { isAccessible = true }
        openedAt.setLong(session, openedAt.getLong(session) - TimeUnit.SECONDS.toNanos(30))
    }

    /** Sends one request and returns the body of DiPlay's answer. */
    fun request(method: String, body: ByteArray = ByteArray(0)): ByteArray {
        val head = "$method rtsp://test RTSP/1.0\r\nCSeq: 1\r\nContent-Length: ${body.size}\r\n\r\n"
        socket.getOutputStream().write(cipher.encrypt(head.toByteArray() + body))
        val buffer = ByteArray(16 * 1024)
        var plain = ByteArray(0)
        while (true) {
            val count = socket.getInputStream().read(buffer)
            if (count < 0) throw EOFException("no answer to $method")
            val decrypted = cipher.decrypt(encrypted + buffer.copyOf(count))
            encrypted = decrypted.rest
            plain += decrypted.data
            val answer = RtspMessage.parseMessages(plain).messages.singleOrNull() ?: continue
            assertEquals(method, "200", answer.path)
            return answer.body
        }
    }

    override fun close() = socket.close()
}
