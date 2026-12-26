package com.shilapi.xcertplay.hud

import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.os.PowerManager
import android.os.SystemClock
import java.time.Duration
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSystemClock

/** Issue 918: head units that switch Android Bluetooth off while the car sleeps. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], manifest = Config.NONE)
class BluetoothTurnOnTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val adapter get() = app.getSystemService(BluetoothManager::class.java).adapter
    private val originalShell = BydBluetoothSuspend.runShell
    private val commands = mutableListOf<String>()
    private val lines = mutableListOf<String>()

    /** What the head unit's ADB does with a command; null means there is no ADB. */
    private var adb: (String) -> String? = { null }

    @Before fun setUp() {
        forgetTheRadio()
        app.getSharedPreferences("diplay_bt_suspend", 0).edit().clear().commit()
        BydBluetoothSuspend.runShell = { _, command -> commands += command; adb(command) }
        radio(BluetoothAdapter.STATE_OFF)
    }

    @After fun tearDown() {
        BydBluetoothSuspend.runShell = originalShell
        app.getSharedPreferences("diplay_bt_suspend", 0).edit().clear().commit()
        forgetTheRadio()
    }

    @Test fun theAppTurnsARadioThatIsOffOnWithoutAdb() {
        turnOn()
        assertEquals(BluetoothAdapter.STATE_ON, adapter.state)
        assertTrue(commands.isEmpty())
        assertEquals(listOf("Android Bluetooth was off: turned on (app API)"), lines)
        assertEquals("turned on (app API)", BydBluetoothSuspend.lastTurnOn)
    }

    @Config(sdk = [33])
    @Test fun android13TurnsItOnOverAdb() {
        adb = { radio(BluetoothAdapter.STATE_ON); "" }
        turnOn()
        assertEquals(BluetoothAdapter.STATE_ON, adapter.state)
        assertEquals(listOf("svc bluetooth enable"), commands)
        assertEquals(listOf("Android Bluetooth was off: turned on (ADB)"), lines)
    }

    // The app API would answer false here on a real head unit; the shadow would turn the radio on.
    @Config(sdk = [33])
    @Test fun android13WithoutAdbLeavesItOffAndDoesNotWait() {
        val before = SystemClock.uptimeMillis()
        turnOn()
        assertEquals(BluetoothAdapter.STATE_OFF, adapter.state)
        assertEquals(before, SystemClock.uptimeMillis())
        assertTrue(lines.single(), lines.single().startsWith(
            "Android Bluetooth was off: could not be turned on, app API not available, ADB access "))
    }

    @Test fun aRadioThatDiPlayPausedIsNotTouched() {
        app.getSharedPreferences("diplay_bt_suspend", 0).edit().putBoolean("restore_initially_enabled", true).commit()
        turnOn()
        assertEquals(BluetoothAdapter.STATE_OFF, adapter.state)
        assertTrue(commands.isEmpty())
        assertTrue(lines.isEmpty())
    }

    @Test fun aRadioThatIsOnOrChangingIsNotTouched() {
        for (state in listOf(BluetoothAdapter.STATE_ON, BluetoothAdapter.STATE_TURNING_ON, BluetoothAdapter.STATE_TURNING_OFF)) {
            radio(state)
            turnOn()
            assertEquals(state, adapter.state)
        }
        assertTrue(commands.isEmpty())
        assertTrue(lines.isEmpty())
    }

    @Test fun aRadioTheDriverTurnedOffStaysOffUntilTheHeadUnitHasSlept() {
        radio(BluetoothAdapter.STATE_ON)
        turnOn() // a wireless connection starts with the radio on

        radio(BluetoothAdapter.STATE_OFF) // the driver turns it off during the session
        ShadowSystemClock.advanceBy(Duration.ofHours(1))
        repeat(2) { turnOn() } // the session is lost and DiPlay reconnects
        assertEquals(BluetoothAdapter.STATE_OFF, adapter.state)
        assertTrue(commands.isEmpty())
        assertEquals(List(2) { "Android Bluetooth was off: left off, it was turned off while the head unit was awake" }, lines)

        ShadowSystemClock.simulateDeepSleep(Duration.ofHours(8))
        turnOn()
        assertEquals(BluetoothAdapter.STATE_ON, adapter.state)
    }

    @Test fun aRadioThatDiPlayTurnedOnAndTheDriverTurnedOffStaysOff() {
        turnOn()
        radio(BluetoothAdapter.STATE_OFF)
        turnOn()
        assertEquals(BluetoothAdapter.STATE_OFF, adapter.state)
    }

    // DiPlay asks as it opens, and the wireless connection starts while the radio is still coming on.
    @Test fun aRadioThatIsComingOnIsWaitedForAndRemembered() {
        radio(BluetoothAdapter.STATE_TURNING_ON)
        val before = SystemClock.uptimeMillis()
        var looks = 0
        BydBluetoothSuspend.turnOnIfOff(app, { lines += it }) {
            if (++looks == 50) radio(BluetoothAdapter.STATE_ON)
            true
        }
        assertEquals(4_900L, SystemClock.uptimeMillis() - before)
        assertTrue(lines.isEmpty())

        radio(BluetoothAdapter.STATE_OFF) // the driver turns it off during the session
        turnOn()
        assertEquals(BluetoothAdapter.STATE_OFF, adapter.state)
        assertTrue(commands.isEmpty())
    }

    // A lost connection is retried for as long as the CarPlay screen exists, also when the car is parked.
    @Test fun aHeadUnitThatWakesWithItsScreenOffLeavesTheRadioOff() {
        val power = shadowOf(app.getSystemService(PowerManager::class.java))
        radio(BluetoothAdapter.STATE_ON)
        turnOn()
        radio(BluetoothAdapter.STATE_OFF)
        ShadowSystemClock.simulateDeepSleep(Duration.ofHours(1))
        power.turnScreenOn(false)
        turnOn()
        assertEquals(BluetoothAdapter.STATE_OFF, adapter.state)
        assertEquals(listOf("Android Bluetooth was off: left off, the screen is off"), lines)

        power.turnScreenOn(true) // the driver is back
        turnOn()
        assertEquals(BluetoothAdapter.STATE_ON, adapter.state)
    }

    // Issue 918's unit: on during the drive, switched off by the firmware for the night, process kept.
    @Test fun everyWakeTurnsTheRadioOnAgain() {
        repeat(3) {
            turnOn()
            assertEquals(BluetoothAdapter.STATE_ON, adapter.state)
            radio(BluetoothAdapter.STATE_OFF)
            ShadowSystemClock.simulateDeepSleep(Duration.ofHours(8))
        }
    }

    @Config(sdk = [33])
    @Test fun aHeadUnitThatIgnoresTheCommandEndsTheWait() {
        adb = { "" }
        val before = SystemClock.uptimeMillis()
        turnOn()
        assertEquals(8_000L, SystemClock.uptimeMillis() - before)
        assertEquals(listOf("Android Bluetooth was off: still off when the wait ended (ADB)"), lines)
    }

    @Config(sdk = [33])
    @Test fun aConnectionThatEndsStopsTheWait() {
        adb = { "" }
        val before = SystemClock.uptimeMillis()
        BydBluetoothSuspend.turnOnIfOff(app, { lines += it }) { false }
        assertEquals(before, SystemClock.uptimeMillis())
    }

    private fun turnOn() = BydBluetoothSuspend.turnOnIfOff(app, { lines += it })

    private fun radio(state: Int) = shadowOf(adapter).setState(state)

    /** The object lives as long as the process, so each test starts as a new DiPlay process does. */
    private fun forgetTheRadio() {
        BydBluetoothSuspend::class.java.getDeclaredField("sleptWhenRadioWasOn").apply { isAccessible = true }.set(null, null)
    }
}
