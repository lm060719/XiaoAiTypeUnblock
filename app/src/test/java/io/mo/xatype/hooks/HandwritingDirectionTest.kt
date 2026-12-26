package io.mo.xatype.hooks

import io.mo.xatype.keyboard.handwritingCandidate
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HandwritingDirectionTest {
    @Test fun toolbarAcceptsOneUnicodeCharacterWhileSwipeStillSupportsPhrases() {
        assertTrue(handwritingCandidate("字", true))
        assertTrue(handwritingCandidate("𠮷", true))
        assertFalse(handwritingCandidate("手写", true))
        assertFalse(handwritingCandidate(" ", true))
        assertTrue(handwritingCandidate("手写", false))
    }

    @Test fun bothVerticalDirectionsIncludeTheDiagonalBoundary() {
        for (dy in listOf(-50f, 50f)) {
            assertTrue(verticalStroke(0f, dy))
            assertTrue(verticalStroke(-50f, dy))
            assertTrue(verticalStroke(50f, dy))
            assertFalse(verticalStroke(-51f, dy))
            assertFalse(verticalStroke(51f, dy))
        }
    }
}
