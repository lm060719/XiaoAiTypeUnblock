package io.mo.xatype.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class KeycapContourTest {
    private val box = KeycapContour.rectangle

    @Test
    fun insertOnClosingEdgeDragInBothAxesAndRemove() {
        val added = checkNotNull(box.insertAfter(3))
        assertEquals(ContourPoint(0, 500), added.points.last())
        val concave = checkNotNull(added.move(4, 630, 275)).toggleSmooth(4)
        assertEquals(ContourPoint(630, 275, true), concave.points.last())
        assertEquals(box, concave.remove(4))
        assertEquals(ContourPoint(0, 870, true), concave.move(4, -100, 870)?.points?.last())
        assertNull(concave.move(4, -100, 1400))
    }

    @Test
    fun rejectsCrossingsCollapsedEdgesAndExcessPoints() {
        val notch = checkNotNull(box.insertAfter(0))
        assertNull(notch.move(1, 500, 1000))
        assertNull(notch.move(1, 2, 2))
        assertNull(checkNotNull(box.remove(0)).remove(1))
        val crossed = intArrayOf(0,0,0, 1000,650,0, 800,0,0, 0,1000,0)
        assertThrows(IllegalArgumentException::class.java) { KeycapContour.fromCoordinates(crossed) }
        var contour = box
        repeat(2) {
            for (i in contour.points.indices.reversed()) contour = checkNotNull(contour.insertAfter(i))
        }
        assertEquals(KeycapContour.MAX_POINTS, contour.points.size)
        assertNull(contour.insertAfter(0))
    }

    @Test
    fun groupedFreeformAndIndividualInsetsRoundTripWithoutChangingOtherProperties() {
        val key = "QWERTY:113"
        val second = "QWERTY:119"
        val group = KeycapStyle(shape = KeycapShape(insets = KeycapInsets(left = 11)))
        val individual = KeycapStyle(shape = KeycapShape(KeycapOutline.CUT, insets = KeycapInsets(top = 19)),
            background = KeycapBackground(KeycapFill.SOLID), label = KeycapLabel(KeycapText.AUTO))
        val styles = KeycapStyles().with(KeycapStyles.LETTERS, group).with(second, individual)
        assertFalse(styles.encode().contains("points"))
        assertEquals(styles, KeycapStyles.parse(styles.encode()))
        val contour = checkNotNull(box.move(0, 100, 300)).toggleSmooth(0)
        val updated = styles.editShapes(mapOf(key to true, second to true)) {
            checkNotNull(it).copy(outline = KeycapOutline.FREEFORM, contour = contour)
        }
        val saved = KeycapStyles.parse(updated.encode())
        assertEquals(updated, saved)
        assertEquals(group, saved.get(KeycapStyles.LETTERS))
        assertEquals(11, saved.get(key).shape?.insets?.left)
        assertEquals(individual.copy(shape = individual.shape!!.copy(outline = KeycapOutline.FREEFORM,
            contour = contour)), saved.get(second))
    }

    @Test
    fun rejectsMissingMalformedAndOutOfBoundsImportedPoints() {
        for (extra in listOf("", ""","points":[1,2,3]""", ""","points":[0,0,2,1000,0,0,0,1000,0]""",
            ""","points":[0,0,0,1001,0,0,0,1000,0]""")) {
            val raw = """{"letters":{"shape":{"outline":"FREEFORM","corners":[0,0,0,0],"insets":[0,0,0,0]$extra}}}"""
            assertThrows(Exception::class.java) { KeycapStyles.parse(raw) }
            assertEquals(KeycapStyles(), KeycapStyles.decode(raw))
        }
    }
}
