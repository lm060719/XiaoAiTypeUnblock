package io.mo.xatype.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HandwritingPinyinTest {
    @Test fun onlyLeadingHanGetsAReading() {
        assertTrue(HandwritingPinyin.startsWithHan("中国"))
        assertTrue(HandwritingPinyin.startsWithHan("𠀀"))
        for (word in listOf("", "123", "A中", "。", "🙂")) assertFalse(HandwritingPinyin.startsWithHan(word))
    }

    @Test fun firstSyllableKeepsToneAndDropsUnconvertedText() {
        assertEquals("zhōng", HandwritingPinyin.syllable("zhōng guó"))
        assertEquals("nü", HandwritingPinyin.syllable("nv"))
        assertEquals(null, HandwritingPinyin.syllable("𠀀"))
    }

    @Test fun phraseOverridesUseTheFirstCharacterOnly() {
        val reader = HandwritingPinyin { error("unexpected dictionary lookup") }
        assertEquals("cháng", reader.firstSyllable("长江大桥"))
        assertEquals("zhǎng", reader.firstSyllable("长大"))
        assertEquals("chóng", reader.firstSyllable("重新"))
        assertEquals("háng", reader.firstSyllable("行业"))
    }

    @Test fun fallbackPrefersFirstReadingAndSkipsPhrases() {
        val entries = HandwritingPinyin.singleCharacters(sequenceOf(
            "长\tchang\t3", "长\tzhang\t2", "重庆\tchong qing\t1", "女\tnv\t1"))
        assertEquals(mapOf('长'.code to "chang", '女'.code to "nv"), entries)
    }
}
