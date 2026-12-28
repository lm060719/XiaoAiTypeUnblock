package io.mo.xatype.hooks

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class BottomIconsTest {
    private val black = 0xff000000.toInt()
    private val white = 0xffffffff.toInt()

    @Test fun modernStripDoesNotTintTheWindowTwice() {
        val tint = 0x66ffffff
        val keyboard = KeyboardContrast.opaqueOver(tint, black)
        assertEquals(0xff666666.toInt(), keyboard)
        assertEquals(keyboard, KeyboardContrast.opaqueOver(modernBottomBarOverlay(tint), keyboard))
        assertEquals(0, modernBottomBarOverlay(0x66000000))
        assertEquals(0, modernBottomBarOverlay(0))
        assertEquals(black, modernBottomBarOverlay(black))
    }

    @Test fun transparentStripFollowsSelectedProfile() {
        assertEquals(white, BottomIcons.resolve(0, true, null).normal)
        assertEquals(black, BottomIcons.resolve(0, false, null).normal)
    }

    @Test fun solidStripOverridesProfileAndRejectsSimilarText() {
        assertEquals(white, BottomIcons.resolve(black, false, 0xff282828.toInt()).normal)
        assertEquals(black, BottomIcons.resolve(white, true, 0xffeeeeee.toInt()).normal)
        assertEquals(black, BottomIcons.resolve(white, false, 0x22000000).normal)
    }

    @Test fun translucentStripUsesCompositedSurface() {
        assertEquals(white, BottomIcons.resolve(0xcc000000.toInt(), false, null).normal)
        assertEquals(black, BottomIcons.resolve(0xccffffff.toInt(), true, null).normal)
    }

    @Test fun keepsReadableTintAndProtectsPressedState() {
        val blue = 0xff003366.toInt()
        val icons = BottomIcons.resolve(white, false, blue)
        assertEquals(blue, icons.normal)
        assertNotEquals(icons.normal, icons.pressed)
        // Gray is readable at full opacity but fades too far when pressed.
        assertEquals(black, BottomIcons.resolve(white, false, 0xff909090.toInt()).pressed)
    }
}
