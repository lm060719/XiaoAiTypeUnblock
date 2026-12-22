package io.mo.xatype.hooks

import io.mo.xatype.config.ConfigManager
import io.mo.xatype.config.ConfigSchema
import org.junit.Assert.assertEquals
import org.junit.Test

class DeleteSpeedHookTest {
    @Test fun defaultPreservesHostAcceleration() {
        assertEquals(1, ConfigSchema.defaults[ConfigManager.KEY_DELETE_SPEED])
        val phases = listOf(80L, 50L, 30L)
        assertEquals(phases, phases.map { DeleteSpeedHook.hostInterval(it, 1) })
        assertEquals(listOf(160L, 100L, 60L), phases.map { DeleteSpeedHook.hostInterval(it, 0) })
        assertEquals(listOf(53L, 33L, 20L), phases.map { DeleteSpeedHook.hostInterval(it, 2) })
    }

    @Test fun longPressAndPollingAreUnchanged() {
        for (speed in 0..2) for (ms in listOf(8L, 200L, 350L)) {
            assertEquals(ms, DeleteSpeedHook.hostInterval(ms, speed))
        }
    }

    @Test fun panelUsesSameSpeedScale() {
        assertEquals(listOf(110L, 55L, 37L), (0..2).map { DeleteSpeedHook.interval(55L, it) })
    }
}
