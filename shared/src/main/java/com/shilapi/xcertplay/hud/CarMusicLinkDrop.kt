package com.shilapi.xcertplay.hud

import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import com.shilapi.xcertplay.compat.HiddenApiExemptions
import java.lang.reflect.Method
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** The car's Bluetooth music link (A2DP sink), as far as the drop needs it. */
internal interface CarMusicLink {
    /** Addresses whose music link is up, or null while the profile can't be read. */
    fun connected(): List<String>?
    /** true accepted, false refused, null when the platform has no such call. */
    fun disconnect(address: String): Boolean?
    fun connect(address: String): Boolean?
    /** Whether the device is still paired with the car, or null when that can't be read. */
    fun bonded(address: String): Boolean?
    /** The car's connection setting (priority) for this device's music link, or null when it can't be read. */
    fun priority(address: String): Int?
    /** true accepted, false refused, null when the platform has no such call. */
    fun setPriority(address: String, priority: Int): Boolean?
}

/** The car's own setting DiPlay changed for one device, to be given back. */
internal data class HeldPriority(val address: String, val priority: Int)

/** What DiPlay changed on the car's music link, kept across an app kill until it is given back. */
internal interface CarMusicLinkJournal {
    /** The device whose music link DiPlay dropped. */
    fun dropped(): String?
    fun write(address: String?): Boolean
    /** The car's setting DiPlay turned off. */
    fun held(): HeldPriority?
    fun writeHeld(held: HeldPriority?): Boolean
}

/** What to do and what the report says; no Android calls, so every branch is testable. */
internal class CarMusicLinkGuard(private val journal: CarMusicLinkJournal) {
    /** Whether the last [drop] disconnected this session's link; counts toward the re-drop cap. */
    var dropped = false
        private set

    /**
     * Keeps the car from connecting this session's music link again while CarPlay runs: the stock Android 9
     * sink accepts no link, incoming or its own, from a device whose priority is OFF. The car's setting is
     * noted first and given back by [restore]; only a setting that is plain ON is turned off, because that is
     * the only one an app can give back. Returns the report line, or null when the hold is already in place
     * for this iPhone.
     */
    fun hold(link: CarMusicLink, address: String): String? {
        val note = runCatching { journal.held() }.getOrNull()
        if (note != null && note.address.equals(address, ignoreCase = true)) return holdAgain(link, address)
        // One note at a time, as for the drop: another iPhone's setting is given back first.
        val staleLine = if (note != null) release(link) else null
        // Unlike a dropped link, a setting left off doesn't come back by itself. A refused give-back keeps
        // its note, and a new hold would overwrite the only record of the other iPhone's setting.
        if (staleLine != null && runCatching { journal.held() }.getOrNull() != null) {
            return "$staleLine; car Bluetooth music not held off for this session's iPhone; it is dropped each time it comes back"
        }
        return listOfNotNull(staleLine, holdOwn(link, address)).joinToString("; ").ifEmpty { null }
    }

    private fun holdOwn(link: CarMusicLink, address: String): String? {
        val before = link.priority(address)
            ?: return "car Bluetooth music not held off: the car's setting for it can't be read; it is dropped each time it comes back"
        // Already off in the car (or left off by a session that lost its note): nothing to give back later.
        if (before == PRIORITY_OFF) return "car Bluetooth music already off in the car's setting for this iPhone"
        if (before != PRIORITY_ON) return notGivenBack(before)
        if (!runCatching { journal.writeHeld(HeldPriority(address, before)) }.getOrDefault(false)) {
            return "car Bluetooth music not held off: the restore note could not be saved"
        }
        return when (link.setPriority(address, PRIORITY_OFF)) {
            true -> "car Bluetooth music held off for this session's iPhone until CarPlay ends (car setting was $before)"
            false -> {
                clearHeld()
                "car Bluetooth music hold refused by the head unit; it is dropped each time it comes back"
            }
            null -> {
                clearHeld()
                "car Bluetooth music hold unavailable on this head unit; it is dropped each time it comes back"
            }
        }
    }

    /**
     * A note for this iPhone is already there. A drive usually ends with the head unit switched off in the
     * middle of a session, so the give-back never ran, and a head unit may put its own setting back at its
     * next start (an ECARX KX11 does). Turns the setting off again then; null when it is still off.
     */
    private fun holdAgain(link: CarMusicLink, address: String): String? {
        val now = link.priority(address) ?: return null
        if (now == PRIORITY_OFF) return null
        if (now != PRIORITY_ON) {
            // The car has put a value of its own there since; the old note must not overwrite it later.
            clearHeld()
            return notGivenBack(now)
        }
        // The setting the car has now is the one to give back.
        if (!runCatching { journal.writeHeld(HeldPriority(address, now)) }.getOrDefault(false)) {
            return "car Bluetooth music not held off: the restore note could not be saved"
        }
        return when (link.setPriority(address, PRIORITY_OFF)) {
            true -> "car Bluetooth music held off again for this session's iPhone (the car had set it back to $now)"
            false -> {
                clearHeld()
                "car Bluetooth music hold refused by the head unit; it is dropped each time it comes back"
            }
            null -> {
                clearHeld()
                "car Bluetooth music hold unavailable on this head unit; it is dropped each time it comes back"
            }
        }
    }

    /**
     * BluetoothA2dpSink.setPriority() takes only ON and OFF from an app and answers false to any other value,
     * such as "undefined" (-1) on a head unit that never set one. Such a setting could be turned off but never
     * given back, so it is left alone.
     */
    private fun notGivenBack(priority: Int): String =
        "car Bluetooth music not held off: the car's setting for it ($priority) is one an app can't give back; " +
            "it is dropped each time it comes back"

    /** Gives back the car's setting DiPlay turned off. Returns the report line, or null when nothing is held. */
    private fun release(link: CarMusicLink): String? {
        val note = runCatching { journal.held() }.getOrNull() ?: return null
        // The car has put a value of its own there since the hold (after a new pairing, say): that one stays,
        // as in [holdAgain], and there is nothing left to give back.
        val now = link.priority(note.address)
        if (now != null && now != PRIORITY_OFF && now != note.priority) {
            clearHeld()
            return "car Bluetooth music setting not given back: the car has set its own value since ($now)"
        }
        return when (link.setPriority(note.address, note.priority)) {
            true -> {
                clearHeld()
                "car Bluetooth music setting given back (${note.priority})"
            }
            // Can't happen after a hold went through, unless the platform changed under a kept note.
            null -> {
                clearHeld()
                "car Bluetooth music setting can't be given back on this head unit: setPriority() is not available; " +
                    "it stays off until the car's own Bluetooth settings turn it on again"
            }
            // A refusal for an iPhone the car has forgotten can't turn into a yes later, and its kept note
            // would stand in the way of every other iPhone's hold. Asked only after a refusal: where the car
            // takes the value for a forgotten iPhone, it is still given back.
            false -> if (link.bonded(note.address) == false) {
                clearHeld()
                "car Bluetooth music setting not given back: the iPhone is no longer paired with the car"
            } else {
                "car Bluetooth music setting give-back refused; DiPlay tries again when it opens"
            }
        }
    }

    /** Whether DiPlay holds anything of the car's music link that [restore] has to give back. */
    fun pending(): Boolean = runCatching { journal.dropped() != null || journal.held() != null }.getOrDefault(false)

    /** Drops this session's link if it is up, and returns the report line. */
    fun drop(link: CarMusicLink, address: String): String {
        val up = link.connected() ?: return "car Bluetooth music drop skipped: the car's music profile can't be read"
        if (up.none { it.equals(address, ignoreCase = true) }) {
            return "car Bluetooth music not connected for this session's iPhone; nothing to drop yet"
        }
        // One note at a time: a link still noted for another iPhone is handed back first. If that doesn't go
        // through (refused, or no connect()), this session's drop still goes ahead and replaces the note, so
        // this iPhone isn't left paused behind a hand-back that can't succeed.
        val stale = runCatching { journal.dropped() }.getOrNull()
        // Only the link: another iPhone's setting is given back by [hold], and a full [restore] here would also
        // give back the hold this session has just put in place.
        val staleLine = if (stale != null && !stale.equals(address, ignoreCase = true)) reconnect(link) else null
        return listOfNotNull(staleLine, dropOwn(link, address)).joinToString("; ")
    }

    private fun dropOwn(link: CarMusicLink, address: String): String {
        // commit() first: an app kill after the call must leave the note that brings the link back.
        if (!runCatching { journal.write(address) }.getOrDefault(false)) {
            return "car Bluetooth music drop skipped: the restore note could not be saved"
        }
        return when (link.disconnect(address)) {
            true -> {
                dropped = true
                "car Bluetooth music dropped for this session's iPhone until CarPlay ends"
            }
            false -> {
                clear()
                "car Bluetooth music drop refused by the head unit; CarPlay music may pause"
            }
            null -> {
                clear()
                "car Bluetooth music drop unavailable on this head unit; CarPlay music may pause"
            }
        }
    }

    /**
     * Gives back the car's setting, then brings back only a link DiPlay dropped: with the setting still off
     * the car would refuse the link. Returns the report line, or null when nothing was changed.
     */
    fun restore(link: CarMusicLink): String? =
        listOfNotNull(release(link), reconnect(link)).joinToString("; ").ifEmpty { null }

    private fun reconnect(link: CarMusicLink): String? {
        val address = runCatching { journal.dropped() }.getOrNull() ?: return null
        when (link.bonded(address)) {
            false -> {
                clear()
                return "car Bluetooth music not restored: the iPhone is no longer paired with the car"
            }
            null -> return "car Bluetooth music restore postponed: Bluetooth can't be read; DiPlay retries when it opens"
            true -> Unit
        }
        val up = link.connected()
            ?: return "car Bluetooth music restore postponed: the car's music profile can't be read; DiPlay retries when it opens"
        if (up.any { it.equals(address, ignoreCase = true) }) {
            clear()
            return "car Bluetooth music back: the link is up again"
        }
        return when (link.connect(address)) {
            true -> {
                clear()
                "car Bluetooth music reconnect requested"
            }
            // No connect() to call, even with the hidden API exemption: a retry can't help.
            null -> {
                clear()
                "car Bluetooth music can't be reconnected on this head unit: connect() is not available"
            }
            // A refused request may succeed later, so it keeps the note for a retry.
            false -> "car Bluetooth music reconnect refused; DiPlay tries again when it opens"
        }
    }

    private fun clear() {
        runCatching { journal.write(null) }
    }

    private fun clearHeld() {
        runCatching { journal.writeHeld(null) }
    }

    companion object {
        /** BluetoothProfile.PRIORITY_OFF, hidden from the public SDK. */
        const val PRIORITY_OFF = 0
        /** BluetoothProfile.PRIORITY_ON, hidden from the public SDK. */
        const val PRIORITY_ON = 100

        /** Why this session leaves the car's music link alone, or null to drop it. */
        fun skipReason(enabled: Boolean, carBluetoothAudio: Boolean, address: String?): String? = when {
            !enabled -> "off in Settings"
            carBluetoothAudio -> "car Bluetooth music left on: CarPlay audio plays over the car's Bluetooth"
            address == null -> "car Bluetooth music left on: no iPhone known for this session"
            else -> null
        }

        /** Whether a state change of [device] means the car's music link to [phone] is (coming) up. */
        fun linkUp(state: Int, device: String?, phone: String?): Boolean =
            phone != null && device.equals(phone, ignoreCase = true) &&
                (state == BluetoothProfile.STATE_CONNECTED || state == BluetoothProfile.STATE_CONNECTING)
    }
}

/**
 * Optional: while a CarPlay session runs, drop the car's own Bluetooth music link (A2DP sink) to this
 * session's iPhone, and again each time the car brings it back.
 *
 * In the stock Android 9 sink, an A2DP stream that starts while the sink holds no audio focus gets an
 * AVRCP pause straight away, so the iPhone pauses CarPlay music (#877, #1343). Only the music link goes;
 * calls (HFP) and the pairing stay. The car's connection setting (priority) for that link is also turned
 * off for the session when it is plain ON (the value an app can give back), so the car can't bring the link
 * back in the middle of the music; a link that comes back anyway is dropped again. Some seconds after the
 * session ends, unless a new session took over, the setting is given back and only a link DiPlay dropped is
 * connected again, if the iPhone is still paired.
 * Exiting DiPlay and swiping it away end the process sooner than that, so they give everything back at once.
 * A note saved before each change gives everything back after an app kill.
 * The calls are hidden platform methods; a head unit that refuses them is reported, not retried. Android 9
 * and 10 hide connect(), getPriority() and setPriority() of the sink from apps (only disconnect() is on the
 * light greylist), so they are exempted by name when the plain lookup fails.
 */
object CarMusicLinkDrop {
    private const val TAG = "DiPlay-CarMusicLink"
    private const val PREFS = "diplay_car_music_link"
    private const val KEY_DROPPED = "dropped_address"
    /** BluetoothProfile.A2DP_SINK, hidden from the public SDK. */
    private const val PROFILE_A2DP_SINK = 11
    /** BluetoothA2dpSink.ACTION_CONNECTION_STATE_CHANGED, hidden from the public SDK. */
    private const val ACTION_STATE = "android.bluetooth.a2dp-sink.profile.action.CONNECTION_STATE_CHANGED"
    private const val KEY_HELD_ADDRESS = "held_address"
    private const val KEY_HELD_PRIORITY = "held_priority"
    /**
     * The car may report the link several times in a row; one try per burst. The first report that the link
     * is connected is acted on at once instead: the sink can pause the iPhone about 165 ms after the link is up.
     */
    private const val DEBOUNCE_MILLIS = 500L
    /** The sink's hidden members this drop calls, by exact signature; disconnect() needs none. */
    internal val HIDDEN_API_EXEMPTIONS = arrayOf(
        "Landroid/bluetooth/BluetoothA2dpSink;->connect(Landroid/bluetooth/BluetoothDevice;)Z",
        "Landroid/bluetooth/BluetoothA2dpSink;->getPriority(Landroid/bluetooth/BluetoothDevice;)I",
        "Landroid/bluetooth/BluetoothA2dpSink;->setPriority(Landroid/bluetooth/BluetoothDevice;I)Z",
    )
    /**
     * A wireless session that reconnects comes back within seconds; restoring at once would hand the next
     * session a link that pauses its music before it can be dropped again.
     */
    private const val RESTORE_DELAY_MILLIS = 20_000L
    /** A profile proxy that never answers must not hold the queue. */
    private const val PROXY_TIMEOUT_MILLIS = 5_000L
    /** Exiting DiPlay waits at most this long; a give-back that takes longer is left to the next app open. */
    private const val EXIT_RESTORE_TIMEOUT_MILLIS = 2_000L
    /** At most this many drops in [DROP_WINDOW_MILLIS]; then the session leaves the link alone. */
    private const val MAX_DROPS_PER_WINDOW = 5
    private const val DROP_WINDOW_MILLIS = 60_000L

    private val main by lazy { Handler(Looper.getMainLooper()) }

    // Main thread only; [restoreBeforeExit] reads the owner from its own thread.
    @Volatile private var owner: Any? = null
    private var address: String? = null
    private var log: (String) -> Unit = {}
    private var proxy: BluetoothProfile? = null
    private var proxyRequested = false
    private val waiting = mutableListOf<(BluetoothProfile?) -> Unit>()
    private var receiver: BroadcastReceiver? = null
    private var unavailable = false // the platform has no disconnect(); not asked again in this process
    private var app: Context? = null
    private var restoreLog: (String) -> Unit = {}
    private var restorePending = false
    private var dropMissedProxy = false
    private var capped = false
    // elapsedRealtime() is never negative, so the first report is always acted on at once (no overflow).
    private var lastPromptDrop = -DEBOUNCE_MILLIS
    private val dropTimes = ArrayDeque<Long>()
    private val drop = Runnable { withProxy { dropWith(it) } }
    // Tried again once: the sink may report the link connected a moment before it lists it.
    private val promptDrop = Runnable { withProxy { if (dropWith(it)) scheduleDrop() } }
    private val restoreLater = Runnable { restore(restoreLog) }
    // The request stays outstanding: a late proxy is kept for the next call instead of asking twice.
    private val proxyTimeout = Runnable { if (proxy == null && waiting.isNotEmpty()) flush(null) }

    /**
     * Drops the link for [owner]'s session if [enabled]. [address] is this session's iPhone: the device the
     * wireless iAP2 link was opened to, or the iPhone chosen in DiPlay for a wired session.
     */
    fun start(
        context: Context,
        owner: Any,
        enabled: Boolean,
        carBluetoothAudio: Boolean,
        address: String?,
        stillActive: () -> Boolean,
        log: (String) -> Unit,
    ) {
        val appContext = context.applicationContext
        main.post {
            app = appContext
            // A late start behind its own stop must not leave a drop that nothing ends.
            if (!stillActive()) return@post
            val skip = CarMusicLinkGuard.skipReason(enabled, carBluetoothAudio, address)
                ?: if (unavailable) "car Bluetooth music drop unavailable on this head unit; CarPlay music may pause" else null
            if (skip != null) {
                if (enabled) log(skip)
                // This session leaves the link alone: end any earlier drop, also one of a replaced controller,
                // and hand back a link a killed session left dropped.
                if (this.owner != null) end(log) else scheduleRestore(log)
                return@post
            }
            main.removeCallbacks(restoreLater)
            restorePending = false
            if (this.owner === owner && this.address.equals(address, ignoreCase = true)) {
                // A new session of the same controller starts with a fresh re-drop budget.
                if (capped) {
                    resetCap()
                    register(appContext)
                }
                scheduleDrop()
                return@post
            }
            // A replacement controller takes over; the saved note stays, so its restore still runs at the end.
            unregister()
            resetCap()
            this.owner = owner
            this.address = address
            this.log = log
            register(appContext)
            withProxy { if (this.owner === owner) dropWith(it) }
        }
    }

    /** Ends [owner]'s drop and later connects the link again if DiPlay dropped it; an older owner can't end a newer one. */
    fun stop(context: Context, owner: Any, log: (String) -> Unit) {
        val appContext = context.applicationContext
        main.post {
            if (this.owner !== owner) return@post
            app = appContext
            end(log)
        }
    }

    /**
     * Gives back what a session left changed: it ended without a clean close (app kill, crash), or its restore
     * was refused, as with the car's Bluetooth off. Asked each time DiPlay's own screen is opened.
     */
    fun restoreIfNeeded(context: Context) {
        val appContext = context.applicationContext
        main.post {
            app = appContext
            // A restore already queued by a session end keeps its timer and its report logger.
            if (owner != null || restorePending) return@post
            scheduleRestore { Log.i(TAG, it) }
        }
    }

    /**
     * Gives everything back at once, whoever owns the drop, when DiPlay's process may not live until the
     * delayed restore: the car would refuse its own Bluetooth music until DiPlay opens again. While the
     * session's proxy is open, the calls are made before this returns. [done] runs once the restore was tried.
     * Main thread only.
     */
    fun restoreNow(context: Context, done: () -> Unit = {}) {
        app = context.applicationContext
        if (owner != null) end(log)
        val report: (String) -> Unit = if (restorePending) restoreLog else { line -> Log.i(TAG, line) }
        main.removeCallbacks(restoreLater)
        restore(report, done)
    }

    /**
     * [restoreNow] before DiPlay ends its own process: waits until it was tried, at most [timeoutMillis].
     * Never call it on the main thread, which makes the calls.
     */
    fun restoreBeforeExit(context: Context, timeoutMillis: Long = EXIT_RESTORE_TIMEOUT_MILLIS) {
        val appContext = context.applicationContext
        // Nothing to wait for without a drop. Notes are written only while it has an owner, so the owner is
        // read first.
        if (owner == null && !CarMusicLinkGuard(journal(appContext)).pending()) return
        val tried = CountDownLatch(1)
        main.post { restoreNow(appContext) { tried.countDown() } }
        if (!runCatching { tried.await(timeoutMillis, TimeUnit.MILLISECONDS) }.getOrDefault(false)) {
            Log.w(TAG, "car Bluetooth music not given back before the exit; DiPlay tries again when it opens")
        }
    }

    private fun resetCap() {
        capped = false
        dropTimes.clear()
    }

    private fun end(log: (String) -> Unit) {
        owner = null
        address = null
        this.log = {}
        unregister()
        resetCap()
        main.removeCallbacks(restoreLater)
        restorePending = false
        scheduleRestore(log)
    }

    private fun scheduleRestore(log: (String) -> Unit) {
        val appContext = app ?: return
        if (restorePending) return
        if (!CarMusicLinkGuard(journal(appContext)).pending()) {
            closeProxyIfIdle() // nothing to hand back: release the session's proxy now
            return
        }
        main.removeCallbacks(restoreLater)
        restorePending = true
        restoreLog = log
        main.postDelayed(restoreLater, RESTORE_DELAY_MILLIS)
    }

    private fun restore(log: (String) -> Unit, done: () -> Unit = {}) {
        restorePending = false
        restoreLog = {} // drops the ended controller held by its logger
        val appContext = app ?: return done()
        if (owner != null) return done() // a new session took the link over meanwhile
        if (!CarMusicLinkGuard(journal(appContext)).pending()) {
            closeProxyIfIdle()
            return done()
        }
        withProxy { open ->
            if (owner == null) CarMusicLinkGuard(journal(appContext)).restore(ProxyLink(open))?.let(log)
            closeProxyIfIdle()
            done()
        }
    }

    /** Returns whether the link was read but not dropped, so that a second try may still find it. */
    private fun dropWith(open: BluetoothProfile?): Boolean {
        val appContext = app ?: return false
        val phone = address ?: return false
        if (owner == null || unavailable || capped) return false
        // A null proxy reads as an unreadable profile, so the report says why nothing was dropped;
        // a proxy that arrives later drops then.
        dropMissedProxy = open == null
        val link = ProxyLink(open)
        val guard = CarMusicLinkGuard(journal(appContext))
        // The hold first: from then on the car can't raise the link again while it is being dropped.
        val holdLine = if (open != null) guard.hold(link, phone) else null
        val line = guard.drop(link, phone)
        if (link.missingDisconnect) unavailable = true
        log(listOfNotNull(holdLine, line).joinToString("; "))
        if (guard.dropped) countDrop()
        return open != null && !guard.dropped && !unavailable
    }

    /** A car that keeps raising the link would flap Bluetooth next to HFP for a whole drive. */
    private fun countDrop() {
        val now = SystemClock.elapsedRealtime()
        dropTimes.addLast(now)
        while (dropTimes.isNotEmpty() && now - dropTimes.first() > DROP_WINDOW_MILLIS) dropTimes.removeFirst()
        if (dropTimes.size >= MAX_DROPS_PER_WINDOW) {
            capped = true
            unregister()
            log("car Bluetooth music keeps coming back (${dropTimes.size} drops in a minute); " +
                "DiPlay stops dropping it for this session")
        }
    }

    private fun scheduleDrop() {
        main.removeCallbacks(drop)
        main.postDelayed(drop, DEBOUNCE_MILLIS)
    }

    /**
     * The link is connected: drop it now. A CONNECTING report just before has nothing to drop yet (only a
     * connected link is listed), so it must not take this turn. Repeated CONNECTED reports in one burst get
     * one more try after it, and so does a report that found nothing to drop.
     */
    private fun dropNow() {
        val now = SystemClock.elapsedRealtime()
        if (now - lastPromptDrop < DEBOUNCE_MILLIS) return scheduleDrop()
        lastPromptDrop = now
        main.removeCallbacks(drop)
        main.post(promptDrop)
    }

    private fun register(appContext: Context) {
        val stateReceiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                val device = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
                }
                val state = intent.getIntExtra(BluetoothProfile.EXTRA_STATE, -1)
                if (owner != null && CarMusicLinkGuard.linkUp(state, device?.address, address)) {
                    if (state == BluetoothProfile.STATE_CONNECTED) dropNow() else scheduleDrop()
                }
            }
        }
        // Exported: the Bluetooth service sends this system broadcast.
        val registered = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                appContext.registerReceiver(stateReceiver, IntentFilter(ACTION_STATE), Context.RECEIVER_EXPORTED)
            } else {
                appContext.registerReceiver(stateReceiver, IntentFilter(ACTION_STATE))
            }
        }.isSuccess
        if (registered) receiver = stateReceiver
        else log("car Bluetooth music: can't watch the link; it is dropped once per session start only")
    }

    private fun unregister() {
        main.removeCallbacks(drop)
        main.removeCallbacks(promptDrop)
        receiver?.let { registered -> runCatching { app?.unregisterReceiver(registered) } }
        receiver = null
    }

    /**
     * Runs [block] on the main thread once the profile proxy is there, or with null if it can't be had in
     * time. A proxy lost to a Bluetooth service restart is asked for again here.
     */
    private fun withProxy(block: (BluetoothProfile?) -> Unit) {
        proxy?.let { return block(it) }
        val appContext = app ?: return block(null)
        waiting += block
        main.removeCallbacks(proxyTimeout)
        main.postDelayed(proxyTimeout, PROXY_TIMEOUT_MILLIS)
        if (proxyRequested) return
        proxyRequested = true
        val adapter = BluetoothAdapter.getDefaultAdapter()
        val listener = object : BluetoothProfile.ServiceListener {
            override fun onServiceConnected(profile: Int, connectedProxy: BluetoothProfile) {
                main.post {
                    main.removeCallbacks(proxyTimeout)
                    val held = proxy
                    if (held != null && held !== connectedProxy) {
                        runCatching { adapter?.closeProfileProxy(PROFILE_A2DP_SINK, connectedProxy) }
                        return@post
                    }
                    proxy = connectedProxy
                    flush(connectedProxy)
                    if (owner != null && dropMissedProxy) scheduleDrop()
                    closeProxyIfIdle()
                }
            }

            override fun onServiceDisconnected(profile: Int) {
                main.post {
                    proxy = null
                    proxyRequested = false
                }
            }
        }
        val asked = adapter != null && try {
            adapter.getProfileProxy(appContext, listener, PROFILE_A2DP_SINK)
        } catch (error: Exception) {
            Log.w(TAG, "car Bluetooth music profile not reachable", error)
            false
        }
        if (!asked) {
            main.removeCallbacks(proxyTimeout)
            proxyRequested = false
            flush(null)
        }
    }

    private fun flush(open: BluetoothProfile?) {
        val blocks = waiting.toList()
        waiting.clear()
        blocks.forEach { it(open) }
    }

    private fun closeProxyIfIdle() {
        if (owner != null || waiting.isNotEmpty()) return
        // A request still on its way stays outstanding: its proxy is closed here when it arrives.
        val open = proxy ?: return
        runCatching { BluetoothAdapter.getDefaultAdapter()?.closeProfileProxy(PROFILE_A2DP_SINK, open) }
        proxy = null
        proxyRequested = false
    }

    private fun journal(appContext: Context): CarMusicLinkJournal {
        val prefs = appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return object : CarMusicLinkJournal {
            override fun dropped(): String? = prefs.getString(KEY_DROPPED, null)
            override fun write(address: String?): Boolean = prefs.edit().putString(KEY_DROPPED, address).commit()
            override fun held(): HeldPriority? {
                val address = prefs.getString(KEY_HELD_ADDRESS, null) ?: return null
                if (!prefs.contains(KEY_HELD_PRIORITY)) return null
                return HeldPriority(address, prefs.getInt(KEY_HELD_PRIORITY, 0))
            }
            override fun writeHeld(held: HeldPriority?): Boolean = prefs.edit().apply {
                if (held == null) remove(KEY_HELD_ADDRESS).remove(KEY_HELD_PRIORITY)
                else putString(KEY_HELD_ADDRESS, held.address).putInt(KEY_HELD_PRIORITY, held.priority)
            }.commit()
        }
    }

    /** The hidden A2DP-sink calls, by reflection. */
    private class ProxyLink(private val proxy: BluetoothProfile?) : CarMusicLink {
        /** The platform lacks disconnect(); set by [call]. A missing connect() only stops the restore. */
        var missingDisconnect = false
            private set

        private val adapter get() = BluetoothAdapter.getDefaultAdapter()

        override fun connected(): List<String>? {
            val open = proxy ?: return null
            return runCatching { open.connectedDevices.orEmpty().map { it.address } }.getOrNull()
        }

        override fun disconnect(address: String): Boolean? = call("disconnect", address)
        override fun connect(address: String): Boolean? = call("connect", address)

        override fun priority(address: String): Int? {
            val open = proxy ?: return null
            return try {
                val device = adapter?.getRemoteDevice(address) ?: return null
                sinkMethod(open, "getPriority", BluetoothDevice::class.java).invoke(open, device) as? Int
            } catch (error: Exception) {
                Log.w(TAG, "car Bluetooth music: getPriority() unavailable", error)
                null
            }
        }

        override fun setPriority(address: String, priority: Int): Boolean? {
            val open = proxy ?: return false
            return try {
                val device = adapter?.getRemoteDevice(address) ?: return false
                sinkMethod(open, "setPriority", BluetoothDevice::class.java, Int::class.javaPrimitiveType!!)
                    .invoke(open, device, priority) as? Boolean ?: false
            } catch (error: NoSuchMethodException) {
                Log.w(TAG, "car Bluetooth music: no setPriority() here", error)
                null
            } catch (error: Exception) {
                Log.w(TAG, "car Bluetooth music: setPriority() refused", error)
                false
            }
        }

        // With Bluetooth off the bonded list is empty, which would read as "no longer paired".
        override fun bonded(address: String): Boolean? = runCatching {
            adapter?.takeIf { it.isEnabled }?.bondedDevices?.any { it.address.equals(address, ignoreCase = true) }
        }.getOrNull()

        private fun call(name: String, address: String): Boolean? {
            val open = proxy ?: return false
            return try {
                val device = adapter?.getRemoteDevice(address) ?: return false
                sinkMethod(open, name, BluetoothDevice::class.java).invoke(open, device) as? Boolean ?: false
            } catch (error: NoSuchMethodException) {
                if (name == "disconnect") missingDisconnect = true
                Log.w(TAG, "car Bluetooth music: no $name() here", error)
                null
            } catch (error: Exception) {
                // A refused call (permission, Bluetooth service restart) is reported, not retried here.
                Log.w(TAG, "car Bluetooth music: $name() refused", error)
                false
            }
        }

        /**
         * The plain lookup first; on Android 9 and 10 a hidden member reads as missing, so the sink's own
         * members are exempted by name and looked up once more.
         */
        private fun sinkMethod(open: BluetoothProfile, name: String, vararg types: Class<*>): Method = try {
            open.javaClass.getMethod(name, *types)
        } catch (missing: NoSuchMethodException) {
            if (!HiddenApiExemptions.add(HIDDEN_API_EXEMPTIONS)) throw missing
            open.javaClass.getMethod(name, *types)
        }
    }
}
