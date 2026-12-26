package com.shilapi.xcertplay

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.hls.HlsManifest

/** Completion needs explicit end-of-media evidence, never the end of the buffered range. */
@OptIn(UnstableApi::class)
internal class VideoPlaybackCompletion(private val completed: () -> Unit) : Player.Listener {
    private var wasReady = false
    var keepsLiveSession = false
        private set
    private var notified = false
    private val window = Timeline.Window()

    fun reset() {
        wasReady = false
        keepsLiveSession = false
        notified = false
    }

    override fun onPlaybackStateChanged(playbackState: Int) {
        if (playbackState == Player.STATE_READY) wasReady = true
    }

    override fun onEvents(player: Player, events: Player.Events) {
        val timeline = player.currentTimeline
        if (timeline.isEmpty) return
        timeline.getWindow(player.currentMediaItemIndex, window)
        if (window.isPlaceholder) return
        val hls = (player.currentManifest as? HlsManifest)?.mediaPlaylist
        // A playlist that has ENDLIST on its first load is on-demand, as for Media3 and Apple's receiver: the
        // PLAYLIST-TYPE tag is optional. A live playlist that gets its ENDLIST later stays live.
        if (window.isLive || window.isDynamic || hls?.hasEndTag == false) keepsLiveSession = true

        if (notified || keepsLiveSession || !wasReady || player.playbackState != Player.STATE_ENDED ||
            player.playerError != null || player.duration == C.TIME_UNSET || player.duration <= 0) return
        notified = true
        completed()
    }
}
