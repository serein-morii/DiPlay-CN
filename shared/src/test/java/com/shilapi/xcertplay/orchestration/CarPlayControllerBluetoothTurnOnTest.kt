package com.shilapi.xcertplay.orchestration

import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.ContextWrapper
import android.os.Looper
import android.os.SystemClock
import com.shilapi.xcertplay.airplay.*
import com.shilapi.xcertplay.hud.BydBluetoothSuspend
import com.shilapi.xcertplay.mfi.MfiAuthenticator
import com.shilapi.xcertplay.mfi.MfiCertificateType
import com.shilapi.xcertplay.network.WirelessStartupFailure
import com.shilapi.xcertplay.transport.BluetoothRadioCheck
import com.shilapi.xcertplay.transport.Iap2IdentificationConfig
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers

/** Issue 918: what a wireless start does with an Android Bluetooth that is off, with and without the setting. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], manifest = Config.NONE)
class CarPlayControllerBluetoothTurnOnTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val preferences get() = app.getSharedPreferences("xcertplay_airplay", 0)
    private val adapter get() = app.getSystemService(BluetoothManager::class.java).adapter
    private val originalShell = BydBluetoothSuspend.runShell
    private val commands = CopyOnWriteArrayList<String>()
    private val logs = CopyOnWriteArrayList<String>()
    private val failures = CopyOnWriteArrayList<CarPlayStatus.Failed>()
    private lateinit var controller: CarPlayController

    @Before fun setUp() {
        ReflectionHelpers.setStaticField(BydBluetoothSuspend::class.java, "sleptWhenRadioWasOn", null)
        preferences.edit().clear().commit()
        BydBluetoothSuspend.runShell = { _, command -> commands += command; null }
        shadowOf(adapter).setState(BluetoothAdapter.STATE_OFF)
    }

    @After fun tearDown() {
        controller.close()
        assertTrue(controller.awaitClosed(3_000))
        BydBluetoothSuspend.runShell = originalShell
        preferences.edit().clear().commit()
        ReflectionHelpers.setStaticField(BydBluetoothSuspend::class.java, "sleptWhenRadioWasOn", null)
    }

    @Test fun withTheSettingOffARadioThatIsOffIsOnlyReported() {
        startWireless()
        assertEquals(BluetoothAdapter.STATE_OFF, adapter.state)
        assertTrue(commands.isEmpty())
        assertEquals(BluetoothRadioCheck.RADIO_OFF, failures.single().message)
        assertFalse(logs.toString(), logs.any { it.startsWith("Android Bluetooth was off") })
    }

    @Test fun withTheSettingOnTheRadioIsOnBeforeItIsChecked() {
        preferences.edit().putBoolean("bluetooth_auto_on", true).commit()
        startWireless()
        assertEquals(BluetoothAdapter.STATE_ON, adapter.state)
        assertTrue(logs.toString(), "Android Bluetooth was off: turned on (app API)" in logs)
        // The start goes on to the next step, Wi-Fi Direct, which this head unit does not have.
        assertEquals(WirelessStartupFailure.HOTSPOT_CONFIGURATION, failures.single().startupFailure)
    }

    @Test fun aReconnectLeavesARadioTheDriverTurnedOffDuringTheSessionOff() {
        preferences.edit().putBoolean("bluetooth_auto_on", true).commit()
        shadowOf(adapter).setState(BluetoothAdapter.STATE_ON)
        startWireless()
        shadowOf(adapter).setState(BluetoothAdapter.STATE_OFF)
        controller.close()
        assertTrue(controller.awaitClosed(3_000))
        failures.clear()

        startWireless()
        assertEquals(BluetoothAdapter.STATE_OFF, adapter.state)
        assertEquals(BluetoothRadioCheck.RADIO_OFF, failures.single().message)
    }

    // A display change or a tap on Reconnect while the radio is still coming on.
    @Config(sdk = [33])
    @Test fun aNewerAttemptEndsTheWaitAndTheOldOneStopsThere() {
        preferences.edit().putBoolean("bluetooth_auto_on", true).commit()
        BydBluetoothSuspend.runShell = { _, command ->
            commands += command
            shadowOf(adapter).setState(BluetoothAdapter.STATE_TURNING_ON)
            ReflectionHelpers.getField<AtomicInteger>(controller, "wirelessGeneration").incrementAndGet()
            ""
        }
        val before = SystemClock.uptimeMillis()
        startWireless()
        assertEquals(listOf("svc bluetooth enable"), commands)
        assertEquals(before, SystemClock.uptimeMillis())
        assertTrue(failures.toString(), failures.isEmpty())
    }

    private val noWifiDirect = object : ContextWrapper(RuntimeEnvironment.getApplication()) {
        override fun getApplicationContext(): Context = this
        override fun getSystemService(name: String): Any? =
            if (name == Context.WIFI_P2P_SERVICE) null else super.getSystemService(name)
    }

    /** Runs one wireless start on this thread, up to the first step that fails. */
    private fun startWireless() {
        controller = CarPlayController(noWifiDirect, CarPlayRuntimeConfig(mfiTarget = MfiTarget.LOCAL,
            transport = CarPlayTransport.WIRELESS, wirelessHotspotMode = WirelessHotspotMode.WIFI_P2P,
            identification = Iap2IdentificationConfig(name = "test", modelIdentifier = "test", manufacturer = "test",
                serialNumber = "test", firmwareVersion = "1", hardwareVersion = "1", carPlayUsbInterfaceNumber = 3)),
            AirPlayConfig("test", "test", "", "1", AirPlayDisplayConfig(800, 480)),
            AirPlayIdentity(ByteArray(32), ByteArray(32), "test"), PairingStore(),
            object : AirPlaySessionListener { override fun onDebugLog(message: String) { logs += message } },
            object : AirPlayMediaHandler {}, { status -> if (status is CarPlayStatus.Failed) failures += status })
        val phase = CarPlayController::class.java.getDeclaredField("phase").apply { isAccessible = true }
        phase.set(controller, phase.type.enumConstants.single { (it as Enum<*>).name == "WIRELESS" })
        CarPlayController::class.java.getDeclaredField("mfiSession").apply { isAccessible = true }
            .set(controller, MfiSession(object : MfiAuthenticator {
                override val certificateType = MfiCertificateType.MFI
                override fun protocolMajor() = 3
                override fun readCertificate(maximumOutputLength: Int) = ByteArray(1)
                override fun signChallenge(challenge: ByteArray) = challenge
            }, null))
        CarPlayController::class.java.getDeclaredMethod("runWireless", Int::class.javaPrimitiveType)
            .apply { isAccessible = true }.invoke(controller, 0)
        shadowOf(Looper.getMainLooper()).idle() // statuses are reported there
    }
}
