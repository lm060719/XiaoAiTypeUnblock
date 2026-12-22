package io.mo.xatype.hooks

import org.junit.Assert.assertEquals
import org.junit.Test

class TextEditBoundsTest {
    @Test fun fullWindowUsesOnlyKeyboardBelowInset() {
        assertEquals(1159, TextEditBounds.height(2825, 1666, 3200, 1120))
    }

    @Test fun missingOrInvalidInsetsCannotExpandToFullScreen() {
        for (top in listOf(null, 0, -1, 1, 2825)) {
            assertEquals(1120, TextEditBounds.height(2825, top, 3200, 1120))
        }
        assertEquals(720, TextEditBounds.height(1080, null, 1080, 1120))
    }

    @Test fun compactKeyboardKeepsOwnHeight() {
        assertEquals(840, TextEditBounds.height(840, 0, 3200, 1120))
    }
}
