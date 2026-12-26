package io.mo.xatype.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LanguageCycleTest {
    private val packs = mapOf(KeyboardChoice.JAPANESE to "日本語")
    private fun cycle(mode: String, selected: KeyboardChoice, previous: String = "PINYIN",
                      chinese: KeyboardChoice = KeyboardChoice.PINYIN) =
        checkNotNull(LanguageCycle.create(mode, selected, previous, chinese, packs))

    @Test fun tapCyclesThroughEnglishAndJapaneseBackToChinese() {
        val cn = cycle("PINYIN", KeyboardChoice.KEYBOARD18)
        val en = cycle(cn.next.mode, cn.next.choice)
        val ja = cycle(en.next.mode, en.next.choice, chinese = en.options.first().choice)
        assertEquals(listOf("中文", "英文", "日本語"), listOf(cn, en, ja).map { it.options[it.current].label })
        assertEquals(cn.options.first(), ja.next)
    }

    @Test fun nativeChineseModeSurvivesEnglishAndJapanese() {
        for (mode in listOf("T9", "SHUANGPIN", "STROKE", "HANDWRITING")) {
            val cn = cycle(mode, KeyboardChoice.PINYIN)
            val en = cycle("ENGLISH", cn.next.choice, cn.options.first().mode)
            val ja = cycle("PINYIN", en.next.choice, en.options.first().mode)
            assertEquals(mode, ja.next.mode)
        }
    }

    @Test fun disabledPacksAndUnknownModesLeaveNativeKeyAlone() {
        val cn = KeyboardChoice.PINYIN
        assertNull(LanguageCycle.create("ENGLISH", cn, "PINYIN", cn, emptyMap()))
        assertNull(LanguageCycle.create("UNKNOWN", cn, "PINYIN", cn, packs))
    }

    @Test fun slidingBackAcrossTheBoundaryRequiresDeliberateMovement() {
        val en = cycle("ENGLISH", KeyboardChoice.PINYIN)
        assertEquals(1, en.indexAt(164f, 240, 1, 8))
        assertEquals(2, en.indexAt(170f, 240, 1, 8))
        assertEquals(2, en.indexAt(155f, 240, 2, 8))
        assertEquals(1, en.indexAt(150f, 240, 2, 8))
        assertEquals(0, en.indexAt(20f, 240, 2, 8))
    }

    @Test fun verticalDragStartsOnlyWhenFingerReachesMenu() {
        val cycle = cycle("ENGLISH", KeyboardChoice.PINYIN)
        assertEquals(1, cycle.indexAt(165f, 144, 1, 8))
        assertEquals(2, cycle.indexAt(120f, 144, 1, 8))
        assertEquals(1, cycle.indexAt(72f, 144, 2, 8))
        assertEquals(0, cycle.indexAt(24f, 144, 1, 8))
        assertEquals(1, cycle.indexAt(72f, 144, 0, 8))
    }

    @Test fun sliderUsesActualPopupHeightAndKeepsSelectionBelowMenu() {
        val cycle = cycle("ENGLISH", KeyboardChoice.SHAPE)
        assertEquals(listOf(0, 0, 1, 1, 2, 1), listOf(-1, 79, 80, 159, 160, 241).map {
            cycle.indexAt(it.toFloat(), 240, cycle.current, 0)
        })
        assertEquals(KeyboardChoice.SHAPE, cycle.options.first().choice)
    }
}
