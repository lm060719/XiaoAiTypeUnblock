package io.mo.xatype.language

/** Local, bounded counts. Never read surrounding editor text. */
internal class JapaneseWords(private val counts: MutableMap<String, Int> = linkedMapOf(),
                             private val save: (Map<String, Int>) -> Unit = {}) {
    companion object {
        fun parse(text: String): Map<String, List<String>> {
            require(text.length <= 8192) { "词典最多 8192 个字符" }
            val entries = linkedMapOf<String, MutableList<String>>()
            text.lines().forEachIndexed { index, line ->
                if (line.isBlank()) return@forEachIndexed
                val pair = line.trim().split(Regex("\\s+"), limit = 2)
                require(pair.size == 2 && pair[0].length in 1..32 &&
                    pair[0].all { it in 'ぁ'..'ゖ' || it == 'ー' } &&
                    pair[1].length in 1..48 && pair[1].none { it.isISOControl() }) {
                    "第 ${index + 1} 行请填写平假名、空格和词条"
                }
                entries.getOrPut(pair[0]) { mutableListOf() }.add(pair[1])
            }
            return entries
        }
    }

    @Synchronized fun learn(reading: String, word: String, previous: String) {
        if (reading.isEmpty() || reading.length > 24 || word.length !in 1..32 ||
            reading.any { it !in 'ぁ'..'ゖ' && it != 'ー' } || word.any { it.isISOControl() }) return
        fun add(key: String) {
            counts[key] = ((counts.remove(key) ?: 0) + 1).coerceAtMost(10000)
        }
        add("w\t$reading\t$word")
        if (previous.isNotEmpty() && previous.length <= 32) add("p\t$previous\t$word")
        while (counts.size > 600) counts.remove(counts.keys.first())
        save(LinkedHashMap(counts))
    }

    @Synchronized private fun lookup(prefix: String) = counts.entries.asSequence()
        .filter { it.key.startsWith(prefix) && it.value >= 2 }
        .sortedByDescending { it.value }.take(8).map { it.key.removePrefix(prefix) }.toList()

    fun preferred(reading: String) = lookup("w\t$reading\t")
    fun following(previous: String) = lookup("p\t$previous\t")
}
