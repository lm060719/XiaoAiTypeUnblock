package io.mo.xatype.keyboard

internal object ShortcutLabelColor {
    fun resolve(keyColor: Int, rgb: Int, opacity: Int, outline: Boolean = false): Int {
        val base = if (rgb < 0) keyColor else rgb or 0xff000000.toInt()
        val alpha = if (outline) 255 else base ushr 24
        return (base and 0xffffff) or (((alpha * opacity + 50) / 100) shl 24)
    }
}
