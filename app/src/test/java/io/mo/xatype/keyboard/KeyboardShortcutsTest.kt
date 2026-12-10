package io.mo.xatype.keyboard

import io.mo.xatype.keyboard18.Keyboard18HostLayout
import io.mo.xatype.keyboard.KeyboardShortcutLayout.*
import org.junit.Assert.*
import org.junit.Test

class KeyboardShortcutsTest {
    private val loader = javaClass.classLoader!!
    private val abi = io.mo.xatype.compat.KeyboardAbi.reference(loader)
    private val adapter = KeyboardShortcutHostLayout(loader, abi)
    private fun key(code: Int, label: String, popup: List<String>? = null) = ka.c(code,
        label, 1f, 36f, 48f, ka.f.CHAR, "-", "-", popup, 1, 5, false, true, false, false, 7, false, 9)
    private fun layout(english: Boolean, shift: Boolean, split: Boolean, sideGaps: Boolean = false): ka.g {
        val rows = listOf("qwertyuiop", "asdfghjkl", "zxcvbnm").mapIndexed { index, letters ->
            val keys = letters.map { letter -> key((if (shift) letter.uppercaseChar() else letter).code,
                (if (!english || shift) letter.uppercaseChar() else letter).toString(),
                listOf(letter.uppercaseChar().toString(), "-", letter.toString())) }.toMutableList()
            if (index == 2 && sideGaps) { keys.add(0, gap()); keys.add(gap()) }
            if (index == 2) { keys.add(0, ka.c(-1, ka.f.SHIFT)); keys.add(ka.c(-2, ka.f.BACKSPACE)) }
            if (split) ka.e(1f, keys.take(keys.size / 2), keys.drop(keys.size / 2)) else ka.e(1f, keys, null)
        } + ka.e(1f, listOf(ka.c(32, ka.f.SPACE)), null)
        return ka.g("qwerty", "拼音26键", rows, listOf("PINYIN", "ENGLISH"), 8f, 4f, true, 12f, true)
    }
    private fun gap() = ka.c(-998, "", 0f, 6f, 48f, ka.f.GAP, null, null, null, null, null, false, null, false, false, null, false, null)
    private fun keys(layout: ka.g) = layout.c.flatMap { it.a + it.c.orEmpty() }

    @Test fun `native Chinese English shift and split keys all retain independent display casing`() {
        for (english in listOf(false, true)) for (shift in listOf(false, true)) for (split in listOf(false, true)) {
            val original = layout(english, shift, split)
            assertEquals(5, keys(original).mapNotNull { adapter.action(it, QWERTY) }.size)
            val copy = keys(original).single { it.a == (if (shift) 'C' else 'c').code }
            assertEquals("复制", adapter.action(copy, QWERTY))
            assertEquals(if (!english || shift) "C" else "c", copy.b)
            assertEquals(listOf("C", "-", "c"), copy.i)
        }
    }

    @Test fun `release action copies native properties without changing the visible key or menu`() {
        val original = key('c'.code, "C", listOf("C", "-", "c"))
        val action = adapter.actionKey(original, "复制") as ka.c
        assertEquals('c'.code, original.a)
        assertEquals("C", original.b)
        assertEquals(listOf("C", "-", "c"), original.i)
        assertEquals('复'.code, action.a)
        assertEquals("复制", action.b)
        assertEquals(listOf("复制"), action.i)
        for (name in 'a'..'r') if (name !in listOf('a', 'b', 'i')) {
            val field = ka.c::class.java.getDeclaredField(name.toString())
            assertEquals("field $name", field.get(original), field.get(action))
        }
    }

    @Test fun `18 key Chinese shortcuts dispatch while popups keep letters and hints only`() {
        val builder = Keyboard18HostLayout(loader, abi)
        for (shift in listOf(false, true)) {
            val keyboard = builder.rebuild(layout(false, shift, false), english = false) as ka.g
            assertEquals(5, keys(keyboard).mapNotNull { adapter.action(it, KEYBOARD18) }.size)
            assertFalse(keys(keyboard).any { it.i.orEmpty().any(KeyboardShortcuts.actions::contains) })
            val copy = keys(keyboard).single { adapter.action(it, KEYBOARD18) == "复制" }
            assertTrue(copy.i.orEmpty().containsAll(if (shift) listOf("X", "C", "7") else listOf("x", "c", "7")))
            assertNull(adapter.action(copy, QWERTY))
            keys(keyboard).forEach { source ->
                adapter.action(source, KEYBOARD18)?.let { action ->
                    assertEquals(action, (adapter.actionKey(source, action) as ka.c).b)
                }
            }
        }
    }

    @Test fun `14 key builds paired rows with separator and bottom row shortcuts`() {
        val builder = Keyboard18HostLayout(loader, abi)
        for (shift in listOf(false, true)) {
            val keyboard = builder.rebuild(layout(false, shift, false), english = false,
                keys = io.mo.xatype.keyboard18.Keyboard14Keys) as ka.g
            assertEquals("14键", keyboard.b)
            assertEquals(listOf(5, 5, 6, 1), keyboard.c.map { it.a.size })
            val bottom = keyboard.c[2].a
            assertEquals(Keyboard18HostLayout.SEPARATOR_CODE, bottom.first().a)
            assertEquals(ka.f.FUNCTION, bottom.first().f)
            assertEquals(-2, bottom.last().a)
            // Each letter row spans the native first-row width.
            val widths = keyboard.c.take(3).map { row -> row.a.sumOf { it.d!!.toDouble() } + 4.0 * (row.a.size - 1) }
            widths.forEach { assertEquals(widths.first(), it, 0.01) }
            val actions = keys(keyboard).mapNotNull { source ->
                adapter.action(source, KEYBOARD14)?.let { builder.groupOf(source) to it }
            }.toMap()
            assertEquals(mapOf("zx" to "全选", "cv" to "复制", "bn" to "粘贴", "m" to "段尾"), actions)
            assertFalse(keys(keyboard).any { it.i.orEmpty().any(KeyboardShortcuts.actions::contains) })
            assertTrue(keys(keyboard).none { adapter.action(it, KEYBOARD18) != null || adapter.action(it, QWERTY) != null })
            keys(keyboard).forEach { source -> adapter.action(source, KEYBOARD14)?.let { action ->
                assertEquals(action, (adapter.actionKey(source, action) as ka.c).b)
            } }
        }
        // Native side gaps set the separator and delete apart while the row keeps the full width.
        val gapped = builder.rebuild(layout(false, false, false, sideGaps = true), english = false,
            keys = io.mo.xatype.keyboard18.Keyboard14Keys) as ka.g
        val row = gapped.c[2].a
        assertEquals(listOf(ka.f.FUNCTION, ka.f.GAP, ka.f.CHAR, ka.f.CHAR, ka.f.CHAR, ka.f.CHAR, ka.f.GAP, ka.f.BACKSPACE), row.map { it.f })
        assertEquals(listOf(6f, 6f), row.filter { it.f == ka.f.GAP }.map { it.d })
        val visible = row.filter { it.f != ka.f.GAP }
        val first = gapped.c[0].a
        assertEquals(first.sumOf { it.d!!.toDouble() } + 4.0 * (first.size - 1),
            row.sumOf { it.d!!.toDouble() } + 4.0 * (visible.size - 1), 0.01)
        assertEquals(0.77f, visible.first().d!! / visible[1].d!!, 0.01f)
        // Native M keeps its own styling and 26-key shortcut, never the 14-key group.
        val nativeM = key('m'.code, "M", listOf("M", "?", "m"))
        assertNull(builder.groupOf(nativeM))
        assertNull(adapter.action(nativeM, KEYBOARD14))
        assertEquals(KEYBOARD14, KeyboardShortcutLayout.fromHost("PINYIN", "qwerty", keyboard18 = false, keyboard14 = true))
        assertEquals(QWERTY, KeyboardShortcutLayout.fromHost("ENGLISH", "qwerty", keyboard18 = false, keyboard14 = true))
        assertNull(KeyboardShortcutLayout.fromHost("T9", "t9", keyboard18 = false, keyboard14 = true))
    }

    @Test fun `18 key switches to native English layout and all five shortcuts survive shift and split`() {
        val builder = Keyboard18HostLayout(loader, abi)
        val expected = mapOf('z' to "全选", 'x' to "剪切", 'c' to "复制", 'v' to "粘贴", 'm' to "段尾")
        for (shift in listOf(false, true)) for (split in listOf(false, true)) {
            val original = layout(true, shift, split)
            assertSame(original, builder.rebuild(original, english = true))
            val mode = KeyboardShortcutLayout.fromHost("ENGLISH", "qwerty", keyboard18 = true)!!
            val actual = keys(original).mapNotNull { source ->
                adapter.action(source, mode)?.let { action ->
                    assertEquals(action, (adapter.actionKey(source, action) as ka.c).b)
                    source.a.toChar().lowercaseChar() to action
                }
            }.toMap()
            assertEquals(expected, actual)
        }
    }

    @Test fun `every supported action including select all and paragraph start can be dispatched`() {
        assertTrue(KeyboardShortcuts.actions.containsAll(listOf("全选", "复制", "粘贴", "剪切", "段首", "段尾",
            "向左", "向右", "向上", "向下", "Esc", "撤销", "恢复", "剪贴板", "常用语")))
        for (action in KeyboardShortcuts.actions) {
            assertEquals(action, (adapter.actionKey(key('z'.code, "Z"), action) as ka.c).b)
        }
    }

    @Test fun `custom mapping binds any letter key and drops unbound defaults`() {
        val custom = mapOf(ShortcutKeyboard.QWERTY to ShortcutKeyboard.QWERTY.decode("a=复制,q=段首"),
            ShortcutKeyboard.NINE to ShortcutKeyboard.NINE.decode("abc=粘贴"))
        val mapped = KeyboardShortcutHostLayout(loader, abi) { custom[it] ?: it.defaults }
        assertEquals("复制", mapped.action(key('a'.code, "A"), QWERTY))
        assertEquals("段首", mapped.action(key('Q'.code, "Q"), QWERTY))
        assertNull(mapped.action(key('c'.code, "C"), QWERTY))
        assertEquals("粘贴", mapped.action(key('2'.code, "ABC"), T9))
        assertNull(mapped.action(key('9'.code, "WXYZ"), T9))
        assertEquals("复制", (mapped.actionKey(key('a'.code, "A"), "复制") as ka.c).b)
    }

    @Test fun `chords round trip on every layout and synthesize identifiable action keys`() {
        val chord = ShortcutKeyChord("Z", ctrl = true, shift = true).encoded
        for (keyboard in ShortcutKeyboard.entries) {
            val mapping = mapOf(keyboard.keys.first() to chord)
            assertEquals(mapping, keyboard.decode(keyboard.encode(mapping)))
        }
        val release = adapter.actionKey(key('z'.code, "Z"), chord) as ka.c
        assertEquals(chord, release.b)
        assertEquals(listOf(chord), release.i)
        assertFalse(KeyboardShortcuts.isAction("Z"))
        assertFalse(KeyboardShortcuts.isAction("Ctrl"))
    }

    @Test fun `mapping storage keeps defaults until edited and ignores invalid entries`() {
        for (keyboard in ShortcutKeyboard.entries) {
            assertEquals(keyboard.defaults, keyboard.decode(null))
            assertEquals(keyboard.defaults, keyboard.decode(keyboard.encode(keyboard.defaults)))
            assertTrue(keyboard.keys.containsAll(keyboard.defaults.keys))
            assertEquals(keyboard.keys.toSet(), keyboard.rows.flatten().toSet())
            val panels = mapOf(keyboard.keys[0] to "剪贴板", keyboard.keys[1] to "常用语")
            assertEquals(panels, keyboard.decode(keyboard.encode(panels)))
        }
        assertEquals(emptyMap<String, String>(), ShortcutKeyboard.QWERTY.decode(""))
        assertEquals(mapOf("b" to "全选"), ShortcutKeyboard.QWERTY.decode("b=全选,bn=复制,c=删除,=,x"))
        assertEquals(mapOf("bn" to "全选"), ShortcutKeyboard.KEYBOARD18.decode("bn=全选,b=复制"))
        assertEquals("2 ABC", ShortcutKeyboard.NINE.keyLabel("abc"))
    }

    @Test fun `unrelated labels symbols controls and non shortcut letters are not gestures`() {
        assertNull(adapter.action(key('a'.code, "A"), QWERTY))
        // Cut moved from B to X on the native 26-key layout (pinyin, English, shape input).
        assertNull(adapter.action(key('b'.code, "B"), QWERTY))
        assertEquals("剪切", adapter.action(key('x'.code, "X"), QWERTY))
        assertNull(adapter.action(key('c'.code, "XC"), QWERTY))
        assertNull(adapter.action(key('c'.code, "复制"), QWERTY))
        assertNull(adapter.action(key('1'.code, "1"), QWERTY))
        assertNull(adapter.action(ka.c(-2, ka.f.BACKSPACE), QWERTY))
    }

    @Test fun `T9 maps five physical letter groups without binding adjacent number keys`() {
        val expected = mapOf('4' to "剪切", '6' to "段尾", '7' to "全选", '8' to "复制", '9' to "粘贴")
        for (split in listOf(false, true)) for (multiline in listOf(false, true)) {
            val letters = listOf("ABC", "DEF", "GHI", "JKL", "MNO", "PQRS", "TUV", "WXYZ")
                .mapIndexed { index, group ->
                    key('2'.code + index, if (multiline) group.lowercase().toList().joinToString("\n") else group,
                        group.map(Char::toString) + ('2'.code + index).toChar().toString() + group.lowercase().map(Char::toString))
                }
            val rows = letters.chunked(3).map { row ->
                if (split) ka.e(1f, row.take(1), row.drop(1)) else ka.e(1f, row, null)
            } + ka.e(1f, ('0'..'9').map { key(it.code, it.toString()) }, null)
            val keyboard = ka.g("t9", "九键", rows, listOf("T9"), 8f, 4f, true, 12f, true)
            // Handwriting tracks every letter group, including the keys without swipe shortcuts.
            assertEquals(letters, keys(keyboard).filter(adapter::letter))
            val shortcuts = keys(keyboard).mapNotNull { source ->
                adapter.action(source, T9)?.let { source.a.toChar() to it }
            }
            assertEquals(5, shortcuts.size)
            assertEquals(expected, shortcuts.toMap())
            keys(keyboard).forEach { source -> adapter.action(source, T9)?.let { action ->
                assertEquals(action, (adapter.actionKey(source, action) as ka.c).b)
            } }
            assertTrue(keys(keyboard).none { adapter.action(it, QWERTY) != null || adapter.action(it, KEYBOARD18) != null })
        }
    }

    @Test fun `T9 requires matching digit code and complete letter group`() {
        for ((code, label) in listOf('8' to "8", '7' to "TUV", '8' to "TV", '8' to "TUV8",
                'v' to "TUV", '2' to "ABC", '3' to "DEF", '5' to "JKL", '0' to "WXYZ")) {
            assertNull("$code / $label", adapter.action(key(code.code, label), T9))
        }
        assertNull(adapter.action(ka.c('8'.code, ka.f.SWITCH), T9))
        assertNull(adapter.action(key('c'.code, "C"), T9))
    }

    @Test fun `T9 release preserves the original digit hints popup menu and key geometry`() {
        val original = ka.c('8'.code, "TUV", 1f, 81.45f, 50f, ka.f.CHAR, "8", null,
            listOf("T", "U", "V", "8", "t", "u", "v"), 3, null, false, null, false, false, null, false, null)
        val action = adapter.actionKey(original, adapter.action(original, T9)!!) as ka.c
        assertEquals('8'.code, original.a)
        assertEquals("TUV", original.b)
        assertEquals(listOf("T", "U", "V", "8", "t", "u", "v"), original.i)
        assertEquals("复制", action.b)
        assertEquals(listOf("复制"), action.i)
        for (name in 'a'..'r') if (name !in listOf('a', 'b', 'i')) {
            val field = ka.c::class.java.getDeclaredField(name.toString())
            assertEquals("field $name", field.get(original), field.get(action))
        }
    }

    @Test fun `host layout gating accepts T9 and rejects number panels and unrelated engines`() {
        assertEquals(T9, KeyboardShortcutLayout.fromHost("T9", "t9", false))
        assertEquals(QWERTY, KeyboardShortcutLayout.fromHost("PINYIN", "qwerty", false))
        assertEquals(QWERTY, KeyboardShortcutLayout.fromHost("ENGLISH", "qwerty", false))
        assertEquals(KEYBOARD18, KeyboardShortcutLayout.fromHost("PINYIN", "qwerty", true))
        assertEquals(QWERTY, KeyboardShortcutLayout.fromHost("ENGLISH", "qwerty", true))
        for (mode in listOf("T9", "PINYIN", "ENGLISH", "SHUANGPIN", "STROKE", "HANDWRITING", "VOICE", null)) {
            for (layoutId in listOf("number", "stroke", "handwriting", "", null)) {
                assertNull(KeyboardShortcutLayout.fromHost(mode, layoutId, false))
                assertNull(KeyboardShortcutLayout.fromHost(mode, layoutId, true))
            }
        }
        assertNull(KeyboardShortcutLayout.fromHost("T9", "qwerty", false))
        assertNull(KeyboardShortcutLayout.fromHost("PINYIN", "t9", false))
        assertNull(KeyboardShortcutLayout.fromHost("T9", "t9", true))
        assertNull(KeyboardShortcutLayout.fromHost("SHUANGPIN", "qwerty", false))
    }

    @Test(expected = IllegalArgumentException::class) fun `release cannot synthesize an arbitrary action`() {
        adapter.actionKey(key('c'.code, "C"), "任意文字")
    }

    @Test fun `paragraph navigation handles boundaries offsets and empty text`() {
        val text = "第一段\n第二段\n"
        assertEquals(0, KeyboardShortcuts.paragraphPosition(text, 0, 0, false))
        assertEquals(0, KeyboardShortcuts.paragraphPosition(text, 3, 0, false))
        assertEquals(4, KeyboardShortcuts.paragraphPosition(text, 4, 0, false))
        assertEquals(7, KeyboardShortcuts.paragraphPosition(text, 4, 0, true))
        assertEquals(8, KeyboardShortcuts.paragraphPosition(text, text.length, 0, true))
        assertEquals(108, KeyboardShortcuts.paragraphPosition(text, 99, 100, false))
        assertEquals(12, KeyboardShortcuts.paragraphPosition("", 0, 12, true))
        assertEquals(0, KeyboardShortcuts.paragraphPosition(text, -2, 0, false))
    }
}
