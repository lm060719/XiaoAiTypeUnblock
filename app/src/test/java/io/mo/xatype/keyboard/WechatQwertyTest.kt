package io.mo.xatype.keyboard

import org.junit.Assert.*
import org.junit.Test

class WechatQwertyTest {
    @Test fun numberRowReservesSpaceOnlyWithPortraitShortcutLabels() {
        assertEquals(6, WechatQwerty.letterY(false, numberRow = true))
        assertEquals(0, WechatQwerty.letterY(true))
        assertEquals(-6, WechatQwerty.letterY(true, numberRow = true))
        val style = KeycapStyle(label = KeycapLabel(KeycapText.CUSTOM, -1, text = "Z", hint = "@"))
        val label = WechatQwerty.arrange(style, shortcutLabels = true, numberRow = true).label!!
        assertEquals(-6, label.y)
        assertEquals(WechatQwerty.HINT_Y, label.hintY)
    }

    @Test fun cornerHintsRequireNumberRowAndPreserveMainLabel() {
        val label = KeycapLabel(text = "S", hint = "!", x = 3, y = -4)
        val style = KeycapStyle(label = label)
        assertSame(style, WechatQwerty.arrange(style, cornerHints = true, stack = false))
        assertSame(style, WechatQwerty.arrange(style, numberRow = true, stack = false))
        val corner = label.copy(hintX = -27, hintY = -34)
        assertEquals(corner, WechatQwerty.arrange(style, numberRow = true,
            cornerHints = true, stack = false).label)
        assertEquals(corner.copy(x = 0, y = -6), WechatQwerty.arrange(style,
            shortcutLabels = true, numberRow = true, cornerHints = true).label)
    }

    @Test fun onlySingleLettersOnQwerty() {
        for (layout in KeycapLayout.entries) {
            for (letter in "aQzM") assertEquals(layout == KeycapLayout.QWERTY,
                WechatQwerty.applies(layout, "CHAR", letter.toString()))
        }
        for (other in listOf("123", "，", "AB", "", " ")) {
            assertFalse(WechatQwerty.applies(KeycapLayout.QWERTY, "CHAR", other))
        }
        assertFalse(WechatQwerty.applies(KeycapLayout.QWERTY, "SHIFT", "X"))
    }

    @Test fun onlyOffsetsChange() {
        val label = KeycapLabel(KeycapText.CUSTOM, -123, hintColor = -456, text = "Z",
            hint = "@", font = 2, bold = true, size = 132, x = 8)
        val base = KeycapStyle(background = KeycapBackground(KeycapFill.SOLID),
            pressed = KeycapBackground(KeycapFill.CLEAR), label = label)
        assertEquals(base.copy(label = label.copy(x = 0, y = 6, hintX = 0, hintY = -31)),
            WechatQwerty.arrange(base))
        assertEquals(base.copy(label = label.copy(x = 0, y = 0, hintX = 0, hintY = -31)),
            WechatQwerty.arrange(base, shortcutLabels = true))
        for (other in listOf(null, label.copy(hidden = true), label.copy(icon = "icon"),
            label.copy(hint = ""))) {
            val style = base.copy(label = other)
            assertSame(style, WechatQwerty.arrange(style))
        }
    }
}
