package io.mo.xatype.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class KeycapStylesTest {
    @Test
    fun editingSelectedShapesUsesEachKeysOwnEffectiveGeometryAndKeepsOtherProperties() {
        val q = "QWERTY:113"
        val w = "QWERTY:119"
        val enter = "QWERTY:-6"
        val letterGroup = KeycapShape(KeycapOutline.ROUNDED, KeycapEdges(20, 25, 30, 35))
        val functionGroup = KeycapShape(KeycapOutline.CUT, insets = KeycapInsets(top = 17, left = 14))
        val label = KeycapLabel(KeycapText.CUSTOM, 0xff222222.toInt())
        val image = KeycapBackground(KeycapFill.IMAGE, image = "a".repeat(64),
            slice = KeycapImageSlice(300, 200, 1100, 2400))
        val styles = KeycapStyles()
            .with(KeycapStyles.LETTERS, KeycapStyle(shape = letterGroup))
            .with(KeycapStyles.FUNCTIONS, KeycapStyle(shape = functionGroup))
            .with(q, KeycapStyle(background = image, label = label))
            .with(w, KeycapStyle(shape = KeycapShape(KeycapOutline.OVAL)))
            .with(enter, KeycapStyle(pressed = KeycapBackground(KeycapFill.CLEAR)))
        val selection = linkedMapOf(q to true, enter to false)

        val edited = styles.editShapes(selection) { shape ->
            checkNotNull(shape).copy(insets = shape.insets.copy(right = 12))
        }

        assertEquals(styles.get(q).copy(shape = letterGroup.copy(insets = KeycapInsets(right = 12))), edited.get(q))
        assertEquals(styles.get(enter).copy(shape = functionGroup.copy(insets = functionGroup.insets.copy(right = 12))),
            edited.get(enter))
        assertEquals(styles.get(w), edited.get(w))
        assertEquals(styles, edited.editShapes(selection) { null })
    }

    @Test
    fun individualPropertiesInheritIndependentlyAndResetToGroup() {
        val id = "QWERTY:113"
        val groupShape = KeycapShape(KeycapOutline.CUT, KeycapEdges(0, 35, 100, 70))
        val group = KeycapStyle(shape = groupShape, background = KeycapBackground(KeycapFill.SOLID, 0xffe6d9bb.toInt()),
            label = KeycapLabel(KeycapText.CUSTOM, 0xff222222.toInt()))
        val individual = KeycapStyle(background = KeycapBackground(KeycapFill.CLEAR))
        val styles = KeycapStyles().with(KeycapStyles.LETTERS, group).with(id, individual)

        assertEquals(group.copy(background = individual.background), styles.resolve(id, letter = true))
        assertEquals(KeycapStyle(), styles.resolve("QWERTY:-2", letter = false))
        assertEquals(group, styles.with(id, KeycapStyle()).resolve(id, letter = true))
    }

    @Test
    fun imagesAndCropRoundTripAcrossBothStatesAndShareAnAsset() {
        val id = "QWERTY:113"
        val image = "a".repeat(64)
        val background = KeycapBackground(KeycapFill.IMAGE, image = image, opacity = 61,
            fillBounds = false, zoom = 250, x = -43, y = 99)
        val individual = KeycapStyle(KeycapShape(KeycapOutline.OVAL, insets = KeycapInsets(5, 7, 3, 11)),
            background, background.copy(zoom = 101), KeycapLabel(KeycapText.AUTO, outline = true))
        val styles = KeycapStyles().with(id, individual)

        assertEquals(styles, KeycapStyles.parse(styles.encode()))
        assertEquals(setOf(image), styles.imageIds())
    }

    @Test
    fun invalidAssetAndCropAreRejectedAndLocalSettingsFallBack() {
        val traversal = """{"QWERTY:113":{"background":{"fill":"IMAGE","image":"../other.png"}}}"""
        val zoom = """{"QWERTY:113":{"background":{"fill":"CLEAR","zoom":999}}}"""
        for (raw in listOf(traversal, zoom)) {
            assertTrue(runCatching { KeycapStyles.parse(raw) }.isFailure)
            assertEquals(KeycapStyles(), KeycapStyles.decode(raw))
        }
    }

    @Test
    fun hostAndPreviewUseMatchingLogicalKeyIdentifiers() {
        assertEquals(KeycapKeys.id(KeycapLayout.QWERTY, 'q'.code, "CHAR"),
            KeycapKeys.id(KeycapLayout.QWERTY, 'Q'.code, "CHAR"))
        assertEquals(KeycapKeys.id(KeycapLayout.QWERTY, ','.code, "CHAR"),
            KeycapKeys.id(KeycapLayout.QWERTY, '，'.code, "CHAR"))
        assertEquals("T9:-6", KeycapKeys.id(KeycapLayout.T9, PositionKeyCode.ENTER, "ENTER"))
        assertEquals(null, KeycapKeys.id(KeycapLayout.T9, -999, "GAP"))
        val zero = KeycapKeys.rows(KeycapLayout.T9) { null }.flatten().filterNotNull().first { it.label == "0" }
        assertEquals("T9:48", KeycapKeys.id(KeycapLayout.T9, zero.id, ""))
    }

    @Test
    fun collageSharesOneAssetAndKeepsEachKeysOwnShapeAndPressStyle() {
        val layout = KeycapLayout.QWERTY
        val cells = KeycapCollage.cells(layout, KeycapKeys.rows(layout) { null })
        val image = "c".repeat(64)
        val backgrounds = KeycapCollage.backgrounds(cells, image, 1440, 960, KeycapCollage.Framing())
        val q = "QWERTY:113"
        val w = "QWERTY:119"
        val qSlice = checkNotNull(backgrounds.getValue(q).slice)
        val wSlice = checkNotNull(backgrounds.getValue(w).slice)
        val spaceSlice = checkNotNull(backgrounds.getValue("QWERTY:32").slice)
        assertEquals(35, backgrounds.size)
        assertTrue(qSlice.right < wSlice.left)
        assertEquals(qSlice.top, wSlice.top)
        assertTrue(spaceSlice.right - spaceSlice.left > (qSlice.right - qSlice.left) * 2)
        assertTrue(spaceSlice.top > qSlice.bottom)

        val original = KeycapStyle(shape = KeycapShape(KeycapOutline.OVAL),
            pressed = KeycapBackground(KeycapFill.SOLID, 0xffff0000.toInt()))
        val unrelated = KeycapStyle(label = KeycapLabel(KeycapText.AUTO))
        val updated = KeycapStyles().with(q, original).with("T9:50", unrelated).withBackgrounds(backgrounds)
        val decoded = KeycapStyles.parse(updated.encode())
        assertEquals(original.copy(background = backgrounds[q]), decoded.get(q))
        assertEquals(unrelated, decoded.get("T9:50"))
        assertEquals(setOf(image), decoded.imageIds())
        val shift = "QWERTY:${PositionKeyCode.SHIFT}"
        val separator = "QWERTY:${PositionKeyCode.SEPARATOR}"
        assertEquals(backgrounds[shift], decoded.resolve(separator, letter = false).background)
        val customSeparator = KeycapStyle(background = KeycapBackground(KeycapFill.CLEAR),
            label = KeycapLabel(KeycapText.CUSTOM))
        val replaced = KeycapStyles().with(separator, customSeparator).withBackgrounds(backgrounds)
        assertEquals(customSeparator.copy(background = backgrounds[shift]), replaced.get(separator))
    }

    @Test
    fun collageCropIsInBoundsAndRespondsToZoomAndPan() {
        val layout = KeycapLayout.QWERTY
        val rows = KeycapKeys.rows(layout) { null }
        val cells = KeycapCollage.cells(layout, rows)
        val image = "c".repeat(64)
        val left = KeycapCollage.backgrounds(cells, image, 720, 1440,
            KeycapCollage.Framing(fullImage = false, zoom = 400, x = -100, y = -100))
        val right = KeycapCollage.backgrounds(cells, image, 720, 1440,
            KeycapCollage.Framing(fullImage = false, zoom = 400, x = 100, y = 100))
        val first = cells.first().id
        val a = checkNotNull(left.getValue(first).slice)
        val b = checkNotNull(right.getValue(first).slice)
        assertTrue(a.right < b.left)
        assertTrue(a.bottom < b.top)
        assertTrue(right.values.all { background ->
            checkNotNull(background.slice).values().all { it in 0..KeycapImageSlice.SCALE }
        })
        val malformed = """{"QWERTY:113":{"background":{"fill":"IMAGE","image":"$image","slice":[30,0,5,10000]}}}"""
        assertTrue(runCatching { KeycapStyles.parse(malformed) }.isFailure)
    }
}
