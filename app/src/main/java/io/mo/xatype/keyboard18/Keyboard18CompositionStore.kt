package io.mo.xatype.keyboard18

import android.content.SharedPreferences

/**
 * Remembers phrases picked word by word for the same tap sequence. Once the user builds a
 * phrase it becomes a fixed single candidate for those taps.
 *
 * Lookups run on every keystroke, so the preferences are read once into memory; writes happen
 * only when a composition is recorded.
 */
class Keyboard18CompositionStore(private val preferences: SharedPreferences) {
    data class Learned(val text: String, val spelling: String)

    private var learned: HashMap<String, MutableList<Learned>>? = null

    @Synchronized
    fun candidates(key: String): List<Learned> = learned().get(key)?.toList().orEmpty()

    @Synchronized
    fun record(key: String, parts: List<String>, spellings: List<String>) {
        if (parts.size < 2) return
        val entries = learned().getOrPut(key) { ArrayList() }
        val text = parts.joinToString("")
        val index = entries.binarySearchBy(text) { it.text }
        if (index >= 0) return
        val spelling = spellings.joinToString(" ")
        entries.add(-index - 1, Learned(text, spelling))
        val id = key + SEPARATOR + text
        val editor = preferences.edit()
        editor.remove("count" + SEPARATOR + id)
        editor.putString(LEARNED + SEPARATOR + id, spelling)
        editor.apply()
    }

    private fun learned(): HashMap<String, MutableList<Learned>> {
        learned?.let { return it }
        val learned = HashMap<String, MutableList<Learned>>()
        for ((name, value) in preferences.all) {
            if (!name.startsWith(LEARNED + SEPARATOR) || value !is String) continue
            val id = name.substringAfter(SEPARATOR)
            val key = id.substringBefore(SEPARATOR)
            val text = id.substringAfter(SEPARATOR, "")
            if (key.isEmpty() || text.isEmpty()) continue
            // Older entries may prefix the spelling with a learning sequence number.
            learned.getOrPut(key) { ArrayList() }.add(Learned(text, value.substringAfter(SEPARATOR)))
        }
        learned.values.forEach { it.sortBy { entry -> entry.text } }
        this.learned = learned
        return learned
    }

    private companion object {
        /** U+241F is valid in the preferences XML, unlike raw control characters. */
        const val SEPARATOR = "␟"
        const val LEARNED = "learned"
    }
}
