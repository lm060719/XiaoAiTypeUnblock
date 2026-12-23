package io.mo.xatype.keyboard

import io.mo.xatype.keyboard18.GroupedKeys
import io.mo.xatype.keyboard18.Keyboard14Keys
import io.mo.xatype.keyboard18.Keyboard18HostLayout
import io.mo.xatype.keyboard18.Keyboard18Keys

internal object PositionKeyCode {
    const val EMPTY = 0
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
    val custom: CustomKey? = null,
)

internal enum class Sidebar(val symbolsKey: String, val countKey: String, val defaults: String) {
    T9("pref_t9_sidebar_symbols", "pref_t9_sidebar_visible_count", "，。？！"),
    NUMBER("pref_number_sidebar_symbols", "pref_number_sidebar_visible_count", "+-*/%#");

    fun normalize(raw: String?): String? = parse(raw, "").joinToString("")
        .takeUnless { it.isEmpty() || (this == T9 && it == defaults) }

    fun parse(raw: String?, fallback: String = defaults): List<Char> {
        if (raw.isNullOrEmpty()) return fallback.toList()
        // The host renders one UTF-16 Char per key. Never split supplementary characters.
        val parsed = raw.filter {
            !it.isSurrogate() && !it.isISOControl() && !it.isWhitespace() &&
                it.category != CharCategory.FORMAT && it !in '\uFE00'..'\uFE0F' && it != '\u20E3'
        }
            .toList()
            .distinct()
            .take(MAX_COUNT)
        return parsed.ifEmpty { fallback.toList() }
    }

    fun preview(raw: String?, count: Int) = parse(raw).take(count.coerceIn(VISIBLE_COUNT_RANGE))
        .map { PositionKey(it.code, it.toString()) }

    companion object {
        fun forHost(id: String?) = when (id) {
            "t9" -> T9
            "number" -> NUMBER
            else -> null
        }

        const val MAX_COUNT = 20
        const val DEFAULT_VISIBLE_COUNT = 4
        val VISIBLE_COUNT_RANGE = 4..6

        fun itemHeight(nativeItemHeight: Float, spacing: Float, visibleCount: Int): Float {
            val count = visibleCount.coerceIn(VISIBLE_COUNT_RANGE)
            if (count == DEFAULT_VISIBLE_COUNT || nativeItemHeight <= 0f) return nativeItemHeight
            val total = DEFAULT_VISIBLE_COUNT * nativeItemHeight + (DEFAULT_VISIBLE_COUNT - 1) * spacing
            return ((total - (count - 1) * spacing) / count).coerceAtLeast(1f)
        }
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

private fun numberRows() = listOf(
    listOf(null, PositionKey('1'.code, "1", weight = NINE_LETTER_WIDTH),
        PositionKey('2'.code, "2", weight = NINE_LETTER_WIDTH),
        PositionKey('3'.code, "3", weight = NINE_LETTER_WIDTH),
        PositionKey(PositionKeyCode.DELETE, "⌫", "删除", NINE_SIDE_WIDTH)),
    listOf(null, PositionKey('4'.code, "4", weight = NINE_LETTER_WIDTH),
        PositionKey('5'.code, "5", weight = NINE_LETTER_WIDTH),
        PositionKey('6'.code, "6", weight = NINE_LETTER_WIDTH),
        PositionKey(PositionKeyCode.PERIOD, ".", weight = NINE_SIDE_WIDTH)),
    listOf(null, PositionKey('7'.code, "7", weight = NINE_LETTER_WIDTH),
        PositionKey('8'.code, "8", weight = NINE_LETTER_WIDTH),
        PositionKey('9'.code, "9", weight = NINE_LETTER_WIDTH),
        PositionKey('@'.code, "@", weight = NINE_SIDE_WIDTH)),
    listOf(
        PositionKey(PositionKeyCode.SYMBOLS, "符号", weight = NINE_SIDE_WIDTH),
        PositionKey(PositionKeyCode.RETURN, "返回", weight = NINE_LETTER_WIDTH),
        PositionKey('0'.code, "0", weight = NINE_LETTER_WIDTH),
        PositionKey(PositionKeyCode.SPACE, "空格", weight = NINE_LETTER_WIDTH),
        PositionKey(PositionKeyCode.ENTER, "↵", "回车", weight = NINE_SIDE_WIDTH)
    )
)

/** An order is a permutation of stable key IDs, indexed by the original slots in the preview. */
internal enum class KeyboardPositions(val title: String, val rows: List<List<PositionKey?>>) {
    QWERTY("26 键", listOf(letterRow("qwertyuiop"), letterRow("asdfghjkl"),
        thirdRow(letterRow("zxcvbnm")), bottomRow)),
    NINE("9 键", nineRows()),
    GROUPED18("18 键", groupedRows(Keyboard18Keys)),
    GROUPED14("14 键", groupedRows(Keyboard14Keys)),
    STROKE("笔画", strokeRows()),
    NUMBER("数字键盘", numberRows());

    val sidebar: Sidebar?
        get() = when (this) {
            NINE -> Sidebar.T9
            NUMBER -> Sidebar.NUMBER
            else -> null
        }

    val prefKey = "pref_key_positions_${name.lowercase()}"
    val keys = rows.flatten().filterNotNull().associateBy(PositionKey::id)
    val defaultOrder = keys.keys.toList()

    val canHideKeys get() = this == NINE || this == NUMBER

    val functions get() = keys.values.filter { it.id < 0 || it.id == PositionKeyCode.SPACE }

    // The original ID follows swaps. A filled slot retains its hidden key for restoration.
    fun encode(order: List<Int>, hidden: Set<Int>, custom: Map<Int, CustomKey> = emptyMap()): String? {
        if (order == defaultOrder && hidden.isEmpty()) return null
        return order.joinToString(",") { id ->
            if (!canHideKeys || id !in hidden) id.toString()
            else "!$id" + (custom[id]?.let { ":" + it.encode() } ?: "")
        }
    }

    data class Saved(val order: List<Int>, val hidden: Set<Int> = emptySet(),
                     val custom: Map<Int, CustomKey> = emptyMap())

    fun saved(raw: String?): Saved {
        val fallback = Saved(defaultOrder)
        if (raw.isNullOrEmpty()) return fallback
        val hidden = mutableSetOf<Int>()
        val custom = mutableMapOf<Int, CustomKey>()
        val ids = raw.split(',').map { token ->
            if (canHideKeys && token.startsWith('!')) {
                val id = token.substringBefore(':').drop(1).toIntOrNull() ?: return fallback
                hidden.add(id)
                if (':' in token) {
                    custom[id] = CustomKey.decode(token.substringAfter(':'), this) ?: return fallback
                }
                id
            } else token.toIntOrNull() ?: return fallback
        }
        if (this == NINE && hidden.isEmpty() && ids.size == LEGACY_NINE_IDS.size && ids.toSet() == LEGACY_NINE_IDS) {
            val iter = ids.iterator()
            return Saved(defaultOrder.map { id -> if (id in LEGACY_NINE_IDS) iter.next() else id })
        }
        if (ids.size != keys.size || ids.toSet() != keys.keys) return fallback
        return Saved(ids, hidden, custom)
    }

    fun decode(raw: String?) = saved(raw).order

    fun movedKeys(order: List<Int>): Map<Int, Int> = defaultOrder.zip(order)
        .filter { (slot, key) -> slot != key }.toMap()

    fun preview(id: Int, custom: CustomKey): PositionKey {
        val code = CustomKey.code(this, defaultOrder.indexOf(id))
        return when (custom) {
            is CustomKey.Text -> PositionKey(code, custom.caption, custom.value, custom = custom)
            is CustomKey.Function -> keys.getValue(custom.id).copy(id = code, custom = custom)
        }
    }

    companion object {
        private val LEGACY_NINE_IDS = KeyboardShortcuts.t9Letters.keys.map(Char::code).toSet()
    }
}
