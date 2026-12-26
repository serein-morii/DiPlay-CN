package com.shilapi.xcertplay.hud

import android.bluetooth.BluetoothProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CarMusicLinkGuardTest {
    private val phone = "44:A7:F4:3D:E9:17"

    private class FakeJournal(
        var address: String? = null,
        var writable: Boolean = true,
        var held: HeldPriority? = null,
    ) : CarMusicLinkJournal {
        override fun dropped(): String? = address
        override fun write(address: String?): Boolean {
            if (!writable) return false
            this.address = address
            return true
        }
        override fun held(): HeldPriority? = held
        override fun writeHeld(held: HeldPriority?): Boolean {
            if (!writable) return false
            this.held = held
            return true
        }
    }

    private class FakeLink(
        var up: List<String>? = emptyList(),
        var disconnectResult: Boolean? = true,
        var connectResult: Boolean? = true,
        var paired: Boolean? = true,
        var priorities: MutableMap<String, Int>? = mutableMapOf(),
        var setPriorityResult: Boolean? = true,
        val calls: MutableList<String> = mutableListOf(),
    ) : CarMusicLink {
        val disconnected = mutableListOf<String>()
        val connectedAgain = mutableListOf<String>()
        // Bluetooth addresses are compared without case, as the car does.
        override fun priority(address: String): Int? = priorities?.let { it[address.uppercase()] ?: 100 }
        override fun setPriority(address: String, priority: Int): Boolean? {
            calls += "setPriority $address $priority"
            // As BluetoothA2dpSink.setPriority(): an app may only write ON and OFF; any other value is refused.
            if (setPriorityResult == true &&
                priority != CarMusicLinkGuard.PRIORITY_OFF && priority != CarMusicLinkGuard.PRIORITY_ON) return false
            if (setPriorityResult == true) priorities?.set(address.uppercase(), priority)
            return setPriorityResult
        }
        override fun connected(): List<String>? = up
        override fun disconnect(address: String): Boolean? {
            disconnected += address
            return disconnectResult
        }
        override fun connect(address: String): Boolean? {
            connectedAgain += address
            calls += "connect $address"
            return connectResult
        }
        override fun bonded(address: String): Boolean? = paired
    }

    @Test
    fun onlyThisSessionsIphoneCountsAsItsLinkComingUp() {
        assertTrue(CarMusicLinkGuard.linkUp(BluetoothProfile.STATE_CONNECTED, phone, phone))
        assertTrue(CarMusicLinkGuard.linkUp(BluetoothProfile.STATE_CONNECTING, phone.lowercase(), phone))
        assertFalse(CarMusicLinkGuard.linkUp(BluetoothProfile.STATE_CONNECTED, "11:22:33:44:55:66", phone))
        assertFalse(CarMusicLinkGuard.linkUp(BluetoothProfile.STATE_DISCONNECTED, phone, phone))
        assertFalse(CarMusicLinkGuard.linkUp(BluetoothProfile.STATE_CONNECTED, null, phone))
        assertFalse(CarMusicLinkGuard.linkUp(BluetoothProfile.STATE_CONNECTED, phone, null))
    }

    @Test
    fun theSwitchOffCarBluetoothAudioAndAnUnknownIphoneLeaveTheLinkAlone() {
        assertEquals("off in Settings", CarMusicLinkGuard.skipReason(enabled = false, carBluetoothAudio = false, address = phone))
        // With CarPlay audio over the car's Bluetooth, the music plays over this very link.
        assertTrue(CarMusicLinkGuard.skipReason(enabled = true, carBluetoothAudio = true, address = phone)!!
            .contains("CarPlay audio plays over the car's Bluetooth"))
        assertTrue(CarMusicLinkGuard.skipReason(enabled = true, carBluetoothAudio = false, address = null)!!
            .contains("no iPhone known"))
        assertNull(CarMusicLinkGuard.skipReason(enabled = true, carBluetoothAudio = false, address = phone))
    }

    @Test
    fun anUpLinkIsDroppedAfterTheRestoreNoteIsSaved() {
        val journal = FakeJournal()
        val link = FakeLink(up = listOf(phone.lowercase()))
        val guard = CarMusicLinkGuard(journal)
        val line = guard.drop(link, phone)
        assertEquals(listOf(phone), link.disconnected)
        assertEquals(phone, journal.address)
        assertTrue(line.startsWith("car Bluetooth music dropped"))
        assertTrue(guard.dropped)
    }

    @Test
    fun anotherDevicesLinkIsLeftAlone() {
        val journal = FakeJournal()
        val link = FakeLink(up = listOf("11:22:33:44:55:66"))
        assertTrue(CarMusicLinkGuard(journal).drop(link, phone).contains("nothing to drop"))
        assertTrue(link.disconnected.isEmpty())
        assertNull(journal.address)
    }

    @Test
    fun aRefusedOrMissingCallIsReportedAndLeavesNothingToRestore() {
        val refused = FakeJournal()
        val refusedGuard = CarMusicLinkGuard(refused)
        val refusedLine = refusedGuard.drop(FakeLink(up = listOf(phone), disconnectResult = false), phone)
        assertFalse(refusedGuard.dropped)
        assertTrue(refusedLine.contains("refused"))
        assertNull(refused.address)

        val missing = FakeJournal()
        val missingLine = CarMusicLinkGuard(missing).drop(FakeLink(up = listOf(phone), disconnectResult = null), phone)
        assertTrue(missingLine.contains("unavailable"))
        assertNull(missing.address)
    }

    @Test
    fun noDropWithoutTheRestoreNote() {
        val link = FakeLink(up = listOf(phone))
        val line = CarMusicLinkGuard(FakeJournal(writable = false)).drop(link, phone)
        assertTrue(link.disconnected.isEmpty())
        assertTrue(line.contains("restore note could not be saved"))
    }

    @Test
    fun theRestoreConnectsOnlyTheDroppedLinkOfAStillPairedIphone() {
        val journal = FakeJournal(address = phone)
        val link = FakeLink(up = emptyList())
        val line = CarMusicLinkGuard(journal).restore(link)
        assertEquals(listOf(phone), link.connectedAgain)
        assertNull(journal.address)
        assertEquals("car Bluetooth music reconnect requested", line)

        // Nothing dropped: nothing to do and nothing reported.
        val untouched = FakeLink()
        assertNull(CarMusicLinkGuard(FakeJournal()).restore(untouched))
        assertTrue(untouched.connectedAgain.isEmpty())
    }

    @Test
    fun theRestoreSkipsALinkAlreadyBackOrAnIphoneNoLongerPaired() {
        val back = FakeLink(up = listOf(phone))
        val backJournal = FakeJournal(address = phone)
        assertTrue(CarMusicLinkGuard(backJournal).restore(back)!!.contains("up again"))
        assertTrue(back.connectedAgain.isEmpty())
        assertNull(backJournal.address)

        val unpaired = FakeLink(paired = false)
        val unpairedJournal = FakeJournal(address = phone)
        assertTrue(CarMusicLinkGuard(unpairedJournal).restore(unpaired)!!.contains("no longer paired"))
        assertTrue(unpaired.connectedAgain.isEmpty())
        assertNull(unpairedJournal.address)
    }

    @Test
    fun anUnreadableStateOrARefusedReconnectKeepsTheNoteForTheNextAppOpen() {
        val unknown = FakeJournal(address = phone)
        assertTrue(CarMusicLinkGuard(unknown).restore(FakeLink(paired = null))!!.contains("postponed"))
        assertEquals(phone, unknown.address)

        val noProfile = FakeJournal(address = phone)
        assertTrue(CarMusicLinkGuard(noProfile).restore(FakeLink(up = null))!!.contains("postponed"))
        assertEquals(phone, noProfile.address)

        val refused = FakeJournal(address = phone)
        val line = CarMusicLinkGuard(refused).restore(FakeLink(up = emptyList(), connectResult = false))
        assertTrue(line!!.contains("reconnect refused"))
        // Kept: the iPhone rarely brings the link back by itself, so the next app open tries again.
        assertEquals(phone, refused.address)
    }

    @Test
    fun aMissingConnectCallClearsTheNoteInsteadOfRetryingForever() {
        // Seen on an ECARX KX11 (Android 9): disconnect() works, connect() throws NoSuchMethodException.
        val journal = FakeJournal(address = phone)
        val link = FakeLink(up = emptyList(), connectResult = null)
        val line = CarMusicLinkGuard(journal).restore(link)
        assertTrue(line!!.contains("can't be reconnected on this head unit"))
        assertNull(journal.address)
    }

    @Test
    fun aNoteLeftForAnotherIphoneIsHandedBackBeforeTheNewDrop() {
        val other = "11:22:33:44:55:66"
        val journal = FakeJournal(address = other)
        val link = FakeLink(up = listOf(phone))
        val line = CarMusicLinkGuard(journal).drop(link, phone)
        assertEquals(listOf(other), link.connectedAgain)
        assertEquals(listOf(phone), link.disconnected)
        assertEquals(phone, journal.address)
        // Both outcomes reach the report.
        assertTrue(line.startsWith("car Bluetooth music reconnect requested; car Bluetooth music dropped"))
    }

    @Test
    fun aHandBackThatCantGoThroughStillLetsThisSessionDrop() {
        // A refused or missing connect() for the other iPhone must not leave this iPhone paused.
        for (result in listOf(false, null)) {
            val other = "11:22:33:44:55:66"
            val journal = FakeJournal(address = other)
            val link = FakeLink(up = listOf(phone), connectResult = result)
            val line = CarMusicLinkGuard(journal).drop(link, phone)
            assertEquals(listOf(phone), link.disconnected)
            assertEquals(phone, journal.address)
            assertTrue(line.contains("car Bluetooth music dropped for this session's iPhone"))
        }
    }

    @Test
    fun theHoldNotesTheCarsSettingAndTurnsItOffOncePerIphone() {
        val journal = FakeJournal()
        val link = FakeLink(priorities = mutableMapOf(phone to CarMusicLinkGuard.PRIORITY_ON))
        val guard = CarMusicLinkGuard(journal)
        val line = guard.hold(link, phone)
        assertEquals(HeldPriority(phone, 100), journal.held)
        assertEquals(CarMusicLinkGuard.PRIORITY_OFF, link.priorities!![phone])
        assertTrue(line!!.startsWith("car Bluetooth music held off for this session's iPhone"))
        assertTrue(line.contains("was 100"))
        // A re-drop in the same session: the hold is in place, nothing is called or reported again.
        assertNull(guard.hold(link, phone.lowercase()))
        assertEquals(listOf("setPriority $phone 0"), link.calls)
        assertEquals(HeldPriority(phone, 100), journal.held)
    }

    @Test
    fun aSettingAnAppCantGiveBackIsLeftAlone() {
        // setPriority() refuses anything but ON and OFF. "Undefined" (-1, never set) or auto-connect (1000)
        // could be turned off but not put back, and the car's own music would stay refused after CarPlay.
        for (carValue in listOf(-1, 1000)) {
            val journal = FakeJournal()
            val link = FakeLink(priorities = mutableMapOf(phone to carValue))
            val line = CarMusicLinkGuard(journal).hold(link, phone)
            assertTrue(link.calls.isEmpty())
            assertEquals(carValue, link.priorities!![phone])
            assertNull(journal.held)
            assertFalse(CarMusicLinkGuard(journal).pending())
            assertTrue(line!!.contains("($carValue) is one an app can't give back"))
            assertTrue(line.contains("dropped each time it comes back"))
        }
    }

    @Test
    fun everySettingTheHoldTurnsOffCanBeGivenBack() {
        // Whatever the car had: after hold and restore its value is the one it started with.
        for (carValue in listOf(-1, 0, 1, 99, 100, 101, 1000)) {
            val journal = FakeJournal()
            val link = FakeLink(priorities = mutableMapOf(phone to carValue))
            val guard = CarMusicLinkGuard(journal)
            guard.hold(link, phone)
            guard.restore(link)
            assertEquals(carValue, link.priorities!![phone])
            assertNull(journal.held)
        }
    }

    @Test
    fun aSettingAlreadyOffIsNeitherNotedNorGivenBack() {
        val journal = FakeJournal()
        val link = FakeLink(priorities = mutableMapOf(phone to CarMusicLinkGuard.PRIORITY_OFF))
        assertTrue(CarMusicLinkGuard(journal).hold(link, phone)!!.contains("already off"))
        assertNull(journal.held)
        assertTrue(link.calls.isEmpty())
        assertFalse(CarMusicLinkGuard(journal).pending())
    }

    @Test
    fun anUnreadableSettingOrAnUnsavedNoteChangesNothing() {
        val unreadable = FakeLink(priorities = null)
        assertTrue(CarMusicLinkGuard(FakeJournal()).hold(unreadable, phone)!!.contains("can't be read"))
        assertTrue(unreadable.calls.isEmpty())

        val link = FakeLink()
        val line = CarMusicLinkGuard(FakeJournal(writable = false)).hold(link, phone)
        assertTrue(line!!.contains("restore note could not be saved"))
        assertTrue(link.calls.isEmpty())
    }

    @Test
    fun aRefusedOrMissingSetPriorityLeavesNoNote() {
        for (result in listOf(false, null)) {
            val journal = FakeJournal()
            val line = CarMusicLinkGuard(journal).hold(FakeLink(setPriorityResult = result), phone)
            assertNull(journal.held)
            assertTrue(line!!.contains(if (result == false) "refused" else "unavailable"))
            assertTrue(line.contains("dropped each time it comes back"))
        }
    }

    @Test
    fun theRestoreGivesTheSettingBackBeforeItReconnects() {
        // With the setting still off the car would refuse the link, so the order matters.
        val journal = FakeJournal(address = phone, held = HeldPriority(phone, 100))
        val link = FakeLink(up = emptyList(), priorities = mutableMapOf(phone to CarMusicLinkGuard.PRIORITY_OFF))
        val line = CarMusicLinkGuard(journal).restore(link)
        assertEquals(listOf("setPriority $phone 100", "connect $phone"), link.calls)
        assertNull(journal.held)
        assertNull(journal.address)
        assertEquals("car Bluetooth music setting given back (100); car Bluetooth music reconnect requested", line)
    }

    @Test
    fun aHeldSettingAloneIsGivenBackWithoutAReconnect() {
        // The link was never up in the session, so only the setting goes back.
        val journal = FakeJournal(held = HeldPriority(phone, 100))
        assertTrue(CarMusicLinkGuard(journal).pending())
        val link = FakeLink()
        assertEquals("car Bluetooth music setting given back (100)", CarMusicLinkGuard(journal).restore(link))
        assertTrue(link.connectedAgain.isEmpty())
        assertFalse(CarMusicLinkGuard(journal).pending())
    }

    @Test
    fun aRefusedGiveBackKeepsTheNoteForTheNextAppOpen() {
        val journal = FakeJournal(held = HeldPriority(phone, 100))
        val line = CarMusicLinkGuard(journal).restore(FakeLink(setPriorityResult = false))
        assertTrue(line!!.contains("give-back refused"))
        assertEquals(HeldPriority(phone, 100), journal.held)
    }

    @Test
    fun anotherIphonesHeldSettingIsGivenBackBeforeTheNewHold() {
        val other = "11:22:33:44:55:66"
        val journal = FakeJournal(held = HeldPriority(other, 100))
        val link = FakeLink(priorities = mutableMapOf(other to 0, phone to 100))
        val line = CarMusicLinkGuard(journal).hold(link, phone)
        assertEquals(listOf("setPriority $other 100", "setPriority $phone 0"), link.calls)
        assertEquals(100, link.priorities!![other])
        assertEquals(HeldPriority(phone, 100), journal.held)
        assertTrue(line!!.startsWith("car Bluetooth music setting given back (100); car Bluetooth music held off"))
    }

    @Test
    fun anotherIphonesRefusedGiveBackKeepsItsNoteInsteadOfTheNewHold() {
        // A setting left off doesn't come back by itself, so its note must not be overwritten by a new hold.
        val other = "11:22:33:44:55:66"
        val journal = FakeJournal(held = HeldPriority(other, 100))
        val link = FakeLink(priorities = mutableMapOf(other to 0, phone to 100), setPriorityResult = false)
        val line = CarMusicLinkGuard(journal).hold(link, phone)
        assertEquals(listOf("setPriority $other 100"), link.calls)
        assertEquals(HeldPriority(other, 100), journal.held)
        assertEquals(100, link.priorities!![phone])
        assertTrue(line!!.contains("give-back refused"))
        assertTrue(line.contains("not held off for this session's iPhone"))
    }

    @Test
    fun aRefusedGiveBackForAnIphoneNoLongerPairedDropsItsNote() {
        // The car forgot the other iPhone: its note can never be given back, and kept it would stop every
        // later hold. Bluetooth that can't be read (off) is no proof of that, so the note stays then.
        val other = "11:22:33:44:55:66"
        val gone = FakeJournal(held = HeldPriority(other, 100))
        val unpaired = FakeLink(priorities = mutableMapOf(other to 0, phone to 100), paired = false, setPriorityResult = false)
        val line = CarMusicLinkGuard(gone).restore(unpaired)
        assertEquals(listOf("setPriority $other 100"), unpaired.calls)
        assertEquals("car Bluetooth music setting not given back: the iPhone is no longer paired with the car", line)
        assertNull(gone.held)
        assertFalse(CarMusicLinkGuard(gone).pending())

        // The next session's iPhone is held again once the note is gone.
        unpaired.setPriorityResult = true
        assertTrue(CarMusicLinkGuard(gone).hold(unpaired, phone)!!.startsWith("car Bluetooth music held off"))
        assertEquals(HeldPriority(phone, 100), gone.held)

        val unknown = FakeJournal(held = HeldPriority(other, 100))
        val unreadable = FakeLink(paired = null, setPriorityResult = false)
        assertTrue(CarMusicLinkGuard(unknown).restore(unreadable)!!.contains("give-back refused"))
        assertEquals(HeldPriority(other, 100), unknown.held)
    }

    @Test
    fun aGiveBackTheCarTakesIsNotStoppedByAnIphoneNoLongerPaired() {
        // Stock Android 9 and 10 store the value for any address: the give-back goes through as before.
        val journal = FakeJournal(held = HeldPriority(phone, 100))
        val link = FakeLink(priorities = mutableMapOf(phone to 0), paired = false)
        assertEquals("car Bluetooth music setting given back (100)", CarMusicLinkGuard(journal).restore(link))
        assertEquals(100, link.priorities!![phone])
        assertNull(journal.held)
    }

    @Test
    fun aNoteIsDroppedWhenTheCarHasPutAValueOfItsOwnThere() {
        // Unpaired and paired again since the switched-off drive: the car's value is "undefined" now. Holding
        // it could not be undone, and the old note must not write ON over it at the end of the session.
        val journal = FakeJournal(held = HeldPriority(phone, 100))
        val link = FakeLink(priorities = mutableMapOf(phone to -1))
        val guard = CarMusicLinkGuard(journal)
        val line = guard.hold(link, phone)
        assertTrue(line!!.contains("(-1) is one an app can't give back"))
        assertNull(journal.held)
        assertNull(guard.restore(link))
        assertTrue(link.calls.isEmpty())
        assertEquals(-1, link.priorities!![phone])
    }

    @Test
    fun theRestoreLeavesAValueTheCarHasPutThereItself() {
        // The same without a session in between: DiPlay opens, and only the delayed restore runs.
        for (carValue in listOf(-1, 1000)) {
            val journal = FakeJournal(address = phone, held = HeldPriority(phone, 100))
            val link = FakeLink(up = emptyList(), priorities = mutableMapOf(phone to carValue))
            val line = CarMusicLinkGuard(journal).restore(link)
            assertEquals(carValue, link.priorities!![phone])
            assertNull(journal.held)
            assertTrue(line!!.startsWith("car Bluetooth music setting not given back: the car has set its own value since ($carValue)"))
            // The dropped link is a note of its own and is still brought back.
            assertEquals(listOf("connect $phone"), link.calls)
            assertNull(journal.address)
        }
    }

    @Test
    fun aSettingThatCantBeReadIsStillGivenBack() {
        val journal = FakeJournal(held = HeldPriority(phone, 100))
        val link = FakeLink(priorities = null)
        assertEquals("car Bluetooth music setting given back (100)", CarMusicLinkGuard(journal).restore(link))
        assertEquals(listOf("setPriority $phone 100"), link.calls)
        assertNull(journal.held)
    }

    @Test
    fun aGiveBackWithoutSetPriorityDoesNotPromiseTheCarWillResetIt() {
        val journal = FakeJournal(held = HeldPriority(phone, 100))
        val line = CarMusicLinkGuard(journal).restore(FakeLink(setPriorityResult = null))
        assertTrue(line!!.contains("can't be given back on this head unit"))
        assertTrue(line.contains("the car's own Bluetooth settings"))
        // Nothing can be called here, so the note isn't retried at every app open.
        assertNull(journal.held)
    }

    @Test
    fun aNoteLeftByASwitchedOffDriveIsHeldAgainWhenTheCarSetItBack() {
        // The head unit went off mid-session, so the give-back never ran; at its next start the car put
        // its own setting back. The next session must turn it off again, not trust the old note.
        val journal = FakeJournal(held = HeldPriority(phone, 1000))
        val link = FakeLink(priorities = mutableMapOf(phone to 100))
        val line = CarMusicLinkGuard(journal).hold(link, phone)
        assertEquals(listOf("setPriority $phone 0"), link.calls)
        assertEquals(HeldPriority(phone, 100), journal.held)
        assertTrue(line!!.contains("held off again"))
        assertTrue(line.contains("set it back to 100"))
    }

    @Test
    fun anotherIphonesDroppedLinkIsHandedBackWithoutUndoingThisSessionsHold() {
        val other = "11:22:33:44:55:66"
        val journal = FakeJournal(address = other)
        val link = FakeLink(up = listOf(phone), priorities = mutableMapOf(phone to 100))
        val guard = CarMusicLinkGuard(journal)
        guard.hold(link, phone)
        guard.drop(link, phone)
        assertEquals(listOf("setPriority $phone 0", "connect $other"), link.calls)
        assertEquals(HeldPriority(phone, 100), journal.held)
        assertEquals(CarMusicLinkGuard.PRIORITY_OFF, link.priorities!![phone])
    }
}
