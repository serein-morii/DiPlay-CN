package com.shilapi.xcertplay.panel

import androidx.compose.runtime.snapshots.Snapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Queue moves keep index 0 as the hero and clamp stray targets; pure, no Context so persistence skips. */
class SidePanelModelTest {
    private fun model(kinds: List<String>) =
        SidePanelModel(kinds.map { SidePanelWidget(it, TileSize.SMALL) })

    @Test fun moveToFrontBecomesHero() {
        val m = model(listOf("clock", "battery", "tyres"))
        m.move(2, 0)
        assertEquals(listOf("tyres", "clock", "battery"), m.widgets.map { it.kind })
    }

    @Test fun moveAdjacentForward() {
        val m = model(listOf("clock", "battery", "tyres"))
        m.move(0, 1)
        assertEquals(listOf("battery", "clock", "tyres"), m.widgets.map { it.kind })
    }

    @Test fun moveSameIndexIsNoop() {
        val m = model(listOf("clock", "battery"))
        m.move(1, 1)
        assertEquals(listOf("clock", "battery"), m.widgets.map { it.kind })
    }

    @Test fun cyclingASizeIsAChangeComposeSees() {
        val m = model(listOf("clock", "battery"))
        Snapshot.sendApplyNotifications()
        val changed = mutableSetOf<Any>()
        val observer = Snapshot.registerApplyObserver { objects, _ -> changed.addAll(objects) }
        try {
            m.cycleSize("clock")
            Snapshot.sendApplyNotifications()
        } finally {
            observer.dispose()
        }
        assertEquals(TileSize.WIDE, m.widgets[0].size)
        assertTrue("the grid must re-pack when a size changes", changed.isNotEmpty())
    }

    @Test fun moveOutOfBoundsClamps() {
        val m = model(listOf("clock", "battery"))
        m.move(0, 99)
        assertEquals(listOf("battery", "clock"), m.widgets.map { it.kind })
    }
}
