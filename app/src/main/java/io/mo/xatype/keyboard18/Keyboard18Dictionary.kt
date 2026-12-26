package io.mo.xatype.keyboard18

import java.io.InputStream
import java.util.Locale
import java.util.zip.GZIPInputStream
import io.mo.xatype.keyboard.ShuangpinScheme
import kotlin.math.ln

data class Pinyin18Entry(val text: String, val spelling: String, val weight: Int,
    val inputSpelling: String = spelling, val literal: Boolean = false, val inputAliases: List<String> = emptyList()) {
    val code = inputSpelling.replace(" ", "")
    val initials = inputSpelling.split(' ').joinToString("") { it.first().toString() }
    val syllableCount = initials.length
    val boundaries = buildSet {
        var position = 0
        inputSpelling.forEach { if (it == ' ') add(position) else position++ }
    }
    val score = ln(weight.toDouble() + 1.0)
}

/** Project once when loading; each tap walks one trie path, never 2^n letter permutations. */
class Keyboard18Dictionary private constructor(val entries: List<Pinyin18Entry>, val scheme: ShuangpinScheme?,
    val keys: GroupedKeys) {
    fun valid(token: Char) = keys.valid(token) || (scheme?.usesSemicolon == true && token == ';')
    private class Node {
        // Most trie nodes are leaves or pass-through; allocate collections only when needed.
        var children: HashMap<Char, Node>? = null
        var words: MutableList<Pinyin18Entry>? = null
        var completions: MutableList<Pinyin18Entry>? = null

        fun child(letter: Char): Node {
            val branches = children ?: HashMap<Char, Node>(2).also { children = it }
            return branches.getOrPut(letter) { Node() }
        }
    }
    private val root = Node()
    private val initialRoot = Node()
    val maxLength = entries.maxOf { it.code.length }
    val maxScore = entries.maxOf { it.score }
    /** Only rows containing Latin letters; a full text set would cost a 100k-entry HashSet. */
    private val literalWeights = HashMap<String, Int>()
    init {
        entries.forEach { entry ->
            if (entry.literal) literalWeights[entry.text] = maxOf(literalWeights[entry.text] ?: 0, entry.weight)
        }
    }
    /** True when [text] is a real English/mixed dictionary row, not a synthesized Latin path. */
    fun isLiteral(text: String): Boolean = text in literalWeights
    /** Highest corpus weight of a literal (English/tech) entry for [text], or 0. */
    fun literalWeight(text: String): Int = literalWeights[text] ?: 0

    init {
        // Input rows are ordered by descending corpus frequency.
        entries.forEach { entry ->
            indexSpelling(entry)
            entry.inputAliases.forEach { spelling ->
                val alias = entry.copy(inputSpelling = spelling, inputAliases = emptyList())
                val lastChange = alias.code.indices.last { alias.code[it] != entry.code[it] }
                indexSpelling(alias, lastChange)
            }
            // Index each syllable's first letter separately from the literal full spelling.
            // A grouped tap still has to contain that initial: WE is never an alias for S.
            // An invalid 18-key double-pinyin pair can stand for two initials. Keep the
            // pair width so the following syllables stay aligned with their original taps.
            if ((scheme == null || (keys === Keyboard18Keys && entry.syllableCount == 2)) &&
                entry.initials != entry.code && !entry.literal) {
                var initialNode = initialRoot
                entry.initials.forEach { letter ->
                    initialNode = initialNode.child(keys.representative(letter))
                }
                (initialNode.words ?: ArrayList<Pinyin18Entry>(1).also { initialNode.words = it }).add(entry)
            }
        }
    }

    private fun indexSpelling(entry: Pinyin18Entry, completionStart: Int = 0) {
        var node = root
        entry.code.forEachIndexed { index, letter ->
            node = node.child(keys.representative(letter))
            // An alias with fewer substitutions already supplies completions on the shared prefix.
            if (index >= completionStart) {
                val completions = node.completions ?: ArrayList<Pinyin18Entry>(1).also { node.completions = it }
                if (completions.size < COMPLETIONS) completions.add(entry)
            }
        }
        (node.words ?: ArrayList<Pinyin18Entry>(1).also { node.words = it }).add(entry)
    }

    private fun compatible(entry: Pinyin18Entry, raw: String, start: Int, end: Int, abbreviated: Boolean = false): Boolean {
        val code = if (abbreviated) entry.initials else entry.code
        var letter = 0
        for (position in start until end) {
            val token = raw[position]
            if (token == '\'') {
                if (abbreviated) {
                    if (letter <= 0 || letter >= code.length) return false
                } else if (letter !in entry.boundaries) return false
            } else {
                if (letter >= code.length || !keys.matches(token, code[letter])) return false
                letter++
            }
        }
        return true
    }

    fun words(raw: String, start: Int) = findWords(root, raw, start, false)
    fun abbreviations(raw: String, start: Int) = findWords(initialRoot, raw, start, true)

    /**
     * Entries spelling all of `raw[start, end)`, without the per-code cap of [words]: the lattice
     * needs only the frequent few, but the candidate list must reach every character of a reading.
     */
    fun wholeWords(raw: String, start: Int) = findWhole(root, raw, start, false)
    fun wholeAbbreviations(raw: String, start: Int) = findWhole(initialRoot, raw, start, true)

    private fun findWhole(rootNode: Node, raw: String, start: Int, abbreviated: Boolean): List<Pinyin18Entry> {
        var node = rootNode
        var count = 0
        for (position in start until raw.length) {
            if (raw[position] == '\'') continue
            if (++count > maxLength) return emptyList()
            node = node.children?.get(keys.projected(raw[position])) ?: return emptyList()
        }
        if (count == 0) return emptyList()
        val result = ArrayList<Pinyin18Entry>()
        for (entry in node.words.orEmpty()) {
            if (compatible(entry, raw, start, raw.length, abbreviated)) {
                result.add(entry)
                if (result.size == WHOLE_WORDS) break
            }
        }
        return result
    }

    private fun findWords(rootNode: Node, raw: String, start: Int, abbreviated: Boolean): List<Pair<Int, Pinyin18Entry>> {
        val result = ArrayList<Pair<Int, Pinyin18Entry>>()
        var node = rootNode
        var count = 0
        for (position in start until raw.length) {
            val token = raw[position]
            if (token == '\'') continue
            if (++count > maxLength) break
            node = node.children?.get(keys.projected(token)) ?: break
            var retained = 0
            for (entry in node.words.orEmpty()) {
                if (compatible(entry, raw, start, position + 1, abbreviated)) {
                    result.add(position + 1 to entry)
                    if (++retained == WORDS_PER_CODE) break
                }
            }
        }
        return result
    }

    fun completions(raw: String, start: Int): List<Pinyin18Entry> {
        var node = root
        var count = 0
        for (position in start until raw.length) {
            if (raw[position] == '\'') continue
            count++
            node = node.children?.get(keys.projected(raw[position])) ?: return emptyList()
        }
        if (count == 0) return emptyList()
        return node.completions.orEmpty().filter { it.code.length > count && it.code.length - count <= 6 &&
            compatible(it, raw, start, raw.length) }.take(COMPLETIONS)
    }

    companion object {
        private const val COMPLETIONS = 24
        private const val WORDS_PER_CODE = 48
        /** 14-key tu (ty+ui) merges yi/yu/ti/tu to 730+ entries; keep headroom for full paging. */
        private const val WHOLE_WORDS = 800
        fun read(input: InputStream, scheme: ShuangpinScheme? = null, keys: GroupedKeys = Keyboard18Keys): Keyboard18Dictionary =
            build(entries(input, scheme), scheme, keys)

        /** Builds the tries for [keys] from [entries] (as [entries] returns them); the rows can be shared across groupings. */
        fun build(entries: List<Pinyin18Entry>, scheme: ShuangpinScheme?, keys: GroupedKeys): Keyboard18Dictionary =
            Keyboard18Dictionary(entries, scheme, keys)

        internal fun alternateInputCode(syllable: String, scheme: ShuangpinScheme?): String? {
            if (scheme != null) return scheme.alternateSyllableCode(syllable)
            return when {
                syllable in setOf("lue", "nue") -> "${syllable.first()}ve"
                syllable in setOf("lve", "nve") -> "${syllable.first()}ue"
                syllable.length >= 2 && syllable.first() in "jqxy" -> when (syllable.drop(1)) {
                    "u", "ue", "uan", "un" -> syllable.replaceRange(1, 2, "v")
                    "v", "ve", "van", "vn" -> syllable.replaceRange(1, 2, "u")
                    else -> null
                }
                else -> null
            }
        }

        private fun alternateSpellings(syllables: List<String>, codes: List<String>, spelling: String,
            alternateCode: (String) -> String): List<String> {
            var aliases: MutableList<String>? = null
            var offset = 0
            syllables.forEachIndexed { index, syllable ->
                val end = offset + codes[index].length
                val alternate = alternateCode(syllable)
                if (alternate.isNotEmpty()) {
                    // Each alternate keeps the syllable width, so later offsets are shared.
                    val variants = aliases ?: ArrayList<String>().also { aliases = it }
                    for (variant in variants.indices) variants.add(variants[variant].replaceRange(offset, end, alternate))
                    variants.add(spelling.replaceRange(offset, end, alternate))
                }
                offset = end + 1
            }
            return aliases ?: emptyList()
        }

        /** Parses the corpus once; the slow part of loading, independent of the key grouping. */
        fun entries(input: InputStream, scheme: ShuangpinScheme? = null): List<Pinyin18Entry> =
            GZIPInputStream(input).bufferedReader(Charsets.UTF_8).useLines { entries(it, scheme) }

        internal fun entries(lines: Sequence<String>, scheme: ShuangpinScheme?): List<Pinyin18Entry> {
            val rows = ArrayList<Pinyin18Entry>()
            val encoded = HashMap<String, String?>()
            val alternateCodes = HashMap<String, String>()
            lines.forEach { line ->
                // Skip malformed rows and keep the rest of the corpus usable.
                val parts = line.split('\t')
                if (parts.size != 3 || parts[0].isEmpty()) return@forEach
                val weight = parts[2].toIntOrNull() ?: return@forEach
                val literal = parts[0].any { it in 'a'..'z' || it in 'A'..'Z' }
                val spelling = parts[1].lowercase(Locale.ROOT)
                val code = spelling.replace(" ", "")
                if (code.isEmpty() || code.length > 48 || !code.all { it in 'a'..'z' }) return@forEach
                val syllables = spelling.split(' ')
                if (syllables.any { it.isEmpty() }) return@forEach
                val english = literal && parts[0].all { it in 'a'..'z' || it in 'A'..'Z' }
                val codes = if (scheme == null || english) syllables else syllables.map { syllable ->
                    // For mixed rows such as qq飞车, keep pieces that have no double-pinyin code.
                    encoded.getOrPut(syllable) { scheme.encodeSyllable(syllable) }
                        ?: if (literal) syllable else return@forEach
                }
                val inputSpelling = codes.joinToString(" ")
                val aliases = if (english) emptyList() else alternateSpellings(syllables, codes, inputSpelling) {
                    alternateCodes.getOrPut(it) { alternateInputCode(it, scheme).orEmpty() }
                }
                rows.add(Pinyin18Entry(parts[0], spelling, weight.coerceAtLeast(0), inputSpelling, literal, aliases))
            }
            require(rows.isNotEmpty() && rows.size <= 300_000) { "拼音词库为空或过大" }
            return rows.sortedByDescending { it.weight }
        }
    }
}
