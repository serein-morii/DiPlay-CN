package com.shilapi.xcertplay

import android.content.ComponentName
import android.content.Context
import android.media.browse.MediaBrowser
import android.media.session.MediaController
import android.media.session.MediaSession
import android.os.Build
import android.os.Handler
import android.os.Looper

/**
 * "Bring back the car's Bluetooth music (experimental)" (#1450).
 *
 * With "CarPlay audio over the car's Bluetooth" the iPhone's music plays through the head unit's own Bluetooth
 * player, and DiPlay holds no audio focus. When another car app, such as the radio, takes focus, Android's
 * Bluetooth player gives its focus up and stops playing what the iPhone sends. It asks for focus again only when
 * the car's side tells it to play or prepare (its own app, a media key), never because the iPhone plays on or
 * starts again by itself. So the radio keeps playing while CarPlay shows the song playing, until the driver opens
 * the car's Bluetooth app.
 *
 * [ask] does what that app does: it connects to the player's browser service and calls prepare on its session.
 * From Android 9 on, the player then requests audio focus itself, and one that already holds focus does nothing.
 * Prepare sends no command to the iPhone. Android 7 and 8 players, and head units with a Bluetooth app of their
 * own, ignore it; the report line says how far the request got. Main thread only.
 */
internal class CarBluetoothPlayerFocus(
    private val openBrowser: (component: ComponentName, callbacks: Callbacks) -> Browser,
    private val prepare: (MediaSession.Token) -> Unit,
    private val after: (delayMillis: Long, action: () -> Unit) -> Unit,
    private val sdk: Int = Build.VERSION.SDK_INT,
) {
    /** One connection to the player's browser service: a [MediaBrowser] on a head unit. */
    internal interface Browser {
        fun connect()
        fun disconnect()

        /** The session the service publishes, once connected. */
        fun session(): MediaSession.Token?
    }

    internal interface Callbacks {
        fun connected()
        fun failed(reason: String)
    }

    private var pending: Any? = null

    /** Asks once; a request still waiting for its answer is not doubled. [report] gets one line per request. */
    fun ask(reason: String, report: (String) -> Unit) {
        if (pending != null) return
        val component = component(sdk)
        val attempt = Any()
        val prefix = "$PREFIX reason=$reason service=${component.className.substringAfterLast('.')}"
        var browser: Browser? = null
        fun finish(result: String) {
            if (pending !== attempt) return
            pending = null
            browser?.let { runCatching(it::disconnect) }
            report("$prefix result=$result")
        }
        val callbacks = object : Callbacks {
            override fun connected() {
                if (pending !== attempt) return
                val session = browser?.let { runCatching(it::session).getOrNull() }
                    ?: return finish("connected without a session")
                finish(runCatching { prepare(session) }.fold({ "prepare sent" }, { "prepare failed ${it.javaClass.simpleName}" }))
            }

            override fun failed(reason: String) = finish(reason)
        }
        pending = attempt
        try {
            // Known before connecting: a browser may answer from inside connect().
            val opened = openBrowser(component, callbacks)
            browser = opened
            opened.connect()
        } catch (error: RuntimeException) {
            return finish("connect failed ${error.javaClass.simpleName}")
        }
        after(ANSWER_TIMEOUT_MILLIS) { finish("no answer within ${ANSWER_TIMEOUT_MILLIS / 1_000}s") }
    }

    companion object {
        const val PREFIX = "Car Bluetooth audio: asked the car's Bluetooth player for audio focus"
        const val ANSWER_TIMEOUT_MILLIS = 5_000L
        private const val BLUETOOTH_PACKAGE = "com.android.bluetooth"

        /** Android's own Bluetooth player: its browser service from Android 10, and before. */
        fun component(sdk: Int): ComponentName = ComponentName(
            BLUETOOTH_PACKAGE,
            if (sdk >= Build.VERSION_CODES.Q) "$BLUETOOTH_PACKAGE.avrcpcontroller.BluetoothMediaBrowserService"
            else "$BLUETOOTH_PACKAGE.a2dpsink.mbs.A2dpMediaBrowserService",
        )

        fun android(context: Context): CarBluetoothPlayerFocus {
            val app = context.applicationContext
            val main = Handler(Looper.getMainLooper())
            return CarBluetoothPlayerFocus(
                openBrowser = { component, callbacks ->
                    val browser = MediaBrowser(app, component, object : MediaBrowser.ConnectionCallback() {
                        override fun onConnected() = callbacks.connected()
                        override fun onConnectionFailed() = callbacks.failed("service unavailable")
                        override fun onConnectionSuspended() = callbacks.failed("connection lost")
                    }, null)
                    object : Browser {
                        override fun connect() = browser.connect()
                        override fun disconnect() = browser.disconnect()
                        override fun session(): MediaSession.Token? = browser.sessionToken
                    }
                },
                prepare = { session -> MediaController(app, session).transportControls.prepare() },
                after = { delayMillis, action -> main.postDelayed(action, delayMillis) },
            )
        }
    }
}
