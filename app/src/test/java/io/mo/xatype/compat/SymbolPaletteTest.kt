package io.mo.xatype.compat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Test

class SymbolPaletteTest {
    private data class Palette(val background: Long, val dividerColor: Long, val panel: Any?, val dark: Boolean)

    @Test
    fun changingSymbolDividerLeavesTheKeyboardAndNestedPanelsIntact() {
        val source = Palette(12L, 34L, Any(), true)
        val type = Palette::class.java
        val copy = DataClassLabels.copier(type)(source) as Palette
        assertNotSame(source, copy)
        assertSame(source.panel, copy.panel)
        val field = type.getDeclaredField(DataClassLabels.resolve(type).getValue("dividerColor"))
        field.isAccessible = true
        field.setLong(copy, 0L)
        assertEquals(source.copy(dividerColor = 0L), copy)
        assertEquals(34L, source.dividerColor)
    }
}
