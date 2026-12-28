package io.mo.xatype.keyboard

import io.mo.xatype.keyboard18.Keyboard14Keys
import io.mo.xatype.keyboard18.Keyboard18Keys
import io.mo.xatype.keyboard18.Keyboard18Style
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class KeycapStylesTest {
    @Test
    fun customLettersFollowShiftWithoutChangingSavedText() {
        val label = KeycapLabel(text = "x", hint = "Y")
        for (caption in listOf("a", "A", "a")) {
            assertEquals(if (caption == "A") "X" else "x", label.displayMain(caption))
            assertEquals(if (caption == "A") "Y" else "y", label.displayHint(caption))
        }
        assertEquals("x", label.text)
        assertEquals("Y", label.hint)
    }

    @Test
    fun hintOnlyUsesLiveCaptionAndKeepsSymbolsAndWords() {
        val label = KeycapLabel(hint = "!")
        assertEquals("A", label.displayMain("A"))
        assertEquals("a", label.displayMain("a"))
        assertEquals("!", label.displayHint("A"))
        assertEquals("Go", label.copy(text = "Go").displayMain("a"))
        assertEquals("x", label.copy(text = "x").displayMain("ABC"))
        assertEquals("x", label.copy(text = "x").displayMain("1"))
    }


    @Test
    fun groupedHostLettersResolveEditorHighlightsAndShadows() {
        val background = KeycapBackground(KeycapFill.SOLID, light = 85, depth = 32, depthAngle = 225)
        for ((layout, keys) in listOf(KeycapLayout.KEYBOARD18 to Keyboard18Keys, KeycapLayout.KEYBOARD14 to Keyboard14Keys)) {
            val preview = KeycapKeys.rows(layout) { null }.flatten().filterNotNull()
            for (group in keys.groups) {
                val key = preview.single { it.label == group.uppercase() }
                val saved = checkNotNull(KeycapKeys.id(layout, key.id, ""))
                val styles = KeycapStyles().with(saved, KeycapStyle(background = background))
                val code = keys.hostCode(group)
                val caption = Keyboard18Style.label(group, true)
                val id = checkNotNull(KeycapKeys.id(layout, code, "CHAR", caption))
                assertEquals(background, styles.resolve(id, KeycapKeys.letter(layout, code, caption)).background)
                assertEquals(saved, KeycapKeys.id(layout, keys.code(group), "CHAR", caption))
                assertEquals("${layout.name}:$code", KeycapKeys.id(layout, code, "CHAR", code.toChar().toString()))
            }
        }
    }

    @Test
    fun batchFontKeepsIndividualLegendsAndInheritedColors() {
        val q = "QWERTY:113"
        val enter = "QWERTY:-6"
        val inherited = KeycapLabel(hint = "1", bold = true)
        val icon = KeycapLabel(icon = "a".repeat(64), size = 125, x = 8)
        val original = KeycapStyles()
            .with(KeycapStyles.LETTERS, KeycapStyle(label = inherited, mainColor = -42))
            .with(enter, KeycapStyle(label = icon, shape = KeycapShape()))
        val edited = original.editKeys(listOf(q, enter), { it }, { original.resolve(it, it == q) }) { local, resolved ->
            local.editLabel(resolved) { it.copy(font = 2) }
        }
        assertEquals(KeycapStyle(label = inherited.copy(font = 2), mainColor = -42), edited.get(q))
        assertEquals(original.get(enter).copy(label = icon.copy(font = 2)), edited.get(enter))
        assertEquals(original.resolve("QWERTY:119", true), edited.resolve("QWERTY:119", true))
        assertEquals(edited, KeycapStyles.parse(edited.encode()))
    }

    @Test
    fun batchOpacityKeepsSlicesAndPressedBackgroundsIndependent() {
        val q = "QWERTY:113"
        val enter = "QWERTY:-6"
        val image = KeycapBackground(KeycapFill.IMAGE, image = "b".repeat(64),
            slice = KeycapImageSlice(50, 100, 800, 900), zoom = 135)
        val solid = KeycapBackground(KeycapFill.SOLID, color = -123, border = 3)
        val original = KeycapStyles()
            .with(KeycapStyles.LETTERS, KeycapStyle(background = image))
            .with(enter, KeycapStyle(background = solid, pressed = image, label = KeycapLabel(text = "回车")))
        val keys = listOf(q, enter)
        val edited = original.editKeys(keys, { it }, { original.resolve(it, it == q) }) { local, resolved ->
            local.withBackground(false, checkNotNull(resolved.background).copy(opacity = 70))
        }
        assertEquals(KeycapStyle(background = image.copy(opacity = 70)), edited.get(q))
        assertEquals(original.get(enter).copy(background = solid.copy(opacity = 70)), edited.get(enter))
        val pressed = edited.editKeys(keys, { it }, { edited.resolve(it, it == q) }) { local, _ ->
            local.withBackground(true, solid)
        }
        for (id in keys) assertEquals(edited.get(id).copy(pressed = solid), pressed.get(id))
        assertEquals(pressed, KeycapStyles.parse(pressed.encode()))
        val reset = edited.editKeys(keys, { it }, { edited.resolve(it, it == q) }) { local, _ ->
            local.withBackground(false, null)
        }
        assertEquals(original.with(enter, original.get(enter).copy(background = null)), reset)
    }

    @Test
    fun allMainColorsPreserveLabelsAndInheritance() {
        val label = KeycapLabel(KeycapText.AUTO, hint = "!", size = 120, bold = true)
        val single = label.copy(mode = KeycapText.CUSTOM, color = 42, hintColor = 33)
        val original = KeycapStyles().with(KeycapStyles.LETTERS, KeycapStyle(label = label))
            .with("QWERTY:a", KeycapStyle(label = single))
            .with("T9:b", KeycapStyle(shape = KeycapShape()))
        val changed = original.withMainColor(12).withMainColor(0)
        assertEquals(changed, KeycapStyles.parse(changed.encode()))
        assertEquals(single, changed.get("QWERTY:a").label)
        assertEquals(0, changed.get("QWERTY:a").mainColor)
        assertEquals(original.get("T9:b"), changed.get("T9:b"))
        assertEquals(label, changed.resolve("T9:b", true).label)
        assertEquals(0, changed.resolve("T9:b", true).mainColor)
        assertEquals(0, changed.resolve("OTHER:c", false).mainColor)
        for (id in listOf(KeycapStyles.SIDEBAR, KeycapStyles.NUMBER_SIDEBAR,
            KeycapStyles.SYMBOL_GRID, KeycapStyles.SYMBOL_RAIL)) assertEquals(0, changed.get(id).mainColor)
        assertEquals(null, original.get("QWERTY:a").mainColor)
    }

    @Test
    fun mainSizeKeepsNativeTextAcrossDefaultSize() {
        val label = KeycapLabel(KeycapText.CUSTOM, color = 123, outline = true)
        for (size in listOf(30, 85, 99, 100, 101, 200)) {
            assertEquals(size / 100f, label.copy(size = size).nativeTextScale)
        }
        val small = label.copy(size = 85)
        for (custom in listOf(small.copy(hidden = true), small.copy(text = "A"), small.copy(hint = "!"),
            small.copy(icon = "icon"), small.copy(font = 1), small.copy(bold = true), small.copy(x = 1),
            small.copy(y = 1))) assertEquals(null, custom.nativeTextScale)
    }

    @Test
    fun symbolCellsRoundTripWithoutInheritingKeyboardGroups() {
        val base = KeycapStyles(symbolColors = mapOf(SymbolColor.GRID to 0))
            .with(KeycapStyles.LETTERS, KeycapStyle(label = KeycapLabel(hidden = true)))
            .with(KeycapStyles.FUNCTIONS, KeycapStyle(shape = KeycapShape()))
        val grid = KeycapStyles.SYMBOL_GRID
        val rail = KeycapStyles.SYMBOL_RAIL
        assertTrue(base.resolve(grid, true).empty)
        assertTrue(base.resolve(rail, false).empty)
        val edited = base.with(grid, KeycapStyle(background = KeycapBackground(KeycapFill.SOLID, -1)))
            .with(rail, KeycapStyle(label = KeycapLabel(size = 146, bold = true)))
            .editShapes(mapOf(grid to true)) { KeycapShape(insets = KeycapInsets(left = 12)) }
        val restored = KeycapStyles.parse(edited.encode())
        assertEquals(edited, restored)
        assertEquals(base, restored.with(grid, KeycapStyle()).with(rail, KeycapStyle()))
    }

    @Test
    fun t9SymbolKeyUsesLetterStyleOnlyOnNineKeyLayout() {
        val layout = KeycapLayout.T9
        val rows = KeycapKeys.rows(layout) { null }
        val symbols = rows.first().filterNotNull().first()
        assertEquals("@#", symbols.label)
        assertTrue(KeycapKeys.previewLetter(layout, symbols))
        assertTrue(KeycapKeys.letter(layout, -17, "", isCharacter = false))
        assertEquals(false, KeycapKeys.previewLetter(KeycapLayout.OTHER, symbols))
        assertEquals(false, KeycapKeys.previewLetter(layout, rows[2].last()!!))
    }

    @Test
    fun symbolOnlyThemeKeepsTransparentDividersAndResetsCleanly() {
        val theme = KeycapStyles(symbolColors = mapOf(SymbolColor.DIVIDER to 0, SymbolColor.TEXT to -1))
        val restored = KeycapStyles.parse(theme.encode())
        assertEquals(theme, restored)
        assertEquals(KeycapStyles().encode(), restored.copy(symbolColors = emptyMap()).encode())
    }

    @Test
    fun sidebarStylesAreIndependentAfterReloadAndReset() {
        val number = KeycapLayout.OTHER
        val t9 = KeycapStyle(shape = KeycapShape())
        val operators = KeycapStyle(background = KeycapBackground(KeycapFill.CLEAR))
        val original = KeycapStyles().with(KeycapStyles.SIDEBAR, t9)
        assertEquals(false, original.useSidebarPanel(false, number))
        val id = checkNotNull(KeycapKeys.sidebarId(number, '+'.code))
        assertTrue(original.sidebarCell(id, number).empty)
        val saved = KeycapStyles.parse(original.with(KeycapStyles.sidebarId(number), operators).encode())
        assertTrue(saved.useSidebarPanel(false, number))
        assertEquals(operators, saved.sidebarCell(id, number))
        assertEquals(operators, saved.sidebarPanel(number))
        assertEquals(t9, saved.sidebarPanel(KeycapLayout.T9))
        assertEquals(original, saved.with(KeycapStyles.sidebarId(number), KeycapStyle()))
    }

    @Test fun shadowDirectionIsIndependentOfKeyAspectRatio() {
        for ((width, height) in listOf(120f to 40f, 40f to 120f)) {
            val (x, y) = shadowOffset(width, height, 135)
            assertEquals(40f, x, 0.001f)
            assertEquals(x, y, 0.001f)
            assertEquals(width / 2f to height / 2f, shadowOffset(width, height, null))
            for (angle in listOf(0, 360)) {
                val (dx, dy) = shadowOffset(width, height, angle)
                assertEquals(0f, dx, 0.001f)
                assertEquals(-height / 2f, dy, 0.001f)
            }
        }
    }

    @Test fun explicitDiagonalAndLegacyAutomaticShadowRemainDistinct() {
        for (angle in listOf(null, 0, 135, 360)) {
            val bg = KeycapBackground(KeycapFill.SOLID, depth = 32, depthAngle = angle)
            val theme = KeycapStyles().with(KeycapStyles.FUNCTIONS, KeycapStyle(background = bg))
            assertEquals(angle != null, theme.encode().contains("depthAngle"))
            assertEquals(theme, KeycapStyles.parse(theme.encode()))
        }
    }

    @Test
    fun roundedSidebarReplacesNativePanelEvenWithoutCandidates() {
        val plain = KeycapStyles()
        val rounded = plain.with(KeycapStyles.SIDEBAR, KeycapStyle(shape = KeycapShape()))
        assertEquals(false, plain.useSidebarPanel(false, KeycapLayout.T9))
        assertTrue(rounded.useSidebarPanel(false, KeycapLayout.T9))
        assertTrue(rounded.useSidebarPanel(true, KeycapLayout.T9))
        assertEquals(KeycapShape(), rounded.sidebarPanel.shape)
    }

    @Test
    fun sidebarOverridesOnlyT9PunctuationAndKeepsCandidateBackground() {
        val id = checkNotNull(KeycapKeys.t9SidebarId('，'.code))
        val old = KeycapStyle(background = KeycapBackground(KeycapFill.CLEAR))
        val bar = KeycapStyle(shape = KeycapShape(), background = KeycapBackground(KeycapFill.IMAGE,
            image = "c".repeat(64)), label = KeycapLabel(KeycapText.CUSTOM, -42, bold = true))
        val original = KeycapStyles().with(id, old).with(KeycapStyles.FUNCTIONS, old)
        assertTrue(original.resolve(KeycapStyles.SIDEBAR, false).empty)
        val theme = KeycapStyles.parse(original.with(KeycapStyles.SIDEBAR, bar).encode())
        assertTrue(theme.continuousSidebar(KeycapLayout.T9))
        assertEquals(setOf("c".repeat(64)), theme.imageIds())
        assertEquals(bar.copy(label = null), theme.sidebarPanel)
        for (key in KeycapKeys.t9Sidebar) {
            assertEquals(bar, theme.sidebarCell(checkNotNull(KeycapKeys.t9SidebarId(key.id))))
        }
        assertEquals(old, theme.resolve("T9:48", false))
        assertEquals(original, theme.with(KeycapStyles.SIDEBAR, KeycapStyle()))
        assertEquals(old, original.sidebarCell(id))
    }

    @Test
    fun toolbarIconsTransferIndependentlyAndCollectSharedAssetsOnce() {
        val image = "a".repeat(64)
        val theme = KeycapStyles(toolbarIcons = mapOf(ToolbarIcon.APPS to image, ToolbarIcon.EMOJI to image))
        val restored = KeycapStyles.parse(theme.encode())
        assertEquals(theme, restored)
        assertEquals(setOf(image), restored.imageIds())
        assertEquals("", restored.copy(toolbarIcons = emptyMap()).encode())
        assertTrue(runCatching { KeycapStyles.parse(theme.encode().replace(image, "../bad")) }.isFailure)
    }

    @Test
    fun toolbarPanelTransfersWithoutKeysAndValidatesDimensions() {
        val theme = KeycapStyles(toolbar = ToolbarPanel(true, 14, 8, 4, 2, -16, 12))
        val legacy = """{"_keyboard":{"toolbar":{"enabled":true}}}"""
        assertEquals(ToolbarPanel(enabled = true), KeycapStyles.parse(legacy).toolbar)
        assertEquals(theme, KeycapStyles.parse(theme.encode()))
        assertEquals("", KeycapStyles.parse("{}").encode())
        assertTrue(!KeycapStyles.parse("""{"_keyboard":{"bar":{"ICON":-1}}}""").toolbar.enabled)
        for (bad in listOf(ToolbarPanel(radius = 33), ToolbarPanel(horizontal = -1),
                ToolbarPanel(vertical = 13), ToolbarPanel(shadow = 9),
                ToolbarPanel(offsetX = 17), ToolbarPanel(offsetY = -13))) {
            assertTrue(runCatching { KeycapStyles.parse(theme.copy(toolbar = bad).encode()) }.isFailure)
        }
    }

    @Test
    fun materialLabelsAndStickersSurviveThemeTransfer() {
        val icon = "a".repeat(64)
        val sticker = KeySticker("b".repeat(64), angle = -35, flipX = true)
        val style = KeycapStyle(background = KeycapBackground(KeycapFill.SOLID, finish = Finish.GLASS,
            light = 85, depth = 32, depthAngle = 225, edge = -123, border = 3, effect = PressEffect.SPARK),
            pressed = KeycapBackground(KeycapFill.IMAGE, image = icon, patch = 22),
            label = KeycapLabel(text = "ABC", hint = "2", hintColor = -256, hintY = -40, icon = icon, bold = true))
        val theme = KeycapStyles(stickers = listOf(sticker, sticker.copy(x = 10)),
            barColors = mapOf(BarColor.WORD to -1, BarColor.TOP to -3000)).with("T9:2", style)
        assertEquals(theme, KeycapStyles.parse(theme.encode()))
        assertEquals(setOf(icon, sticker.image), theme.imageIds())
        assertTrue(runCatching { KeycapStyles.parse(theme.copy(stickers = List(9) { sticker }).encode()) }.isFailure)
        assertTrue(runCatching { KeycapStyles.parse(theme.encode().replace("\"light\":85", "\"light\":101")) }.isFailure)
        assertTrue(runCatching { KeycapStyles.parse(theme.encode().replace("\"depthAngle\":225", "\"depthAngle\":361")) }.isFailure)
    }

    @Test
    fun artworkCapOpacityAppliesOnlyWhenTheKeyHasNoExplicitFill() {
        val image = KeycapBackground(KeycapFill.IMAGE, image = "a".repeat(64))
        val style = KeycapStyle(background = image, pressed = KeycapBackground(KeycapFill.SOLID),
            label = KeycapLabel(KeycapText.CUSTOM))
        val artwork = KeyboardArtwork(image)
        assertEquals(style, artwork.keyStyle(style))
        assertEquals(KeycapFill.CLEAR, artwork.keyStyle(KeycapStyle()).background?.fill)
        val faded = artwork.copy(keyOpacity = 35).keyStyle(KeycapStyle())
        assertEquals(KeycapFill.NATIVE, faded.background?.fill)
        assertEquals(35, faded.background?.drawingOpacity)
        assertEquals(KeycapLabel(KeycapText.AUTO, outline = true), faded.label)
        assertEquals(60, artwork.copy(overlayOpacity = 60).keyStyle(style).background?.opacity)
        val hidden = artwork.copy(overlayOpacity = 0).keyStyle(style)
        assertEquals(KeycapFill.CLEAR, hidden.background?.fill)
        assertEquals(null, hidden.pressed)
        assertEquals(image, style.background)
    }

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
    fun separatorDoesNotInheritAnArrowBakedIntoShift() {
        val shift = "QWERTY:${PositionKeyCode.SHIFT}"
        val separator = "QWERTY:${PositionKeyCode.SEPARATOR}"
        val blank = KeycapBackground(fill = KeycapFill.IMAGE, image = "a".repeat(64),
            slice = KeycapImageSlice(1250, 0, 2500, 1250))
        val arrow = blank.copy(slice = KeycapImageSlice(2500, 5000, 3750, 6250))
        val theme = KeycapStyles().with(KeycapStyles.FUNCTIONS, KeycapStyle(background = blank))
            .with(shift, KeycapStyle(background = arrow, label = KeycapLabel(hidden = true)))
        assertEquals(blank, theme.resolve(separator, letter = false).background)
        assertEquals(arrow, theme.resolve(shift, letter = false).background)
        val custom = KeycapStyle(background = KeycapBackground(KeycapFill.CLEAR))
        assertEquals(custom, theme.with(separator, custom).resolve(separator, letter = false))
    }

    @Test
    fun groupedCollagesSpanTheBoardWithTheirOwnControlWidths() {
        for (layout in listOf(KeycapLayout.KEYBOARD18, KeycapLayout.KEYBOARD14)) {
            val cells = KeycapCollage.cells(layout, KeycapKeys.rows(layout) { null })
            val rows = cells.groupBy { it.top }.values.toList()
            val bottom = rows.last()
            for (row in rows.dropLast(1)) {
                assertEquals(bottom.first().left, row.first().left, .0001f)
                assertEquals(bottom.last().right, row.last().right, .0001f)
            }
            val controls = rows[2]
            val first = controls.first()
            val last = controls.last()
            assertEquals(first.right - first.left, last.right - last.left, .0001f)
            if (layout == KeycapLayout.KEYBOARD14) {
                val letter = controls[1]
                assertTrue(first.right - first.left < letter.right - letter.left)
                assertTrue(letter.left - first.right > controls[2].left - letter.right)
            }
        }
    }

    @Test
    fun numpadCollagesReserveThePunctuationColumnAndUseTheFiveKeyBottomRow() {
        for (layout in listOf(KeycapLayout.T9, KeycapLayout.STROKE)) {
            val cells = KeycapCollage.cells(layout, KeycapKeys.rows(layout) { null })
            val rows = cells.filterNot { it.sidebar }.groupBy { it.top }.values.toList()
            assertEquals(listOf(4, 4, 4, 5), rows.map { it.size })
            val bottom = rows.last()
            assertEquals(listOf(PositionKeyCode.SYMBOLS, PositionKeyCode.NUMBERS, PositionKeyCode.SPACE,
                PositionKeyCode.LANGUAGE, PositionKeyCode.ENTER), bottom.map { it.key.id })
            for (row in rows.dropLast(1)) {
                assertTrue(row.first().left > bottom.first().right)
                assertEquals(bottom.last().left, row.last().left, .0001f)
                assertEquals(bottom.last().right, row.last().right, .0001f)
            }
            val slices = KeycapCollage.backgrounds(cells, "a".repeat(64), 1440, 960, KeycapCollage.Framing())
            val delete = checkNotNull(slices.getValue("${layout.name}:${PositionKeyCode.DELETE}").slice)
            val enter = checkNotNull(slices.getValue("${layout.name}:${PositionKeyCode.ENTER}").slice)
            assertEquals(enter.left, delete.left)
            assertEquals(enter.right, delete.right)
        }
    }

    @Test
    fun t9CollageFillsTheSidebarWithFourContinuousPunctuationSlices() {
        val layout = KeycapLayout.T9
        val cells = KeycapCollage.cells(layout, KeycapKeys.rows(layout) { null })
        val sidebar = cells.filter { it.sidebar }
        assertEquals(listOf("，", "。", "？", "！"), sidebar.map { it.key.label })
        val main = cells.filterNot { it.sidebar }
        val symbol = main.single { it.key.id == PositionKeyCode.SYMBOLS }
        val zero = main.single { it.key.id == '0'.code }
        assertEquals(main.first().top, sidebar.first().top, .0001f)
        assertEquals(zero.bottom, sidebar.last().bottom, .0001f)
        assertEquals(symbol.left, sidebar.first().left, .0001f)
        assertEquals(symbol.right, sidebar.first().right, .0001f)

        val image = "a".repeat(64)
        val backgrounds = KeycapCollage.backgrounds(cells, image, 1440, 960,
            KeycapCollage.Framing(fullImage = false, zoom = 175, x = 15))
        val slices = sidebar.map {
            assertEquals(KeycapKeys.t9SidebarId(it.key.id), it.id)
            checkNotNull(backgrounds.getValue(it.id).slice)
        }
        assertEquals(21, backgrounds.size)
        assertEquals(4, slices.distinct().size)
        slices.zipWithNext().forEach { (upper, lower) -> assertEquals(upper.bottom, lower.top) }
        assertEquals(null, KeycapKeys.t9SidebarId('、'.code))

        val saved = KeycapStyles.parse(KeycapStyles().withBackgrounds(backgrounds).encode())
        val fullColumn = checkNotNull(saved.t9SidebarBackground)
        assertEquals(image, fullColumn.image)
        assertEquals(slices.first().copy(bottom = slices.last().bottom), fullColumn.slice)
        val comma = sidebar.first().id
        assertEquals(null, saved.with(comma, KeycapStyle()).t9SidebarBackground)
        assertEquals(null, saved.with(comma, KeycapStyle(background = fullColumn)).t9SidebarBackground)
        assertEquals(null, saved.with(comma, KeycapStyle(background = backgrounds.getValue(comma)
            .copy(image = "b".repeat(64)))).t9SidebarBackground)
    }

    @Test
    fun numberPadLayoutMatchesHostKeysAndSidebarSlices() {
        val layout = KeycapLayout.OTHER
        val cells = KeycapCollage.cells(layout, KeycapKeys.rows(layout) { null })
        val sidebar = cells.filter { it.sidebar }
        assertEquals(listOf("+", "-", "*", "/"), sidebar.map { it.key.label })
        val main = cells.filterNot { it.sidebar }
        val rows = main.groupBy { it.top }.values.toList()
        assertEquals(listOf(4, 4, 4, 5), rows.map { it.size })
        val bottom = rows.last()
        assertEquals(listOf(PositionKeyCode.SYMBOLS, PositionKeyCode.RETURN, '0'.code,
            PositionKeyCode.SPACE, PositionKeyCode.ENTER), bottom.map { it.key.id })
        assertEquals(bottom.first().left, sidebar.first().left, .0001f)
        assertEquals(bottom.first().right, sidebar.first().right, .0001f)
        for (digit in '0'..'9') {
            assertTrue(KeycapKeys.letter(layout, digit.code, digit.toString()))
        }
        assertEquals(false, KeycapKeys.letter(layout, PositionKeyCode.RETURN, "返回"))
        assertEquals(false, KeycapKeys.letter(layout, '@'.code, "@"))

        val image = "d".repeat(64)
        val backgrounds = KeycapCollage.backgrounds(cells, image, 1440, 960, KeycapCollage.Framing())
        assertEquals(21, backgrounds.size)
        val slices = sidebar.map {
            assertEquals(KeycapKeys.sidebarId(layout, it.key.id), it.id)
            checkNotNull(backgrounds.getValue(it.id).slice)
        }
        slices.zipWithNext().forEach { (upper, lower) -> assertEquals(upper.bottom, lower.top) }
        val saved = KeycapStyles.parse(KeycapStyles().withBackgrounds(backgrounds).encode())
        val fullColumn = checkNotNull(saved.sidebarBackground(layout))
        assertEquals(image, fullColumn.image)
        assertEquals(slices.first().copy(bottom = slices.last().bottom), fullColumn.slice)
        assertEquals(fullColumn, saved.sidebarPanel(layout).background)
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
