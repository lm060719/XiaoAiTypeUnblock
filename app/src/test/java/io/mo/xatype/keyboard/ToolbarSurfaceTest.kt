package io.mo.xatype.keyboard

import org.junit.Assert.assertEquals
import org.junit.Test

class ToolbarSurfaceTest {
    @Test fun specialPanelsNeverUseTheDockedHeader() {
        for (mode in listOf("TRANSLATION", "SMART_REPLY", "SMART_REPLY_INPUT", "EMOJI",
                "SYMBOL", "CANDIDATE_PAGE", "EXTERNAL_HW", "UNKNOWN", null)) {
            assertEquals(mode, ToolbarSurface.NONE,
                ToolbarSurface.resolve(mode, false, false) { error("No main row") })
        }
    }

    @Test fun switchingBackRestoresOnlyTheIdleToolbar() {
        assertEquals(ToolbarSurface.NONE, ToolbarSurface.resolve("MAIN", true, false) { false })
        assertEquals(ToolbarSurface.NONE, ToolbarSurface.resolve("MAIN", false, true) { false })
        assertEquals(ToolbarSurface.TOP_ONLY, ToolbarSurface.resolve("MAIN", false, false) { true })
        assertEquals(ToolbarSurface.PANEL, ToolbarSurface.resolve("MAIN", false, false) { false })
    }
}
