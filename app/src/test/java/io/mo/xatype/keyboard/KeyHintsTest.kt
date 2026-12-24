package io.mo.xatype.keyboard

import org.junit.Assert.*
import org.junit.Test

class KeyHintsTest {
    @Test fun hideNativeHintsWithoutSuppressingTheMainLabel() {
        for ((main, hint) in listOf("Q" to "1", "ABC" to "2", "JK" to "?", "1" to "ABC")) {
            assertEquals(hint, KeycapKeys.hiddenHint(main, hint, true, false))
            assertNull(KeycapKeys.hiddenHint(main, hint, false, false))
        }
        assertNull(KeycapKeys.hiddenHint("Q", "q", true, false))
        assertNull(KeycapKeys.hiddenHint("Q", null, true, false))
    }

    @Test fun numberRowOnlyHidesMatchingDigits() {
        assertEquals("1", KeycapKeys.hiddenHint("Q", "1", false, true))
        assertNull(KeycapKeys.hiddenHint("Q", "?", false, true))
        val style = KeycapStyle(label = KeycapLabel(hint = "?"))
        assertSame(style, style.withoutHints(false, "1"))
    }

    @Test fun customHintIsHiddenWithoutEditingTheTheme() {
        val label = KeycapLabel(text = "Q", hint = "@", y = 4, hintSize = 65, bold = true)
        val style = KeycapStyle(label = label)
        assertEquals(label.copy(hint = ""), style.withoutHints(true, "1").label)
        assertSame(style, style.withoutHints(false))
        assertEquals("@", style.label?.hint)
        assertEquals(1f, KeycapStyle(label = KeycapLabel(hint = "1")).withoutHints(true).label?.nativeTextScale)
    }
}
