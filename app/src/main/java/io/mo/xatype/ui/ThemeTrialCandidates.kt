package io.mo.xatype.ui

import android.content.Context
import io.mo.xatype.keyboard.KeyboardShortcuts
import io.mo.xatype.keyboard.KeycapLayout
import io.mo.xatype.keyboard18.Keyboard14Keys
import io.mo.xatype.keyboard18.Keyboard18Dictionary
import io.mo.xatype.keyboard18.Keyboard18Keys
import io.mo.xatype.keyboard18.Pinyin18Entry

/** Local preview lookup. It never reads or changes the active input method's composition. */
internal class ThemeTrialCandidates(private val entries: List<Pinyin18Entry>) {
    fun words(layout: KeycapLayout, raw: String): List<String> {
        val input = raw.replace("'", "")
        if (input.isEmpty()) return emptyList()
        if (layout == KeycapLayout.STROKE) return strokes.filterKeys { it.startsWith(input) }.values.take(LIMIT)
        if (layout == KeycapLayout.OTHER) return emptyList()
        val matches = entries.asSequence().filter { entry ->
            entry.inputSpelling.length >= input.length && matchesPrefix(entry.inputSpelling, input, layout)
        }
        val exact = ArrayList<String>(LIMIT)
        val completions = ArrayList<String>(LIMIT)
        for (entry in matches) {
            val bucket = if (entry.inputSpelling.count { it != ' ' } == input.length) exact else completions
            if (bucket.size < LIMIT && entry.text !in bucket) bucket.add(entry.text)
            if (exact.size == LIMIT) break
        }
        return (exact + completions).distinct().take(LIMIT)
    }

    private fun matchesPrefix(spelling: String, input: String, layout: KeycapLayout): Boolean {
        var index = 0
        for (letter in spelling) {
            if (letter == ' ') continue
            if (index == input.length) return true
            val token = input[index++]
            val matches = when (layout) {
                KeycapLayout.T9 -> letter in KeyboardShortcuts.t9Letters[token].orEmpty()
                KeycapLayout.KEYBOARD18 -> Keyboard18Keys.matches(token, letter)
                KeycapLayout.KEYBOARD14 -> Keyboard14Keys.matches(token, letter)
                else -> token == letter
            }
            if (!matches) return false
        }
        return index == input.length
    }

    companion object {
        const val LIMIT = 5
        // Common strokes for the appearance preview. The host owns full stroke decoding.
        private val strokes = linkedMapOf("一" to "一", "一一" to "二", "一丨" to "十", "一丨丨一" to "王",
            "丨𠃋一" to "口", "丿丶" to "人", "丿一丨" to "千", "丶丶一" to "江", "𠃋丨" to "了")
        private const val ENTRY_LIMIT = 20_000
        @Volatile private var cached: ThemeTrialCandidates? = null

        @Synchronized
        fun load(context: Context): ThemeTrialCandidates = cached ?: context.assets.open("keyboard18/pinyin.table").use {
            ThemeTrialCandidates(Keyboard18Dictionary.entries(it).take(ENTRY_LIMIT))
        }.also { cached = it }
    }
}
