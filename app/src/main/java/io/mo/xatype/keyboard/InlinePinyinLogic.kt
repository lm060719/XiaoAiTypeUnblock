package io.mo.xatype.keyboard

import android.text.InputType

/**
 * Pure decision logic for inline pinyin composing, ported from
 * xiaoai-inline-pinyin (PinyinLogic.java). Kept free of hooks so it can be
 * unit-tested on a desktop JVM.
 *
 * Whatever is typed in a Chinese session may be mirrored into the editor
 * immediately, first letter included, pinyin/English mixed input included.
 * The only bottom lines live in [isEligibleInputType] (password/number
 * fields) and in the hook (English subtype, committed hanzi untouched).
 */
object InlinePinyinLogic {

    /**
     * Only plain text editors may receive composing text. Passwords,
     * TYPE_NULL (terminals etc.) and number/phone/datetime fields are
     * excluded, so pinyin letters can never leak into a password box.
     */
    fun isEligibleInputType(inputType: Int): Boolean {
        if (inputType == InputType.TYPE_NULL) return false
        val cls = inputType and InputType.TYPE_MASK_CLASS
        if (cls != InputType.TYPE_CLASS_TEXT) return false
        val variation = inputType and InputType.TYPE_MASK_VARIATION
        return variation != InputType.TYPE_TEXT_VARIATION_PASSWORD &&
            variation != InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD &&
            variation != InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
    }

    /**
     * Pinyin-like: lowercase letters with optional syllable separators
     * (apostrophe or single spaces), e.g. "nihao", "ni'hao", "ni hao".
     * Capitalised toolbar English, key labels with symbols/digits and
     * candidate hanzi never match.
     */
    fun isPinyinLike(s: CharSequence?): Boolean {
        if (s == null) return false
        val n = s.length
        if (n == 0) return false
        var prevSep = true // first char must be a letter
        for (i in 0 until n) {
            val c = s[i]
            if (c in 'a'..'z') {
                prevSep = false
            } else if (c == '\'' || c == ' ') {
                if (prevSep) return false
                prevSep = true
            } else {
                return false
            }
        }
        return true // trailing separator ("ni'") is fine while typing
    }

    /**
     * Host finish/empty-clear while our letters are in the editor: the
     * finish itself must still be swallowed (letting it through would commit
     * the letters as permanent text), but an immediate active clear must
     * follow or the last letters stay behind.
     */
    fun shouldScheduleClearOnHostClear(
        eligible: Boolean,
        hostComposing: Boolean,
        ourLetters: Int
    ): Boolean = eligible && !hostComposing && ourLetters > 0

    fun stripSeparators(s: String): String {
        val sb = StringBuilder(s.length)
        for (c in s) if (c != ' ' && c != '\'') sb.append(c)
        return sb.toString()
    }

    /**
     * Is [next] a plausible continuation of typing [prev]? Covers appending
     * letters, backspacing, last-syllable correction, and the remaining
     * suffix after a partial candidate commit (nihaoma -> ma). Wholesale
     * replacement (English candidate words changing) is rejected.
     */
    fun isContinuation(prev: String, next: String): Boolean {
        if (prev.isEmpty() || next.isEmpty()) return false
        val p = stripSeparators(prev)
        val q = stripSeparators(next)
        if (p == q) return true
        if (q.startsWith(p) && q.length - p.length <= 3) return true // typed more letters
        if (p.startsWith(q)) return true // backspace
        if (p.endsWith(q) && q.length < p.length) return true // remaining pinyin after partial commit
        // Deliberately no "similar prefix" rule: apple -> apply must not count
        // as typing continuation. A missed sync is preferable to a wrong one.
        return false
    }

    /** Any candidate string with at least one letter syncs immediately. */
    fun shouldPromote(streak: Int, startedShort: Boolean, current: String): Boolean =
        stripSeparators(current).length >= 1

    /**
     * Cheap pre-check for the draw/measure/layout channels, which fire many
     * times per frame: only lowercase letters / space / apostrophe, at least
     * one letter. Uppercase key labels and all hanzi candidates are rejected.
     */
    fun isDrawCandidate(s: String?): Boolean =
        s != null && isDrawCandidate(s as CharSequence, 0, s.length)

    /** Range version: scans in place, no substring allocation. */
    fun isDrawCandidate(s: CharSequence?, start: Int, end: Int): Boolean {
        if (s == null || start < 0 || end > s.length || end < start) return false
        if (end - start < 1) return false
        var letters = 0
        var prevSep = true
        for (i in start until end) {
            val c = s[i]
            if (c in 'a'..'z') {
                letters++
                prevSep = false
            } else if (c == ' ' || c == '\'') {
                if (prevSep) return false
                prevSep = true
            } else {
                return false
            }
        }
        return letters >= 1
    }

    fun isDrawCandidate(s: CharArray?, start: Int, count: Int): Boolean {
        if (s == null || start < 0 || count < 1 || start + count > s.size) return false
        var letters = 0
        var prevSep = true
        for (i in start until start + count) {
            val c = s[i]
            if (c in 'a'..'z') {
                letters++
                prevSep = false
            } else if (c == ' ' || c == '\'') {
                if (prevSep) return false
                prevSep = true
            } else {
                return false
            }
        }
        return letters >= 1
    }

    /**
     * Diagnostic character categories, never the content itself:
     * e.g. "ni'hao" -> "lower+sep", candidates -> "hanzi".
     */
    fun categorize(s: String): String {
        var lower = false
        var upper = false
        var digit = false
        var hanzi = false
        var sep = false
        var other = false
        for (c in s) {
            when {
                c in 'a'..'z' -> lower = true
                c in 'A'..'Z' -> upper = true
                c in '0'..'9' -> digit = true
                c == ' ' || c == '\'' -> sep = true
                c in '\u4E00'..'\u9FFF' -> hanzi = true
                else -> other = true
            }
        }
        val sb = StringBuilder()
        if (lower) sb.append("lower+")
        if (upper) sb.append("upper+")
        if (digit) sb.append("digit+")
        if (hanzi) sb.append("hanzi+")
        if (sep) sb.append("sep+")
        if (other) sb.append("other+")
        return if (sb.isEmpty()) "empty" else sb.substring(0, sb.length - 1)
    }

    /**
     * Every candidate sighting may sync immediately; the tracker only
     * remembers the last string so identical redraws stay deduplicated by
     * the hook's composing state and [reset] has something to do.
     */
    class SequenceTracker {
        private var last = ""

        fun feed(text: String, now: Long, windowMs: Long): Boolean =
            feed(text, now, windowMs, true)

        fun feed(text: String, now: Long, windowMs: Long, repeatTrust: Boolean): Boolean {
            last = text
            return shouldPromote(0, true, text)
        }

        fun reset() {
            last = ""
        }
    }
}
