package io.mo.xatype.keyboard

import io.mo.xatype.keyboard18.GroupedKeys
import io.mo.xatype.keyboard18.Keyboard14Keys
import io.mo.xatype.keyboard18.Keyboard18HostLayout
import io.mo.xatype.keyboard18.Keyboard18Keys

internal object PositionKeyCode {
    const val SHIFT = -1
    const val DELETE = -2
    const val ENTER = -6
    const val SEPARATOR = Keyboard18HostLayout.SEPARATOR_CODE
    const val SYMBOLS = -9
    const val LANGUAGE = -10
    const val RESET = -11
    const val RETURN = -12
    const val NUMBERS = -15
    const val T9_SYMBOLS = KeycapKeys.T9_SYMBOLS
    const val SPACE = 32
    const val COMMA = 44
    const val PERIOD = 46
}

internal data class PositionKey(
    val id: Int,
    val label: String,
    val spokenLabel: String = label,
    val weight: Float = 1f,
    val hint: String? = null,
)

internal object T9SidebarSymbols {
    const val DEFAULT = "，。？！"
    const val MAX_COUNT = 20
    const val DEFAULT_VISIBLE_COUNT = 4
    val VISIBLE_COUNT_RANGE = 4..6

    fun itemHeight(nativeItemHeight: Float, spacing: Float, visibleCount: Int): Float {
        val count = visibleCount.coerceIn(VISIBLE_COUNT_RANGE)
        if (count == DEFAULT_VISIBLE_COUNT || nativeItemHeight <= 0f) return nativeItemHeight
        val total = DEFAULT_VISIBLE_COUNT * nativeItemHeight + (DEFAULT_VISIBLE_COUNT - 1) * spacing
        return ((total - (count - 1) * spacing) / count).coerceAtLeast(1f)
    }

    fun parse(raw: String?): List<Char> {
        if (raw.isNullOrEmpty()) return DEFAULT.toList()
        // The host renders one UTF-16 Char per key. Never split supplementary characters.
        val parsed = raw.filter {
            !it.isSurrogate() && !it.isISOControl() && !it.isWhitespace() &&
                it.category != CharCategory.FORMAT && it !in '\uFE00'..'\uFE0F' && it != '\u20E3'
        }
            .toList()
            .distinct()
            .take(MAX_COUNT)
        return parsed.ifEmpty { DEFAULT.toList() }
    }

    fun preview(raw: String?, count: Int) = parse(raw).take(count.coerceIn(VISIBLE_COUNT_RANGE))
        .map { PositionKey(it.code, it.toString()) }

    fun normalize(raw: String?): String? {
        val parsed = parse(raw)
        return if (parsed == DEFAULT.toList()) null else parsed.joinToString("")
    }
}

private fun letterRow(letters: String) = letters.map { PositionKey(it.code, it.uppercase()) }

private fun thirdRow(letters: List<PositionKey>, separator: Boolean = false) =
    listOf(if (separator) PositionKey(PositionKeyCode.SEPARATOR, "分词") else
        PositionKey(PositionKeyCode.SHIFT, "⇧", "Shift", 1.4f)) +
        letters + PositionKey(PositionKeyCode.DELETE, "⌫", "删除", 1.4f)

private val bottomRow = listOf(
    PositionKey(PositionKeyCode.SYMBOLS, "符号"),
    PositionKey(PositionKeyCode.NUMBERS, "123", "数字"),
    PositionKey(PositionKeyCode.COMMA, "，", "逗号"),
    PositionKey(PositionKeyCode.SPACE, "空格", weight = 3f),
    PositionKey(PositionKeyCode.PERIOD, "。", "句号"),
    PositionKey(PositionKeyCode.LANGUAGE, "中英", "切换中英文"),
    PositionKey(PositionKeyCode.ENTER, "↵", "回车", 1.4f)
)

private fun groupedRows(keys: GroupedKeys): List<List<PositionKey>> =
    keys.rows.mapIndexed { index, row ->
        val letters = row.map { PositionKey(keys.code(it), it.uppercase()) }
        if (index == 2) thirdRow(letters, keys.separatorKey) else letters
    } + listOf(bottomRow)

private const val NINE_SIDE_WIDTH = 65f
private const val NINE_LETTER_WIDTH = 76.67f
private const val NINE_NARROW_WIDTH = 51f
private const val NINE_SPACE_WIDTH = 128f

private fun nineRows(): List<List<PositionKey?>> {
    val letters = KeyboardShortcuts.t9Letters.map { (digit, group) ->
        PositionKey(digit.code, "$digit ${group.uppercase()}", weight = NINE_LETTER_WIDTH)
    }
    return listOf(
        listOf(
            null,
            PositionKey(PositionKeyCode.T9_SYMBOLS, "@#", "符号", NINE_LETTER_WIDTH),
            letters[0],
            letters[1],
            PositionKey(PositionKeyCode.DELETE, "⌫", "删除", NINE_SIDE_WIDTH)
        ),
        listOf(
            null,
            letters[2],
            letters[3],
            letters[4],
            PositionKey(PositionKeyCode.RESET, "重输", weight = NINE_SIDE_WIDTH)
        ),
        listOf(
            null,
            letters[5],
            letters[6],
            letters[7],
            PositionKey('0'.code, "0", weight = NINE_SIDE_WIDTH)
        ),
        listOf(
            PositionKey(PositionKeyCode.SYMBOLS, "符号", weight = NINE_SIDE_WIDTH),
            PositionKey(PositionKeyCode.NUMBERS, "123", "数字", weight = NINE_NARROW_WIDTH),
            PositionKey(PositionKeyCode.SPACE, "空格", weight = NINE_SPACE_WIDTH),
            PositionKey(PositionKeyCode.LANGUAGE, "中英", "切换中英文", weight = NINE_NARROW_WIDTH),
            PositionKey(PositionKeyCode.ENTER, "↵", "回车", weight = NINE_SIDE_WIDTH)
        )
    )
}

private fun strokeRows() = listOf(
    PositionKey('1'.code, "一", "横"),
    PositionKey('2'.code, "丨", "竖"),
    PositionKey('3'.code, "丿", "撇"),
    PositionKey('4'.code, "丶", "点"),
    PositionKey('5'.code, "𠃋", "折"),
    PositionKey('6'.code, "通配"),
    PositionKey(PositionKeyCode.SEPARATOR, "分词"),
    PositionKey('：'.code, "：", "冒号"),
    PositionKey('；'.code, "；", "分号"),
).mapIndexed { index, key -> key.copy(hint = (index + 1).toString()) }.chunked(3)

/** An order is a permutation of stable key IDs, indexed by the original slots in the preview. */
internal enum class KeyboardPositions(val title: String, val rows: List<List<PositionKey?>>) {
    QWERTY("26 键", listOf(letterRow("qwertyuiop"), letterRow("asdfghjkl"),
        thirdRow(letterRow("zxcvbnm")), bottomRow)),
    NINE("9 键", nineRows()),
    GROUPED18("18 键", groupedRows(Keyboard18Keys)),
    GROUPED14("14 键", groupedRows(Keyboard14Keys)),
    STROKE("笔画", strokeRows());

    val prefKey = "pref_key_positions_${name.lowercase()}"
    val keys = rows.flatten().filterNotNull().associateBy(PositionKey::id)
    val defaultOrder = keys.keys.toList()

    fun decode(raw: String?): List<Int> {
        if (raw.isNullOrEmpty()) return defaultOrder
        val ids = raw.split(',').map { it.toIntOrNull() ?: return defaultOrder }
        if (this == NINE && ids.size == LEGACY_NINE_IDS.size && ids.toSet() == LEGACY_NINE_IDS) {
            val iter = ids.iterator()
            return defaultOrder.map { id -> if (id in LEGACY_NINE_IDS) iter.next() else id }
        }
        return ids.takeIf { it.size == defaultOrder.size && it.toSet() == keys.keys } ?: defaultOrder
    }

    fun movedKeys(raw: String?): Map<Int, Int> = defaultOrder.zip(decode(raw))
        .filter { (slot, key) -> slot != key }.toMap()

    companion object {
        private val LEGACY_NINE_IDS = KeyboardShortcuts.t9Letters.keys.map(Char::code).toSet()
    }
}
