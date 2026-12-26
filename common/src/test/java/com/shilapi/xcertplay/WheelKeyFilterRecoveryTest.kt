package com.shilapi.xcertplay

import android.accessibilityservice.AccessibilityServiceInfo
import android.content.ComponentName
import android.content.Context
import android.media.AudioManager
import android.os.Looper
import android.provider.Settings
import java.time.Duration
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode

/**
 * The key filter check of the navigation volume setting: what it asks Android for, and when a bound service is
 * taken down for a rebind over the car's adb. That connection itself is not opened here.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], manifest = Config.NONE)
@LooperMode(LooperMode.Mode.PAUSED)
class WheelKeyFilterRecoveryTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private val ours get() = ComponentName(context, WheelKeyService::class.java).flattenToString()
    private val other = "car.package/.Accessibility"
    private val prefs get() = context.getSharedPreferences("diplay_navigation_wheel", Context.MODE_PRIVATE)
    private val audio get() = context.getSystemService(AudioManager::class.java)
    private var service: WheelKeyService? = null

    // Android's copy of the service's settings.
    private var flags = OTHER_FLAG
    private var readable = true
    private var takesWrites = false
    private var reads = 0
    private var writes = 0

    private var requests = 0
    private val commands = mutableListOf<String>()
    private var onListWrite: () -> Unit = {}

    @Before fun setUp() {
        WheelKeyService.resetFilterRebindsForTest()
        WheelKeyLog.reset()
        prefs.edit().clear().putBoolean("enabled", true).commit()
        WheelZoomSettings.setEnabled(context, false)
        WheelZoomSettings.setJoystick(context, false)
        Settings.Secure.putString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, "$other:$ours")
        Settings.Secure.putInt(context.contentResolver, Settings.Secure.ACCESSIBILITY_ENABLED, 1)
        audio.mode = AudioManager.MODE_NORMAL
    }

    @After fun tearDown() {
        service?.onDestroy()
        audio.mode = AudioManager.MODE_NORMAL
        prefs.edit().clear().commit()
        WheelZoomSettings.setEnabled(context, false)
        WheelKeyService.resetFilterRebindsForTest()
        WheelKeyLog.reset()
    }

    /** A new service object, as Android makes one for each bind. Its first check runs as it connects. */
    private fun bind() {
        service?.onDestroy()
        service = Robolectric.buildService(WheelKeyService::class.java).create().get().also {
            it.readServiceInfo = {
                reads++
                if (readable) AccessibilityServiceInfo().also { info -> info.flags = flags } else null
            }
            it.writeServiceInfo = { info ->
                writes++
                if (takesWrites) flags = info.flags
            }
            it.restoreKeyFilter = { requests++ }
            it.javaClass.getDeclaredMethod("onServiceConnected").apply { isAccessible = true }.invoke(it)
        }
    }

    /** The time to the next check. */
    private fun nextCheck() = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(5_000))

    /** What the diagnostic report says about the filter, without the time of day. */
    private fun filterNotes() = WheelKeyLog.report(true).drop(1).map { it.substringAfter("  ") }
        .filter { it.startsWith("wheel key filter ") }

    private fun assertReported(state: String) = WheelKeyService.report(context).let {
        assertTrue(it, it.contains(" bound=true keyFilterRequested=$state lastRestore="))
    }

    private fun applySettings() =
        WheelKeyService.applyServiceSettings(context, ::shell) { WheelKeyService.wanted(context) }

    private fun listWrites() = commands.filter { it.contains("settings put secure enabled_accessibility_services") }

    /** The lists that were written, in order. */
    private fun lists() = listWrites().map { it.substringAfter("enabled_accessibility_services '").substringBefore("'") }

    private fun shell(command: String): String? {
        commands += command
        if (command.contains("settings get")) {
            val list = Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
            return "$list\nDIPLAY_WHEEL_EXIT:0"
        }
        if (command.contains("settings put secure enabled_accessibility_services")) {
            val value = command.substringAfter("enabled_accessibility_services '").substringBefore("'")
            Settings.Secure.putString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, value)
            onListWrite()
        }
        return "DIPLAY_WHEEL_EXIT:0"
    }

    @Test fun withoutTheNavigationVolumeSettingTheFilterIsNeverLookedAt() {
        prefs.edit().putBoolean("enabled", false).commit()
        WheelZoomSettings.setEnabled(context, true)
        bind()
        nextCheck()
        nextCheck()
        assertEquals(0, reads)
        assertEquals(0, writes)
        assertEquals(0, requests)
        assertFalse(WheelKeyService.needsRestore(context))
        assertReported("unknown")
    }

    @Test fun aFilterThatIsOnIsOnlyRead() {
        flags = OTHER_FLAG or FILTER_FLAG
        bind()
        nextCheck()
        nextCheck()
        assertEquals("one read for each check", 3, reads)
        assertEquals(0, writes)
        assertEquals(0, requests)
        assertFalse(WheelKeyService.needsRestore(context))
        assertReported("true")
        assertTrue(applySettings())
        assertEquals("a bound service stays in the list", listOf("$other:$ours"), lists())
    }

    @Test fun aFilterThatWasLostIsAskedForInPlaceWithoutARebind() {
        takesWrites = true
        bind()
        assertEquals("the other flags stay", OTHER_FLAG or FILTER_FLAG, flags)
        assertReported("true")
        nextCheck()
        nextCheck()
        assertEquals(1, writes)
        assertEquals(0, requests)
        assertFalse(WheelKeyService.needsRestore(context))
        assertEquals(emptyList<String>(), filterNotes())
    }

    @Test fun oneCheckOrAStateThatCannotBeReadIsNoFault() {
        bind()
        assertReported("false")
        readable = false
        nextCheck()
        assertReported("unknown")
        readable = true
        nextCheck()
        assertReported("false")
        assertEquals(0, requests)
        assertFalse(WheelKeyService.needsRestore(context))
        assertTrue(applySettings())
        assertEquals("a bound service stays in the list", listOf("$other:$ours"), lists())
    }

    @Test fun aFilterThatStaysOffAsksOnceAndTheBoundServiceIsTakenDownForTheRebind() {
        bind()
        nextCheck()
        assertEquals(1, requests)
        assertTrue(WheelKeyService.needsRestore(context))
        assertEquals(listOf("wheel key filter still disabled after local repair; checking authorized restore"), filterNotes())
        nextCheck()
        nextCheck()
        assertEquals("once for a fault", 1, requests)

        assertTrue(applySettings())
        // Android binds a service again only after it saw the list without it (#606).
        assertEquals(listOf(other, "$other:$ours"), lists())
        assertTrue(listWrites()[0], listWrites()[0].contains("'$other' && sleep 1"))
    }

    @Test fun aFilterThatComesBackEndsTheFault() {
        bind()
        nextCheck()
        assertTrue(WheelKeyService.needsRestore(context))
        flags = OTHER_FLAG or FILTER_FLAG
        nextCheck()
        assertFalse(WheelKeyService.needsRestore(context))
        flags = OTHER_FLAG
        nextCheck()
        assertEquals("a new fault needs two checks again", 1, requests)
        nextCheck()
        assertEquals(2, requests)
    }

    @Test fun turningTheSettingOffEndsTheFault() {
        WheelZoomSettings.setEnabled(context, true)
        bind()
        nextCheck()
        assertTrue(WheelKeyService.needsRestore(context))
        prefs.edit().putBoolean("enabled", false).commit()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(300))
        assertFalse(WheelKeyService.needsRestore(context))
        assertTrue(applySettings())
        assertEquals(listOf("$other:$ours"), lists())
    }

    @Test fun aCallHoldsTheRebindBackUntilItEnds() {
        bind()
        audio.mode = AudioManager.MODE_IN_CALL
        nextCheck()
        nextCheck()
        assertEquals(0, requests)
        assertFalse(WheelKeyService.needsRestore(context))
        // A restore that is already past its own checks does not take the service down either.
        assertTrue(applySettings())
        assertEquals(listOf("$other:$ours"), lists())
        audio.mode = AudioManager.MODE_NORMAL
        nextCheck()
        assertEquals(1, requests)
        assertTrue(WheelKeyService.needsRestore(context))
    }

    @Test fun aRebindThatACallPutOffAfterItWasAskedForIsAskedForAgain() {
        bind()
        nextCheck()
        assertEquals(1, requests)
        audio.mode = AudioManager.MODE_IN_CALL
        nextCheck()
        assertEquals(1, requests)
        audio.mode = AudioManager.MODE_NORMAL
        nextCheck()
        nextCheck()
        assertEquals(2, requests)
    }

    @Test fun aCallThatStartsOnceTheServiceLeftTheListDoesNotStopTheWriteBack() {
        bind()
        nextCheck()
        onListWrite = { audio.mode = AudioManager.MODE_IN_CALL }
        assertTrue(applySettings())
        assertEquals(listOf(other, "$other:$ours"), lists())
        assertTrue(WheelKeyService.enabledInSettings(context))
    }

    /** Each rebind makes a new service object, so the limit cannot be the object's. */
    @Test fun aHeadUnitThatKeepsReportingTheFilterAsOffIsNotReboundAgainAndAgain() {
        bind()
        repeat(WheelKeyService.FILTER_REBIND_LIMIT) { round ->
            nextCheck()
            assertEquals(round + 1, requests)
            commands.clear()
            assertTrue(applySettings())
            assertEquals(listOf(other, "$other:$ours"), lists())
            bind()
        }
        nextCheck()
        nextCheck()
        assertEquals(WheelKeyService.FILTER_REBIND_LIMIT, requests)
        assertFalse(WheelKeyService.needsRestore(context))
        assertEquals("wheel key filter still disabled after ${WheelKeyService.FILTER_REBIND_LIMIT} rebinds; not rebinding again",
            filterNotes().last())
        commands.clear()
        assertTrue(applySettings())
        assertEquals("the bound service stays", listOf("$other:$ours"), lists())
        assertReported("false")
    }

    /** Android did not take the service down, or the command was lost: the same object stays, and so does the limit. */
    @Test fun theLimitAlsoHoldsWhileTheSameServiceStaysBound() {
        bind()
        nextCheck()
        repeat(WheelKeyService.FILTER_REBIND_LIMIT) {
            assertTrue(WheelKeyService.needsRestore(context))
            assertTrue(applySettings())
        }
        assertEquals(List(WheelKeyService.FILTER_REBIND_LIMIT) { listOf(other, "$other:$ours") }.flatten(), lists())
        assertFalse(WheelKeyService.needsRestore(context))
        commands.clear()
        assertTrue(applySettings())
        assertEquals("the bound service stays", listOf("$other:$ours"), lists())
    }

    private companion object {
        const val FILTER_FLAG = AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS
        const val OTHER_FLAG = AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
    }
}
