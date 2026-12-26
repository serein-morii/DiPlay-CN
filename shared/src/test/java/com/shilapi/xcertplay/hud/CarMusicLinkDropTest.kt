package com.shilapi.xcertplay.hud

import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.content.Intent
import android.os.Looper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration

/**
 * The part around [CarMusicLinkGuard]: owner, timers, broadcasts and the reflected calls, against a stand-in
 * for the car's A2DP sink.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], manifest = Config.NONE)
class CarMusicLinkDropTest {
    /** Answers as the stock Android 9 sink does; public, because the drop calls the members by reflection. */
    class Sink : BluetoothProfile {
        val up = mutableListOf<BluetoothDevice>()
        val priorities = mutableMapOf<String, Int>()
        val calls = mutableListOf<String>()
        /** Whether a connected link is listed already. */
        var listed = true
        var bluetoothOn = true

        override fun getConnectedDevices(): List<BluetoothDevice> = if (listed) up.toList() else emptyList()
        override fun getDevicesMatchingConnectionStates(states: IntArray?): List<BluetoothDevice> = connectedDevices
        override fun getConnectionState(device: BluetoothDevice?): Int =
            if (device in up) BluetoothProfile.STATE_CONNECTED else BluetoothProfile.STATE_DISCONNECTED

        fun getPriority(device: BluetoothDevice): Int = if (bluetoothOn) priorities[device.address] ?: -1 else 0
        fun setPriority(device: BluetoothDevice, priority: Int): Boolean {
            calls += "setPriority $priority"
            if (!bluetoothOn || (priority != 0 && priority != 100)) return false
            priorities[device.address] = priority
            return true
        }
        fun connect(device: BluetoothDevice): Boolean {
            calls += "connect"
            return bluetoothOn && priorities[device.address] != 0 && up.add(device)
        }
        fun disconnect(device: BluetoothDevice): Boolean {
            calls += "disconnect"
            return bluetoothOn && up.remove(device)
        }
    }

    private val address = "44:A7:F4:3D:E9:17"
    private val app: Context get() = RuntimeEnvironment.getApplication()
    private val adapter get() = BluetoothAdapter.getDefaultAdapter()
    private val phone get() = adapter.getRemoteDevice(address)
    private val sink = Sink()
    private val controller = Any()
    private val lines = mutableListOf<String>()

    @Before
    fun carWithAPairedIphone() {
        shadowOf(adapter).setEnabled(true)
        shadowOf(adapter).setBondedDevices(setOf(phone))
        offerProfile()
        sink.priorities[address] = 100
        // The drop is one object for the whole process, and each test starts the clock anew.
        for (name in listOf("owner", "address", "proxy", "receiver", "app")) field(name).set(null, null)
        for (name in listOf("proxyRequested", "unavailable", "restorePending", "dropMissedProxy", "capped")) {
            field(name).set(null, false)
        }
        field("lastPromptDrop").set(null, -500L)
        (field("dropTimes").get(null) as MutableCollection<*>).clear()
        (field("waiting").get(null) as MutableCollection<*>).clear()
    }

    /** The shadow forgets the profile once its proxy was closed. */
    private fun offerProfile() = shadowOf(adapter).setProfileProxy(A2DP_SINK, sink)

    private fun field(name: String) = CarMusicLinkDrop::class.java.getDeclaredField(name).apply { isAccessible = true }

    private fun idle(millis: Long = 0) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(millis))

    private fun start(owner: Any = controller, enabled: Boolean = true) {
        CarMusicLinkDrop.start(app, owner, enabled, carBluetoothAudio = false, address = address,
            stillActive = { true }) { lines += it }
        idle()
    }

    private fun stop(owner: Any = controller) {
        CarMusicLinkDrop.stop(app, owner) { lines += it }
        idle()
    }

    private fun report(state: Int) {
        app.sendBroadcast(Intent("android.bluetooth.a2dp-sink.profile.action.CONNECTION_STATE_CHANGED")
            .putExtra(BluetoothDevice.EXTRA_DEVICE, phone).putExtra(BluetoothProfile.EXTRA_STATE, state))
        idle()
    }

    /** As CarPlayHostActivity's exit: off the main thread, with the process ended as soon as it returns. */
    private fun exit() {
        val teardown = Thread { CarMusicLinkDrop.restoreBeforeExit(app, 60_000) }
        teardown.start()
        val deadline = System.nanoTime() + 10_000_000_000L
        while (teardown.isAlive && System.nanoTime() < deadline) {
            idle()
            teardown.join(5)
        }
        assertFalse("the exit must not wait longer than the give-back takes", teardown.isAlive)
    }

    @Test
    fun aSessionHoldsTheSettingBeforeItDropsTheLinkAndGivesBothBackAfterwards() {
        sink.up += phone
        start()
        assertEquals(listOf("setPriority 0", "disconnect"), sink.calls)
        stop()
        idle(19_900)
        assertEquals("a session that comes back within seconds finds the hold in place", 0, sink.priorities[address])
        idle(200)
        assertEquals(listOf("setPriority 0", "disconnect", "setPriority 100", "connect"), sink.calls)
        assertEquals(listOf(phone), sink.up)
    }

    @Test
    fun aLinkThatComesBackIsDroppedAtOnceAndOnlyOnce() {
        // A setting the hold leaves alone, so the drop is what keeps the music going.
        sink.priorities[address] = -1
        start()
        lines.clear()
        sink.up += phone
        report(BluetoothProfile.STATE_CONNECTING)
        report(BluetoothProfile.STATE_CONNECTED)
        assertEquals(listOf("disconnect"), sink.calls)
        idle(60_000)
        assertEquals(listOf("disconnect"), sink.calls)
        assertEquals("one line in the report", 1, lines.size)
    }

    @Test
    fun aLinkListedAMomentAfterItsReportIsStillDropped() {
        sink.priorities[address] = -1
        start()
        sink.listed = false
        sink.up += phone
        report(BluetoothProfile.STATE_CONNECTING)
        report(BluetoothProfile.STATE_CONNECTED)
        assertTrue(sink.calls.isEmpty())
        sink.listed = true
        idle(500)
        assertEquals(listOf("disconnect"), sink.calls)
        assertTrue(sink.up.isEmpty())
    }

    @Test
    fun aReportWithNothingToDropIsFollowedUpOnlyOnce() {
        start()
        lines.clear()
        report(BluetoothProfile.STATE_CONNECTED)
        idle(60_000)
        assertEquals(2, lines.size)
        assertEquals(listOf("setPriority 0"), sink.calls)
    }

    @Test
    fun theSwitchOffLeavesTheCarsBluetoothMusicAlone() {
        sink.up += phone
        start(enabled = false)
        report(BluetoothProfile.STATE_CONNECTED)
        stop()
        idle(60_000)
        assertTrue(sink.calls.isEmpty())
        assertEquals("the car's music profile is not even asked for", false, field("proxyRequested").get(null))
        assertTrue(lines.isEmpty())
    }

    @Test
    fun exitingDiPlayGivesEverythingBackBeforeTheProcessEnds() {
        // The exit closes the controller first, but its process ends long before the delayed restore.
        sink.up += phone
        start()
        stop()
        exit()
        assertEquals(100, sink.priorities[address])
        assertEquals(listOf(phone), sink.up)
        assertEquals("car Bluetooth music setting given back (100); car Bluetooth music reconnect requested", lines.last())
        idle(60_000)
        assertEquals(listOf("setPriority 0", "disconnect", "setPriority 100", "connect"), sink.calls)
    }

    @Test
    fun theExitGivesEverythingBackBehindAControllerThatHasNotClosedYet() {
        // The exit waits at most four seconds for the controller, and a wired one may take longer.
        sink.up += phone
        start()
        exit()
        assertEquals(100, sink.priorities[address])
        assertEquals(listOf(phone), sink.up)
        stop()
        idle(60_000)
        assertEquals(listOf("setPriority 0", "disconnect", "setPriority 100", "connect"), sink.calls)
    }

    @Test
    fun exitingWithoutADropDoesNotWaitForTheMainThread() {
        val teardown = Thread { CarMusicLinkDrop.restoreBeforeExit(app, 60_000) }
        teardown.start()
        teardown.join(10_000) // the main thread is this one, and it handles nothing meanwhile
        assertFalse(teardown.isAlive)
        assertTrue(sink.calls.isEmpty())
    }

    @Test
    fun swipingDiPlayAwayGivesEverythingBackWithinTheCall() {
        // BYD's recents ends the process about 10 ms after the task is removed: nothing may be queued.
        sink.up += phone
        start()
        CarMusicLinkDrop.restoreNow(app)
        assertEquals(100, sink.priorities[address])
        assertEquals(listOf(phone), sink.up)
    }

    @Test
    fun aSettingBluetoothCouldNotTakeBackIsTriedAgainWhenDiPlayIsOpened() {
        start()
        sink.bluetoothOn = false
        shadowOf(adapter).setEnabled(false)
        stop()
        idle(30_000)
        sink.bluetoothOn = true
        shadowOf(adapter).setEnabled(true)
        offerProfile()
        assertEquals(0, sink.priorities[address])
        CarMusicLinkDrop.restoreIfNeeded(app)
        idle(20_100)
        assertEquals(100, sink.priorities[address])
    }

    @Test
    @Config(sdk = [28, 29])
    fun theExemptionsNameTheSinksMembersAsAndroid9And10HaveThem() {
        // A signature that is off by one character exempts nothing, and only a car would show it.
        val sinkClass = Class.forName("android.bluetooth.BluetoothA2dpSink")
        fun descriptor(type: Class<*>): String = when (type) {
            Boolean::class.javaPrimitiveType -> "Z"
            Int::class.javaPrimitiveType -> "I"
            else -> "L${type.name.replace('.', '/')};"
        }
        val members = listOf("connect", "getPriority", "setPriority").map { name ->
            val member = sinkClass.declaredMethods.single { it.name == name }
            descriptor(sinkClass) + "->" + name +
                member.parameterTypes.joinToString("", "(", ")") { descriptor(it) } + descriptor(member.returnType)
        }
        assertEquals(members, CarMusicLinkDrop.HIDDEN_API_EXEMPTIONS.toList())
    }

    private companion object {
        const val A2DP_SINK = 11
    }
}
