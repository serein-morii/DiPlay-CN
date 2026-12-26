package com.shilapi.xcertplay

import org.junit.Assert.*
import org.junit.Test

class WheelFilterHealthPolicyTest {
    private val failures = mutableListOf<String?>()

    private fun adjust(delta: Int, read: () -> Int, write: (Int) -> Unit, readback: () -> Int) =
        NavigationWheelAudioAdjustment.adjust(delta, { true }, { 0 }, { 8 }, read, write, readback) { failures += it.message }

    @Test fun filterChecksAreBoundedAndOnlyRepeatedConfirmedFaultsRequestRecovery() {
        val health = WheelFilterHealthPolicy()
        assertTrue(health.shouldInspect(0))
        assertFalse(health.shouldInspect(4_999))
        assertTrue(health.shouldInspect(5_000))
        assertFalse(health.observed(false))
        assertTrue(health.observed(false))
        assertFalse(health.observed(false))
        assertFalse(health.observed(null))
        assertFalse(health.observed(false))
        assertFalse(health.observed(true))
        assertFalse(health.observed(false))
        assertTrue(health.observed(false))
    }
    @Test fun failedReadDoesNotCaptureAndAWriteThatMovedTheLevelNeverFallsThroughToCar() {
        var writes = 0
        assertFalse(adjust(1, { error("read") }, { writes++ }, { 4 }))
        assertEquals(0, writes)
        assertTrue(adjust(1, { 3 }, { writes++; error("write may already have happened") }, { 4 }))
        assertTrue(adjust(1, { 3 }, { writes++ }, { error("readback unavailable") }))
        assertTrue(adjust(1, { 3 }, { writes++ }, { 4 }))
        // Another level than the one asked for is a change too: the head unit must not add a step of its own.
        assertTrue(adjust(1, { 3 }, { writes++ }, { 5 }))
        assertEquals(4, writes)
        assertEquals(listOf<String?>("read", "write may already have happened", "readback unavailable"), failures)
    }
    /** A head unit that ignores or refuses the write keeps its own volume keys, as in 0.2.22. */
    @Test fun aWriteThatLeftTheLevelWhereItWasLeavesThePressWithTheVehicle() {
        var writes = 0
        assertFalse(adjust(1, { 3 }, { writes++ }, { 3 }))
        assertFalse(adjust(-1, { 3 }, { writes++; error("refused") }, { 3 }))
        assertFalse(adjust(1, { 3 }, { writes++; error("refused") }, { error("readback unavailable") }))
        assertFalse(adjust(1, { 8 }, { writes++; error("refused") }, { 8 }))
        assertEquals(4, writes)
    }
    @Test fun atALimitThePressStaysWithDiPlay() {
        assertTrue(adjust(1, { 8 }, {}, { 8 }))
        assertTrue(adjust(-1, { 0 }, {}, { 0 }))
    }
    @Test fun changingEligibilityBeforeWriteLeavesThePressWithTheVehicle() {
        var checks = 0
        var writes = 0
        assertFalse(NavigationWheelAudioAdjustment.adjust(1, { ++checks == 1 }, { 0 }, { 8 },
            { 3 }, { writes++ }, { 4 }))
        assertEquals(0, writes)
    }
}
