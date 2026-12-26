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
    override val isPredicting get() = predictions && raw.isEmpty() && candidates.isNotEmpty()
    override fun acceptsExtraKey(ascii: Int) = ascii in 0..65535 && (ascii.toChar() in 'ぁ'..'ゖ' ||
        ascii.toChar() in "-,.ー゛、。？！…〜（）" || ascii == KanaFlick.SHORTEN.code || ascii == KanaFlick.EXTEND.code)
    var allowLearning: () -> Boolean = { true }
    private val history get() = learning?.takeIf { allowLearning() }
    var personal: Map<String, List<String>> = emptyMap()
    var learning: JapaneseWords? = null
    var predictions = true
    private var previous = ""
    private var boundary = 0
    private var raw = ""
    val segment get() = if (boundary > 0) code.take(boundary) else code
    val remaining get() = if (boundary > 0) code.drop(boundary) else ""
    val suggestions: List<String> get() = if (!predictions || previous.isEmpty() || raw.isNotEmpty()) emptyList()
        else (history?.following(previous).orEmpty() + when (previous) {
            "おはよう", "ありがとう" -> listOf("ございます", "！")
            "私", "日本", "今日", "明日", "東京" -> listOf("は", "の", "に", "が", "で")
            "です", "ます" -> listOf("。", "ね", "か")
            else -> listOf("の", "は", "を", "に", "です", "。")
        }).distinct()

    fun suggest(text: String) {
        if (text !in suggestions) return
        previous = text
    }

    fun moveBoundary(delta: Int) {
        if (code.length < 2 || code.any { it in 'a'..'z' }) return
        val next = ((if (boundary == 0) code.length else boundary) + delta).coerceIn(1, code.length)
        boundary = if (next == code.length) 0 else next
        refresh()
    }

    fun modifyKana() {
        val c = code.lastOrNull() ?: return
        val next = KanaFlick.cycle(c)
        if (next != c) compose(code.dropLast(1) + next)
    }
    override var code = ""
        private set
    override var candidates = emptyList<ShapeEntry>()
        private set

    override fun snapshot(consumed: Boolean, commit: String?) = ShapeResult(consumed, code, candidates, commit,
        if (boundary == 0) code else "【$segment】$remaining")

    override fun clear() {
        previous = ""
        boundary = 0
        reset()
        raw = ""
        code = ""
        candidates = emptyList()
    }

    private fun compose(value: String): ShapeResult {
        raw = value
        code = Romaji.convert(raw)
        boundary = 0
        refresh()
        return snapshot()
    }

    private fun refresh() {
        val reading = if (boundary > 0) segment else Romaji.convert(raw, finalize = true)
        val words = if (reading.isEmpty() || reading.any { it in 'a'..'z' }) emptyList()
            else runCatching { convert(reading) }.getOrDefault(emptyList())
        val texts = if (reading.isEmpty()) emptyList() else
            (personal[reading].orEmpty() + history?.preferred(reading).orEmpty() +
                words.take(1) + reading + Romaji.katakana(reading) + words +
                (if (boundary == 0) raw else reading)).distinct()
        candidates = texts.mapIndexed { index, text -> ShapeEntry(text, reading, (texts.size - index).toDouble()) }
    }

    override fun select(index: Int): String? {
        val text = candidates.getOrNull(index)?.text ?: return null
        if (raw.isEmpty()) {
            suggest(text)
            candidates = suggestions.map { ShapeEntry(it, "") }
            return text
        }
        val rest = remaining
        history?.learn(candidates[index].code, text, previous)
        clear()
        previous = text
        if (rest.isNotEmpty()) compose(rest) else candidates = suggestions.map { ShapeEntry(it, "") }
        return text
    }

    override fun backspace(): ShapeResult {
        if (boundary > 0) {
            boundary = 0
            refresh()
            return snapshot()
        }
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
        if (key == '゛') { modifyKana(); return snapshot() }
        if (key == KanaFlick.SHORTEN || key == KanaFlick.EXTEND) {
            moveBoundary(if (key == KanaFlick.SHORTEN) -1 else 1)
            return snapshot()
        }
        if (key in "、。？！…〜（）" && raw.isEmpty()) {
            clear()
            return snapshot(commit = key.toString())
        }
        if (key in 'ぁ'..'ゖ' || key == 'ー' || key in 'a'..'z' || key == '-' || (key == '\'' && raw.endsWith('n'))) {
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
        if (suffix.isNotEmpty() && boundary > 0) {
            boundary = 0
            refresh()
        }
        val text = if (raw.isEmpty()) "" else select(0).orEmpty()
        if (suffix.isNotEmpty()) clear()
        return snapshot(commit = text + suffix)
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
