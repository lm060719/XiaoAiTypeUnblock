package io.mo.xatype.keyboard18

import android.content.SharedPreferences

/**
 * Remembers phrases picked word by word for the same tap sequence. Once the user builds a
 * phrase it becomes a fixed single candidate for those taps.
 *
 * Lookups run on every keystroke, so the preferences are read once into memory; writes happen
 * only when a composition is recorded, and stored entries are capped.
 */
class Keyboard18CompositionStore(private val preferences: SharedPreferences) {
    data class Learned(val text: String, val spelling: String)

    private var learned: HashMap<String, MutableList<Learned>>? = null
    private val learnedOrder = LinkedHashSet<String>()
    private var sequence = 0L

    @Synchronized
    fun candidates(key: String): List<Learned> = learned().get(key)?.toList().orEmpty()

    @Synchronized
    fun record(key: String, parts: List<String>, spellings: List<String>) {
        if (parts.size < 2) return
        val learned = learned()
        val text = parts.joinToString("")
        val id = key + SEPARATOR + text
        if (!learnedOrder.add(id)) return
        val spelling = spellings.joinToString(" ")
        val editor = preferences.edit()
        editor.remove("count" + SEPARATOR + id)
        editor.putString(LEARNED + SEPARATOR + id, (++sequence).toString() + SEPARATOR + spelling)
        learned.getOrPut(key) { ArrayList() }.apply { add(Learned(text, spelling)); sortBy { it.text } }
        if (learnedOrder.size > MAX_LEARNED) {
            val oldest = learnedOrder.iterator()
            repeat(learnedOrder.size - MAX_LEARNED * 3 / 4) {
                val stale = oldest.next()
                oldest.remove()
                editor.remove(LEARNED + SEPARATOR + stale)
                val staleKey = stale.substringBefore(SEPARATOR)
                val staleText = stale.substringAfter(SEPARATOR)
                learned[staleKey]?.let { list ->
                    list.removeAll { it.text == staleText }
                    if (list.isEmpty()) learned.remove(staleKey)
                }
            }
        }
        editor.apply()
    }

    private fun learned(): HashMap<String, MutableList<Learned>> {
        learned?.let { return it }
        val learned = HashMap<String, MutableList<Learned>>()
        val order = mutableMapOf<String, Long>()
        for ((name, value) in preferences.all) {
            if (!name.startsWith(LEARNED + SEPARATOR) || value !is String) continue
            val id = name.substringAfter(SEPARATOR)
            val key = id.substringBefore(SEPARATOR)
            val text = id.substringAfter(SEPARATOR, "")
            if (key.isEmpty() || text.isEmpty()) continue
            // Legacy values only contain spelling. Treat them as older than sequenced entries.
            val index = value.substringBefore(SEPARATOR, "").toLongOrNull() ?: 0L
            sequence = maxOf(sequence, index)
            order[id] = index
            learned.getOrPut(key) { ArrayList() }.add(Learned(text, value.substringAfter(SEPARATOR)))
        }
        learnedOrder.addAll(order.keys.sortedWith(compareBy({ order[it] }, { it })))
        learned.values.forEach { it.sortBy { entry -> entry.text } }
        this.learned = learned
        return learned
    }

    private companion object {
        /** U+241F is valid in the preferences XML, unlike raw control characters. */
        const val SEPARATOR = "␟"
        const val LEARNED = "learned"
        const val MAX_LEARNED = 512
    }
}
