package com.shilapi.xcertplay.hud

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The side panel only reads the car, and its catalog lookup leaves the vehicle-data probe as it was. */
class BydPanelFieldsTest {
    @Test fun everyPanelFieldIsARead() {
        // Autoservice transaction 5 reads an int and 7 a float; the setters must never appear in this table.
        for (field in BydPanelFields.all) {
            assertTrue(field.id, field.transaction == 5 || field.transaction == 7)
            assertEquals(
                "service call autoservice ${field.transaction} i32 1 i32 2",
                field.command(1, 2),
            )
        }
    }

    @Test fun fieldIdsAreUnique() = assertEquals(BydPanelFields.all.size, BydPanelFields.byId.size)

    @Test fun theVehicleDataProbeDoesNotPrintPanelSymbols() {
        val vehicle = Byd13CatalogProbeMain.wantedSymbols(panel = false)
        val panel = Byd13CatalogProbeMain.wantedSymbols(panel = true)
        assertFalse("Statistic.STATISTIC_TOTAL_MILEAGE" in vehicle)
        assertTrue("Statistic.STATISTIC_TOTAL_MILEAGE" in panel)
        assertTrue(panel.containsAll(vehicle))
    }

    @Test fun aBatchIsSplitPerField() {
        val output = "###soc###\nResult: Parcel(00000000 41c80000   '.......A')\n" +
            "###evRange###\nResult: Parcel(ffffffec 00000000   '........')\n"
        assertEquals(mapOf("soc" to 0x41c80000, "evRange" to null), BydPanelRepository.splitBatch(output, listOf("soc", "evRange")))
    }

    @Test fun aHeadUnitWithoutAutoserviceCountsAsAnEmptyBatch() {
        // Markers echo, but no call answers a Parcel: the no-service latch must see this, or it polls forever.
        val output = "###soc###\nService autoservice does not exist.\n###evRange###\nService autoservice does not exist.\n"
        assertTrue(BydPanelRepository.splitBatch(output, listOf("soc", "evRange")).isEmpty())
        assertTrue(BydPanelRepository.splitBatch(null, listOf("soc")).isEmpty())
    }

    @Test fun thePanelReaderAsksTheProbeForItsSymbols() = assertEquals(
        "CLASSPATH='/data/app/diplay/base.apk' app_process /system/bin " +
            "com.shilapi.xcertplay.hud.Byd13CatalogProbeMain --panel",
        BydPanelRepository.catalogCommand("/data/app/diplay/base.apk"),
    )
}
