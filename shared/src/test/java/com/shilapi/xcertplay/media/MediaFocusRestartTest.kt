package com.shilapi.xcertplay.media

import android.media.AudioManager
import com.shilapi.xcertplay.media.MediaFocusRestart.Restart
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/** When a music track whose start the car refused is started again after a focus gain (#1229). */
class MediaFocusRestartTest {
    private val restart = MediaFocusRestart()
    private var playing = true
    private var head = 0
    private var reads = 0
    private var nowMs = 5_000L

    private fun due(): Restart? = restart.due(nowMs * 1_000_000L) { reads++; playing to head }
    private fun refuse(times: Int = 1) = repeat(times) { restart.refused() }
    private fun gain() = restart.focusChanged(AudioManager.AUDIOFOCUS_GAIN)

    /** The worker's loop for [millis]: every 10 ms the full track refuses a write, and a new start is played. */
    private fun startsDuring(millis: Long): List<Pair<Long, Int>> {
        val from = nowMs
        val starts = mutableListOf<Pair<Long, Int>>()
        while (nowMs - from < millis) {
            refuse()
            due()?.let {
                starts += (nowMs - from) to it.number
                restart.played()
            }
            nowMs += 10
        }
        return starts
    }

    @Test fun aRefusedStartIsStartedAgainOnceFocusComesBack() {
        // Report 11, 18:02:35: music started while the car's telephony held focus; it let go at 18:02:53.
        restart.played()
        refuse(900)
        assertNull(due())
        gain()
        assertEquals(Restart(zeroWrites = 900, number = 1), due())
        assertNull(due())
    }

    @Test fun aStartRefusedAgainIsTriedAgainAQuarterSecondAndOneSecondAfterTheFirst() {
        // Report 11, 18:02:53: the gain came at .353, the car's phone state ended at .363 and its routing at .444.
        restart.played()
        refuse()
        gain()
        assertEquals(listOf(0L to 1, 250L to 2, 1_000L to 3), startsDuring(10_000))
    }

    @Test fun aNewStartWaitsForAWriteRefusedSinceTheLastOne() {
        restart.played()
        refuse()
        gain()
        assertNotNull(due())
        restart.played()
        nowMs += 400
        // The track took every write since: it may be filling again.
        assertNull(due())
        refuse(3)
        assertEquals(Restart(zeroWrites = 3, number = 2), due())
    }

    @Test fun aHeadThatMovesEndsTheNewStarts() {
        restart.played()
        refuse()
        gain()
        assertNotNull(due())
        restart.played()
        head = 960
        nowMs += 100
        assertNull(due())
        // Later the car stops taking audio from a new track: that is for the rebuild, not for this gain.
        head = 0
        assertEquals(emptyList<Pair<Long, Int>>(), startsDuring(10_000))
    }

    @Test fun aLossEndsTheNewStartsAndTheNextGainBeginsAgain() {
        restart.played()
        refuse()
        gain()
        assertEquals(listOf(0L to 1), startsDuring(100))
        restart.focusChanged(AudioManager.AUDIOFOCUS_LOSS)
        assertEquals(emptyList<Pair<Long, Int>>(), startsDuring(5_000))
        gain()
        assertEquals(listOf(0L to 2, 250L to 3), startsDuring(5_000))
    }

    @Test fun twoStartsAreNeverCloserThanAQuarterSecond() {
        restart.played()
        refuse()
        gain()
        assertEquals(listOf(0L to 1), startsDuring(100))
        // The car's Bluetooth takes focus and DiPlay has it back at once (report 11, 18:06:59.866 and .887).
        restart.focusChanged(AudioManager.AUDIOFOCUS_LOSS)
        assertEquals(emptyList<Pair<Long, Int>>(), startsDuring(20))
        gain()
        assertEquals(listOf(130L to 2, 380L to 3), startsDuring(5_000))
    }

    @Test fun aSecondGainOnTopOfAWaitingOneKeepsItsSchedule() {
        restart.played()
        refuse()
        gain()
        assertEquals(listOf(0L to 1), startsDuring(100))
        // The media-key session and the sink's own request may both report the same focus.
        gain()
        assertEquals(listOf(150L to 2, 900L to 3), startsDuring(5_000))
    }

    @Test fun aGainWaitsForTheFirstRefusedWrite() {
        // Report 9, 17:51:47: focus came back 0.3 s after play(), while the buffer still took writes.
        restart.played()
        gain()
        repeat(10) { assertNull(due()) }
        refuse()
        assertEquals(Restart(zeroWrites = 1, number = 1), due())
    }

    @Test fun aGainBeforeTheTrackPlaysWaitsForIt() {
        // Report 11, 18:07:18: the gain came at .036, the track was ready at .091.
        gain()
        playing = false
        repeat(10) { assertNull(due()) }
        playing = true
        restart.played()
        assertNull(due())
        refuse()
        assertEquals(Restart(zeroWrites = 1, number = 1), due())
    }

    @Test fun writesRefusedBeforeTheLastStartDoNotCount() {
        refuse(10)
        restart.played()
        gain()
        assertNull(due())
    }

    @Test fun aTrackTheCarPlaysUsesTheGainUp() {
        gain()
        head = 960
        assertNull(due())
        head = 0
        refuse()
        assertNull(due())
    }

    @Test fun aStartedTrackThatStopsIsLeftToTheRebuild() {
        head = 48_000
        restart.played()
        refuse(200)
        gain()
        assertNull(due())
    }

    @Test fun aLaterFocusChangeReplacesTheGain() {
        for (loss in listOf(AudioManager.AUDIOFOCUS_LOSS, AudioManager.AUDIOFOCUS_LOSS_TRANSIENT,
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK)) {
            restart.played()
            gain()
            // The worker has seen the gain, which waits for a refused write.
            assertNull(due())
            restart.focusChanged(loss)
            refuse()
            assertNull("change=$loss", due())
        }
        gain()
        assertEquals(Restart(zeroWrites = 1, number = 1), due())
    }

    @Test fun aPausedTrackWaitsUntilItPlays() {
        restart.played()
        refuse()
        gain()
        playing = false
        assertNull(due())
        playing = true
        assertNotNull(due())
    }

    @Test fun aStreamIsStartedAgainAtMostThreeTimesHoweverManyGainsArrive() {
        restart.played()
        val numbers = mutableListOf<Int>()
        repeat(6) {
            gain()
            numbers += startsDuring(2_000).map { it.second }
            restart.focusChanged(AudioManager.AUDIOFOCUS_LOSS)
        }
        assertEquals(listOf(1, 2, 3), numbers)
        assertEquals(3, MediaFocusRestart.MAX_RESTARTS)
    }

    @Test fun theTrackIsReadOnlyWhileAGainWaits() {
        refuse()
        repeat(100) { due() }
        assertEquals(0, reads)
        gain()
        head = 960
        due()
        repeat(100) { due() }
        assertEquals(1, reads)
    }

    @Test fun theTrackIsNotReadAfterTheLastStart() {
        restart.played()
        gain()
        assertEquals(3, startsDuring(2_000).size)
        val before = reads
        startsDuring(2_000)
        assertEquals(before, reads)
    }

    @Test fun everyFocusChangeIsCounted() {
        assertEquals(0L, restart.focusChanges)
        gain()
        restart.focusChanged(AudioManager.AUDIOFOCUS_LOSS)
        gain()
        assertEquals(3L, restart.focusChanges)
    }

    @Test fun theLineSaysWhatHappenedInNumbersAndFixedWords() {
        // Why the start was refused is not known, so the line does not say.
        assertEquals("Audio: media track start not accepted; starting it again after focus gain " +
            "(head=0, zeroWrites=151, restart=1/3)", MediaAudioLines.startNotAccepted(151, 1))
    }
}
