package com.shilapi.xcertplay

import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import androidx.annotation.OptIn
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.upstream.DefaultAllocator
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.hls.HlsManifest
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView
import com.shilapi.xcertplay.airplay.VideoInCar
import com.shilapi.xcertplay.host.R
import java.util.Locale
import androidx.media3.ui.R as Media3R
import kotlin.math.roundToInt
import kotlin.math.ceil

/**
 * The car's own player for iOS 27 video in car (see [CarPlayVideo]). Full screen over CarPlay, which
 * stays connected underneath; a tap shows Back to CarPlay, play/pause, 10 s back and forward and the
 * time bar for a few seconds.
 *
 * Media3 ExoPlayer parses media in the app: the head unit's own MP4 parser aborted on progressive
 * Safari video on a DiLink 5.0 Tang. URLs the car cannot load (an app's own scheme, app-served AES-128
 * keys) go to the iPhone (IphoneResolvingDataSource). The HLS encryption is logged, without URLs, so a
 * protected item that cannot play here is easy to tell apart.
 */
@OptIn(UnstableApi::class)
class CarPlayVideoActivity : ComponentActivity() {
    private val main = Handler(Looper.getMainLooper())
    private lateinit var player: ExoPlayer
    private lateinit var controls: View
    private lateinit var playPause: ImageView
    private lateinit var position: TextView
    private lateinit var length: TextView
    private lateinit var timeBar: SeekBar
    private var scrubbing = false
    private var loadedUrl: String? = null
    private var loadedGeneration = -1L
    private var loadedRelayGeneration = -1L
    private var iphoneNetworkVideo = false
    private var iphoneAllocator: DefaultAllocator? = null
    private var playbackReleased = false
    private var prepared = false
    private var encryptionLogged = false
    private val completion = VideoPlaybackCompletion { onPlaybackCompleted() }
    private val hideControls = Runnable {
        controls.visibility = View.GONE
        main.removeCallbacks(tick)
    }
    private val tick = object : Runnable {
        override fun run() {
            updateTime()
            main.postDelayed(this, TICK_MILLIS)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!CarPlayVideo.attachPlayer(this)) {
            finish()
            return
        }
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() = returnToCarPlay()
        })
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        val playerBuilder = ExoPlayer.Builder(this)
        if (CarPlayVideo.streaming && AirPlayPersistence.loadVideoUseIphoneNetwork(this)) {
            val allocator = DefaultAllocator(true, C.DEFAULT_BUFFER_SEGMENT_SIZE)
            iphoneAllocator = allocator
            playerBuilder.setLoadControl(IphoneVideoPlaybackPolicy.loadControl(Runtime.getRuntime().maxMemory(), allocator))
        }
        player = playerBuilder.build()
        player.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_READY && !prepared) {
                    prepared = true
                    CarPlayVideo.note("prepared duration=${player.duration} ms size=${player.videoSize.width}x${player.videoSize.height}")
                }
            }

            override fun onTimelineChanged(timeline: Timeline, reason: Int) = logEncryption()

            override fun onEvents(player: Player, events: Player.Events) {
                if (events.containsAny(Player.EVENT_PLAYBACK_STATE_CHANGED, Player.EVENT_IS_PLAYING_CHANGED,
                        Player.EVENT_PLAY_WHEN_READY_CHANGED, Player.EVENT_PLAYBACK_SUPPRESSION_REASON_CHANGED)) {
                    CarPlayVideo.onPlayerPlaybackStateChanged(this@CarPlayVideoActivity, loadedGeneration)
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                if (playbackReleased) return
                // Logcat keeps the cause messages (URLs masked); the report keeps their types only.
                Log.w(TAG, "player error ${error.errorCodeName}: ${causes(error)}")
                CarPlayVideo.note(VideoDiagnostics.playerError(error), logcat = false)
                CarPlayVideo.onPlayerFailed(error.errorCode)
            }
        })
        player.addListener(completion)
        val view = PlayerView(this).apply {
            useController = false
            setShutterBackgroundColor(Color.BLACK)
            this.player = this@CarPlayVideoActivity.player
        }
        controls = controlBar()
        setContentView(FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            addView(view, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.CENTER))
            addView(controls, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        })
        view.setOnClickListener { showControls() }
        load()
        showControls()
    }

    private fun controlBar(): View {
        val back = IconAlignedTextView(this).apply {
            text = getString(R.string.video_back_to_carplay)
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, BACK_TEXT_SIZE_SP)
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            val iconSize = maxOf(dp(BACK_ICON_SIZE_DP), (textSize * BACK_ICON_TEXT_RATIO).roundToInt())
                .coerceAtMost(dp(BACK_ICON_MAX_SIZE_DP))
            val iconSideInset = (iconSize * BACK_ICON_SIDE_INSET_FRACTION).roundToInt()
            val backIcon = getDrawable(R.drawable.ic_dp_back)?.mutate()?.let { drawable ->
                // Keep the shared arrow at its original scale, but remove its transparent side
                // bearings from text layout. The wrapper also preserves automatic RTL mirroring.
                InsetDrawable(drawable, -iconSideInset, 0, -iconSideInset, 0).apply {
                    isAutoMirrored = true
                    setBounds(0, 0, iconSize - iconSideInset * 2, iconSize)
                }
            }
            setCompoundDrawablesRelative(backIcon, null, null, null)
            compoundDrawablePadding = dp(BACK_ICON_GAP_DP)
            gravity = Gravity.CENTER
            minHeight = dp(BACK_MIN_HEIGHT_DP)
            minWidth = dp(64)
            setPadding(dp(BACK_HORIZONTAL_PADDING_DP), dp(BACK_VERTICAL_PADDING_DP),
                dp(BACK_HORIZONTAL_PADDING_DP), dp(BACK_VERTICAL_PADDING_DP))
            background = GradientDrawable().apply { setColor(0xB3000000.toInt()) }
            setOnClickListener { returnToCarPlay() }
        }
        fun round(icon: Int, label: String, onClick: () -> Unit) = ImageView(this).apply {
            setImageResource(icon)
            setColorFilter(Color.WHITE)
            contentDescription = label
            scaleType = ImageView.ScaleType.FIT_CENTER
            val padding = dp(CarPlayVideoControlsLayout.FULL_ICON_PADDING_DP)
            setPadding(padding, padding, padding, padding)
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0x80000000.toInt()) }
            setOnClickListener { onClick(); showControls() }
        }
        playPause = round(Media3R.drawable.exo_icon_play, "") { CarPlayVideo.setPlaying(!CarPlayVideo.playing) }
        val rewind = round(Media3R.drawable.exo_icon_rewind, getString(Media3R.string.exo_controls_rewind_description)) {
            skip(-CarPlayVideo.SKIP_MILLIS)
        }
        val forward = round(Media3R.drawable.exo_icon_fastforward, getString(Media3R.string.exo_controls_fastforward_description)) {
            skip(CarPlayVideo.SKIP_MILLIS)
        }
        val buttons = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            // Media transport follows playback direction, independently of the surrounding locale.
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            gravity = Gravity.CENTER
            addView(rewind, LinearLayout.LayoutParams(dp(CarPlayVideoControlsLayout.FULL_SKIP_SIZE_DP), dp(CarPlayVideoControlsLayout.FULL_SKIP_SIZE_DP)))
            addView(playPause, LinearLayout.LayoutParams(dp(CarPlayVideoControlsLayout.FULL_PLAY_SIZE_DP), dp(CarPlayVideoControlsLayout.FULL_PLAY_SIZE_DP)))
            addView(forward, LinearLayout.LayoutParams(dp(CarPlayVideoControlsLayout.FULL_SKIP_SIZE_DP), dp(CarPlayVideoControlsLayout.FULL_SKIP_SIZE_DP)))
        }
        fun timeText() = TextView(this).apply {
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            fontFeatureSettings = "tnum"
        }
        position = timeText()
        length = timeText()
        timeBar = SeekBar(this).apply {
            progressTintList = ColorStateList.valueOf(Color.WHITE)
            thumbTintList = ColorStateList.valueOf(Color.WHITE)
            secondaryProgressTintList = ColorStateList.valueOf(0x80FFFFFF.toInt())
            progressBackgroundTintList = ColorStateList.valueOf(0x4DFFFFFF)
            minimumHeight = dp(48)
            setPadding(dp(20), dp(16), dp(20), dp(16))
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar, progress: Int, fromUser: Boolean) {
                    if (fromUser) position.text = time(progress.toLong())
                }

                override fun onStartTrackingTouch(bar: SeekBar) {
                    scrubbing = true
                    main.removeCallbacks(hideControls)
                }

                override fun onStopTrackingTouch(bar: SeekBar) {
                    scrubbing = false
                    if (prepared) player.seekTo(bar.progress.toLong())
                    showControls()
                }
            })
        }
        val timeRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            gravity = Gravity.CENTER_VERTICAL
            addView(position)
            addView(timeBar, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(length)
        }
        val bottom = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(CarPlayVideoControlsLayout.CONTENT_HORIZONTAL_INSET_DP), dp(48),
                dp(CarPlayVideoControlsLayout.CONTENT_HORIZONTAL_INSET_DP), dp(24))
            background = GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP, intArrayOf(0xCC000000.toInt(), 0))
            addView(buttons)
            addView(timeRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { topMargin = dp(16) })
        }
        return object : FrameLayout(this) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                val windowWidth = MeasureSpec.getSize(widthMeasureSpec).coerceAtLeast(1)
                val density = resources.displayMetrics.density
                val sizes = CarPlayVideoControlsLayout.resolve(
                    (windowWidth / density).toInt(), (MeasureSpec.getSize(heightMeasureSpec) / density).toInt())
                val contentInset = dp(CarPlayVideoControlsLayout.CONTENT_HORIZONTAL_INSET_DP)
                (back.layoutParams as LayoutParams).setMargins(contentInset, dp(BACK_TOP_MARGIN_DP), contentInset, 0)
                val available = (windowWidth - contentInset * 2).coerceAtLeast(0)
                val skipSize = dp(sizes.skipDp)
                // Keep translated labels on one line within the shared content edges. Reset first
                // so text can grow back to its preferred size when the window gets wider.
                back.setTextSize(TypedValue.COMPLEX_UNIT_SP, BACK_TEXT_SIZE_SP)
                val labelSpace = (available - back.compoundPaddingLeft - back.compoundPaddingRight).coerceAtLeast(0)
                var labelSizeSp = BACK_TEXT_SIZE_SP
                // Font fallback and glyph hinting do not scale linearly in every locale. Measure
                // each candidate rather than assuming a proportional size will fit.
                while (back.paint.measureText(back.text.toString()) > labelSpace && labelSizeSp > BACK_MIN_TEXT_SIZE_SP) {
                    labelSizeSp = (labelSizeSp - BACK_TEXT_STEP_SP).coerceAtLeast(BACK_MIN_TEXT_SIZE_SP)
                    back.setTextSize(TypedValue.COMPLEX_UNIT_SP, labelSizeSp)
                }
                fun updateBackWidth() {
                    (back.layoutParams as LayoutParams).width = minOf(available,
                        ceil(back.paint.measureText(back.text.toString())).toInt() +
                            back.compoundPaddingLeft + back.compoundPaddingRight)
                }
                updateBackWidth()
                val playSize = minOf(dp(sizes.playDp), (available - skipSize * 2).coerceAtLeast(0))
                val gap = minOf(dp(sizes.gapDp), (available - skipSize * 2 - playSize).coerceAtLeast(0) / 2)
                for (button in listOf(rewind, forward, playPause)) {
                    val size = if (button === playPause) playSize else skipSize
                    (button.layoutParams as LinearLayout.LayoutParams).apply {
                        width = size
                        height = size
                        // Both sides are equal; set resolved margins during measurement so a resize
                        // does not reuse the previous layout-direction resolution.
                        leftMargin = if (button === playPause) gap else 0
                        rightMargin = if (button === playPause) gap else 0
                    }
                    val padding = dp(sizes.iconPaddingDp)
                    button.setPadding(padding, padding, padding, padding)
                }
                super.onMeasure(widthMeasureSpec, heightMeasureSpec)
                // Wrap the actual text/icon height, including fallback fonts and scaled text.
                (back.background as GradientDrawable).cornerRadius = back.measuredHeight / 2f
            }
        }.apply {
            addView(back, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.START)
                .apply { setMargins(dp(CarPlayVideoControlsLayout.CONTENT_HORIZONTAL_INSET_DP), dp(BACK_TOP_MARGIN_DP),
                    dp(CarPlayVideoControlsLayout.CONTENT_HORIZONTAL_INSET_DP), 0) })
            addView(bottom, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM))
            // A tap on the picture while the controls show hides them again.
            setOnClickListener { hideControls.run() }
        }
    }

    private fun showControls() {
        updatePlayPause()
        updateTime()
        controls.visibility = View.VISIBLE
        main.removeCallbacks(tick)
        main.postDelayed(tick, TICK_MILLIS)
        main.removeCallbacks(hideControls)
        if (!scrubbing) main.postDelayed(hideControls, CONTROLS_MILLIS)
    }

    private fun returnToCarPlay() {
        if (isFinishing) return
        // Until the playlist has loaded, the item stays paused like a video; only a known live channel is dropped. As it
        // can still be a live channel, whose app repeats its play command, only the video button opens it again then.
        val isLive = isLiveItem()
        CarPlayVideo.dismissPlayer(if (prepared && !isLive) player.currentPosition.toInt() else null, isLive,
            loading = !prepared && CarPlayVideo.streaming)
        // The player may have been opened from the app task; finish alone can expose the start page.
        OwnScreenStart.start(this, CarPlayScreen.intent(this))
        finish()
    }

    private fun onPlaybackCompleted() {
        if (isFinishing || CarPlayVideo.activity !== this || loadedGeneration != CarPlayVideo.playbackGeneration) return
        CarPlayVideo.onPlaybackCompleted()
        OwnScreenStart.start(this, CarPlayScreen.intent(this))
        finish()
    }

    private fun updatePlayPause() {
        val playing = CarPlayVideo.playing
        playPause.setImageResource(if (playing) Media3R.drawable.exo_icon_pause else Media3R.drawable.exo_icon_play)
        playPause.contentDescription = getString(if (playing) R.string.video_pause else R.string.video_play)
    }

    /** The time bar: position, buffered part and length; no bar while the length is unknown (live). */
    private fun updateTime() {
        val total = player.duration.takeIf { prepared && it != C.TIME_UNSET && it > 0 }
        timeBar.isEnabled = total != null
        timeBar.visibility = if (total != null) View.VISIBLE else View.INVISIBLE
        length.text = total?.let(::time) ?: ""
        if (total == null) {
            position.text = if (prepared) time(player.currentPosition) else ""
            return
        }
        timeBar.max = total.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        timeBar.secondaryProgress = player.bufferedPosition.coerceIn(0, total).toInt()
        if (!scrubbing) {
            timeBar.progress = player.currentPosition.coerceIn(0, total).toInt()
            position.text = time(player.currentPosition)
        }
    }

    private fun time(millis: Long): String {
        val seconds = (millis / 1000).coerceAtLeast(0)
        return if (seconds >= 3600) String.format(Locale.ROOT, "%d:%02d:%02d", seconds / 3600, seconds / 60 % 60, seconds % 60)
        else String.format(Locale.ROOT, "%d:%02d", seconds / 60, seconds % 60)
    }

    fun state(): VideoInCar.PlayerState {
        val duration = player.duration.takeIf { it != C.TIME_UNSET }?.coerceAtLeast(0) ?: 0
        return VideoInCar.PlayerState(
            prepared = prepared,
            playing = player.isPlaying,
            positionSeconds = player.currentPosition / 1000.0,
            durationSeconds = if (isLiveItem()) Double.NaN else duration / 1000.0,
            bufferedSeconds = player.bufferedPosition / 1000.0,
            // At its end Media3 keeps playWhenReady; the item is paused there, not loading.
            playWhenReady = player.playWhenReady && player.playbackState != Player.STATE_ENDED,
            buffering = player.playbackState == Player.STATE_BUFFERING,
            seekableDurationSeconds = duration / 1000.0,
        )
    }

    fun load() {
        if (playbackReleased || isFinishing) return
        val url = CarPlayVideo.url ?: return
        val generation = CarPlayVideo.playbackGeneration
        val relayGeneration = CarPlayVideo.relayItemGeneration
        val useIphoneNetwork = CarPlayVideo.streaming && AirPlayPersistence.loadVideoUseIphoneNetwork(this)
        val scheme = android.net.Uri.parse(url).scheme?.lowercase()
        val needsIphone = useIphoneNetwork || scheme !in setOf("http", "https", "data")
        // The same URL loads again for a new playback generation, and when a player that loads through the
        // iPhone holds an older relay generation.
        if (url == loadedUrl && generation == loadedGeneration &&
            (!needsIphone && !iphoneNetworkVideo || relayGeneration == loadedRelayGeneration)) return
        loadedUrl = url
        loadedGeneration = generation
        loadedRelayGeneration = relayGeneration
        iphoneNetworkVideo = useIphoneNetwork
        completion.reset()
        prepared = false
        encryptionLogged = false
        CarPlayVideo.note(VideoDiagnostics.loadingVideo(url, playbackNetworkSummary()))
        val item = MediaItem.Builder().setUri(url)
            .apply { if (CarPlayVideo.streaming) setMimeType(MimeTypes.APPLICATION_M3U8) }
            .build()
        val http = DefaultHttpDataSource.Factory().setAllowCrossProtocolRedirects(true)
        val factory = IphoneResolvingDataSource.Factory(
            DefaultDataSource.Factory(this, http), useIphoneNetwork, CarPlayVideo::noteRelay,
        ) {
            // Relay off: loads through the iPhone follow the current item, as on 0.2.22. A direct stream is not
            // reloaded when the same URL is queued again, so a captured generation would go stale and fail
            // the stream's app-scheme keys and playlists.
            if (useIphoneNetwork) CarPlayVideo.resolveOnIphone(it, relayGeneration, true) else CarPlayVideo.resolveOnIphone(it)
        }
        val media = DefaultMediaSourceFactory(factory)
        if (useIphoneNetwork) media.setLoadErrorHandlingPolicy(IphoneVideoPlaybackPolicy(CarPlayVideo::noteRelay))
        player.setMediaSource(media.createMediaSource(item),
            (CarPlayVideo.pendingSeekMillis ?: CarPlayVideo.startMillis).toLong())
        CarPlayVideo.pendingSeekMillis = null
        player.prepare()
        applyRate()
    }

    fun onResourcePressure(reason: String) {
        if (playbackReleased || !iphoneNetworkVideo) return
        iphoneAllocator?.trim()
        CarPlayVideo.noteRelay("event=resource_pressure reason=$reason")
    }

    fun applyRate() {
        if (playbackReleased) return
        player.playWhenReady = CarPlayVideo.playing
        if (controls.visibility == View.VISIBLE) updatePlayPause()
    }

    internal fun isLiveItem(): Boolean = completion.keepsLiveSession ||
        (::player.isInitialized && player.isCurrentMediaItemLive)

    internal fun ownsCurrentItem(): Boolean = loadedGeneration == CarPlayVideo.playbackGeneration && loadedUrl == CarPlayVideo.url

    /** Moves the playback position by [deltaMillis], within the video. */
    fun skip(deltaMillis: Int) {
        if (!prepared) return
        val end = player.duration.takeIf { it != C.TIME_UNSET } ?: Long.MAX_VALUE
        player.seekTo((player.currentPosition + deltaMillis).coerceIn(0, end))
    }

    fun applySeek() {
        val target = CarPlayVideo.pendingSeekMillis ?: return
        player.seekTo(target.toLong()) // ExoPlayer seeks to the exact position
        CarPlayVideo.pendingSeekMillis = null
    }

    // Which encryption the HLS stream uses, without URLs (they carry tokens).
    private fun logEncryption() {
        if (encryptionLogged) return
        val manifest = player.currentManifest as? HlsManifest ?: return
        encryptionLogged = true
        val media = manifest.mediaPlaylist
        val keyScheme = media.segments.firstNotNullOfOrNull { it.fullSegmentEncryptionKeyUri }
            ?.let { android.net.Uri.parse(it).scheme ?: "relative" }
        val drm = media.protectionSchemes?.let { init ->
            (0 until init.schemeDataCount).map { init.get(it).uuid }
        }
        val sessionKeys = manifest.multivariantPlaylist.sessionKeyDrmInitData.map { it.schemeType }
        CarPlayVideo.note(VideoDiagnostics.hlsEncryption(keyScheme, media.protectionSchemes?.schemeType, drm,
            sessionKeys, media.segments.size))
    }

    private fun causes(error: Throwable): String = generateSequence(error) { it.cause }.take(4)
        .joinToString(" <- ") { "${it.javaClass.simpleName}(${it.message?.replace(Regex("\\w+://\\S+"), "<url>")})" }

    private fun playbackNetworkSummary(): String {
        val manager = getSystemService(ConnectivityManager::class.java)
        val network = manager?.activeNetwork
        val capabilities = network?.let(manager::getNetworkCapabilities)
        if (network == null || capabilities == null) return "network=none"
        val transports = buildList {
            if (capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) add("wifi")
            if (capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) add("cellular")
            if (capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) add("ethernet")
            if (capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) add("vpn")
        }
        return "network=${transports.ifEmpty { listOf("other") }.joinToString("+")} " +
            "internet=${capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)} " +
            "validated=${capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)}"
    }

    // Finishing pauses this player before the CarPlay screen resumes, which then checks its window again.
    override fun onPause() {
        if (isFinishing && CarPlayVideo.activity === this) CarPlayVideo.onPlayerGone()
        super.onPause()
    }

    internal fun releasePlaybackResources() {
        if (playbackReleased) return
        playbackReleased = true
        main.removeCallbacks(hideControls)
        main.removeCallbacks(tick)
        if (::player.isInitialized) player.release()
        iphoneAllocator?.reset()
        iphoneAllocator = null
    }

    override fun onDestroy() {
        val positionMillis = if (!playbackReleased && ::player.isInitialized && prepared) player.currentPosition.toInt() else null
        releasePlaybackResources()
        CarPlayVideo.detachPlayer(this, positionMillis, isChangingConfigurations, loadedGeneration)
        super.onDestroy()
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).roundToInt()

    private companion object {
        const val TAG = "DiPlay-Video"
        const val CONTROLS_MILLIS = 5_000L
        const val TICK_MILLIS = 500L
        const val BACK_ICON_SIZE_DP = 28
        const val BACK_TEXT_SIZE_SP = 20f
        const val BACK_MIN_TEXT_SIZE_SP = 16f
        const val BACK_TEXT_STEP_SP = 1f
        const val BACK_ICON_MAX_SIZE_DP = 32
        const val BACK_ICON_GAP_DP = 8
        // ic_dp_back has four transparent units on each side of its 24-unit viewport.
        const val BACK_ICON_SIDE_INSET_FRACTION = 4f / 24f
        const val BACK_ICON_TEXT_RATIO = 1f
        const val BACK_HORIZONTAL_PADDING_DP = 24
        const val BACK_VERTICAL_PADDING_DP = 12
        const val BACK_MIN_HEIGHT_DP = 64
        const val BACK_TOP_MARGIN_DP = 24
    }
}
