package io.mo.xatype.config

import io.mo.xatype.keyboard.PersonalDictionary
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PendingDictionaryTest {
    @get:Rule val temp = TemporaryFolder()
    private val first = PersonalDictionary.entry("abc", "第一条")
    private val second = PersonalDictionary.entry("abc", "第二条")

    @Test fun offlineEntriesSurviveRestartAndAreImmediatelySearchable() {
        val local = PendingDictionary(temp.root)
        local.add("", first)
        val restored = PendingDictionary(temp.root)
        assertEquals(listOf(first.phrase), PersonalDictionary.EMPTY.including(restored.pending).lookup("ABC"))
        assertThrows(IllegalArgumentException::class.java) { restored.add("", first) }
        val saved = PersonalDictionary.of(listOf(first))
        assertEquals(saved.entries, saved.including(restored.pending).entries)
        restored.acknowledge(restored.pending, saved.encode())
        assertTrue(PendingDictionary(temp.root).pending.entries.isEmpty())
        assertThrows(IllegalArgumentException::class.java) { restored.add(saved.encode(), first) }
    }

    @Test fun staleOrPartialRepliesCannotEraseNewerEdits() {
        val local = PendingDictionary(temp.root)
        local.add("", first)
        val sent = local.pending
        local.add("", second)
        local.acknowledge(sent, null)
        assertEquals(listOf(first, second), PendingDictionary(temp.root).pending.entries)
        local.acknowledge(sent, local.pending.encode())
        assertEquals(listOf(second), PendingDictionary(temp.root).pending.entries)
    }

    @Test fun fullDictionaryRejectsAdditionBeforeLocalCommit() {
        val full = PersonalDictionary.of((1..PersonalDictionary.MAX_ENTRIES).map {
            PersonalDictionary.entry("abc", it.toString())
        })
        val local = PendingDictionary(temp.root)
        assertThrows(IllegalArgumentException::class.java) { local.add(full.encode(), first) }
        assertTrue(local.pending.entries.isEmpty())
    }
}
