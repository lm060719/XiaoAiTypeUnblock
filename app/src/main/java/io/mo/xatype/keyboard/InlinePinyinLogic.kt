package io.mo.xatype.keyboard

import android.text.InputType

/**
 * Pure decision logic for inline pinyin composing, ported from
 * xiaoai-inline-pinyin (PinyinLogic.java). Kept free of hooks so it can be
 * unit-tested on a desktop JVM.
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

    fun eligible(inputType: Int, language: String): Boolean =
        isEligibleInputType(inputType) && !language.substringBefore('-').substringBefore('_').equals("en", true)

    /** All three InputConnection clear operations have a primitive boolean result. */
    inline fun interceptClear(enqueue: () -> Boolean, proceed: () -> Any?): Any? =
        if (enqueue()) true else proceed()

    /** Compose TextRange packs two UTF-16 offsets, including backwards selections. */
    fun preview(text: String, selection: Long, letters: String): Pair<String, Long>? {
        if (!isPinyinLike(letters)) return null
        val start = (selection shr 32).toInt()
        val end = selection.toInt()
        if (start !in 0..text.length || end !in 0..text.length) return null
        val left = minOf(start, end)
        val cursor = (left + letters.length).toLong()
        return text.replaceRange(left, maxOf(start, end), letters) to ((cursor shl 32) or cursor)
    }

    /** null ignores unrelated callbacks. An empty string removes any previous preview. */
    fun candidate(main: Any?, sender: Any?, mode: String?, composing: String): String? {
        if (main == null || sender !== main) return null
        if (mode != "PINYIN" && mode != "T9") return ""
        return composing.takeIf { isPinyinLike(it) }.orEmpty()
    }
}

/** One instance per input session. The caller serializes state transitions. */
internal class InlinePinyinSession<C : Any>(val connection: C, val eligible: Boolean) {
    private var revision = 0L
    var hostEdits = 0L
        private set
    private var letters = ""
    private var hostComposing = false

    class Write<C : Any>(val owner: InlinePinyinSession<C>, val revision: Long, val text: String)

    fun owns(current: Any?) = current === connection && eligible && !hostComposing

    fun candidate(text: String): Write<C>? {
        if (!eligible || hostComposing) return null
        revision++ // even a repeated candidate cancels a queued clear
        return if (text == letters) null else Write(this, revision, text)
    }

    fun clear(): Write<C>? {
        if (!InlinePinyinLogic.shouldScheduleClearOnHostClear(eligible, hostComposing, letters.length)) return null
        return Write(this, ++revision, "")
    }

    fun hostEdit(composing: Boolean) {
        hostEdits++
        revision++
        letters = ""
        if (composing) hostComposing = true
    }

    fun valid(write: Write<C>, current: C?): Boolean =
        write.owner === this && revision == write.revision && owns(current)

    fun applied(write: Write<C>) {
        if (valid(write, connection)) letters = write.text
    }
}
