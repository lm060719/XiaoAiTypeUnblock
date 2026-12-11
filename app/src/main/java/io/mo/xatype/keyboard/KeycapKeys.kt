package io.mo.xatype.keyboard

internal enum class KeycapLayout(val title: String, val positions: KeyboardPositions? = null) {
    QWERTY("26 键", KeyboardPositions.QWERTY),
    T9("9 键", KeyboardPositions.NINE),
    KEYBOARD18("18 键", KeyboardPositions.GROUPED18),
    KEYBOARD14("14 键", KeyboardPositions.GROUPED14),
    STROKE("笔画", KeyboardPositions.STROKE),
    OTHER("数字与符号");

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

    fun letter(layout: KeycapLayout, code: Int, label: String): Boolean {
        if (layout == KeycapLayout.T9 && code in '2'.code..'9'.code) return true
        val text = label.filterNot(Char::isWhitespace)
        return text.isNotEmpty() && text.all { it in 'A'..'Z' || it in 'a'..'z' }
    }

    fun previewLetter(layout: KeycapLayout, key: PositionKey): Boolean = key.id >= 0 &&
        letter(layout, key.id, key.label)

    private val bottom = KeyboardPositions.QWERTY.rows.last().filterNotNull()
    private val delete = PositionKey(PositionKeyCode.DELETE, "⌫", "删除")
    private val symbols = listOf("1234567890", "@#$%&-+()", "!?/;:，。_=", "[]{}<>*'\"")
        .map { row -> row.map { PositionKey(it.code, it.toString()) } }

    fun rows(layout: KeycapLayout, readOrder: (KeyboardPositions) -> String?): List<List<PositionKey?>> {
        if (layout == KeycapLayout.OTHER) return symbols + listOf(bottom)
        if (layout == KeycapLayout.T9) return listOf(
            listOf(PositionKey(-17, "@#")) + KeyboardPositions.NINE.rows[0].drop(1) + delete,
            KeyboardPositions.NINE.rows[1] + PositionKey(-11, "重输"),
            KeyboardPositions.NINE.rows[2] + PositionKey('0'.code, "0"),
            bottom
        )
        val positions = checkNotNull(layout.positions)
        val order = positions.defaultOrder.zip(positions.decode(readOrder(positions))).toMap()
        val arranged = positions.rows.map { row ->
            row.map { slot ->
                slot?.let { original ->
                    positions.keys[order[original.id]]?.copy(weight = original.weight) ?: original
                }
            }
        }
        return if (layout == KeycapLayout.STROKE) arranged.mapIndexed { index, row ->
            row + when (index) {
                0 -> delete
                1 -> PositionKey(-11, "重输")
                else -> PositionKey('0'.code, "0")
            }
        } + listOf(bottom) else arranged
    }
}
