package io.mo.xatype.hooks

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ClipboardSearchTest {
    private val table = mapOf('小'.code to "xiao", '米'.code to "mi")

    @Test fun hiddenKeyboardUsesClipboardPosition() {
        // 1722 screen pixels minus the 169 px offset of the IME window.
        for (inset in listOf(null, 0, 3031, 2825, 1553)) {
            assertEquals(1553, clipboardSearchTop(1722 - 169, inset, 3031, 296))
        }
        assertEquals(1400, clipboardSearchTop(1553, 1400, 3031, 296))
        assertEquals(1553, clipboardSearchTop(0, 1553, 3031, 296))
        assertEquals(null, clipboardSearchTop(120, 0, 3031, 296))
    }

    @Test fun mixedText() {
        for (key in listOf("xiaomi", "xm14", "mi14", "14pro", "小米", "")) {
            assertTrue(key, clipboardMatches("小米14Pro", key) { table })
        }
        assertFalse(clipboardMatches("小 米", "xm") { table })
    }

    @Test fun nativeKeyboardQueries() {
        for (key in listOf("小米14", "米14PRO", "XIAOMI", "XM14")) {
            assertTrue(key, clipboardMatches("小米14Pro", normalizeClipboardQuery(key)) { table })
        }
        assertFalse(clipboardMatches("小米14Pro", "小麦") { table })
    }

    @Test fun longTextAcrossBufferBoundary() {
        for (key in listOf("xm", "xiaomi")) {
            assertTrue(clipboardMatches("a".repeat(508) + "小米", key) { table })
        }
    }

    @Test fun simpleQueriesSkipDictionary() {
        assertTrue(clipboardMatches("小米ABC", "abc") { error("unexpected lookup") })
        assertFalse(clipboardMatches("小米", "123") { error("unexpected lookup") })
    }
}
