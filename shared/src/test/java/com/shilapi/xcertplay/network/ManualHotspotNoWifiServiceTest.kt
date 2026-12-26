package com.shilapi.xcertplay.network

import android.content.Context
import android.net.wifi.WifiManager
import com.shilapi.xcertplay.orchestration.ConnectionFailureCause
import com.shilapi.xcertplay.orchestration.ManualHotspotBand
import com.shilapi.xcertplay.orchestration.ManualHotspotSecurity
import com.shilapi.xcertplay.transport.Iap2WirelessSecurity
import java.net.NetworkInterface
import java.util.Collections
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowContextImpl

/**
 * Some head units run Android with no Wi-Fi service at all (#294), and on others the car hotspot lives outside
 * Android on a VLAN (#1392). The saved car hotspot is the car's, so it must work from an interface entered by
 * hand without the service, and a head unit that has the service must see no difference.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], manifest = Config.NONE)
class ManualHotspotNoWifiServiceTest {
    private val context = RuntimeEnvironment.getApplication()
    private val diagnostics = CopyOnWriteArrayList<String>()

    private fun removeWifiService() {
        Shadow.extract<ShadowContextImpl>(context.baseContext).removeSystemService(Context.WIFI_SERVICE)
        assertNull(context.getSystemService(WifiManager::class.java))
    }

    private fun manager(savedInterface: String?) = ManualHotspotManager(
        context, "Car", "12345678", ManualHotspotBand.AUTO, 0, ManualHotspotSecurity.WPA2,
        onDiagnostic = { diagnostics += it }, preferredInterface = savedInterface,
    )

    /** [ManualHotspotManager.start] refuses the main thread. */
    private fun start(manager: ManualHotspotManager, timeoutMillis: Long): Result<WirelessHotspotInfo> {
        var result: Result<WirelessHotspotInfo>? = null
        try {
            thread { result = runCatching { manager.start(timeoutMillis) } }.join()
        } finally { manager.close() }
        return result!!
    }

    /** An interface of the machine that runs the test: up, not loopback, with an address a hotspot publishes. */
    private fun hostInterface(): NetworkInterface? =
        Collections.list(NetworkInterface.getNetworkInterfaces()).firstOrNull { iface ->
            runCatching {
                !iface.isLoopback && iface.isUp && iface.index > 0 && wirelessHostAddress(
                    Collections.list(iface.inetAddresses).filter(::publishesHotspotAddress), iface.index) != null
            }.getOrDefault(false)
        }

    private fun noWifiServiceLines() = diagnostics.filter { "wifiService=absent" in it }

    @Test fun theManagerIsBuiltWithoutAWifiService() {
        removeWifiService()
        manager("eth0.11").close()
        manager(null).close()
    }

    @Test fun anEnteredInterfaceIsConfirmedWithoutAWifiService() {
        val host = hostInterface()
        assumeTrue("this machine has no network interface besides loopback", host != null)
        removeWifiService()

        val info = start(manager(host!!.name), 10_000).getOrThrow()

        assertEquals(host.name, info.interfaceName)
        assertNotNull(info.hostAddress)
        assertEquals(WirelessHotspotBackend.MANUAL_HOTSPOT, info.backend)
        // Nothing can be read from Android, so the saved details stand and the channel stays "auto".
        assertEquals("Car", info.ssid)
        assertEquals(Iap2WirelessSecurity.WPA_WPA2, info.security)
        assertEquals(0, info.channel)
        assertNull(info.frequencyMHz)
        assertEquals("Auto", info.bandLabel)
        assertEquals(listOf(ManualHotspotLines.noWifiService(interfaceEntered = true)), noWifiServiceLines())
        assertTrue(diagnostics.toString(), diagnostics.any { it.startsWith("hotspot interface confirmed iface=${host.name} ") })
        assertTrue(diagnostics.toString(), diagnostics.any {
            it.startsWith("Manual hotspot configReadable=false security=WPA_WPA2 channelKnown=false ")
        })
    }

    @Test fun withoutAWifiServiceAndAnInterfaceTheUsualSearchRunsAndItsTimeoutNamesTheField() {
        removeWifiService()

        val failure = start(manager(null), 1_000).exceptionOrNull() as WirelessStartupException

        assertEquals(WirelessStartupFailure.HOTSPOT_NOT_READY, failure.reason)
        assertEquals(ConnectionFailureCause.HOTSPOT_INTERFACE_REQUIRED, failure.knownCause)
        assertTrue(failure.message, "Hotspot interface (optional)" in failure.message!!)
        assertEquals(listOf(ManualHotspotLines.noWifiService(interfaceEntered = false)), noWifiServiceLines())
        // The search ran: it reported what it looked at before it gave up.
        assertTrue(diagnostics.toString(), diagnostics.any { it.startsWith("manual hotspot interface override=none ") })
    }

    @Test fun anEnteredInterfaceTheCarDoesNotHaveKeepsTheOldTimeoutWithoutAWifiService() {
        removeWifiService()

        val failure = start(manager("diplay-absent0"), 1_000).exceptionOrNull() as WirelessStartupException

        assertEquals(WirelessStartupFailure.HOTSPOT_NOT_READY, failure.reason)
        assertEquals("Hotspot network is not ready", failure.message)
        assertNull(failure.knownCause)
    }

    @Test fun aWifiServiceKeepsTheOldTimeoutAndAddsNoLine() {
        assertNotNull(context.getSystemService(WifiManager::class.java))

        val failure = start(manager(null), 1_000).exceptionOrNull() as WirelessStartupException

        assertEquals(WirelessStartupFailure.HOTSPOT_NOT_READY, failure.reason)
        assertEquals("Hotspot network is not ready", failure.message)
        assertNull(failure.knownCause)
        assertEquals(emptyList<String>(), noWifiServiceLines())
    }

    @Test fun theReportLineIsFixedWords() {
        assertEquals(
            "Manual hotspot wifiService=absent interfaceOverride=set: Android has no Wi-Fi service; " +
                "the saved hotspot runs on the entered interface without it",
            ManualHotspotLines.noWifiService(interfaceEntered = true),
        )
        assertEquals(
            "Manual hotspot wifiService=absent interfaceOverride=none: Android has no Wi-Fi service; " +
                "searching for the hotspot interface without it",
            ManualHotspotLines.noWifiService(interfaceEntered = false),
        )
        assertFalse('\n' in ManualHotspotLines.noWifiService(true) + ManualHotspotLines.noWifiService(false))
    }
}
