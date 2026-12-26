package com.shilapi.xcertplay.airplay

import com.shilapi.xcertplay.compat.Base64Compat
import java.math.BigInteger

/** Whether the latest video availability update was sent now or retained for a later AirPlay stage. */
internal enum class VideoPlaybackDelivery { SENT, QUEUED, UNCHANGED }

/**
 * Keeps the latest parked-state decision until both SETUP has enabled video playback and the
 * encrypted AirPlay event channel is ready. AirPlay establishes those asynchronously, so dropping
 * an early update can leave the iPhone in audio-only mode for the rest of the session.
 */
internal class VideoPlaybackAvailability(
    private val send: (Boolean) -> Boolean,
) {
    private var desired: Boolean? = null
    private var featureEnabled = false
    private var eventReady = false
    private var lastSent: Boolean? = null

    @Synchronized
    fun setDesired(allowed: Boolean): VideoPlaybackDelivery {
        desired = allowed
        return flush()
    }

    @Synchronized
    fun setFeatureEnabled(enabled: Boolean): VideoPlaybackDelivery {
        if (featureEnabled != enabled) {
            featureEnabled = enabled
            if (!enabled) lastSent = null
        }
        return flush()
    }

    @Synchronized
    fun setEventReady(ready: Boolean): VideoPlaybackDelivery {
        if (eventReady != ready) {
            eventReady = ready
            if (!ready) lastSent = null
        }
        return flush()
    }

    private fun flush(): VideoPlaybackDelivery {
        val next = desired ?: return VideoPlaybackDelivery.QUEUED
        if (!featureEnabled || !eventReady) return VideoPlaybackDelivery.QUEUED
        if (lastSent == next) return VideoPlaybackDelivery.UNCHANGED
        return if (send(next)) {
            lastSent = next
            VideoPlaybackDelivery.SENT
        } else {
            VideoPlaybackDelivery.QUEUED
        }
    }
}

/**
 * iOS 27 "video in car": while the car is parked, the iPhone hands the head unit a media URL and
 * drives playback; the head unit plays it in its own player. Observed with an iPhone on iOS 27 and
 * checked against Apple's CarPlay Simulator (Additional Tools for Xcode 27) and its AirPlay web app.
 *
 * - /info carries [info] (videoPlaybackInfo); SETUP then enables the [FEATURE] the iPhone proposes.
 * - The iPhone opens a [SETTINGS_CHANNEL_UUID] data stream (see VideoSettingsChannel) and, to play,
 *   a remote control session without a socket ([REMOTE_CONTROL_UUIDS], controlType 1). Its messages
 *   arrive as POST /command with X-Apple-StreamID and {params: {data: bplist}} and are answered the
 *   same way.
 * - requestUI [UI_URL] asks the car to show its player.
 *
 * Media whose key needs FairPlay (Apple TV+) does not play: Apple's receiver passes such key URLs to
 * the iPhone (unhandledURL) and answers its streamingKey with a FairPlay key request, which needs a
 * licensed FairPlay receiver. Plain http(s) media such as Safari's plays.
 */
object VideoInCar {
    /** Bounded, opt-in FCUP responses: one HLS resource plus its nested plist envelopes. */
    const val MAX_RESOURCE_BYTES = 32 * 1024 * 1024
    internal const val MAX_RESOURCE_COMMAND_BYTES = MAX_RESOURCE_BYTES + 64 * 1024
    const val FEATURE = "videoPlayback"
    const val UI_URL = "videoplayback:"
    const val SETTINGS_CHANNEL_UUID = "BB493F61-A6B8-4769-8D74-80C23A9F71C4"
    val REMOTE_CONTROL_UUIDS = setOf(
        "A6B27562-B43A-4F2D-B75F-82391E250194", // video setup
        "E3DC3EA6-E6C3-4B30-847C-B7ACFEBEA654", // overlay UI
    )

    /** CoreMedia errors Apple's receiver reports when an item cannot play. */
    const val ERROR_NETWORK = -17221
    const val ERROR_DECODER = -12911
    const val ERROR_INCOMPATIBLE_ASSET = -12927

    /** Whether video may play now; the host sets it from the car's gear (P only). */
    @Volatile var allowed = false

    /** Bits the AirPlay web app's manifest adds to the legacy feature bits (featureList.additionalAirPlayFeatures). */
    private val ADDITIONAL_FEATURE_BITS = listOf(0, 64)

    /** A URL scheme an app could serve through its resource loader. */
    private val APP_SCHEME = Regex("[a-z][a-z0-9+.-]*")

    /** Android local resources and FairPlay keys must never be opened as remote video. */
    private val NOT_APP_SCHEMES = setOf("file", "content", "asset", "rawresource", "android.resource", "skd")

    /** Shared policy for queue items, playlist children and iPhone loader redirects. */
    fun isPlayableUrl(url: String, iphoneLoadsAppSchemes: Boolean = false): Boolean {
        val scheme = url.substringBefore(':', missingDelimiterValue = "").lowercase()
        return scheme == "http" || scheme == "https" ||
            (iphoneLoadsAppSchemes && APP_SCHEME.matches(scheme) && scheme !in NOT_APP_SCHEMES)
    }

    /** The legacy AirPlay feature bits plus [ADDITIONAL_FEATURE_BITS], as base64 of the little-endian bit set. */
    fun featuresEx(legacyFeatures: Long): String {
        var bits = BigInteger.valueOf(legacyFeatures)
        ADDITIONAL_FEATURE_BITS.forEach { bits = bits.setBit(it) }
        val littleEndian = bits.toByteArray().reversedArray().dropLastWhile { it == 0.toByte() }.toByteArray()
        return Base64Compat.encode(littleEndian)
    }

    /**
     * /info videoPlaybackInfo. The capabilities follow the web app's playerCapabilities, with what this
     * player cannot do turned off.
     */
    fun info(legacyFeatures: Long, allowed: Boolean): Map<String, Any?> = linkedMapOf(
        "videoPlaybackAllowed" to allowed,
        "featuresEx" to featuresEx(legacyFeatures),
        "playbackCapabilities" to linkedMapOf(
            "supportsOfflineHLS" to false,
            "supportsAirPlayVideoWithSharePlay" to false,
            "supportsInterstitials" to false,
            "supportsIntegratedTimeline" to false,
            "supportsAVMetrics" to false,
            "supportsUIForAudioOnlyContent" to true,
            "supportsFPSSecureStop" to false,
        ),
    )

    /** A queued media item the car can play. */
    data class Item(val uuid: Any?, val url: String, val startMillis: Int)

    /**
     * The item of an insertPlayQueueItem message, or null when its media cannot play here. With
     * [iphoneLoadsAppSchemes] an app's own scheme (served by its resource loader) is accepted too, for a
     * player that asks the iPhone for such URLs (unhandledURL).
     */
    fun parseItem(message: Map<String, Any?>, iphoneLoadsAppSchemes: Boolean = false): Item? {
        val item = message["item"] as? Map<*, *> ?: return null
        val url = item["Content-Location"] as? String ?: return null
        if (!isPlayableUrl(url, iphoneLoadsAppSchemes)) return null
        val startSeconds = (item["Start-Position-Seconds"] as? Number)?.toDouble()
            ?: (item["Start-Position"] as? Map<*, *>)?.let(::seconds)
        val startMillis = startSeconds?.let { (it * 1000).toLong().coerceIn(0, Int.MAX_VALUE.toLong()).toInt() } ?: 0
        return Item(item["uuid"], url, startMillis)
    }

    /** The target of a seek message in milliseconds. */
    fun seekMillis(message: Map<String, Any?>): Int? =
        (message["time"] as? Map<*, *>)?.let(::seconds)?.let { (it * 1000).toLong().coerceIn(0, Int.MAX_VALUE.toLong()).toInt() }

    /** The car player's state for [playbackInfoResponse]. */
    data class PlayerState(
        val prepared: Boolean,
        val playing: Boolean,
        val positionSeconds: Double,
        val durationSeconds: Double,
        val bufferedSeconds: Double,
        val playWhenReady: Boolean = playing,
        val buffering: Boolean = false,
        val seekableDurationSeconds: Double = durationSeconds,
    )

    /**
     * The answer to a playbackInfo request, as Apple's web app builds it: the fields sit in "info", times
     * are CMTime dictionaries and ranges are {start, duration}.
     */
    fun playbackInfoResponse(messageId: Any?, itemUuid: Any?, state: PlayerState?): Map<String, Any?> {
        val ready = state?.prepared == true
        val duration = state?.durationSeconds ?: 0.0
        val info = linkedMapOf<String, Any?>(
            "item" to linkedMapOf("uuid" to itemUuid),
            "rate" to if (state?.playWhenReady == true) 1.0 else 0.0,
            "readyToPlay" to ready,
            "playbackLikelyToKeepUp" to (ready && state?.buffering == false),
        )
        if (state != null && ready) {
            info["position"] = cmTime(state.positionSeconds)
            info["duration"] = cmTime(duration)
            info["seekableTimeRanges"] = listOf(range(0.0, state.seekableDurationSeconds))
            info["loadedTimeRanges"] = listOf(range(0.0, state.bufferedSeconds))
        }
        info["droppedVideoFrames"] = 0L
        info["totalVideoFrames"] = 0L
        info["decodedFrameCount"] = 0L
        info["playbackState"] = when {
            state == null || !ready || state.buffering || (state.playWhenReady && !state.playing) -> "loading"
            state.playing -> "playing"
            else -> "paused"
        }
        info["interstitialInfo"] = linkedMapOf<String, Any?>()
        return linkedMapOf("info" to info, "kind" to "response", "type" to "playbackInfo", "messageID" to messageId).withoutNulls()
    }

    fun seekResponse(messageId: Any?): Map<String, Any?> =
        linkedMapOf("type" to "seek", "kind" to "response", "messageID" to messageId).withoutNulls()

    fun currentItemChangedNotification(current: Any?, before: Any?, reason: String): Map<String, Any?> =
        linkedMapOf("type" to "notification", "name" to "currentItemChanged", "reason" to reason,
            "itemCurrent" to current?.let { linkedMapOf("uuid" to it) },
            "itemBefore" to before?.let { linkedMapOf("uuid" to it) }).withoutNulls()

    fun itemRemovedNotification(uuid: Any): Map<String, Any?> =
        linkedMapOf("type" to "notification", "name" to "itemRemoved", "item" to linkedMapOf("uuid" to uuid))

    fun playbackInterruptedNotification(): Map<String, Any?> =
        linkedMapOf("type" to "playbackState", "name" to "stopped", "reason" to "interrupted")

    /**
     * The answer to a property request: {key, value}. What this player does not report has no value,
     * as the web app answers null for properties it does not support (plists have no null).
     */
    fun propertyResponse(messageId: Any?, key: Any?, state: PlayerState?): Map<String, Any?> {
        val ready = state?.prepared == true
        val value: Any? = when (key) {
            "hasEnabledAudio" -> true
            "muted" -> false
            "seekableTimeRanges" -> if (ready) listOf(range(0.0, state!!.seekableDurationSeconds)) else null
            "loadedTimeRanges" -> if (ready) listOf(range(0.0, state!!.bufferedSeconds)) else null
            else -> null
        }
        return linkedMapOf("key" to key, "value" to value, "kind" to "response", "type" to "property", "messageID" to messageId)
            .withoutNulls()
    }

    /**
     * Tells the iPhone the item cannot play here, as Apple's receiver does before it ends the item:
     * {type: error, error: {domain, code}, uuid}. The iPhone then stops showing it as playing on CarPlay.
     */
    fun errorNotification(itemUuid: Any?, code: Int): Map<String, Any?> =
        linkedMapOf("type" to "error", "error" to linkedMapOf("domain" to "", "code" to code.toLong()), "uuid" to itemUuid)
            .withoutNulls()

    /** Tells the iPhone at once that the car's player started or paused, e.g. from the steering wheel. */
    fun playbackStateNotification(playing: Boolean, itemUuid: Any?, state: PlayerState? = null): Map<String, Any?> =
        if (playing && state != null) {
            playerPlaybackStateNotification(itemUuid, state)
        } else if (playing) {
            linkedMapOf("type" to "playbackState", "name" to "playing", "item" to linkedMapOf("uuid" to itemUuid)).withoutNulls()
        } else {
            linkedMapOf("type" to "playbackState", "name" to "paused")
        }

    /** Actual player transitions use the same playback info as replies to the sender's queries. */
    fun playerPlaybackStateNotification(itemUuid: Any?, state: PlayerState): Map<String, Any?> {
        val info = playbackInfoResponse(null, itemUuid, state)["info"] as Map<*, *>
        val message = linkedMapOf<String, Any?>("type" to "playbackState", "name" to info["playbackState"])
        if (info["playbackState"] == "playing") {
            message["item"] = linkedMapOf("uuid" to itemUuid)
            message["params"] = info.filterKeys { it != "item" }
        }
        return message.withoutNulls()
    }

    /** CMTime flags preserve indefinite live duration instead of turning it into zero or a finite window. */
    fun cmTime(seconds: Double): Map<String, Any?> {
        val flags = when (seconds) {
            Double.POSITIVE_INFINITY -> 5L
            Double.NEGATIVE_INFINITY -> 9L
            else -> if (seconds.isNaN()) 17L else 1L
        }
        return linkedMapOf("value" to if (seconds.isFinite()) Math.round(seconds * 1000) else 0L,
            "timescale" to if (seconds.isNaN() || seconds == Double.NEGATIVE_INFINITY) 0L else 1000L,
            "flags" to flags, "epoch" to 0L)
    }

    private fun range(start: Double, duration: Double) = linkedMapOf("start" to cmTime(start), "duration" to cmTime(duration))

    /** Plists have no null; a missing key stands for it, as the iPhone reads it. */
    private fun Map<String, Any?>.withoutNulls(): Map<String, Any?> {
        fun strip(value: Any?): Any? = when (value) {
            is Map<*, *> -> value.entries.filter { it.value != null }.associateTo(linkedMapOf()) { it.key.toString() to strip(it.value) }
            is List<*> -> value.filterNotNull().map(::strip)
            else -> value
        }
        @Suppress("UNCHECKED_CAST")
        return strip(this) as Map<String, Any?>
    }

    private fun seconds(time: Map<*, *>): Double? {
        val value = (time["value"] as? Number)?.toDouble() ?: return null
        val timescale = (time["timescale"] as? Number)?.toDouble()?.takeIf { it > 0 } ?: return null
        return value / timescale
    }
}
