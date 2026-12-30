package io.mo.xatype.config

import io.mo.xatype.keyboard.PersonalDictionary
import java.io.File

/** Only unacknowledged additions live here. A settings refresh must never overwrite them. */
internal class PendingDictionary(root: File) {
    private val file = File(root, "pending-dictionary.json")
    @Volatile var pending = if (file.exists()) {
        PersonalDictionary.decode(file.readText()).also { check(it !== PersonalDictionary.EMPTY) }
    } else PersonalDictionary.EMPTY
        private set

    @Synchronized
    fun add(stored: String, entry: PersonalDictionary.Entry) {
        val existing = PersonalDictionary.decode(stored)
        check(stored.isBlank() || existing !== PersonalDictionary.EMPTY)
        val combined = (existing.entries + pending.entries).distinct()
        PersonalDictionary.of(combined + entry) // Validate duplicates and limits before committing.
        replace(PersonalDictionary.of(pending.entries + entry))
    }

    @Synchronized
    fun acknowledge(sent: PersonalDictionary, stored: String?) {
        val saved = PersonalDictionary.decode(stored).entries.toHashSet()
        val confirmed = sent.entries.filterTo(HashSet()) { it in saved }
        if (confirmed.isNotEmpty()) replace(PersonalDictionary.of(pending.entries - confirmed))
    }

    private fun replace(next: PersonalDictionary) {
        if (next.entries.isEmpty()) check(file.delete() || !file.exists())
        else ImeRuntimeCache.write(file, next.encode().toByteArray())
        pending = next
    }
}
