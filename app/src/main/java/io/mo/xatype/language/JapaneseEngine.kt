package io.mo.xatype.language

import io.mo.xatype.shape.CompositionEngine
import io.mo.xatype.shape.ShapeEntry
import io.mo.xatype.shape.ShapeResult

/** One transcript per host session. Deletion always undoes one keystroke, including digraphs. */
internal class JapaneseEngine(
    private val reset: () -> Unit = {},
    private val convert: (String) -> List<String>
) : CompositionEngine {
    override val name = "xatype-ja"
    override fun acceptsExtraKey(ascii: Int) = ascii == 45 || ascii == 44 || ascii == 46
    private var raw = ""
    override var code = ""
        private set
    override var candidates = emptyList<ShapeEntry>()
        private set

    override fun snapshot(consumed: Boolean, commit: String?) = ShapeResult(consumed, code, candidates, commit)

    override fun clear() {
        reset()
        raw = ""
        code = ""
        candidates = emptyList()
    }

    private fun compose(value: String): ShapeResult {
        raw = value
        code = Romaji.convert(raw)
        val reading = Romaji.convert(raw, finalize = true)
        val words = if (reading.isEmpty() || reading.any { it in 'a'..'z' }) emptyList()
            else runCatching { convert(reading) }.getOrDefault(emptyList())
        val texts = if (reading.isEmpty()) emptyList() else
            (words.take(1) + reading + Romaji.katakana(reading) + words + raw).distinct()
        candidates = texts.mapIndexed { index, text -> ShapeEntry(text, reading, (texts.size - index).toDouble()) }
        return snapshot()
    }

    override fun select(index: Int): String? {
        val text = candidates.getOrNull(index)?.text ?: return null
        clear()
        return text
    }

    override fun backspace(): ShapeResult {
        if (raw.isEmpty()) return snapshot(false)
        if (raw.length > 1) return compose(raw.dropLast(1))
        clear()
        return snapshot()
    }

    override fun replaceCode(raw: String) =
        if (raw.length <= LIMIT && raw.all { it in 'a'..'z' || it in 'ぁ'..'ゖ' || it in "-ー'" }) compose(raw)
        else snapshot(false)

    override fun input(key: Char): ShapeResult {
        if (key == '\b') return backspace()
        if (key in 'a'..'z' || key == '-' || (key == '\'' && raw.endsWith('n'))) {
            val commit = if (raw.length >= LIMIT) select(0) else null
            return compose(raw + key).copy(commit = commit)
        }
        if (raw.isEmpty() && key != ',' && key != '.') return snapshot(false)
        if (key in '1'..'9' && key - '1' < candidates.size) return snapshot(commit = select(key - '1'))
        val suffix = when (key) {
            ' ', '\n' -> ""
            ',' -> "、"
            '.' -> "。"
            else -> key.toString()
        }
        return snapshot(commit = select(0).orEmpty() + suffix)
    }

    override fun inputText(text: String): ShapeResult {
        val commits = buildString {
            for (key in text) {
                val result = input(key)
                if (result.commit != null) append(result.commit) else if (!result.consumed) append(key)
            }
        }
        return snapshot(text.isNotEmpty(), commits.ifEmpty { null })
    }

    private companion object { const val LIMIT = 64 }
}
