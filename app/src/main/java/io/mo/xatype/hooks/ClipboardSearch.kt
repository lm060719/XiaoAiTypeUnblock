package io.mo.xatype.hooks

internal fun normalizeClipboardQuery(query: String) = query.lowercase()

/** Match across Chinese and ASCII runs without building a second copy of long clips. */
internal fun clipboardMatches(text: String, query: String, readings: () -> Map<Int, String>): Boolean {
    if (text.contains(query, ignoreCase = true)) return true
    if (query.none { it in 'a'..'z' } || text.none { it.code >= 0x3400 }) return false
    val table = readings()
    val full = StringBuilder()
    val initials = StringBuilder()
    for (ch in text) {
        val syllable = if (ch.code >= 0x3400) table[ch.code] else null
        if (syllable != null) {
            full.append(syllable)
            initials.append(syllable.first())
        } else {
            full.append(ch.lowercaseChar())
            initials.append(ch.lowercaseChar())
        }
        if (full.length >= 512) {
            if (full.contains(query) || initials.contains(query)) return true
            full.delete(0, (full.length - query.length + 1).coerceAtLeast(0))
            initials.delete(0, (initials.length - query.length + 1).coerceAtLeast(0))
        }
    }
    return full.contains(query) || initials.contains(query)
}

// Both positions are relative to the IME window. Ignore stale insets while MIUI
// restores the keyboard and keep the results above either visible surface.
internal fun clipboardSearchTop(clipboard: Int, keyboard: Int?, window: Int, minimum: Int): Int? {
    val inset = keyboard?.takeIf { it in minimum until window }
    val panel = clipboard.takeIf { it in minimum..window }
    return when {
        inset == null -> panel
        panel == null -> inset
        else -> minOf(inset, panel)
    }
}
