package com.shilapi.xcertplay.hud

import android.annotation.SuppressLint
import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.os.Looper
import android.os.SystemClock
import android.util.Base64
import android.util.Log
import com.shilapi.xcertplay.compat.Base64Compat
import com.shilapi.xcertplay.iap2.body.Iap2BodyReader
import com.shilapi.xcertplay.iap2.wire.Iap2Frame
import java.lang.reflect.InvocationTargetException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** Dashboard song; [line] preserves title-only HUD text, [source] selects a note's music icon. */
internal data class ClusterSong(val text: String, val playing: Boolean, val line: String = text, val source: Int? = null)

/**
 * The CarPlay song for the dashboard, from iAP2 NowPlayingUpdate (0x5001): title (1) and artist (12)
 * in MediaItemAttributes, playback status in PlaybackAttributes. Updates carry only what changed;
 * omitted fields retain their previous values, while an explicitly cleared title forgets the item.
 */
internal class ClusterSongState {
    private var title: String? = null
    private var artist: String? = null
    private var playing = false
    private var last: ClusterSong? = null

    /** Updates the cached card; null can mean unchanged or cleared, so consumers compare [current]. */
    fun accept(frame: Iap2Frame): ClusterSong? {
        if (frame.messageId != NOW_PLAYING_UPDATE) return null
        val body = runCatching { Iap2BodyReader.of(frame) }.getOrNull() ?: return null
        runCatching { body.optionalGroup(ITEM) }.getOrNull()?.let { item ->
            val nextTitle = runCatching { item.optionalString(TITLE) }.getOrNull()
            if (nextTitle != null) {
                title = nextTitle
                if (nextTitle.isBlank()) artist = null
            }
            if (nextTitle?.isBlank() != true) {
                runCatching { item.optionalString(ARTIST) }.getOrNull()?.let { artist = it }
            }
        }
        runCatching { body.optionalGroup(PLAYBACK)?.optionalU8(STATUS) }.getOrNull()?.let { status ->
            playing = status == STATUS_PLAYING || status == STATUS_SEEK_FORWARD || status == STATUS_SEEK_BACKWARD
        }
        val next = text(title, artist)?.let { ClusterSong(it, playing, title!!.trim()) }
        if (next == last) return null
        last = next
        return next
    }

    /** The card for the song known so far, if any. */
    fun current(showArtist: Boolean = true): ClusterSong? =
        if (showArtist) last else text(title, null)?.let { last?.copy(text = it) }

    /** The session ended: forget the song. */
    fun clear() {
        title = null
        artist = null
        playing = false
        last = null
    }

    companion object {
        const val NOW_PLAYING_UPDATE = 0x5001
        private const val ITEM = 0
        private const val TITLE = 1
        private const val ARTIST = 12
        private const val PLAYBACK = 1
        private const val STATUS = 0
        private const val STATUS_PLAYING = 1
        private const val STATUS_SEEK_FORWARD = 3
        private const val STATUS_SEEK_BACKWARD = 4

        /** The dashboard takes at most 255 bytes of UTF-16LE. */
        const val MAX_TEXT_BYTES = 255

        /** "Title — Artist", shortened to what the dashboard takes; null without a title. */
        fun text(title: String?, artist: String?): String? {
            val name = title?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            val full = artist?.trim()?.takeIf { it.isNotEmpty() }?.let { "$name — $it" } ?: name
            // At most cap / 2 code units fit. Start two past that so the loop still checks for
            // a split surrogate at the cut, without recopying the prefix for every character.
            var end = minOf(full.length, MAX_TEXT_BYTES / 2 + 2)
            while (full.substring(0, end).toByteArray(Charsets.UTF_16LE).size > MAX_TEXT_BYTES) {
                end--
                if (end > 0 && Character.isLowSurrogate(full[end])) end--
            }
            return full.substring(0, end)
        }
    }
}

/**
 * Optional, needs ADB over network: shows the CarPlay song in the dashboard's music card. Apps cannot
 * write it (BYDAutoInstrumentDevice checks a BYD permission), but autoservice accepts the adb shell
 * user, so DiPlay runs [BydClusterSongTool] from its own APK under the head unit's adb shell, once per
 * write. With the experimental writer on ([BydOutputSettings.clusterSongWorker], off by default) it keeps
 * one [BydClusterSongWorker] running instead. The card appears as BYD's "other" music source; CarPlay's
 * own source value is not drawn on this dashboard.
 */
internal object BydClusterSong {
    private const val TAG = "DiPlay-BYD-Song"
    private const val SOURCE_OTHERS = 11
    private const val STATE_PLAYING = 1
    private const val STATE_PAUSED = 2
    private const val STATE_STOPPED = 3

    private val shell = BydAdbShell(TAG)
    // The experimental writer; used only while [BydOutputSettings.clusterSongWorker] is on.
    private val worker = ClusterSongWorkerClient()
    private val controls = ClusterSongAcknowledgements()
    private const val NOTE_MILLIS = 3_000L
    private const val ON_CHANGE_MILLIS = 5_000L

    // An empty, stopped card: how the song leaves the dashboard between new songs.
    private val EMPTY = ClusterSong(" ", false)

    private val writer = Executors.newSingleThreadScheduledExecutor { Thread(it, "diplay-cluster-song").apply { isDaemon = true } }
    private val state = ClusterSongState() // guards wanted and note too
    @Volatile private var context: Context? = null
    private var wanted: ClusterSong? = null
    private var note: Any? = null // the note on the card now, if any
    private var onChange: Any? = null // the new song's few seconds on the card, while they run
    private var announced: String? = null // the last song shown in the "only when it changes" mode
    private var shown: ClusterSong? = null // writer thread
    private var firstLogged = false // writer thread
    private var workerMode = false // writer thread: the experimental writer owns the card

    @Volatile
    private var sGateOpened = false
    // For the report (#1110): how the gate went, and how the latest dashboard write ended.
    @Volatile private var gateResult = "not tried"
    @Volatile private var lastWrite = "none"
    @Volatile private var lastWriteAtMillis = 0L
    @Volatile private var writesAccepted = 0
    @Volatile private var writesRejected = 0
    @Volatile private var writesUnanswered = 0
    @Volatile private var lastSourceFeature: String? = null
    private const val GATE_PKG = "com.byd.mediacenter"
    private const val GATE_ACT = "com.byd.mediacenter.main.MediaActivity"
    private const val RETURN_DELAY_MS = 1000L

    init {
        writer.scheduleWithFixedDelay({
            runCatching { renew() }.onFailure { Log.w(TAG, "song worker renewal failed", it) }
        }, 5, 5, TimeUnit.SECONDS)
    }

    // Writer thread, every 5 s: renews the experimental writer's lease and retries what the car has not
    // confirmed yet. With that writer off (the default) it only stops a worker that is still running.
    private fun renew() {
        val app = context ?: return
        if (!useWorker(app)) return
        val song = synchronized(state) { wanted } ?: return
        if (!worker.keepAlive()) { shown = null; controls.reset() }
        if (song != shown || controls.needsRefresh(System.nanoTime())) write(app, song)
    }

    // Writer thread. The experimental writer serves Dashboard song only while both switches are on; wheel
    // notes without Dashboard song keep the one-shot writer. A change stops the worker (which empties the
    // card) and lets the other writer write the card again.
    private fun useWorker(app: Context): Boolean {
        val next = songWanted(app) && BydOutputSettings.clusterSongWorker(app)
        if (next != workerMode) {
            if (workerMode) worker.stop()
            controls.reset()
            shown = null
            workerMode = next
            Log.i(TAG, "dashboard writer=${if (next) "worker" else "one-shot"}")
        }
        return next
    }

    fun attach(appContext: Context) {
        context = appContext.applicationContext
    }

    /** NowPlayingUpdate frames; the song is followed even while the setting is off, so it can show at once. */
    fun onFrame(frame: Iap2Frame) {
        val app = context ?: return
        synchronized(state) {
            val previous = state.current(BydOutputSettings.clusterSongArtist(app))
            state.accept(frame)
            val song = state.current(BydOutputSettings.clusterSongArtist(app))
            if (song == previous || !songWanted(app)) return
            if (song == null) {
                stop(app)
                return
            }
            if (!BydOutputSettings.clusterSongOnChange(app)) {
                show(app, song)
                return
            }
            // Only a new song shows, for a few seconds; play and pause alone do not bring it back.
            if (announced != song.text) {
                announced = song.text
                showForChange(app, song)
            } else if (onChange != null) show(app, song)
        }
    }

    private fun showForChange(app: Context, song: ClusterSong) {
        val token = Any()
        synchronized(state) {
            onChange = token
            show(app, song)
        }
        writer.schedule({ endChange(app, token) }, ON_CHANGE_MILLIS, TimeUnit.MILLISECONDS)
    }

    // Writer thread.
    private fun endChange(app: Context, token: Any) {
        synchronized(state) {
            if (onChange !== token) return
            onChange = null
            // Preferences are saved before their callback; an expiry in that gap must also be safe.
            if (!songWanted(app) || !BydOutputSettings.clusterSongOnChange(app)) return
            if (note != null) return
            wanted = EMPTY
        }
        write(app, EMPTY)
    }

    /** The "only when it changes" setting changed; applies at once. */
    fun onChangeSettingChanged() {
        val app = context ?: return
        settingChanged(BydOutputSettings.clusterSong(app))
    }

    /** The setting changed: show the current song now, or stop the card DiPlay set. */
    fun settingChanged(enabled: Boolean) {
        val app = context ?: return
        synchronized(state) {
            onChange = null
            announced = null
            val song = state.current(BydOutputSettings.clusterSongArtist(app)).takeIf { enabled && songWanted(app) }
            when {
                song == null -> stop(app)
                BydOutputSettings.clusterSongOnChange(app) -> {
                    announced = song.text
                    showForChange(app, song)
                }
                else -> show(app, song)
            }
        }
    }

    /**
     * The song card needs both its own switch and the master navigation switch, so turning the
     * master off stops every write to the instrument cluster. Also give up after a failed write:
     * a dashboard that rejects the write once keeps rejecting it, and hammering an unhappy
     * instrument service is how some firmwares fall back to their simple mode.
     */
    private fun songWanted(app: Context): Boolean =
        BydOutputSettings.enabled(app) && BydOutputSettings.clusterSong(app) && !givenUp.get()

    private val givenUp = java.util.concurrent.atomic.AtomicBoolean(false)

    /** The session ended: forget the song and stop the card DiPlay set. */
    fun end() {
        val app = context ?: return
        givenUp.set(false)
        synchronized(state) {
            state.clear()
            stop(app)
        }
    }

    /**
     * A short note in the dashboard's music card (for example the wheel zoom mode) for a few seconds,
     * optionally with another source icon, then the song again or no card, as before. Uses the same adb
     * shell as the song, so it shows only where that works.
     */
    fun note(text: String, source: Int? = null) {
        val app = context ?: return
        val token = Any()
        val card = synchronized(state) {
            note = token
            ClusterSong(text, state.current()?.playing ?: true, source = source).also { wanted = it }
        }
        writer.execute { write(app, card) }
        writer.schedule({ endNote(app, token) }, NOTE_MILLIS, TimeUnit.MILLISECONDS)
    }

    // Writer thread.
    private fun endNote(app: Context, token: Any) {
        val song = synchronized(state) {
            if (note !== token) return
            note = null
            val current = state.current(BydOutputSettings.clusterSongArtist(app)).takeIf { songWanted(app) }
            // In the "only when it changes" mode the card stays empty unless the new song's seconds still run.
            (if (current != null && BydOutputSettings.clusterSongOnChange(app) && onChange == null) EMPTY else current)
                .also { wanted = it }
        }
        if (song == null) clear(app) else write(app, song)
    }
    fun current(): ClusterSong? = synchronized(state) { state.current() }

    private fun show(app: Context, song: ClusterSong) {
        synchronized(state) {
            // Song updates still advance the cache and timer while a short wheel note has priority.
            if (note != null) return
            wanted = song
        }
        writer.execute { write(app, song) }
    }

    private fun stop(app: Context) {
        synchronized(state) {
            onChange = null
            announced = null
            note = null
            wanted = null
        }
        writer.execute { clear(app) }
    }

    private fun write(app: Context, song: ClusterSong) {
        val viaWorker = useWorker(app)
        if (!songWanted(app)) return
        // Only the newest song matters; older queued ones are skipped. The experimental writer also writes
        // the same song again while the car has not confirmed its source or play state.
        if (synchronized(state) { wanted } != song ||
            (song == shown && !(viaWorker && controls.needsRefresh(System.nanoTime())))) return
        // The gate makes BYD's music card appear, but it briefly covers the screen; only open it when
        // the user asked for it (off keeps the write but the card may stay hidden).
        if (BydOutputSettings.clusterSongGate(app)) ensureGateOpen(app)
        val text = Base64.encodeToString(song.text.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
        val playing = when {
            song == EMPTY -> STATE_STOPPED
            song.playing -> STATE_PLAYING
            else -> STATE_PAUSED
        }
        if (viaWorker) {
            writeThroughWorker(app, song, playing, text)
            return
        }
        if (run(app, "${song.source ?: SOURCE_OTHERS} $playing $text")) {
            shown = song
            if (!firstLogged) {
                firstLogged = true
                Log.i(TAG, "song on the dashboard")
            }
        }
    }

    // Writer thread, experimental writer only.
    private fun writeThroughWorker(app: Context, song: ClusterSong, playing: Int, text: String) {
        if (!worker.ensure(app)) {
            lastWrite = "writer not running (${worker.lastFailure ?: "unknown"})"
            return
        }
        if (synchronized(state) { wanted } != song) return
        val command = controls.command(song.source ?: SOURCE_OTHERS, playing, text, System.nanoTime())
        val output = worker.write(command.args)
        lastWriteAtMillis = SystemClock.elapsedRealtime()
        output?.let(ClusterSongWriteResult::sourceFeature)?.let { lastSourceFeature = it }
        val previousSourceConfirmation = controls.sourceConfirmed
        controls.accept(output, command, System.nanoTime())
        if (previousSourceConfirmation != controls.sourceConfirmed) {
            Log.i(TAG, "dashboard sourceConfirmed=${controls.sourceConfirmed}")
        }
        val succeeded = ClusterSongWriteResult.acceptedFields(output, command.fields)
        when {
            output == null -> { writesUnanswered++; lastWrite = "no ADB reply" }
            succeeded -> { writesAccepted++; lastWrite = "accepted" }
            else -> {
                writesRejected++
                lastWrite = "rejected (${ClusterSongWriteResult.summary(output)})"
                givenUp.set(true)
                synchronized(state) { wanted = null }
                useWorker(app)
            }
        }
        if (succeeded) {
            shown = song
            if (!firstLogged) { firstLogged = true; Log.i(TAG, "dashboard write fields=${command.fields} sourceConfirmed=${controls.sourceConfirmed}") }
        } else Log.w(TAG, "dashboard write failed: incomplete or rejected vendor response")
    }

    private fun ensureGateOpen(app: Context) {
        if (sGateOpened) return
        // write() runs on a background single thread (WRITER), so sleeping here is safe;
        // if called on the main thread, skip to avoid an ANR.
        if (Looper.myLooper() == Looper.getMainLooper()) {
            sGateOpened = true
            gateResult = "skipped on the main thread"
            return
        }

        try {
            // After the gate we return the driver to CarPlay, not to the DiPlay launcher or BYD's desktop.
            // getRunningTasks is unreliable here (it reports BYD's desktop as foreground), so pick the
            // CarPlay task from our own tasks by its activity classes (isCarPlayTask).
            val carplayTask = (app.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager)
                ?.appTasks?.firstOrNull { task ->
                    isCarPlayTask(task.taskInfo?.baseActivity?.className, task.taskInfo?.topActivity?.className)
                }
            // 1) Open the gate: launch the local music main UI to activate ECU display mode.
            val gate = Intent().apply {
                setClassName(GATE_PKG, GATE_ACT)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            app.startActivity(gate)
            // 2) Wait for a while so the ECU enters display mode and the property becomes true.
            Thread.sleep(RETURN_DELAY_MS)

            // 3) Return to the CarPlay task if it is running, otherwise fall back to the DiPlay launcher.
            gateResult = if (carplayTask != null) "opened, back to CarPlay" else "opened, back to DiPlay"
            if (carplayTask != null) {
                carplayTask.moveToFront()
            } else {
                val self = app.packageManager.getLaunchIntentForPackage(app.packageName)
                if (self != null) {
                    self.addFlags(
                        Intent.FLAG_ACTIVITY_NEW_TASK
                                or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED
                    )
                    app.startActivity(self)
                }
            }
        } catch (t: Throwable) {
            Log.w(TAG, "gate open failed: $t")
            gateResult = "failed ${t.javaClass.simpleName}"
        }

        // Mark as done regardless of success or failure, so this is only attempted once per app run;
        // on failure, it will be retried the next time the app restarts.
        sGateOpened = true
    }

    /**
     * CarPlay runs in its own task (root com.shilapi.xcertplay.CarPlayHostActivity, affinity .carplay). With "Keep
     * CarPlay in the launcher card" it runs on top of DiPlay's own task instead, as SameTaskCarPlayHostActivity.
     */
    internal fun isCarPlayTask(baseActivity: String?, topActivity: String?): Boolean =
        listOfNotNull(baseActivity, topActivity).any { it.endsWith("CarPlayHostActivity") }

    private fun clear(app: Context) {
        if (useWorker(app)) {
            if (synchronized(state) { wanted } != null) return
            // "stop" empties the card, then the worker exits.
            worker.stop()
            controls.reset()
            shown = null
            return
        }
        if (shown == null || synchronized(state) { wanted } != null) return
        if (run(app, "- $STATE_STOPPED -", clearing = true)) shown = null
    }

    private fun run(app: Context, args: String, clearing: Boolean = false): Boolean {
        val apk = app.applicationInfo.sourceDir
        val output = shell.run(app, "CLASSPATH=$apk app_process /system/bin ${BydClusterSongTool::class.java.name} $args")
        lastWriteAtMillis = SystemClock.elapsedRealtime()
        if (output == null) {
            writesUnanswered++
            lastWrite = "no ADB reply"
            return false
        }
        val succeeded = ClusterSongWriteResult.accepted(output, clearing)
        if (succeeded) writesAccepted++ else writesRejected++
        lastWrite = if (succeeded) "accepted" else "rejected (${ClusterSongWriteResult.summary(output)})"
        if (!succeeded) {
            givenUp.set(true)
            synchronized(state) { wanted = null }
            Log.w(TAG, "dashboard write failed once; stopping song writes for this session: incomplete or rejected vendor response")
        }
        return succeeded
    }

    /** The report's "Dashboard song:" line; never the song itself. */
    fun report(app: Context): String = ClusterSongReport.line(
        clusterSong = BydOutputSettings.clusterSong(app),
        clusterSongGate = BydOutputSettings.clusterSongGate(app),
        clusterSongOnChange = BydOutputSettings.clusterSongOnChange(app),
        gate = gateResult,
        adbAccess = (if (BydOutputSettings.clusterSongWorker(app)) worker.lastAccess else shell.lastAccess)?.name,
        lastWrite = lastWrite,
        lastWriteAgeSeconds = lastWriteAtMillis.takeIf { it > 0 }
            ?.let { (SystemClock.elapsedRealtime() - it).coerceAtLeast(0) / 1000 },
        accepted = writesAccepted,
        rejected = writesRejected,
        unanswered = writesUnanswered,
        clusterSongArtist = BydOutputSettings.clusterSongArtist(app),
        clusterSongWorker = BydOutputSettings.clusterSongWorker(app),
        sourceConfirmed = controls.sourceConfirmed,
        sourceFeature = lastSourceFeature,
    )
}

/**
 * Formats [BydClusterSong.report]; each setting under its [BydOutputSettings] name. The gate, ADB access
 * and writes live in memory only, so the line puts them after "since app start:". With the experimental
 * writer on, the line ends with whether the car confirmed the music source and which source ID the car's
 * SDK gave the worker (or why it gave none).
 */
internal object ClusterSongReport {
    fun line(
        clusterSong: Boolean,
        clusterSongGate: Boolean,
        clusterSongOnChange: Boolean,
        gate: String,
        adbAccess: String?,
        lastWrite: String,
        lastWriteAgeSeconds: Long?,
        accepted: Int,
        rejected: Int,
        unanswered: Int,
        clusterSongArtist: Boolean = true,
        clusterSongWorker: Boolean = false,
        sourceConfirmed: Boolean = false,
        sourceFeature: String? = null,
    ): String =
        "Dashboard song: clusterSong=$clusterSong clusterSongGate=$clusterSongGate " +
            "clusterSongOnChange=$clusterSongOnChange clusterSongArtist=$clusterSongArtist " +
            "clusterSongWorker=$clusterSongWorker; since app start: gate=${if (clusterSongGate) gate else "off"} " +
            "adbAccess=${adbAccess ?: "not tried"} lastWrite=$lastWrite" +
            (lastWriteAgeSeconds?.let { " ${it}s ago" } ?: "") +
            " writes accepted=$accepted rejected=$rejected unanswered=$unanswered" +
            (if (clusterSongWorker) " sourceConfirmed=$sourceConfirmed sourceFeature=${sourceFeature ?: "not tried"}" else "")
}

/** Validate the complete app_process write response, rather than treating an empty response as success. */
internal object ClusterSongWriteResult {
    // The PR reporter observed this result on a DiLink 4 Seal while the music card updated.
    // Accept it only for the instrument writes below; it is not a general shell success code.
    private const val OBSERVED_VENDOR_RESULT = -2147482648

    /**
     * The write names and results of a rejected response, such as "source=0 state=0 text=ERR", for the
     * report. Only names this tool prints and numbers pass: the song text never does.
     */
    fun summary(output: String): String {
        val parts = output.lineSequence().map { it.trim() }.filter { '=' in it }.take(4).map { line ->
            val name = line.substringBefore('=').trim().takeIf { it in WRITE_NAMES } ?: "other"
            val value = line.substringAfter('=').trim()
            "$name=" + (value.toIntOrNull()?.toString() ?: errorClass(value))
        }.toList()
        return if (parts.isEmpty()) "no result lines" else parts.joinToString(" ")
    }

    private val WRITE_NAMES = setOf("source", "state", "text", "write")

    // "ERR java.lang.ClassNotFoundException: …" → "ERR ClassNotFoundException"; no message text.
    private fun errorClass(value: String): String {
        val type = value.removePrefix("ERR").trim().substringBefore(':').substringBefore(' ')
            .substringAfterLast('.').filter { it.isLetterOrDigit() || it == '_' || it == '$' }.take(60)
        return if (type.endsWith("Exception") || type.endsWith("Error")) "ERR $type" else "ERR"
    }

    fun accepted(output: String, clearing: Boolean = false): Boolean {
        val expected = if (clearing) setOf("state") else setOf("source", "state", "text")
        return acceptedFields(output, expected)
    }

    private val SOURCE_FEATURE = Regex("""(?:^|\s)sourceFeature:([0-9A-Za-z_-]{1,48})(?=\s|$)""")

    /** The worker's "sourceFeature:" note: the SDK's source ID, or why there is none. Never song text. */
    fun sourceFeature(output: String): String? = SOURCE_FEATURE.find(output)?.groupValues?.get(1)

    fun acceptedFields(output: String?, expected: Set<String>): Boolean {
        if (output == null) return false
        val received = mutableSetOf<String>()
        for (line in output.lineSequence().map { it.trim() }.filter { '=' in it }) {
            val name = line.substringBefore('=').trim()
            val result = line.substringAfter('=').trim().toIntOrNull() ?: return false
            if (name !in expected || !received.add(name) ||
                (result != 0 && result != OBSERVED_VENDOR_RESULT)) return false
        }
        return received == expected
    }
}

/**
 * Runs under the head unit's adb shell through app_process, not in DiPlay: writes the dashboard's music
 * source, play state and song text to the instrument (device 1007), as BYD's media controller does
 * (source 0x33F00030, state 0x43E0000A, text 0x43FB1008 in UTF-16LE). Arguments: source, state and
 * base64 UTF-8 text, "-" to skip one. Prints "name=result" per write; 0 is success. The default writer:
 * the experimental [BydClusterSongWorker] uses [ClusterSongDeviceWriter] instead.
 */
object BydClusterSongTool {
    private const val DEVICE = 1007
    private const val SOURCE = 0x33F00030
    private const val STATE = 0x43E0000A
    private const val TEXT = 0x43FB1008

    @JvmStatic
    fun main(args: Array<String>) {
        try {
            write(args)
        } catch (error: Throwable) {
            println("write=ERR ${describe(error)}")
        } finally {
            // ActivityThread leaves threads behind; without this the shell command would not return.
            System.exit(0)
        }
    }

    @SuppressLint("PrivateApi")
    private fun write(args: Array<String>) {
        runCatching { android.os.Looper.prepareMainLooper() }
        val thread = Class.forName("android.app.ActivityThread")
        val main = thread.getMethod("systemMain").invoke(null)
        val context = thread.getMethod("getSystemContext").invoke(main)
        val deviceClass = Class.forName("android.hardware.bydauto.instrument.BYDAutoInstrumentDevice")
        // getInstance checks BYDAUTO_INSTRUMENT_COMMON on the caller's side only; autoservice itself
        // accepts the shell user, so build the device the way getInstance does.
        val device = try {
            deviceClass.getMethod("getInstance", Context::class.java).invoke(null, context)
        } catch (_: InvocationTargetException) {
            deviceClass.getDeclaredConstructor(Context::class.java).apply { isAccessible = true }.newInstance(context)
        }
        val setState = deviceClass.getMethod("setMediaState", Int::class.java, Int::class.java, Int::class.java)
        val setInfo = deviceClass.getMethod("setMediaInfo", Int::class.java, Int::class.java, ByteArray::class.java)
        args.getOrNull(0)?.takeIf { it != "-" }?.let { println("source=${setState.invoke(device, DEVICE, SOURCE, it.toInt())}") }
        args.getOrNull(1)?.takeIf { it != "-" }?.let { println("state=${setState.invoke(device, DEVICE, STATE, it.toInt())}") }
        args.getOrNull(2)?.takeIf { it != "-" }?.let { encoded ->
            val text = String(Base64Compat.decode(encoded), Charsets.UTF_8).toByteArray(Charsets.UTF_16LE)
            println("text=${if (text.size > ClusterSongState.MAX_TEXT_BYTES) "ERR too long" else setInfo.invoke(device, DEVICE, TEXT, text)}")
        }
    }

    private fun describe(error: Throwable): String {
        val cause = error.cause ?: error
        return cause.javaClass.name + (cause.message?.let { ": $it" } ?: "")
    }
}

/**
 * The experimental writer's instrument access, inside [BydClusterSongWorker]: the same device, state and
 * text writes as [BydClusterSongTool], but the music-source feature ID comes from the car's SDK field
 * `BYDAutoFeatureIds$Instrument.INSTRUMENT_MUSIC_SOURCE_SET` and is used only if it is 0x43E00030 or
 * 0x38F00030. Each field is written and answered on its own, so a refused source does not stop the text.
 */
@SuppressLint("PrivateApi")
internal class ClusterSongDeviceWriter(
    suppliedDevice: Any? = null,
    private val sourceFeatureClass: () -> Class<*> = { Class.forName("android.hardware.bydauto.BYDAutoFeatureIds\$Instrument") },
) {
    private val sourceFeature = lazy { runCatching { resolveSourceFeature(sourceFeatureClass()) } }
    private val started = System.nanoTime()
    private val device: Any
    private val setState: java.lang.reflect.Method
    private val setInfo: java.lang.reflect.Method
    private val contextMs: Long
    private val deviceMs: Long

    init {
        runCatching { android.os.Looper.prepareMainLooper() }
        val contextReady: Long
        val deviceClass: Class<*>
        if (suppliedDevice != null) {
            device = suppliedDevice
            deviceClass = device.javaClass
            contextReady = started
        } else {
            val thread = Class.forName("android.app.ActivityThread")
            val main = thread.getMethod("systemMain").invoke(null)
            val context = thread.getMethod("getSystemContext").invoke(main)
            contextReady = System.nanoTime()
            deviceClass = Class.forName("android.hardware.bydauto.instrument.BYDAutoInstrumentDevice")
            device = try {
                deviceClass.getMethod("getInstance", Context::class.java).invoke(null, context)
            } catch (_: InvocationTargetException) {
                deviceClass.getDeclaredConstructor(Context::class.java).apply { isAccessible = true }.newInstance(context)
            }
        }
        setState = deviceClass.getMethod("setMediaState", Int::class.java, Int::class.java, Int::class.java)
        setInfo = deviceClass.getMethod("setMediaInfo", Int::class.java, Int::class.java, ByteArray::class.java)
        contextMs = (contextReady - started) / 1_000_000L
        deviceMs = (System.nanoTime() - contextReady) / 1_000_000L
    }

    private var unsupportedSourceFeature: Int? = null

    private fun resolveSourceFeature(featureClass: Class<*>): Int {
        val field = featureClass.getField("INSTRUMENT_MUSIC_SOURCE_SET")
        require(java.lang.reflect.Modifier.isStatic(field.modifiers) && field.type == Int::class.javaPrimitiveType) {
            "INSTRUMENT_MUSIC_SOURCE_SET must be a static int"
        }
        val id = field.getInt(null)
        if (id != 0x43E00030 && id != 0x38F00030) unsupportedSourceFeature = id
        require(id == 0x43E00030 || id == 0x38F00030) { "unsupported INSTRUMENT_MUSIC_SOURCE_SET 0x${id.toUInt().toString(16)}" }
        return id
    }

    /** For the report: the source ID in use, the refused one, or why the SDK gave none; null before any source write. */
    private fun sourceFeatureNote(): String? {
        if (!sourceFeature.isInitialized()) return null
        val resolved = sourceFeature.value
        resolved.getOrNull()?.let { return "0x" + it.toUInt().toString(16) }
        unsupportedSourceFeature?.let { return "unsupported-0x" + it.toUInt().toString(16) }
        return "unavailable-" + (resolved.exceptionOrNull()?.javaClass?.simpleName ?: "unknown")
    }

    fun write(args: Array<String>): String {
        val response = mutableListOf<String>()
        val start = System.nanoTime()
        fun result(name: String, action: () -> Any?) {
            response += "$name=${runCatching { action().toString() }.getOrElse { "ERR ${clusterSongError(it)}" }}"
        }
        args.getOrNull(0)?.takeIf { it != "-" }?.let { result("source") { setState.invoke(device, 1007, sourceFeature.value.getOrThrow(), it.toInt()) } }
        val sourceDone = System.nanoTime()
        args.getOrNull(1)?.takeIf { it != "-" }?.let { result("state") { setState.invoke(device, 1007, 0x43E0000A, it.toInt()) } }
        val stateDone = System.nanoTime()
        args.getOrNull(2)?.takeIf { it != "-" }?.let { encoded ->
            result("text") {
                val text = String(Base64Compat.decode(encoded), Charsets.UTF_8).toByteArray(Charsets.UTF_16LE)
                if (text.size > ClusterSongState.MAX_TEXT_BYTES) "ERR too long" else setInfo.invoke(device, 1007, 0x43FB1008, text)
            }
        }
        val textDone = System.nanoTime()
        response += "timing contextMs:$contextMs deviceMs:$deviceMs sourceMs:${(sourceDone - start) / 1_000_000L} stateMs:${(stateDone - sourceDone) / 1_000_000L} textMs:${(textDone - stateDone) / 1_000_000L}" +
            (sourceFeatureNote()?.let { " sourceFeature:$it" } ?: "")
        return response.joinToString("\n")
    }
}

private fun clusterSongError(error: Throwable): String {
    val cause = error.cause ?: error
    return (cause.javaClass.name + (cause.message?.let { ": $it" } ?: "")).replace('\n', ' ').replace('\r', ' ').take(160)
}


/** 分别确认来源和播放状态；来源失败时歌词仍可更新，30 秒后再试来源。 */
internal class ClusterSongAcknowledgements {
    data class Command(val args: String, val source: Int?, val state: Int?, val fields: Set<String>)
    private var source: Int? = null
    private var state: Int? = null
    val sourceConfirmed: Boolean get() = source != null
    private var retrySourceAt = 0L
    private var retryStateAt = 0L
    fun reset() { source = null; state = null; retrySourceAt = 0L; retryStateAt = 0L }
    fun needsRefresh(now: Long) = (source == null && now >= retrySourceAt) || (state == null && now >= retryStateAt)
    fun command(nextSource: Int, nextState: Int, text: String, now: Long): Command {
        val sourceValue = nextSource.takeIf { source != it && now >= retrySourceAt }
        val stateValue = nextState.takeIf { state != it && now >= retryStateAt }
        return Command("${sourceValue ?: "-"} ${stateValue ?: "-"} $text", sourceValue, stateValue,
            buildSet { add("text"); if (sourceValue != null) add("source"); if (stateValue != null) add("state") })
    }
    fun accept(output: String?, command: Command, now: Long) {
        if (output == null) { reset(); return }
        fun accepted(name: String) = ClusterSongWriteResult.acceptedFields(
            output.lineSequence().filter { it.substringBefore('=') == name }.joinToString("\n"), setOf(name))
        command.source?.let { if (accepted("source")) { source = it; retrySourceAt = 0L }
            else { source = null; retrySourceAt = now + TimeUnit.SECONDS.toNanos(30) } }
        command.state?.let { if (accepted("state")) { state = it; retryStateAt = 0L }
            else { state = null; retryStateAt = now + TimeUnit.SECONDS.toNanos(5) } }
    }
}
