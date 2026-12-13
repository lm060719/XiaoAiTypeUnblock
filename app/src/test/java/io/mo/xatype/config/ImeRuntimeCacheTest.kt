package io.mo.xatype.config

import io.mo.xatype.keyboard.KeyboardPositions
import io.mo.xatype.keyboard.ShortcutKeyboard
import java.io.File
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ImeRuntimeCacheTest {
    @get:Rule val temp = TemporaryFolder()
    private val cache get() = ImeRuntimeCache(temp.root)

    @Test fun roundTripsAllGlobalTypesWithoutDuplicatingThemeOrArbitraryData() {
        val config = ConfigSchema.defaults + mapOf(
            ConfigManager.KEY_PERSONAL_DICTIONARY_ENTRIES to "词条\nTest\\\"",
            ConfigManager.KEY_ONE_HAND_SIDE to 2,
            ConfigManager.KEY_KEYBOARD_SHORTCUTS to true,
            ShortcutKeyboard.entries.first().prefKey to "mapping",
            KeyboardPositions.entries.first().prefKey to "layout",
            ConfigManager.KEY_KEYCAP_STYLES to "image data",
            "unrelated" to "private"
        )
        cache.saveSettings(config)
        val result = cache.settings()!!
        for (entry in ConfigSchema.entries) {
            if (entry.scope == ConfigSchema.Scope.PROFILE || entry.key in setOf(
                    ConfigManager.KEY_STYLE_ENABLED, ConfigManager.KEY_SCRIM_ENABLED)) {
                assertFalse(entry.key in result)
            } else assertEquals(entry.key, config[entry.key], result[entry.key])
        }
        assertFalse("unrelated" in result)
    }

    @Test fun rejectsDamageAndRemovesDeletedPersonalEntries() {
        cache.saveSettings(ConfigSchema.defaults + (ConfigManager.KEY_PERSONAL_DICTIONARY_ENTRIES to "entry"))
        val file = File(temp.root, "settings-v1.json")
        file.writeText(file.readText().replace("entry", "other"))
        assertNull(cache.settings())
        file.writeText("{")
        assertNull(cache.settings())
        cache.saveSettings(ConfigSchema.defaults)
        assertFalse(file.readText().contains("entry"))
        assertNull(cache.settings()!![ConfigManager.KEY_PERSONAL_DICTIONARY_ENTRIES])
    }

    @Test fun latestOfflineSideSurvivesRestartUntilAcknowledged() {
        cache.queueSide(ImeRuntimeCache.Side(1, 1))
        cache.queueSide(ImeRuntimeCache.Side(0, 1))
        val merged = cache.pendingSide()!!.applyTo(ConfigSchema.defaults)
        assertEquals(0, merged[ConfigManager.KEY_ONE_HAND_SIDE])
        assertEquals(1, merged[ConfigManager.KEY_ONE_HAND_LAST_SIDE])
        cache.clearSide()
        assertNull(cache.pendingSide())
    }
}
