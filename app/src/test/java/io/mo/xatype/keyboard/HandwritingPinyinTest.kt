package io.mo.xatype.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HandwritingPinyinTest {
    @Test fun nativeTipUsesOriginalIndexOfFirstVisibleCandidate() {
        val result = handwritingResult(listOf(null, "手写", "字", "字", "子"), true) { index ->
            if (index == 2) " zì " else "shǒu"
        }
        assertEquals(HandwritingResult(listOf("字", "子"), "zì"), result)
    }

    @Test fun tipFailureKeepsWordsAndNonHanSkipsLookup() {
        val words = listOf("长江", "长")
        assertEquals(HandwritingResult(words), handwritingResult(words, false) { error("no tip API") })
        assertEquals(HandwritingResult(words), handwritingResult(words, false) { " " })
        var calls = 0
        val result = handwritingResult(listOf("1", "一"), true) {
            calls++
            "yī"
        }
        assertEquals(0, calls)
        assertEquals(null, result.tip)
    }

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
