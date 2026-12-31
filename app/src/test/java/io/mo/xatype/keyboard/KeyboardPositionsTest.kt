package io.mo.xatype.keyboard

import io.mo.xatype.compat.KeyboardAbi
import io.mo.xatype.keyboard18.Keyboard14Keys
import io.mo.xatype.keyboard18.Keyboard18HostLayout
import io.mo.xatype.keyboard18.Keyboard18Keys
import io.mo.xatype.keyboard18.Keyboard18Style
import ka.c
import ka.e
import ka.f
import ka.g
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Test

class KeyboardPositionsTest {
    private val loader = javaClass.classLoader!!
    private val abi = KeyboardAbi.reference(loader)
    private val layouts = KeyboardPositionsHostLayout(loader, abi)

    @Test fun `only complete permutations are accepted by each profile`() {
        for (profile in KeyboardPositions.entries) {
            val swapped = profile.defaultOrder.reversed()
            assertEquals(swapped, profile.decode(swapped.joinToString(",")))
            assertEquals(profile.defaultOrder, profile.decode(swapped.dropLast(1).joinToString(",")))
            assertEquals(profile.defaultOrder, profile.decode(swapped.joinToString(",") + ",invalid"))
            assertEquals(profile.defaultOrder, profile.decode((swapped.dropLast(1) + swapped.first()).joinToString(",")))
        }
    }

    @Test fun `a cross row swap moves the key code long press and action while preserving slot dimensions`() {
        val q = key('Q'.code, "Q", hint = "1", popup = listOf("Q", "1"), actualHint = "１")
        val enter = key(PositionKeyCode.ENTER, "发送", f.ENTER, width = 66f, height = 52f, action = 4)
        val other = e(1f, listOf(key('A'.code, "A")), null)
        val original = layout("qwerty", listOf(e(0.8f, listOf(q), null), other, e(1f, listOf(enter), null)))
        val updated = swap(original, KeyboardPositions.QWERTY, 'q'.code, PositionKeyCode.ENTER)

        val movedEnter = updated.c[0].a.single()
        val movedLetter = updated.c[2].a.single()
        assertEquals(listOf(enter.a, enter.b, enter.f, enter.r), listOf(movedEnter.a, movedEnter.b, movedEnter.f, movedEnter.r))
        assertEquals(listOf(q.a, q.b, q.i), listOf(movedLetter.a, movedLetter.b, movedLetter.i))
        assertEquals(listOf(q.g, q.h), listOf(movedEnter.g, movedEnter.h))
        assertEquals(listOf(enter.g, enter.h), listOf(movedLetter.g, movedLetter.h))
        assertEquals(listOf(q.c, q.d, q.e), listOf(movedEnter.c, movedEnter.d, movedEnter.e))
        assertEquals(listOf(enter.c, enter.d, enter.e), listOf(movedLetter.c, movedLetter.d, movedLetter.e))
        assertEquals(original.c[0].b, updated.c[0].b)
        assertEquals(original.f, updated.f)
        assertSame(other, updated.c[1])
        assertSame(q, original.c[0].a.single())
    }

    @Test fun `downward shortcuts resolve the original slot after swapping a letter with backspace`() {
        val z = key('z'.code, "Z", hint = "(")
        val delete = key(PositionKeyCode.DELETE, "⌫", f.BACKSPACE, repeatable = true)
        val original = layout("qwerty", listOf(e(1f, listOf(z, delete), null)))
        val movedLayout = swap(original, KeyboardPositions.QWERTY, 'z'.code, PositionKeyCode.DELETE)
        val (movedDelete, movedZ) = movedLayout.c.single().a
        val shortcuts = KeyboardShortcutHostLayout(loader, abi)
        val deleteSlot = layouts.originalSlot(movedDelete)
        val letterSlot = layouts.originalSlot(movedZ)
        assertSame(z, deleteSlot)
        assertSame(delete, letterSlot)
        assertEquals("全选", shortcuts.action(deleteSlot, KeyboardShortcutLayout.QWERTY))
        assertEquals(null, shortcuts.action(letterSlot, KeyboardShortcutLayout.QWERTY))
        assertEquals(f.CHAR, (shortcuts.actionKey(deleteSlot, "全选") as c).f)
        assertEquals(f.BACKSPACE, movedDelete.f)
        assertEquals("(", movedDelete.g)
        assertEquals(false, movedDelete.l)
        assertSame(z, layouts.originalSlot(z))
    }

    @Test fun `T9 moves full letter groups and leaves same-code number strip keys in place`() {
        val two = key('2'.code, "ABC", hint = "2")
        val nine = key('9'.code, "WXYZ", hint = "9")
        val numeric = key('2'.code, "2")
        val original = layout("t9", listOf(e(1f, listOf(numeric, two), null), e(1f, listOf(nine), null)))
        val updated = swap(original, KeyboardPositions.NINE, '2'.code, '9'.code)
        assertSame(numeric, updated.c[0].a.first())
        assertEquals("WXYZ", updated.c[0].a.last().b)
        assertEquals("ABC", updated.c[1].a.single().b)
        assertEquals("2", updated.c[0].a.last().g)
        assertSame(nine, layouts.originalSlot(updated.c[1].a.single()))
    }

    @Test fun `stroke layout moves primary input and resource labels while keeping digit hints in place`() {
        val profile = KeyboardPositions.STROKE
        val nativeCodes = ('1'..'6').map(Char::code) + listOf(-8, '：'.code, '；'.code)
        assertEquals(nativeCodes, profile.defaultOrder)
        assertEquals(('1'..'9').map(Char::toString), nativeCodes.map { profile.keys.getValue(it).hint })
        val mainKeys = nativeCodes.mapIndexed { index, code ->
            val kind = if (code == PositionKeyCode.SEPARATOR) f.FUNCTION else f.CHAR
            key(code, if (index >= 7) code.toChar().toString() else "", kind,
                width = 40f + index, hint = (index + 1).toString(), labelRes = 100 + index)
        }
        val numeric = key('1'.code, "1")
        val rows = mainKeys.chunked(3).mapIndexed { index, keys ->
            e(1f, if (index == 0) listOf(numeric) + keys else keys, null)
        }
        val original = layout("stroke", rows)
        val order = profile.defaultOrder.reversed().joinToString(",")
        val updated = layouts.reorder(original) { if (it == profile) order else null } as g
        assertSame(numeric, updated.c.first().a.first())
        val moved = updated.c.flatMap { it.a }.drop(1)
        assertEquals(mainKeys.reversed().map { listOf(it.a, it.f, it.p) },
            moved.map { listOf(it.a, it.f, it.p) })
        assertEquals(mainKeys.map { it.g }, moved.map { it.g })
        assertEquals(mainKeys.map { it.d }, moved.map { it.d })
        assertSame(original, layouts.reorder(updated) { null })
    }

    @Test fun `grouped settings are independent from QWERTY and from each other`() {
        val appearance = Keyboard18HostLayout(loader, abi)
        for ((keys, profile) in listOf(Keyboard18Keys to KeyboardPositions.GROUPED18,
                                     Keyboard14Keys to KeyboardPositions.GROUPED14)) {
            val source = listOf(keys.groups.first(), keys.groups.last()).map { group ->
                key(keys.code(group), Keyboard18Style.label(group, true), hint = keys.hint(group))
            }
            val original = layout("qwerty", listOf(e(1f, source, null)))
            assertSame(original, swap(original, KeyboardPositions.QWERTY, 'q'.code, 'm'.code))
            val updated = swap(original, profile, source.first().a, source.last().a).c.single().a
            assertEquals(listOf(keys.groups.last(), keys.groups.first()), updated.map(appearance::groupOf))
            assertEquals(source.map { it.g }, updated.map { it.g })
        }
    }

    @Test fun `unsupported surfaces and incomplete key swaps keep the original layout`() {
        val q = key('q'.code, "Q")
        val w = key('w'.code, "W")
        val split = layout("qwerty", listOf(e(1f, listOf(q), listOf(w))))
        val number = layout("number", listOf(e(1f, listOf(q, w), null)))
        val missing = layout("qwerty", listOf(e(1f, listOf(q), null)))
        val duplicate = layout("qwerty", listOf(e(1f, listOf(q, q, w), null)))
        for (original in listOf(split, number, missing, duplicate)) {
            assertSame(original, swap(original, KeyboardPositions.QWERTY, 'q'.code, 'w'.code))
        }
    }

    @Test fun `restoring a previously displayed layout neither flips swaps nor loses its original order`() {
        val original = layout("qwerty", listOf(e(1f, listOf(key('q'.code, "Q"), key('w'.code, "W")), null)))
        val reordered = swap(original, KeyboardPositions.QWERTY, 'q'.code, 'w'.code)
        val restored = swap(reordered, KeyboardPositions.QWERTY, 'q'.code, 'w'.code)
        assertEquals(listOf("W", "Q"), restored.c.single().a.map { it.b })
        assertSame(original, layouts.reorder(restored) { null })
    }

    @Test fun `missing punctuation does not stop independent letter swaps`() {
        val profile = KeyboardPositions.QWERTY
        val order = profile.defaultOrder.map {
            when (it) {
                'q'.code -> 'w'.code
                'w'.code -> 'q'.code
                PositionKeyCode.COMMA -> PositionKeyCode.PERIOD
                PositionKeyCode.PERIOD -> PositionKeyCode.COMMA
                else -> it
            }
        }
        val period = key(PositionKeyCode.PERIOD, ".")
        val original = layout("qwerty", listOf(e(1f, listOf(key('q'.code, "Q"), key('w'.code, "W"), period), null)))
        val reordered = layouts.reorder(original) { order.joinToString(",") } as g
        assertEquals(listOf("W", "Q", "."), reordered.c.single().a.map { it.b })
        assertSame(period, reordered.c.single().a.last())
    }

    @Test fun wechatBottomPreservesWidthAndActions() {
        for ((comma, period) in listOf('，' to '。', ',' to '.')) {
            val row = listOf(key(-9, "符号", f.FUNCTION), key(-15, "123", f.SWITCH),
                key(comma.code, comma.toString(), popup = listOf("、")), key(32, " ", f.SPACE),
                key(period.code, period.toString()), key(-10, "中英", f.SWITCH),
                key(-6, "发送", f.ENTER, action = 4))
            val original = layout("qwerty", listOf(e(1f, row, null)))
            assertSame(original, layouts.reorder(original) { null })
            val updated = layouts.reorder(original, true) { null } as g
            val keys = updated.c.last().a
            assertEquals(listOf(-15, WechatQwerty.EMOJI, comma.code, 32, -10, -6), keys.map { it.a })
            assertEquals(period.toString(), keys[2].h)
            assertEquals(period.toString(), keys[2].g)
            assertEquals(listOf(period.toString(), "、"), keys[2].i)
            assertEquals(4, keys.last().r)
            assertEquals(228f, keys.map { it.d!! }.sum(), 0.01f)
            assertSame(original, layouts.reorder(updated) { null })
            val t9 = layout("t9", original.c)
            assertSame(t9, layouts.reorder(t9, true) { null })

            val minimal = layouts.reorder(updated, wechat = true, minimal = true) { null } as g
            val tiles = minimal.c.last().a
            assertTrue(layouts.isMinimal(minimal))
            assertFalse(layouts.isMinimal(updated))
            assertEquals(listOf(-15, WechatQwerty.EMOJI, 32, -10, -6), tiles.map { it.a })
            assertEquals(232f, tiles.sumOf { it.d!!.toDouble() }.toFloat(), .01f)
            assertEquals(4, tiles.last().r)
            assertSame(original, layouts.reorder(minimal) { null })
            assertSame(t9, layouts.reorder(t9, minimal = true) { null })
        }
    }

    @Test fun tabletGridKeepsEditorActionsAndRestoresItsOriginalRows() {
        fun letters(text: String) = text.map { key(it.code, it.uppercase()) }
        val shift = key(-1, "↑", f.SHIFT)
        val original = layout("qwerty", listOf(
            e(1f, listOf(key(-18, "Tab")) + letters("qwertyuiop") + key(-2, "⌫", f.BACKSPACE), null),
            e(1f, listOf(key(-19, "锁定")) + letters("asdfghjkl") + key(-6, "搜索", f.ENTER, action = 3), null),
            e(1f, listOf(shift) + letters("zxcvbnm，。") + shift, null),
            e(1f, listOf(key(-9, "符号"), key(-15, "123"), key(32, " ", f.SPACE),
                key(-10, "中英"), key(-20, "←"), key(-21, "→")), null)))
        assertSame(original, layouts.reorder(original) { null })
        val compact = layouts.reorder(original, tablet = true) { null } as g
        assertEquals(listOf("QWERTYUIOP", "ASDFGHJKL", "↑ZXCVBNM⌫", "符号123， 。中英搜索"),
            compact.c.map { row -> row.a.joinToString("") { it.b } })
        assertEquals(listOf(f.PLACEHOLDER, f.PLACEHOLDER), listOf(compact.c[1].a.first().f, compact.c[1].a.last().f))
        assertEquals(3, compact.c.last().a.last().r)
        assertSame(original, layouts.reorder(compact) { null })
    }

    @Test fun landscapeSplitUsesBothHandsAndRestoresOriginal() {
        fun letters(text: String) = text.map { key(it.code, it.toString()) }
        val gap = key(-999, "", f.PLACEHOLDER)
        val bottom = listOf(key(-9, "符号", f.FUNCTION), key(-15, "123", f.SWITCH),
            key(44, ","), key(32, " ", f.SPACE), key(46, "."), key(-10, "中英", f.SWITCH),
            key(-6, "搜索", f.ENTER, action = 3))
        val original = layout("qwerty", listOf(
            e(1f, letters("qwertyuiop"), null),
            e(1f, listOf(gap) + letters("asdfghjkl") + gap, null),
            e(1f, listOf(key(-1, "↑", f.SHIFT), gap) + letters("zxcvbnm") +
                listOf(gap, key(-2, "⌫", f.BACKSPACE)), null),
            e(1f, bottom, null)))
        val numbered = layouts.reorder(original, splitGap = 140f, numberRow = true) { null } as g
        assertEquals(5, numbered.c.size)
        assertEquals(3, numbered.c.last().c!!.last().r)
        for ((index, row) in numbered.c.withIndex()) {
            val expected = 192f / 4.6f * (if (index == 0) 0.6f else 1f)
            for (item in row.a + row.c!!) assertEquals(expected, item.e!!, 0.001f)
        }
        fun switchMode(current: g, floating: Boolean?) =
            layouts.reorder(current, splitGap = landscapeSplitGap(800, floating)) { null } as g
        val split = switchMode(original, false)
        assertEquals(140f, split.h)
        assertEquals(true, layouts.isSplit(split))
        val nativePanel = g("symbols", "", split.c, emptyList(), null, null, true, 140f, false)
        assertSame(nativePanel, layouts.reorder(nativePanel, splitGap = 140f) { null })
        assertEquals(false, layouts.isSplit(nativePanel))
        assertEquals(listOf("qwert", "asdfg", "↑zxcv", "123☺︎, "),
            split.c.map { row -> row.a.joinToString("") { it.b } })
        assertEquals(listOf("yuiop", "ghjkl", "vbnm⌫", " .中英搜索"),
            split.c.map { row -> row.c!!.joinToString("") { it.b } })
        for (row in split.c) for (half in listOf(row.a, row.c!!)) {
            assertEquals(5.5f, half.map { it.c }.sum())
            assertEquals(true, half.all { it.d == null })
        }
        assertEquals(46, split.c.last().c!![1].a)
        assertEquals(3, split.c.last().c!!.last().r)
        val floating = switchMode(split, true)
        assertSame(original, floating)
        assertEquals(false, layouts.isSplit(floating))
        assertSame(original, switchMode(split, null))
        assertEquals(true, layouts.isSplit(switchMode(floating, false)))
        assertSame(original, layouts.reorder(original, splitGap = null) { null })
        val incomplete = layout("qwerty", original.c.dropLast(1))
        assertSame(incomplete, layouts.reorder(incomplete, splitGap = 140f) { null })
    }

    @Test fun `T9 supports swapping function and bottom keys and migrates legacy 8-key order`() {
        val t9Sym = key(PositionKeyCode.T9_SYMBOLS, "@#", f.FUNCTION)
        val reset = key(PositionKeyCode.RESET, "重输", f.FUNCTION)
        val zero = key('0'.code, "0", f.CHAR)
        val numbers = key(PositionKeyCode.NUMBERS, "123", f.SWITCH)
        val original = layout("t9", listOf(
            e(1f, listOf(t9Sym, reset), null),
            e(1f, listOf(zero, numbers), null)
        ))
        val updated = swap(original, KeyboardPositions.NINE, '0'.code, PositionKeyCode.NUMBERS)
        assertEquals(PositionKeyCode.NUMBERS, updated.c[1].a[0].a)
        assertEquals('0'.code, updated.c[1].a[1].a)

        val legacy = ('9' downTo '2').map(Char::code).joinToString(",")
        val decoded = KeyboardPositions.NINE.decode(legacy)
        assertEquals(KeyboardPositions.NINE.defaultOrder.size, decoded.size)
        assertEquals('9'.code, decoded[KeyboardPositions.NINE.defaultOrder.indexOf('2'.code)])
        assertEquals('2'.code, decoded[KeyboardPositions.NINE.defaultOrder.indexOf('9'.code)])
        assertEquals(PositionKeyCode.NUMBERS, decoded[KeyboardPositions.NINE.defaultOrder.indexOf(PositionKeyCode.NUMBERS)])
    }

    @Test fun `SidebarSymbols parses deduplicates and falls back to default`() {
        assertEquals(listOf('，', '。', '？', '！'), Sidebar.T9.parse(null))
        assertEquals(listOf('，', '。', '？', '！'), Sidebar.T9.parse("   \n\t"))
        assertEquals(listOf('，', '。', '？', '！', '…'), Sidebar.T9.parse("， 。 ？ ！ … ，"))
        assertEquals(null, Sidebar.T9.normalize("，。？！"))
        assertEquals("，。？！…", Sidebar.T9.normalize("，。？！…"))

        val h4 = 36f
        val gap = 4f
        val total4 = 4 * h4 + 3 * gap
        val h5 = Sidebar.itemHeight(h4, gap, 5)
        assertEquals(total4, 5 * h5 + 4 * gap, 0.001f)
        assertEquals(h4, Sidebar.itemHeight(h4, gap, 4), 0.001f)
    }

    @Test fun `sidebar keeps only complete host characters before deduplication and truncation`() {
        assertEquals("!?\u2764", Sidebar.T9.normalize("!\uD83D\uDE00\uD83D\uDE01?\u2764\uFE0F"))
        assertEquals(null, Sidebar.T9.normalize("\uD83D\uDE00\u200D\uD83D\uDE01"))
        val prefix = "1234567890abcdefghi"
        assertEquals(prefix + "!", Sidebar.T9.normalize(prefix + "\uD83D\uDE00!?"))
    }

    @Test fun `custom sidebar preview and collage share visible keys without overwriting grid keys`() {
        val layout = KeycapLayout.T9
        val rows = KeycapKeys.rows(layout) { null }
        for (count in 4..6) {
            val keys = Sidebar.T9.preview("2!?@#%&", count)
            val cells = KeycapCollage.cells(layout, rows, keys)
            val column = cells.filter { it.sidebar }
            assertEquals("2!?@#%&".take(count), column.joinToString("") { it.key.label })
            assertEquals(cells.size, cells.map { it.id }.distinct().size)
            assertEquals(column.first().top, cells.first { !it.sidebar }.top, 0.001f)
            assertEquals(column.last().bottom, cells.first { it.key.id == '9'.code }.bottom, 0.001f)
        }
    }

    @Test fun `qwerty number row prepends 1 to 0 without affecting T9 and restores original`() {
        val row0 = "qwertyuiop".map { key(it.code, it.uppercase(), width = 36f) }
        val row1 = "asdfghjkl".map { key(it.code, it.uppercase(), width = 36f) }
        val original = layout("qwerty", listOf(e(1f, row0, null), e(1f, row1, null)))
        val withNumbers = layouts.reorder(original, numberRow = true) { null } as g
        assertEquals(3, withNumbers.c.size)
        assertEquals("1234567890", withNumbers.c.first().a.joinToString("") { it.b })
        for (digit in withNumbers.c.first().a) {
            assertEquals(true, digit.o)
            assertEquals(listOf(digit.b), digit.i)
        }
        assertEquals(false, withNumbers.c[1].a.first().o)
        assertEquals(0.6f, withNumbers.c.first().b, 0.001f)
        assertEquals(36f, withNumbers.c.first().a.first().d!!, 0.001f)
        assertSame(original, layouts.reorder(withNumbers, numberRow = false) { null })

        val t9 = layout("t9", original.c)
        assertSame(t9, layouts.reorder(t9, numberRow = true) { null })
    }

    @Test fun numberRowFitsOriginalHeightAndKeepsBottomActions() {
        val rows = listOf("qwertyuiop", "asdfghjkl", "zxcvbnm").map { text ->
            e(1f, text.map { key(it.code, it.toString(), height = 60f) }, null)
        } + e(1f, listOf(key(32, " ", f.SPACE, height = 60f), key(-6, "Go", f.ENTER, height = 60f, action = 3)), null)
        val original = g("qwerty", "qwerty", rows, listOf("PINYIN"), 8f, 4f, true, null, false)
        val result = layouts.reorder(original, numberRow = true) { null } as g
        assertEquals(5, result.c.size)
        assertEquals(true, layouts.hasNumberRow(result))
        assertEquals(false, layouts.hasNumberRow(original))
        assertEquals(result.c[1].a.first().e!! * 0.6f, result.c.first().a.first().e!!, 0.001f)
        val total = result.c.sumOf { it.a.first().e!!.toDouble() } + result.e!! * 4
        assertEquals(264.0, total, 0.001)
        assertEquals(listOf(f.SPACE, f.ENTER), result.c.last().a.map { it.f })
        assertEquals(3, result.c.last().a.last().r)
        assertSame(original, layouts.reorder(result) { null })
    }

    @Test fun numberPadSwapsDigitsAndControls() {
        val profile = KeyboardPositions.NUMBER
        val digit = key('1'.code, "1")
        val delete = key(-2, "", f.BACKSPACE, repeatable = true)
        val original = layout("number", listOf(e(1f, listOf(digit, delete), null)))
        val result = swap(original, profile, '1'.code, PositionKeyCode.DELETE)
        assertEquals(f.BACKSPACE, result.c.single().a.first().f)
        assertEquals("1", result.c.single().a.last().b)
        assertSame(original, layouts.reorder(result) { null })
        val rows = KeycapKeys.rows(KeycapLayout.OTHER) { it.defaultOrder.reversed().joinToString(",") }
        assertEquals(null, rows.first().first())
        assertEquals(profile.defaultOrder.reversed(), rows.flatten().filterNotNull().map { it.id })
    }

    @Test fun numberSidebarKeepsSeparateSettings() {
        val number = Sidebar.NUMBER
        assertEquals(number, Sidebar.forHost("number"))
        assertEquals(null, Sidebar.forHost("qwerty"))
        assertEquals(false, number.symbolsKey == Sidebar.T9.symbolsKey)
        assertEquals(false, number.countKey == Sidebar.T9.countKey)
        assertEquals("+-*/%#", number.preview(null, 6).joinToString("") { it.label })
        assertEquals(null, number.normalize("  "))
        assertEquals("，。？！", number.normalize("，。？！"))
        assertEquals("=+%", number.normalize("= +%= "))
    }

    @Test fun hiddenKeysKeepSizeAndLoseActionsOnBothPads() {
        for ((id, profile) in listOf("number" to KeyboardPositions.NUMBER, "t9" to KeyboardPositions.NINE)) {
            val delete = key(-2, "", f.BACKSPACE, width = 55f, hint = "!", popup = listOf("!"), repeatable = true)
            val space = key(32, "", f.SPACE, width = 92f)
            val original = layout(id, listOf(e(1f, listOf(delete, space), null)))
            val raw = profile.encode(profile.defaultOrder, setOf(-2))
            val changed = layouts.reorder(original) { raw } as g
            val gap = changed.c.single().a.first()
            assertEquals(f.GAP, gap.f)
            assertEquals(delete.c, gap.c, 0f)
            assertEquals(delete.d, gap.d)
            assertEquals(delete.e, gap.e)
            assertEquals(null, gap.g)
            assertEquals(null, gap.i)
            assertEquals(false, gap.l)
            assertSame(space, changed.c.single().a.last())
            assertSame(original, layouts.reorder(changed) { null })
            val order = profile.defaultOrder.map { when (it) { -2 -> 32; 32 -> -2; else -> it } }
            val moved = profile.encode(order, setOf(-2))
            assertEquals(order, profile.decode(moved))
            val swapped = layouts.reorder(changed) { moved } as g
            assertEquals(listOf(f.SPACE, f.GAP), swapped.c.single().a.map { it.f })
            assertEquals(space.d, swapped.c.single().a.last().d)
            assertEquals(emptySet<Int>(), profile.saved("!-2,32").hidden)
        }
    }

    @Test fun hiddenKeysPreserveThemeGrid() {
        for (layout in listOf(KeycapLayout.T9, KeycapLayout.OTHER)) {
            val profile = checkNotNull(layout.positions)
            val before = KeycapCollage.cells(layout, KeycapKeys.rows(layout) { null })
            val raw = profile.encode(profile.defaultOrder, setOf(PositionKeyCode.SPACE))
            val after = KeycapCollage.cells(layout, KeycapKeys.rows(layout) { raw })
            assertEquals(before.filterNot { it.key.id == PositionKeyCode.SPACE }, after)
        }
    }

    @Test fun customKeysRoundTripAndFollowSwapsOnBothPads() {
        for ((id, profile) in listOf("number" to KeyboardPositions.NUMBER, "t9" to KeyboardPositions.NINE)) {
            val text = CustomKey.Text("👋你好,+%!： 123")
            val delete = key(-2, "", f.BACKSPACE, width = 55f, repeatable = true)
            val space = key(32, "", f.SPACE, width = 92f)
            val original = layout(id, listOf(e(1f, listOf(delete, space), null)))
            val order = profile.defaultOrder.map { when (it) { -2 -> 32; 32 -> -2; else -> it } }
            val custom = mapOf(-2 to text, 32 to CustomKey.Function(-2))
            val raw = profile.encode(order, custom.keys, custom)
            assertEquals(custom, profile.saved(raw).custom)
            val result = layouts.reorder(original) { raw } as g
            val (function, phrase) = result.c.single().a
            assertEquals(f.BACKSPACE, function.f)
            assertEquals(true, function.l)
            assertEquals(f.CHAR, phrase.f)
            assertEquals("👋你…", phrase.b)
            assertEquals(space.d, phrase.d)
            assertEquals(false, phrase.l)
            assertEquals(text, CustomKey.textFor(phrase.a) { if (it == profile) raw else null })
            assertSame(original, layouts.reorder(result) { null })
            val layout = if (id == "number") KeycapLayout.OTHER else KeycapLayout.T9
            val cells = KeycapCollage.cells(layout, KeycapKeys.rows(layout) { raw })
            assertEquals(text, cells.single { it.key.id == phrase.a }.key.custom)
            assertEquals(null, CustomKey.decode("f-999", profile))
            assertEquals(null, CustomKey.decode("t%XX", profile))
        }
    }

    @Test fun kanaUsesNativeNineColumnsWithoutChangingPinyinOrEnglish() {
        fun letters(s: String) = s.map { key(it.code, it.toString(), hint = "1") }
        val original = layout("qwerty", listOf(
            e(1f, letters("qwertyuiop"), null),
            e(1f, letters("asdfghjkl"), null),
            e(1f, letters("zxcvbnm") + key(-2, "⌫", f.BACKSPACE, repeatable = true), null),
            e(1f, listOf(key(-9, "符号", f.FUNCTION), key(-15, "123", f.FUNCTION),
                key(-10, "中英", f.SWITCH), key(32, "空格", f.SPACE), key(-6, "发送", f.ENTER, action = 4)), null)))
        val kana = layouts.japanese(original) as g
        assertEquals(true, layouts.isKana(kana))
        assertEquals(listOf("あかさ", "たなは", "まやら", "゛゜わ、"),
            kana.c.map { row -> row.a.subList(1, 4).joinToString("") { it.b } })
        assertEquals(4, kana.c.last().a.last().r)
        assertEquals(f.SPACE, kana.c[2].a.last().f)
        assertEquals(true, kana.c.first().a.last().l)
        for (row in kana.c) {
            assertEquals(5, row.a.size)
            assertEquals(356f, row.a.sumOf { it.d!!.toDouble() }.toFloat() + 4 * 4, .01f)
            assertEquals(true, row.a.all { it.e == 48f })
            assertEquals(true, row.a.subList(1, 4).all { it.g == null && !it.o })
        }
        assertSame(original, layouts.reorder(kana) { null })
        assertSame(original, layouts.reorder(original) { null })
        val t9 = layout("t9", original.c)
        assertSame(t9, layouts.japanese(t9))
        val split = layout("qwerty", original.c.map { e(it.b, it.a, it.a) })
        assertSame(split, layouts.japanese(split))
    }

    private fun swap(original: g, profile: KeyboardPositions, first: Int, last: Int): g {
        val order = profile.defaultOrder.map { when (it) { first -> last; last -> first; else -> it } }
        return layouts.reorder(original) { if (it == profile) order.joinToString(",") else null } as g
    }

    private fun key(code: Int, label: String, kind: f = f.CHAR, width: Float = 32f, height: Float = 48f,
                    hint: String? = null, popup: List<String>? = null, action: Int? = null, labelRes: Int? = null,
                    actualHint: String? = hint, repeatable: Boolean = false): c =
        c(code, label, width / 32f, width, height, kind, hint, actualHint, popup,
            null, null, repeatable, null, false, false, labelRes, action != null, action)

    private fun layout(id: String, rows: List<e>) = g(id, id, rows, listOf("PINYIN"), null, 4f, true, null, false)
}
