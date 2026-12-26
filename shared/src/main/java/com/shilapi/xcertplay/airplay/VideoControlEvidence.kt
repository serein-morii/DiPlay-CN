package com.shilapi.xcertplay.airplay

import java.security.MessageDigest
import java.security.SecureRandom

/**
 * Protocol metadata only: identifiers are hashed; URLs, titles and arbitrary string values never leave here.
 * Reports are posted publicly, so the hash is salted for each app start: the same id gives the same fingerprint
 * within one report, and a known id cannot be looked up in it.
 */
internal object VideoControlEvidence {
    private val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
    private val operations = setOf("insertPlayQueueItem", "removePlayQueueItem", "setRate", "seek", "stop",
        "playbackInfo", "property", "setProperty", "playbackState", "error", "unhandledURL")
    /** The iPhone polls these about once a second; a line for each would push the connection evidence out of a report. */
    private val polled = setOf("playbackInfo", "property", "unhandledURL")
    private val safeKey = Regex("[A-Za-z][A-Za-z0-9_-]{0,63}")
    private val secretKey = Regex("(?i)pass|token|certificate|private|authorization|cookie|secret|name$")

    fun operation(message: Map<String, Any?>): String =
        (message["type"] as? String)?.takeIf { it in operations } ?: "other"

    fun fingerprint(value: Any?): String {
        val bytes = when (value) {
            null -> return "none"
            is String -> byteArrayOf(1) + value.toByteArray(Charsets.UTF_8)
            is ByteArray -> byteArrayOf(2) + value
            is Number -> byteArrayOf(3) + value.toString().toByteArray(Charsets.US_ASCII)
            else -> return "other"
        }
        return MessageDigest.getInstance("SHA-256").apply { update(salt) }.digest(bytes).take(8)
            .joinToString("") { "%02x".format(it.toInt() and 255) }
    }

    private fun keys(value: Any?): String = (value as? Map<*, *>)?.keys.orEmpty()
        .filterIsInstance<String>().filter { safeKey.matches(it) && !secretKey.containsMatchIn(it) }
        .sorted().take(16).joinToString(",", "[", "]")

    private fun flags(value: Any?): String = when (value) {
        null -> "none"
        is Boolean, is Number -> value.toString()
        is Map<*, *> -> value.entries.filter {
            it.key is String && safeKey.matches(it.key as String) && !secretKey.containsMatchIn(it.key as String) &&
                (it.value is Boolean || it.value is Number)
        }.take(16).joinToString(",", "{", "}") { "${it.key}:${it.value}" }
        is List<*> -> value.take(16).filter { it is Boolean || it is Number }.joinToString(",", "[", "]")
        else -> "opaque:${fingerprint(value)}"
    }

    /**
     * One line for a queue or playback command; null for the polled messages. The item's metadata is named by its
     * keys only: a number in it can be the store id of the video.
     */
    fun received(stream: Long, message: Map<String, Any?>): String? {
        if (message["type"] in polled) return null
        val item = message["item"] as? Map<*, *>
        val kind = (message["kind"] as? String)?.takeIf { it == "request" || it == "response" } ?: "none"
        val command = "video control rx stream=$stream op=${operation(message)} kind=$kind " +
            "request=${fingerprint(message["messageID"])} fields=${keys(message)}"
        if (item == null && message["metadata"] == null) return command
        return "$command item=${fingerprint(item?.get("uuid"))} player=${fingerprint(item?.get("playerLoggingID"))} " +
            "playerItem=${fingerprint(item?.get("playerItemLoggingID"))} " +
            "playbackRules=${flags(item?.get("playbackRestrictions"))} " +
            "referenceRules=${flags(item?.get("referenceRestrictions"))} " +
            "audio=${fingerprint(item?.get("audioMode"))} metadataFields=${keys(message["metadata"])}"
    }

    fun setup(stream: Map<String, Any?>, response: Map<String, Any?>): String =
        "video control setup stream=${(response["streamID"] as? Number)?.toLong()} " +
            "client=${fingerprint(stream["clientUUID"])} channel=${fingerprint(stream["channelID"])} " +
            "dedicated=${flags(stream["wantsDedicatedSocket"])} asIs=${flags(stream["sendMessageAsIs"])}"
}
