package io.mo.xatype.keyboard

import io.mo.xatype.keyboard18.Keyboard14Keys
import io.mo.xatype.keyboard18.Keyboard18Keys

internal enum class KeycapLayout(val title: String, val positions: KeyboardPositions? = null) {
    QWERTY("26 键", KeyboardPositions.QWERTY),
    T9("9 键", KeyboardPositions.NINE),
    KEYBOARD18("18 键", KeyboardPositions.GROUPED18),
    KEYBOARD14("14 键", KeyboardPositions.GROUPED14),
    STROKE("笔画", KeyboardPositions.STROKE),
    OTHER("数字键盘");

    val fullWidthRows: Boolean
        get() = this != QWERTY

    val hasSidebar: Boolean
        get() = this == T9 || this == OTHER

    companion object {
        fun fromHost(layout: KeyboardShortcutLayout?, nativeId: String?): KeycapLayout = when (layout) {
            KeyboardShortcutLayout.QWERTY -> QWERTY
            KeyboardShortcutLayout.T9 -> T9
            KeyboardShortcutLayout.KEYBOARD18 -> KEYBOARD18
            KeyboardShortcutLayout.KEYBOARD14 -> KEYBOARD14
            null -> when (nativeId) {
                "stroke", "bihua" -> STROKE
                "qwerty" -> QWERTY
                "t9" -> T9
                else -> OTHER
            }
        }
    }
}

internal object KeycapKeys {
    const val T9_SYMBOLS = -17
    val t9Sidebar = "，。？！".map { PositionKey(it.code, it.toString()) }
    val numberSidebar = "+-*/".map { PositionKey(it.code, it.toString()) }

    fun sidebar(layout: KeycapLayout): List<PositionKey> = when (layout) {
        KeycapLayout.T9 -> t9Sidebar
        KeycapLayout.OTHER -> numberSidebar
        else -> emptyList()
    }

    // The QWERTY Shift slot turns into the segmentation key during Chinese composition.
    val collageSlotVariants = mapOf(
        "QWERTY:${PositionKeyCode.SEPARATOR}" to "QWERTY:${PositionKeyCode.SHIFT}"
    )

    fun id(layout: KeycapLayout, code: Int, kind: String): String? {
        if (kind == "GAP" || kind == "PLACEHOLDER" || code == 0) return null
        return "${layout.name}:${normalize(code, kind)}"
    }

    private fun normalize(code: Int, kind: String): Int = when (kind) {
        "ENTER" -> PositionKeyCode.ENTER
        "BACKSPACE" -> PositionKeyCode.DELETE
        "SHIFT" -> PositionKeyCode.SHIFT
        "SPACE" -> PositionKeyCode.SPACE
        else -> when (code) {
            in 'A'.code..'Z'.code -> code + ('a' - 'A')
            '，'.code -> PositionKeyCode.COMMA
            '。'.code -> PositionKeyCode.PERIOD
            else -> code
        }
    }

    fun letter(layout: KeycapLayout, code: Int, label: String, isCharacter: Boolean = true): Boolean {
        if (layout == KeycapLayout.T9 && code == T9_SYMBOLS) return true
        if (!isCharacter) return false
        if (layout == KeycapLayout.T9 && code in '2'.code..'9'.code) return true
        if (layout == KeycapLayout.OTHER && code in '0'.code..'9'.code) return true
        if (layout == KeycapLayout.QWERTY && code in '0'.code..'9'.code) return true
        val text = label.filterNot(Char::isWhitespace)
        return text.isNotEmpty() && text.all { it in 'A'..'Z' || it in 'a'..'z' }
    }

    fun previewLetter(layout: KeycapLayout, key: PositionKey): Boolean =
        letter(layout, key.id, key.label, isCharacter = key.id >= 0)

    fun sidebarId(layout: KeycapLayout, code: Int): String? = sidebar(layout).firstOrNull { it.id == code }
        ?.let { id(layout, it.id, "CHAR") }

    fun t9SidebarId(code: Int): String? = sidebarId(KeycapLayout.T9, code)

    private val bottom = KeyboardPositions.QWERTY.rows.last().filterNotNull()
    // Relative widths of the phone's portrait numpad. Both rows total about 360 dp before gaps.
    private const val NUMPAD_SIDE_WIDTH = 65f
    private const val NUMPAD_LETTER_WIDTH = 76.67f
    private const val NUMPAD_NARROW_WIDTH = 51f
    private const val NUMPAD_SPACE_WIDTH = 128f
    private const val GROUPED14_SIDE_GAP_WEIGHT = .08f
    private val numpadBottom = bottom.filter { it.id != PositionKeyCode.COMMA && it.id != PositionKeyCode.PERIOD }
        .map { key -> key.copy(weight = when (key.id) {
            PositionKeyCode.SPACE -> NUMPAD_SPACE_WIDTH
            PositionKeyCode.NUMBERS, PositionKeyCode.LANGUAGE -> NUMPAD_NARROW_WIDTH
            else -> NUMPAD_SIDE_WIDTH
        }) }
    private val delete = PositionKey(PositionKeyCode.DELETE, "⌫", "删除")
    private val symbols = listOf("1234567890", "@#$%&-+()", "!?/;:，。_=", "[]{}<>*'\"")
        .map { row -> row.map { PositionKey(it.code, it.toString()) } }

    private val numberPadRows: List<List<PositionKey?>> = listOf(
        listOf(null, PositionKey('1'.code, "1", weight = NUMPAD_LETTER_WIDTH),
            PositionKey('2'.code, "2", weight = NUMPAD_LETTER_WIDTH),
            PositionKey('3'.code, "3", weight = NUMPAD_LETTER_WIDTH),
            delete.copy(weight = NUMPAD_SIDE_WIDTH)),
        listOf(null, PositionKey('4'.code, "4", weight = NUMPAD_LETTER_WIDTH),
            PositionKey('5'.code, "5", weight = NUMPAD_LETTER_WIDTH),
            PositionKey('6'.code, "6", weight = NUMPAD_LETTER_WIDTH),
            PositionKey(PositionKeyCode.PERIOD, ".", weight = NUMPAD_SIDE_WIDTH)),
        listOf(null, PositionKey('7'.code, "7", weight = NUMPAD_LETTER_WIDTH),
            PositionKey('8'.code, "8", weight = NUMPAD_LETTER_WIDTH),
            PositionKey('9'.code, "9", weight = NUMPAD_LETTER_WIDTH),
            PositionKey('@'.code, "@", weight = NUMPAD_SIDE_WIDTH)),
        listOf(
            PositionKey(PositionKeyCode.SYMBOLS, "符号", weight = NUMPAD_SIDE_WIDTH),
            PositionKey(PositionKeyCode.RETURN, "返回", weight = NUMPAD_LETTER_WIDTH),
            PositionKey('0'.code, "0", weight = NUMPAD_LETTER_WIDTH),
            PositionKey(PositionKeyCode.SPACE, "空格", weight = NUMPAD_LETTER_WIDTH),
            PositionKey(PositionKeyCode.ENTER, "↵", "回车", weight = NUMPAD_SIDE_WIDTH)
        )
    )

    fun symbolRows(): List<List<PositionKey>> = symbols + listOf(bottom)

    private val qwertyNumberKeys: List<PositionKey> = "1234567890".map { PositionKey(it.code, it.toString()) }

    fun rows(layout: KeycapLayout, qwertyNumberRow: Boolean = false,
             readOrder: (KeyboardPositions) -> String?): List<List<PositionKey?>> {
        if (layout == KeycapLayout.OTHER) return numberPadRows
        val positions = checkNotNull(layout.positions)
        val order = positions.defaultOrder.zip(positions.decode(readOrder(positions))).toMap()
        val arranged = positions.rows.map { row ->
            row.map { slot ->
                slot?.let { original ->
                    positions.keys[order[original.id]]?.copy(weight = original.weight) ?: original
                }
            }
        }
        return when (layout) {
            KeycapLayout.QWERTY -> if (qwertyNumberRow) listOf(qwertyNumberKeys) + arranged else arranged
            KeycapLayout.T9 -> arranged
            KeycapLayout.STROKE -> numpadRows(arranged, false)
            KeycapLayout.KEYBOARD18, KeycapLayout.KEYBOARD14 -> {
                val grouped = if (layout == KeycapLayout.KEYBOARD14) Keyboard14Keys else Keyboard18Keys
                val third = arranged[2]
                val letters = third.subList(1, third.lastIndex)
                val center = if (grouped.separatorKey) listOf(null) + letters + listOf(null) else letters
                val first = third.first()?.copy(weight = grouped.controlWeight)
                val last = third.last()?.copy(weight = grouped.controlWeight)
                arranged.toMutableList().apply { this[2] = listOf(first) + center + last }
            }
            else -> arranged
        }
    }

    fun slotWeight(layout: KeycapLayout, key: PositionKey?): Float = key?.weight ?: when (layout) {
        KeycapLayout.T9, KeycapLayout.STROKE, KeycapLayout.OTHER -> NUMPAD_SIDE_WIDTH
        KeycapLayout.KEYBOARD14 -> GROUPED14_SIDE_GAP_WEIGHT
        else -> 1f
    }

    fun rowWidth(layout: KeycapLayout, row: List<PositionKey?>): Float =
        row.sumOf { slotWeight(layout, it).toDouble() }.toFloat()

    private fun numpadRows(rows: List<List<PositionKey?>>, t9: Boolean): List<List<PositionKey?>> =
        rows.mapIndexed { index, row ->
            val main = if (t9 && index == 0) listOf(PositionKey(T9_SYMBOLS, "@#")) + row.drop(1) else row
            val control = when (index) {
                0 -> delete
                1 -> PositionKey(-11, "重输")
                else -> PositionKey('0'.code, "0")
            }
            // The punctuation panel occupies the left column above the symbols key in portrait.
            listOf(null) + main.map { it?.copy(weight = NUMPAD_LETTER_WIDTH) } + control.copy(weight = NUMPAD_SIDE_WIDTH)
        } + listOf(numpadBottom)
}
