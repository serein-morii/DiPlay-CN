package com.shilapi.xcertplay

/**
 * How often the wheel key service looks at its key filter, and when a filter that is off counts as a fault: on
 * two checks in a row. A state that could not be read clears the count, so a gap in the IPC or in the service's
 * lifecycle is never taken for a fault.
 */
internal class WheelFilterHealthPolicy {
    private var nextInspection = 0L
    private var failures = 0
    fun shouldInspect(now: Long): Boolean {
        if (now < nextInspection) return false
        nextInspection = now + 5_000L
        return true
    }
    fun observed(healthy: Boolean?): Boolean {
        if (healthy != false) { failures = 0; return false }
        failures++
        return failures == 2
    }
}

/**
 * One step of the navigation volume; true when DiPlay keeps the press. A read or a condition that fails before
 * the write leaves the press with the head unit. After the write the level decides, not whether the write threw:
 * the head unit must not change a level that moved a second time, and it keeps the press when the level did not
 * move, because a firmware that refuses the write would otherwise have no volume keys while guidance speaks.
 */
internal object NavigationWheelAudioAdjustment {
    fun adjust(delta: Int, eligible: () -> Boolean, minimum: () -> Int, maximum: () -> Int,
        current: () -> Int, write: (Int) -> Unit, readback: () -> Int,
        failed: (Exception) -> Unit = {}): Boolean {
        val before: Int
        val target: Int
        try {
            if (!eligible()) return false
            before = current()
            target = navigationWheelTarget(before, minimum(), maximum(), delta) ?: return false
            if (!eligible()) return false
        } catch (error: Exception) { failed(error); return false }
        val written = try { write(target); true } catch (error: Exception) { failed(error); false }
        val after = try { readback() } catch (error: Exception) { failed(error); return written }
        // At a limit there is no step to take, and the press stays DiPlay's.
        return after != before || (written && target == before)
    }
}
