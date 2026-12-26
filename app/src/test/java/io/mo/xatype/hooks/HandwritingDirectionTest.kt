package io.mo.xatype.hooks

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HandwritingDirectionTest {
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
