package com.shilapi.xcertplay.compat

import com.shilapi.xcertplay.hud.CarMusicLinkDrop
import com.shilapi.xcertplay.network.PlatformTetheringStart
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class HiddenApiExemptionsTest {
    private val applied = mutableListOf<List<String>>()
    private val record: (Array<String>) -> Unit = { applied += it.toList() }

    @Before fun clean() = HiddenApiExemptions.resetForTest()
    @After fun cleanUp() = HiddenApiExemptions.resetForTest()

    @Test
    fun aSecondCallerKeepsTheFirstCallersMembers() {
        // setHiddenApiExemptions replaces the list: the hotspot start must not lose its members to the music drop.
        assertTrue(HiddenApiExemptions.add(PlatformTetheringStart.HIDDEN_API_EXEMPTIONS, 28, record))
        assertTrue(HiddenApiExemptions.add(CarMusicLinkDrop.HIDDEN_API_EXEMPTIONS, 28, record))
        assertEquals(PlatformTetheringStart.HIDDEN_API_EXEMPTIONS.toList() + CarMusicLinkDrop.HIDDEN_API_EXEMPTIONS.toList(),
            applied.last())
        // Asking again for members already exempted calls nothing.
        assertTrue(HiddenApiExemptions.add(CarMusicLinkDrop.HIDDEN_API_EXEMPTIONS, 28, record))
        assertEquals(2, applied.size)
    }

    @Test
    fun onlyAndroid9And10HaveTheList() {
        assertFalse(HiddenApiExemptions.add(CarMusicLinkDrop.HIDDEN_API_EXEMPTIONS, 27, record))
        assertFalse(HiddenApiExemptions.add(CarMusicLinkDrop.HIDDEN_API_EXEMPTIONS, 30, record))
        assertTrue(applied.isEmpty())
        assertTrue(HiddenApiExemptions.add(CarMusicLinkDrop.HIDDEN_API_EXEMPTIONS, 29, record))
    }

    @Test
    fun aFailedCallKeepsWhatWasGrantedBefore() {
        HiddenApiExemptions.add(PlatformTetheringStart.HIDDEN_API_EXEMPTIONS, 28, record)
        assertFalse(HiddenApiExemptions.add(CarMusicLinkDrop.HIDDEN_API_EXEMPTIONS, 28) { error("refused") })
        assertEquals(PlatformTetheringStart.HIDDEN_API_EXEMPTIONS.toList(), HiddenApiExemptions.current())
    }

    @Test
    fun theMusicDropExemptsOnlyTheSinksOwnMembersByFullSignature() {
        val exemptions = CarMusicLinkDrop.HIDDEN_API_EXEMPTIONS.toList()
        assertEquals(3, exemptions.size)
        // A class prefix would exempt every member of the sink for the life of the CarPlay process.
        assertTrue(exemptions.all { it.startsWith("Landroid/bluetooth/BluetoothA2dpSink;->") && it.contains("(") })
    }
}
