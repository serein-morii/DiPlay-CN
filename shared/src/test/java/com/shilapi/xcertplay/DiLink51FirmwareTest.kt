package com.shilapi.xcertplay

import org.junit.Assert.*
import org.junit.Test

/** The firmware builds the cluster layout, the idle hand-back and the standalone HUD output each gate on. */
class DiLink51FirmwareTest {
    @Test fun everyKnownBuildStaysOnTheMeasuredDiLink51Baseline() {
        for (fingerprint in DiLink51Firmware.FINGERPRINTS) {
            assertTrue(fingerprint.startsWith("BYD-AUTO/IVI/IVI:13/TP1A.220624.014/"))
            assertTrue(DiLink51Firmware.supported(fingerprint))
        }
        assertFalse(DiLink51Firmware.supported("BYD-AUTO/DiLink5.0/DiLink5.0:12/test"))
    }

    @Test fun onlyTwoBuildsMayUseTheStockHudReceiver() {
        assertEquals(setOf(DiLink51Firmware.FINGERPRINT, DiLink51Firmware.TANG_L_FINGERPRINT),
            DiLink51Firmware.FINGERPRINTS.filter { DiLink51Firmware.hudReceiverSupported(it) }.toSet())
    }

    @Test fun onlyTheTangLStillHandsAnIdleClusterBack() {
        assertEquals(setOf(DiLink51Firmware.TANG_L_FINGERPRINT),
            DiLink51Firmware.FINGERPRINTS.filterNot { DiLink51Firmware.keepsClusterWhenIdle(it) }.toSet())
        assertFalse(DiLink51Firmware.keepsClusterWhenIdle("BYD-AUTO/DiLink5.0/DiLink5.0:12/test"))
    }
}
