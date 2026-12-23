package io.mo.xatype.hooks

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SymbolPanelHookTest {
    @Test fun insetCornersShareOuterCentersAndLeaveBottomSquare() {
        val radii = FloatArray(8)
        assertTrue(SymbolPanelHook.symbolCorners(radii, 80f, 15f, 15f, 15f))
        assertArrayEquals(floatArrayOf(65f, 65f, 65f, 65f, 0f, 0f, 0f, 0f), radii, 0f)
        assertTrue(SymbolPanelHook.symbolCorners(radii, 80f, 20f, 12f, 32f))
        assertArrayEquals(floatArrayOf(60f, 68f, 48f, 68f, 0f, 0f, 0f, 0f), radii, 0f)
    }

    @Test fun noExtraClipWhenInsetsClearCorners() {
        val radii = FloatArray(8)
        assertFalse(SymbolPanelHook.symbolCorners(radii, 0f, 0f, 0f, 0f))
        assertFalse(SymbolPanelHook.symbolCorners(radii, 15f, 16f, 8f, 16f))
        assertFalse(SymbolPanelHook.symbolCorners(radii, 15f, 8f, 15f, 8f))
    }
}
