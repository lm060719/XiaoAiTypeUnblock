package io.mo.xatype.keyboard

internal enum class ClipboardSourcePosition(val title: String, val right: Boolean, val bottom: Boolean) {
    TOP_LEFT("左上", false, false),
    TOP_RIGHT("右上", true, false),
    BOTTOM_RIGHT("右下", true, true),
    BOTTOM_LEFT("左下", false, true);

    companion object {
        fun resolve(value: Int) = entries.getOrNull(value) ?: TOP_LEFT
    }
}
