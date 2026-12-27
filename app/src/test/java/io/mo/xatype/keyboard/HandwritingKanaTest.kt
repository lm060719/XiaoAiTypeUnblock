package io.mo.xatype.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HandwritingKanaTest {
    private val host = listOf("人", "入", "八")

    @Test fun preservesFirstChoiceAndOffersBothScriptsForSharedShape() {
        val stroke = intArrayOf(20, 60, 30, 50, 49, 30, 58, 32, 110, 82)
        val result = HandwritingKana.merge(host + "へ", listOf(stroke))
        assertEquals(listOf("人", "へ", "ヘ"), result.take(3))
        assertEquals(1, result.count { it == "へ" })
        assertEquals(host, result.filter { it in host })
    }

    @Test fun offersSmallTsuAlongsideFullSize() {
        val result = HandwritingKana.merge(host, listOf(intArrayOf(0, 40, 48, 28, 70, 30, 80, 45, 72, 65, 40, 85)))
        assertTrue("つ" in result && "っ" in result)
    }

    @Test fun recognizesVoicingMarks() {
        val ka = listOf(intArrayOf(5, 33, 63, 30, 54, 80, 43, 74), intArrayOf(33, 10, 23, 56, 2, 83))
        assertEquals("カ", HandwritingKana.merge(host, ka)[1])
        assertEquals("ガ", HandwritingKana.merge(host, ka + intArrayOf(60, 7, 73, 21) + intArrayOf(80, 1, 91, 14))[1])
        val pa = listOf(intArrayOf(24, 44, 6, 76), intArrayOf(47, 39, 75, 79),
            intArrayOf(76, 2, 88, 12, 77, 22, 66, 11, 76, 2))
        assertEquals("パ", HandwritingKana.merge(host, pa)[1])
    }

    @Test fun ignoresTapsAndUnsupportedStrokeCounts() {
        assertEquals(host, HandwritingKana.merge(host, listOf(intArrayOf(1, 2, 1, 2))))
        assertEquals(host, HandwritingKana.merge(host, List(7) { intArrayOf(0, 0, 10, 10) }))
    }
}
