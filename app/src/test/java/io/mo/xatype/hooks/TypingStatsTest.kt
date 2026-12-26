package io.mo.xatype.hooks

import android.text.InputType
import io.mo.xatype.provider.TypingStats
import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test

class TypingStatsTest {
    @Test fun countsCommittedCharacters() {
        assertEquals(6, TypingCount.characters("你好 A1🙂！\n\t\u200b\u00a0"))
        assertEquals(0, TypingCount.characters(""))
    }

    @Test fun passwordsAreExcluded() {
        for (variation in listOf(InputType.TYPE_TEXT_VARIATION_PASSWORD,
            InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD, InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD)) {
            assertFalse(TypingCount.allowed(InputType.TYPE_CLASS_TEXT or variation or InputType.TYPE_TEXT_FLAG_MULTI_LINE))
        }
        assertFalse(TypingCount.allowed(InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD))
        assertTrue(TypingCount.allowed(InputType.TYPE_CLASS_TEXT))
        assertTrue(TypingCount.allowed(InputType.TYPE_CLASS_NUMBER))
    }

    @Test fun calendarBoundaries() {
        val days = mapOf("2025-01-01" to 1L, "2025-12-28" to 2L, "2025-12-29" to 4L,
            "2026-01-01" to 8L, "2026-01-04" to 16L, "2026-01-05" to 32L)
        assertEquals(TypingStats.Counts(8, 28, 56, 63), TypingStats.counts(LocalDate.parse("2026-01-01"), days))
        assertEquals(TypingStats.Counts(0, 28, 6, 63), TypingStats.counts(LocalDate.parse("2025-12-31"), days))
        assertEquals(TypingStats.Counts(32, 32, 56, 63), TypingStats.counts(LocalDate.parse("2026-01-05"), days))
        assertEquals(TypingStats.Counts(0, 0, 0, 0), TypingStats.counts(LocalDate.now(), emptyMap<String, Long>()))
    }
}
