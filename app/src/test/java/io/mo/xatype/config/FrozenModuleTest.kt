package io.mo.xatype.config

import io.mo.xatype.provider.TypingStats
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class FrozenModuleTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun hostCachesOnlyTheFlagsItNeeds() {
        val values = ConfigSchema.defaults + mapOf(
            ConfigManager.KEY_PERSONAL_DICTIONARY_ENTRIES to "private text",
            ConfigManager.KEY_CLIPBOARD_PERMANENT to true,
            ConfigManager.KEY_SCREENSHOT_CLIPBOARD to true,
            ConfigManager.KEY_OPACITY to 42
        )
        val file = File(temp.root, "settings")
        val phrase = HostSettingsCache(file, false)
        assertNull(phrase.read())
        phrase.save(values)
        assertTrue(phrase.read()!![ConfigManager.KEY_CLIPBOARD_PERMANENT] == true)
        assertFalse(file.readText().contains("private text"))
        assertFalse(phrase.read()!!.containsKey(ConfigManager.KEY_SCREENSHOT_CLIPBOARD))
        val ui = HostSettingsCache(file, true)
        assertNull(ui.read())
        ui.save(values)
        assertTrue(ui.read()!![ConfigManager.KEY_SCREENSHOT_CLIPBOARD] == true)
        assertEquals(42, ui.read()!![ConfigManager.KEY_OPACITY])
        assertFalse(file.readText().contains("private text"))
        file.writeText("{")
        assertNull(ui.read())
    }

    @Test fun extensionSurvivesRestartAndBadUpdatesButNotExplicitClearing() {
        val cache = ExtensionCache(temp.root)
        assertNull(cache.restore())
        cache.replace("100-10", "abc\t测试\n".toByteArray())
        assertThrows(IllegalArgumentException::class.java) {
            cache.replace("200-10", "bad\nabc\t新\n".toByteArray())
        }
        val restored = ExtensionCache(temp.root).restore()!!
        assertEquals("100-10", restored.first)
        assertEquals(listOf("测试"), restored.second.lookup("ABC"))
        cache.clear()
        assertNull(cache.restore())
    }

    @Test fun countsSurviveBlockedUploadRestartAndRepeatedReplies() {
        val local = PendingTypingCounts(temp.root)
        val day = "2026-12-30"
        local.add(day, 5)
        val first = local.first()!!
        local.add(day, 4)
        local.add("2026-12-31", 1)
        local.acknowledge(first)
        val recovered = PendingTypingCounts(temp.root)
        val next = recovered.first()!!
        assertEquals(first.id, next.id)
        assertEquals(9L, next.count)
        val marker = "${first.id}:5"
        assertEquals(5L, TypingStats.increment(null, first.id, first.count))
        assertEquals(0L, TypingStats.increment(marker, first.id, first.count))
        assertEquals(4L, TypingStats.increment(marker, next.id, next.count))
        recovered.acknowledge(next)
        assertEquals("2026-12-31", recovered.first()!!.day)
        recovered.acknowledge(recovered.first()!!)
        assertNull(PendingTypingCounts(temp.root).first())
    }
}
