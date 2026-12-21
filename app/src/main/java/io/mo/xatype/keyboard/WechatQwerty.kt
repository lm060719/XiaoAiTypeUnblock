package io.mo.xatype.keyboard

/** Offsets are percentages from the padded keycap centre, as in KeycapLabel. */
internal object WechatQwerty {
    const val EMOJI = -0x584103
    // Keep the entire row level, including letters without a shortcut.
    fun letterY(shortcutLabels: Boolean) = if (shortcutLabels) 0 else 6
    const val HINT_Y = -31

    fun applies(layout: KeycapLayout, kind: String, caption: String): Boolean =
        layout == KeycapLayout.QWERTY && kind == "CHAR" &&
            caption.length == 1 && caption[0].lowercaseChar() in 'a'..'z'

    fun arrange(style: KeycapStyle, shortcutLabels: Boolean = false): KeycapStyle {
        val label = style.label ?: return style
        if (!label.custom || label.hidden || label.icon != null || label.hint.isEmpty()) return style
        return style.copy(label = label.copy(x = 0, y = letterY(shortcutLabels),
            hintX = 0, hintY = HINT_Y))
    }
}
