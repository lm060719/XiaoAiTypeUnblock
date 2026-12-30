package io.mo.xatype.hooks

internal fun normalizeClipboardQuery(query: String) = query.lowercase()

internal fun clipboardRecordMatches(
    selected: String?, origin: String?, text: String, query: String, readings: () -> Map<Int, String>
): Boolean = (selected == null || selected == origin) && clipboardMatches(text, query, readings)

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

internal data class ClipboardSearchFieldStyle(
    val fill: Int,
    val stroke: Int,
    val hint: Int,
    val ripple: Int
)

/**
 * Align the search bar's horizontal margins to a visible clipboard/phrase card inside [hostWidth].
 * Rejects off-screen or mid-swipe pager items so margins only snap to settled symmetric cards.
 */
internal fun clipboardSearchHorizontalMargins(
    hostWidth: Int,
    hostPaddingLeft: Int,
    hostPaddingRight: Int,
    cardLeftInHost: Int,
    cardWidth: Int,
    maxMargin: Int,
    maxAsymmetry: Int
): Pair<Int, Int>? {
    if (hostWidth <= 0 || cardWidth <= 0) return null
    val cardRightInHost = cardLeftInHost + cardWidth
    if (cardLeftInHost < 0 || cardRightInHost > hostWidth) return null
    val leftMargin = (cardLeftInHost - hostPaddingLeft).coerceAtLeast(0)
    val rightMargin = (hostWidth - hostPaddingRight - cardRightInHost).coerceAtLeast(0)
    if (leftMargin > maxMargin || rightMargin > maxMargin) return null
    if (kotlin.math.abs(leftMargin - rightMargin) > maxAsymmetry) return null
    return leftMargin to rightMargin
}

/**
 * Derive recessed input-field colors from the clipboard card palette so the search bar
 * reads as an inset text field rather than another content card, in both dark and light themes.
 */
internal fun clipboardSearchFieldColors(
    card: Int,
    primaryText: Int,
    darkText: Boolean
): ClipboardSearchFieldStyle {
    val cardAlpha = card ushr 24
    val cardR = (card ushr 16) and 0xFF
    val cardG = (card ushr 8) and 0xFF
    val cardB = card and 0xFF
    val fill = when {
        cardAlpha == 0 -> withSearchAlpha(if (darkText) 0x000000 else 0xFFFFFF, if (darkText) 12 else 20)
        darkText && cardR > 235 && cardG > 235 && cardB > 235 -> {
            val insetAlpha = ((cardAlpha / 255f) * 18f).toInt().coerceIn(12, 20)
            withSearchAlpha(0x000000, insetAlpha)
        }
        cardAlpha >= 220 -> {
            val scale = if (darkText) 0.92f else 0.74f
            packSearchArgb(
                cardAlpha,
                (cardR * scale).toInt(),
                (cardG * scale).toInt(),
                (cardB * scale).toInt()
            )
        }
        else -> {
            val alphaScale = if (darkText) 0.75f else 0.65f
            val rgbScale = if (darkText) 0.94f else 1f
            packSearchArgb(
                (cardAlpha * alphaScale).toInt().coerceAtLeast(16),
                (cardR * rgbScale).toInt(),
                (cardG * rgbScale).toInt(),
                (cardB * rgbScale).toInt()
            )
        }
    }
    val stroke = withSearchAlpha(primaryText, if (darkText) 24 else 32)
    val hint = withSearchAlpha(primaryText, if (darkText) 130 else 148)
    val ripple = withSearchAlpha(primaryText, if (darkText) 22 else 36)
    return ClipboardSearchFieldStyle(fill = fill, stroke = stroke, hint = hint, ripple = ripple)
}

private fun withSearchAlpha(rgb: Int, alpha: Int): Int =
    (alpha.coerceIn(0, 255) shl 24) or (rgb and 0x00FFFFFF)

private fun packSearchArgb(a: Int, r: Int, g: Int, b: Int): Int =
    (a.coerceIn(0, 255) shl 24) or
        (r.coerceIn(0, 255) shl 16) or
        (g.coerceIn(0, 255) shl 8) or
        b.coerceIn(0, 255)
