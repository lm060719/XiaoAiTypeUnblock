package io.mo.xatype.keyboard

/** Offsets are percentages from the padded keycap centre, as in KeycapLabel. */
internal object WechatQwerty {
    const val EMOJI = -0x584103
    // Keep the entire row level, including letters without a shortcut.
    fun letterY(shortcutLabels: Boolean, numberRow: Boolean = false) = when {
        !shortcutLabels -> 6
        numberRow -> -6
        else -> 0
    }
    const val HINT_Y = -31
    const val CORNER_X = -27
    const val CORNER_Y = -34

    fun applies(layout: KeycapLayout, kind: String, caption: String): Boolean =
        layout == KeycapLayout.QWERTY && kind == "CHAR" &&
            caption.length == 1 && caption[0].lowercaseChar() in 'a'..'z'

    fun arrange(style: KeycapStyle, shortcutLabels: Boolean = false, numberRow: Boolean = false,
        cornerHints: Boolean = false, stack: Boolean = true): KeycapStyle {
        val label = style.label ?: return style
        if (!label.custom || label.hidden || label.icon != null || label.hint.isEmpty()) return style
        val corner = numberRow && cornerHints
        if (!stack && !corner) return style
        return style.copy(label = label.copy(
            x = if (stack) 0 else label.x,
            y = if (stack) letterY(shortcutLabels, numberRow) else label.y,
            hintX = if (corner) CORNER_X else 0,
            hintY = if (corner) CORNER_Y else HINT_Y))
    }
}
