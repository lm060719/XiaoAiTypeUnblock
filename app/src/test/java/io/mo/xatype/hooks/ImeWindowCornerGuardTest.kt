package io.mo.xatype.hooks

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ImeWindowCornerGuardTest {
    @Test fun foldableSkipsBothReportedAndFallbackRadii() {
        assertEquals(0f, ImeWindowCornerGuard.resolveBottomRadius(true, 140, 140))
        assertEquals(0f, ImeWindowCornerGuard.resolveBottomRadius(true, 0, 0))
    }

    @Test fun asymmetricCornersAreNeverMirrored() {
        assertEquals(0f, ImeWindowCornerGuard.resolveBottomRadius(false, 0, 140))
        assertEquals(0f, ImeWindowCornerGuard.resolveBottomRadius(false, 140, 32))
    }

    @Test fun conventionalDisplayKeepsSymmetricRadiusAndResourceFallback() {
        assertEquals(80f, ImeWindowCornerGuard.resolveBottomRadius(false, 80, 80))
        assertNull(ImeWindowCornerGuard.resolveBottomRadius(false, 0, 0))
    }
}
