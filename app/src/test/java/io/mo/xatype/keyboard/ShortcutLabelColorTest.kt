package io.mo.xatype.keyboard

import org.junit.Assert.assertEquals
import org.junit.Test

class ShortcutLabelColorTest {
    @Test fun followKeyRetainsNativeAlpha() {
        assertEquals(0x66334455, ShortcutLabelColor.resolve(0x66334455, -1, 100))
        assertEquals(0x33334455, ShortcutLabelColor.resolve(0x66334455, -1, 50))
    }

    @Test fun customRgbHasIndependentOpacity() {
        assertEquals(0x80ffffff.toInt(), ShortcutLabelColor.resolve(0x66000000, 0xffffff, 50))
        assertEquals(0xff000000.toInt(), ShortcutLabelColor.resolve(-1, 0, 100))
    }

    @Test fun artworkStartsOpaqueAndCanFadeCompletely() {
        assertEquals(0xff334455.toInt(), ShortcutLabelColor.resolve(0x66334455, -1, 100, true))
        assertEquals(0x40334455, ShortcutLabelColor.resolve(0x66334455, -1, 25, true))
        assertEquals(0, ShortcutLabelColor.resolve(-1, 0x123456, 0, true) ushr 24)
    }
}
