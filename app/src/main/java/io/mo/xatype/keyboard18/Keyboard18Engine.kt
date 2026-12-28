package io.mo.xatype.keyboard18

import io.mo.xatype.keyboard.ShuangpinScheme

/**
 * [suggestion] marks associative completions that add letters the user has not typed;
 * [synthetic] marks stitched sentences containing Latin pieces; [learned] marks a phrase the
 * user composed word by word three times for exactly these taps. [code] holds the full reading
 * as typed under the active scheme, one space between syllables.
 */
data class Pinyin18Candidate(val text: String, val spelling: String, val consumed: Int, val score: Double,
    val suggestion: Boolean = false, val synthetic: Boolean = false, val learned: Boolean = false,
    val code: String = "", val nativeQuery: String? = null, val nativeIndex: Int = -1,
    val nativeUser: Boolean = false, val nativeSplit: Boolean = false)
data class NativePinyinCandidate(val text: String, val spelling: String, val query: String,
    val index: Int, val frequency: Int, val userSource: Boolean, val rank: Int)
data class Pinyin18Result(val consumed: Boolean, val raw: String, val display: String,
    val candidates: List<Pinyin18Candidate>, val commit: String? = null)

/** Bounded word lattice with sentence composition, prefix selection and exact-letter constraints. */
class Keyboard18Engine(private val dictionary: Keyboard18Dictionary,
    private val frequency: (String) -> Int = { 0 }, private val learn: (String) -> Unit = {},
    private val compositionCandidates: (String) -> List<Keyboard18CompositionStore.Learned> = { emptyList() },
    private val recordComposition: (String, List<String>, List<String>) -> Unit = { _, _, _ -> },
    private val nativeCandidates: (List<String>) -> List<NativePinyinCandidate> = { emptyList() },
    private val onNativeSelect: (String, Int) -> Unit = { _, _ -> }) {
    var raw: String = ""
        private set
    var candidates: List<Pinyin18Candidate> = emptyList()
        private set
    /** Words picked one by one for the current tap sequence. */
    private val composedParts = ArrayList<String>()
    private val composedSpellings = ArrayList<String>()
    /** Taps already consumed by [composedParts]; together with [raw] they form the whole sequence. */
    private val composedRaw = StringBuilder()
    /**
     * Syllable boundaries fixed by picking a reading, indexed by [raw] position: `lock[p]` true
     * requires a syllable boundary between `raw[p - 1]` and `raw[p]`, false forbids one.
     * Positions from `lock.size` on are free. Invariant: `lock.size <= raw.length + 1`.
     */
    private var lock = BooleanArray(0)
    /** A picked reading, so backspace can restore the taps it replaced. */
    private class Pick(val raw: String, val reading: String, val before: String, val beforeReading: String,
        val beforeLock: BooleanArray)
    private val picks = ArrayList<Pick>()
    val display: String get() = pinyinDisplay()
    /** Candidate bar shows the real pinyin of the leading candidate, not group tags. */
    private fun pinyinDisplay(): String {
        val top = candidates.firstOrNull() ?: return literalInput()
        val spelling = top.spelling.substringBefore(" · ")
        val rest = raw.drop(top.consumed)
        if (rest.isEmpty()) return spelling
        return spelling + rest.map { keys.shown(it) }.joinToString("")
    }
    val scheme get() = dictionary.scheme
    val keys get() = dictionary.keys
    private val double18 get() = scheme != null && keys === Keyboard18Keys
    private fun literalInput() = if (double18) raw.map(keys::shown).joinToString("") else keys.readable(raw)
    fun snapshot(consumed: Boolean = true, commit: String? = null) =
        Pinyin18Result(consumed, raw, display, candidates, commit)
    private fun resetComposition() { composedParts.clear(); composedSpellings.clear(); composedRaw.setLength(0) }
    private fun unlock() { lock = BooleanArray(0); picks.clear() }
    fun clear() { raw = ""; candidates = emptyList(); resetComposition(); unlock() }
    fun restore(value: String): Pinyin18Result {
        resetComposition(); unlock()
        if (value.length > MAX_INPUT || value.any { !dictionary.valid(it) }) return snapshot(false)
        raw = value; refresh(); return snapshot()
    }
    fun backspace(): Pinyin18Result {
        if (raw.isEmpty()) return snapshot(false)
        val pick = picks.lastOrNull()
        if (pick != null && (raw == pick.raw || raw == pick.reading)) {
            // Backspace first takes back a picked reading, restoring the taps it replaced;
            // once the taps typed after it are deleted, only the replaced taps come back.
            picks.removeAt(picks.lastIndex)
            raw = if (raw == pick.raw) pick.before else pick.beforeReading
            lock = pick.beforeLock
            trimLock()
            refresh(); return snapshot()
        }
        // Backspace only edits the unconsumed taps; picked words are already in the editor.
        raw = raw.dropLast(1)
        trimLock()
        if (raw.isEmpty()) resetComposition()
        refresh(); return snapshot()
    }
    private fun trimLock() {
        var size = minOf(lock.size, raw.length + 1)
        // A position inside a locked syllable that became the end is released: deleting the
        // n of a picked "hen" must still offer words for "he".
        if (size == raw.length + 1 && !lock[raw.length]) size = raw.length
        if (size != lock.size) lock = lock.copyOf(size)
    }
    private fun reading(candidate: Pinyin18Candidate) = candidate.spelling.substringBefore(" · ")
    /** Distinct pinyin readings for the current input, shown in the expanded candidate page. */
    fun pinyinVariants(): List<String> {
        val available = candidates.asSequence().filter { it.code.isNotBlank() }
        if (keys === Keyboard18Keys) {
            // Compare scheme codes, since e.g. "zhi yao" takes six taps in full pinyin and four in Xiaohe.
            val taps = raw.filterNot { it == '\'' }
            val complete = available.filter { candidate ->
                if (candidate.consumed != raw.length || candidate.suggestion) return@filter false
                val code = candidate.code.replace(" ", "")
                code.length == taps.length && code.indices.all { keys.matches(taps[it], code[it]) }
            }.map(::reading).filter { it.isNotBlank() }.distinct().take(20).toList()
            if (complete.isNotEmpty()) {
                // Keep selectable leading syllables beside their reading, including alternative splits.
                val prefixes = available.filter { it.consumed < raw.length }.map(::reading).toSet()
                val variants = linkedSetOf<String>()
                for (full in complete) {
                    variants.add(full)
                    full.forEachIndexed { i, c ->
                        if (c == ' ' || c == '\'') full.take(i).takeIf { it in prefixes }?.let(variants::add)
                    }
                }
                return variants.take(20)
            }
        }
        // Unfinished input and initials still allow expanding a reading.
        return available.map(::reading).filter { it.isNotBlank() }.distinct().take(20).toList()
    }

    /**
     * Picks reading [index] of [pinyinVariants]: the taps it covers become its exact letters with
     * fixed syllable boundaries, so the candidates are re-decoded for that pinyin only. An
     * abbreviated or completed reading is expanded to its full spelling.
     */
    fun choosePinyin(index: Int): Pinyin18Result {
        val reading = pinyinVariants().getOrNull(index) ?: return snapshot(false)
        // Among candidates sharing the reading, the one covering the most taps is the full-spelling
        // decoding; a single-tap abbreviation with the same reading would leave the other taps.
        val chosen = candidates.filter { it.code.isNotBlank() && reading(it) == reading }
            .maxByOrNull { it.consumed } ?: return snapshot(false)
        val syllables = chosen.code.split(' ').filter { it.isNotEmpty() }
        val letters = syllables.joinToString("")
        val rest = raw.drop(chosen.consumed)
        if (letters.isEmpty() || letters.length + rest.length > MAX_INPUT ||
            letters.any { it == '\'' || !dictionary.valid(it) }) return snapshot(false)
        val rules = BooleanArray(letters.length + 1)
        var offset = 0
        syllables.forEach { offset += it.length; rules[offset] = true }
        // Boundaries an earlier pick fixed past this reading carry over, shifted to the new letters.
        val shift = letters.length - chosen.consumed
        val merged = if (lock.size <= chosen.consumed + 1) rules else BooleanArray(lock.size + shift).also { next ->
            rules.copyInto(next)
            for (position in letters.length + 1 until next.size) next[position] = lock[position - shift]
        }
        val next = letters + rest
        if (next == raw && merged.contentEquals(lock)) return snapshot()
        picks.add(Pick(next, letters, raw, raw.take(chosen.consumed), lock))
        raw = next
        lock = merged
        trimLock()
        refresh()
        return snapshot()
    }

    fun select(index: Int): String? {
        val candidate = candidates.getOrNull(index) ?: return null
        val rawBefore = raw
        raw = raw.drop(candidate.consumed).trimStart('\'')
        // Picked words leave the editor's composition; the remaining locked boundaries shift with it.
        val removed = rawBefore.length - raw.length
        lock = if (lock.size > removed) lock.copyOfRange(removed, lock.size) else BooleanArray(0)
        picks.clear()
        if (candidate.synthetic) {
            // A literal prefix recovered from unmatched taps must not become a learned phrase.
            resetComposition()
            refresh()
            return candidate.text
        }
        if (candidate.nativeQuery != null && candidate.nativeIndex >= 0) {
            onNativeSelect(candidate.nativeQuery, candidate.nativeIndex)
        }
        learn(candidate.text)
        composedParts.add(candidate.text)
        composedSpellings.add(candidate.spelling.substringBefore(" · "))
        composedRaw.append(rawBefore, 0, rawBefore.length - raw.length)
        if (raw.isEmpty()) {
            // Remember a phrase as soon as the user finishes two or more picks.
            if (composedParts.size >= 2) {
                recordComposition(compositionKey(scheme, composedRaw.toString(), keys),
                    composedParts.toList(), composedSpellings.toList())
                // The composed phrase itself joins the frequency memory as well.
                learn(composedParts.joinToString(""))
            }
            resetComposition()
        }
        refresh()
        return candidate.text
    }
    fun commitFirst(): String? {
        if (raw.isEmpty()) return null
        // Space commits the highest ranked candidate; a prefix selection keeps the suffix composing.
        if (candidates.isNotEmpty()) return select(0)
        val literal = literalInput()
        clear()
        return literal
    }
    fun commitAll(): String? {
        if (raw.isEmpty()) return null
        val result = StringBuilder()
        while (raw.isNotEmpty()) result.append(commitFirst().orEmpty())
        return result.toString()
    }
    fun input(token: Char): Pinyin18Result {
        if (token == '\b') return backspace()
        if (token == ' ') return snapshot(raw.isNotEmpty(), commitFirst())
        if (token == '\n') return snapshot(raw.isNotEmpty(), commitAll())
        if (dictionary.valid(token)) {
            if (token == '\'' && (raw.isEmpty() || raw.last() == '\'')) return snapshot()
            var commit: String? = null
            if (raw.length == MAX_INPUT) commit = commitAll()
            raw += token; refresh(); return snapshot(commit = commit)
        }
        if (raw.isEmpty()) return snapshot(false)
        val text = commitAll().orEmpty() + token
        return snapshot(commit = text)
    }
    fun inputText(text: String): Pinyin18Result {
        val commits = StringBuilder()
        text.forEach { token ->
            val result = input(token)
            result.commit?.let(commits::append)
            if (!result.consumed) commits.append(token)
        }
        return snapshot(text.isNotEmpty(), commits.toString().ifEmpty { null })
    }

    private data class Word(val end: Int, val entry: Pinyin18Entry, val abbreviated: Boolean)
    private data class Path(val text: String, val spelling: String, val code: String, val score: Double,
        val segments: Int = 0, val minimumWeight: Int = Int.MAX_VALUE, val latin: Boolean = false)
    private fun words(start: Int): List<Word> {
        val exact = dictionary.words(raw, start).map { (end, entry) -> Word(end, entry, false) }
            .filter { fits(start, it.end, it.entry.boundaries, false) }
        if (double18 && exact.any { !it.entry.literal }) return exact
        return exact + dictionary.abbreviations(raw, start).map { (end, entry) -> Word(end, entry, true) }
            .filter { fits(start, it.end, it.entry.boundaries, true) }
    }
    private fun score(word: Word) = word.entry.score - dictionary.maxScore + learning(word.entry.text) -
        if (word.abbreviated) INITIAL_PENALTY * word.entry.syllableCount else 0.0

    /**
     * Whether a word spanning `raw[start, end)` keeps the syllable boundaries of [lock].
     * [boundaries] are the word's internal syllable boundaries as letter offsets; an abbreviated
     * word has one per tap. An [open] word (a completion) continues past [end].
     */
    private fun fits(start: Int, end: Int, boundaries: Set<Int>, abbreviated: Boolean, open: Boolean = false): Boolean {
        if (start + 1 >= lock.size) return true
        var letters = 0
        for (position in start + 1..minOf(end, lock.size - 1)) {
            if (raw[position - 1] != '\'') letters++
            val boundary = abbreviated || (position == end && !open) || letters in boundaries
            if (boundary != lock[position]) return false
        }
        return true
    }

    /** A learned phrase survives a picked reading only when it spells exactly those letters and syllables. */
    private fun fitsLearned(code: String): Boolean {
        if (lock.isEmpty()) return true
        val letters = code.replace(" ", "")
        val taps = raw.filter { it != '\'' }
        if (letters.length != taps.length || letters.indices.any { !keys.matches(taps[it], letters[it]) })
            return false
        val boundaries = buildSet { var count = 0; code.forEach { if (it == ' ') add(count) else count++ } }
        return fits(0, raw.length, boundaries, abbreviated = false)
    }

    /** Learned phrases store display pinyin. Recover the spelling that matches the current taps. */
    private fun learnedCode(spelling: String): String {
        val taps = raw.filter { it != '\'' }
        var offset = 0
        return spelling.split(' ').filter { it.isNotEmpty() }.joinToString(" ") { syllable ->
            val canonical = scheme?.encodeSyllable(syllable) ?: syllable
            val start = offset
            offset += canonical.length
            val alternate = Keyboard18Dictionary.alternateInputCode(syllable, scheme)
            if (alternate != null && offset <= taps.length &&
                canonical.indices.any { !keys.matches(taps[start + it], canonical[it]) } &&
                alternate.indices.all { keys.matches(taps[start + it], alternate[it]) }) alternate else canonical
        }
    }

    private fun refresh(recover: Boolean = true) {
        if (raw.isEmpty()) { candidates = emptyList(); return }
        val learned = compositionCandidates(compositionKey(scheme, raw, keys)).map {
            Pinyin18Candidate(it.text, it.spelling, raw.length, 0.0, learned = true, code = learnedCode(it.spelling))
        }.filter { fitsLearned(it.code) }
        val paths = Array(raw.length + 1) { mutableListOf<Path>() }
        paths[0].add(Path("", "", "", 0.0))
        val direct = words(0)
        for (start in raw.indices) {
            if (paths[start].isEmpty()) continue
            if (raw[start] == '\'') {
                paths[start + 1].addAll(paths[start]); prune(paths[start + 1]); continue
            }
            val matches = if (start == 0) direct else words(start)
            for (word in matches) {
                val end = word.end
                val entry = word.entry
                val wordScore = score(word) - WORD_PENALTY
                paths[start].forEach { path ->
                    val repeated = path.segments > 0 && entry.text.length == 1 && path.text.endsWith(entry.text)
                    paths[end].add(Path(path.text + entry.text,
                        (path.spelling + " " + entry.spelling).trim(),
                        (path.code + " " + entry.inputSpelling).trim(),
                        path.score + wordScore - if (repeated) REPETITION_PENALTY else 0.0,
                        path.segments + 1, minOf(path.minimumWeight, entry.weight), path.latin || entry.literal))
                }
                prune(paths[end])
            }
        }
        // Rare corpus entries remain individually selectable, but are not used to fabricate
        // low-frequency multiword sentences such as e + e + m for grouped WE/WE/M input.
        val whole = paths[raw.length].filter { it.segments == 1 || it.minimumWeight >= MIN_COMPOSITION_WEIGHT }
            .map { Pinyin18Candidate(it.text, it.spelling, raw.length,
                it.score + if (it.segments > 1) learning(it.text) else 0.0,
                synthetic = it.segments > 1 && it.latin, code = it.code) }
        // The lattice composes from the capped per-code lists; the candidate list itself must
        // reach every character of the typed reading (ji alone has 250+), so whole-input words are uncapped.
        val abbreviations = if (double18 && direct.none { it.abbreviated }) emptyList()
            else dictionary.wholeAbbreviations(raw, 0)
        val wholeWords = (dictionary.wholeWords(raw, 0).map { Word(raw.length, it, false) } +
            abbreviations.map { Word(raw.length, it, true) })
            .filter { fits(0, it.end, it.entry.boundaries, it.abbreviated) }
        val lexical = (direct.filter { it.end != raw.length } + wholeWords).map { word -> Pinyin18Candidate(word.entry.text,
            word.entry.spelling + if (word.abbreviated) " · 简拼" else "", word.end,
            score(word) + if (word.end == raw.length) COMPLETE_WORD_BONUS else 0.0, code = word.entry.inputSpelling) }
        // English completions are noise in Chinese mode: the ambiguous 18-key groups
        // can surface e.g. "equal" from WE+Q, which is neither the typed pinyin nor useful.
        val completion = dictionary.completions(raw, 0)
            .filter { !it.literal && fits(0, raw.length, it.boundaries, abbreviated = false, open = true) }
            .map { entry ->
                Pinyin18Candidate(entry.text, entry.spelling + " · 补全", raw.length,
                    entry.score - dictionary.maxScore - 3.0 + learning(entry.text), suggestion = true,
                    code = entry.inputSpelling)
            }
        val taps = raw.filter { it != '\'' }
        val native = queryNative(taps, lexical, whole)
        val picks = HashMap<String, Int>()
        fun picked(text: String) = picks.getOrPut(text) { frequency(text).let { if (it >= LEARNED_THRESHOLD) it else 0 } }
        candidates = (learned + native + lexical + whole + completion)
            .filterNot { it.synthetic || latinNoise(it.text, taps) }
            .sortedWith(
                // A learned composition for exactly these taps always wins.
                compareByDescending<Pinyin18Candidate> { it.learned }
                    // Associative completions always come after candidates for the typed input.
                    .thenBy { it.suggestion }
                    // Candidates covering every tap commit the whole input in one pick.
                    .thenByDescending { it.consumed == raw.length }
                    // A host reinterpretation such as xiu -> xi'u stays selectable after exact matches.
                    .thenBy { it.nativeSplit }
                    // Native user/contact candidates (e.g. learned names) outrank generic abbreviations.
                    .thenByDescending { it.nativeUser }
                    // Within the same coverage, words picked three times or more solidify.
                    .thenByDescending { picked(it.text) }
                    .thenByDescending { it.score - PREFIX_PENALTY * (raw.length - it.consumed) }
            ).distinctBy { it.text to it.consumed }.take(MAX_CANDIDATES)
        if (recover && double18 && candidates.isEmpty() && lock.isEmpty()) recoverSuffix()
    }

    /** Preserve undecodable taps as letters, then resume at the next double-pinyin pair. */
    private fun recoverSuffix() {
        var letters = 0
        for (start in 1 until raw.lastIndex) {
            if (raw[start - 1] != '\'') letters++
            if (raw[start] == '\'') continue
            if (raw[start - 1] == '\'') letters = 0
            if (letters % 2 != 0 || words(start).none { !it.entry.literal }) continue
            val suffix = Keyboard18Engine(dictionary, frequency)
            suffix.raw = raw.drop(start)
            suffix.refresh(recover = false)
            val prefix = raw.take(start).filterNot { it == '\'' }.map(keys::shown).joinToString("")
            candidates = suffix.candidates.map {
                it.copy(text = prefix + it.text, spelling = "$prefix ${it.spelling}",
                    consumed = start + it.consumed, code = "", synthetic = true)
            }
            return
        }
    }

    /**
     * Queries the host's native PINYIN engine (when available) so user dictionary entries,
     * contacts, and learned abbreviations (such as MCC -> person name) surface in 14/18-key
     * just like native 9-key and 26-key.
     */
    private fun queryNative(
        taps: String,
        lexical: List<Pinyin18Candidate>,
        whole: List<Pinyin18Candidate>
    ): List<Pinyin18Candidate> {
        if (taps.length < 2) return emptyList()
        val queries = LinkedHashSet<String>()
        val initialQueries = if (scheme == null && lock.isEmpty() && taps.length in 2..MAX_INITIAL_LENGTH) {
            expandInitialQueries(raw)
        } else emptyList()
        queries.addAll(initialQueries)
        val initialSet = initialQueries.toHashSet()
        // Also query top full-pinyin spellings decoded by the offline lattice (handles full names
        // and shuangpin readings without exponential expansion).
        val spellings = (lexical + whole)
            .asSequence()
            .filter { it.consumed == raw.length && !it.suggestion && !it.spelling.contains(" · ") }
            .sortedByDescending { it.score }
            .map { it.spelling.trim().replace(' ', '\'') to it.code }
            .filter { (query, _) -> query.isNotEmpty() && query.all { ch -> ch in 'a'..'z' || ch == '\'' } }
            .distinctBy { it.first }
            .take(MAX_SPELLING_QUERIES)
            .toMap()
        queries.addAll(spellings.keys)
        if (queries.isEmpty()) return emptyList()
        val rawResults = nativeCandidates(queries.toList())
        if (rawResults.isEmpty()) return emptyList()
        return rawResults.mapNotNull { item ->
            if (item.text.isEmpty()) return@mapNotNull null
            val isInitialQuery = item.query in initialSet && '\'' !in item.query
            val expectedSyllables = if (isInitialQuery) item.query.length else item.query.count { it == '\'' } + 1
            val chineseChars = item.text.count { it.code >= 0x4E00 }
            // Keep only full-coverage native candidates so selecting one commits all pending taps.
            if (expectedSyllables >= 2 && chineseChars in 1 until expectedSyllables) return@mapNotNull null
            val freqScore = kotlin.math.ln(item.frequency.coerceAtLeast(1).toDouble() + 1.0)
            val baseScore = if (item.userSource) {
                NATIVE_USER_BASE_SCORE + freqScore * 0.25 - item.rank * NATIVE_RANK_PENALTY
            } else {
                // Native rank-0 full words/abbreviations outrank stitched multi-word abbreviations
                // while respecting native frequency across ambiguous grouped queries.
                NATIVE_SYSTEM_BASE_SCORE + freqScore * 0.35 - item.rank * NATIVE_RANK_PENALTY
            }
            val displaySpelling = item.spelling.ifBlank {
                if (isInitialQuery) item.query.toCharArray().joinToString("'") else item.query.replace('\'', ' ')
            }
            val nativeSplit = scheme == null && keys === Keyboard18Keys && !isInitialQuery &&
                expectedSyllables == 1 && (chineseChars > 1 || '\'' in displaySpelling || ' ' in displaySpelling)
            Pinyin18Candidate(
                text = item.text,
                spelling = displaySpelling,
                consumed = raw.length,
                score = baseScore + learning(item.text),
                // Initials alone cannot be locked as a syllable. Full readings retain the
                // decoder's syllable boundaries and scheme-specific key sequence.
                code = if (isInitialQuery || nativeSplit) "" else spellings[item.query].orEmpty(),
                nativeQuery = item.query,
                nativeIndex = item.index,
                nativeUser = item.userSource,
                nativeSplit = nativeSplit
            )
        }
    }

    /**
     * Expands grouped taps into all valid Chinese pinyin initial sequences (dropping letters
     * i/u/v that cannot start a pinyin syllable) when the branching stays within [MAX_INITIAL_QUERIES].
     */
    private fun expandInitialQueries(input: String): List<String> {
        val slots = ArrayList<String>(input.length)
        var combinations = 1
        for (ch in input) {
            if (ch == '\'') {
                slots.add("'")
                continue
            }
            val allowed = keys.group(ch.code) ?: ch.toString()
            val initials = allowed.filter { it in 'a'..'z' && it !in "iuv" }
            if (initials.isEmpty()) return emptyList()
            combinations *= initials.length
            if (combinations > MAX_INITIAL_QUERIES) return emptyList()
            slots.add(initials)
        }
        var current = listOf("")
        for (slot in slots) {
            val next = ArrayList<String>(current.size * slot.length)
            for (prefix in current) {
                for (letter in slot) next.add(prefix + letter)
            }
            current = next
        }
        return current
    }

    /**
     * Pure Latin candidates are kept only when they are real dictionary terms rather than an
     * echo of the tapped key letters (sd, rt, uuru, to, am...). Chinese and mixed text always stays.
     */
    private fun latinNoise(text: String, taps: String): Boolean {
        if (!text.all { it in 'a'..'z' || it in 'A'..'Z' }) return false
        val lower = text.lowercase()
        if (lower in KEEP_LATIN) return false
        if (!dictionary.isLiteral(text) || text.length == 1 || lower in keys.groups) return true
        // Two-letter rows below this weight are key abbreviations or pinyin fragments.
        if (text.length == 2 && dictionary.literalWeight(text) < TWO_LETTER_WORD_MIN_WEIGHT) return true
        return echoesTaps(text, taps)
    }

    /**
     * True when [text] can be split so that each piece comes from the key group of one tap, in
     * order: the candidate only spells back the keys. Case-sensitive, so cased terms such as
     * iPhone are kept. Failed states are memoized; repeated groups cannot blow up exponentially.
     */
    private fun echoesTaps(text: String, taps: String): Boolean {
        if (taps.isEmpty()) return false
        val failed = HashSet<Int>()
        fun match(tap: Int, char: Int): Boolean {
            // Prefix candidates may consume only the leading taps.
            if (char == text.length) return tap > 0
            if (tap == taps.length) return false
            val state = tap * (text.length + 1) + char
            if (state in failed) return false
            val allowed = keys.group(taps[tap].code) ?: taps[tap].toString()
            for (width in 1..allowed.length) {
                if (char + width > text.length) break
                if ((char until char + width).all { text[it] in allowed } && match(tap + 1, char + width)) return true
            }
            failed += state
            return false
        }
        return match(0, 0)
    }
    private fun learning(text: String): Double {
        val count = frequency(text)
        return kotlin.math.ln(1.0 + count.coerceIn(0, 10_000)) * 0.6
    }
    private fun prune(paths: MutableList<Path>) {
        val top = paths.sortedByDescending { it.score }.distinctBy { it.text }.take(BEAM)
        paths.clear(); paths.addAll(top)
    }
    companion object {
        private const val MAX_INPUT = 64
        private const val BEAM = 8
        private const val WORD_PENALTY = 0.7
        private const val INITIAL_PENALTY = 1.2
        private const val COMPLETE_WORD_BONUS = 4.0
        private const val PREFIX_PENALTY = 1.5
        /** Two-letter key abbreviations and pinyin fragments sit below real English words. */
        private const val TWO_LETTER_WORD_MIN_WEIGHT = 10_000
        /** Common Latin terms kept even though they spell back the tapped keys. */
        private val KEEP_LATIN = setOf("ai", "ok", "qq", "app", "api", "wx", "vx")
        private const val REPETITION_PENALTY = 6.0
        private const val MIN_COMPOSITION_WEIGHT = 32
        private const val MAX_CANDIDATES = 600
        private const val LEARNED_THRESHOLD = 3
        private const val MAX_INITIAL_LENGTH = 6
        private const val MAX_INITIAL_QUERIES = 16
        private const val MAX_SPELLING_QUERIES = 4
        private const val NATIVE_USER_BASE_SCORE = 6.0
        private const val NATIVE_SYSTEM_BASE_SCORE = -1.0
        private const val NATIVE_RANK_PENALTY = 1.2

        /**
         * Storage key of a learned composition: the scheme plus the projected taps, so the same
         * taps learned under full pinyin are not offered after switching to a shuangpin scheme.
         * 14-key taps carry a layout prefix; the 18-key format is unchanged for existing learning.
         */
        internal fun compositionKey(scheme: ShuangpinScheme?, taps: String, keys: GroupedKeys = Keyboard18Keys): String =
            keys.compositionPrefix + (scheme?.name ?: "QUANPIN") + ":" +
                taps.map { if (it == '\'') '|' else keys.projected(it) }.joinToString("")
    }
}
