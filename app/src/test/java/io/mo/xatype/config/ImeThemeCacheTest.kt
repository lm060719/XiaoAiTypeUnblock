package io.mo.xatype.config

import java.io.File
import java.security.MessageDigest
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ImeThemeCacheTest {
    @get:Rule val temp = TemporaryFolder()
    private val cache get() = ImeThemeCache(temp.root)
    private val data = "keyboard".toByteArray()
    private val id = MessageDigest.getInstance("SHA-256").digest(data).joinToString("") { "%02x".format(it) }

    private fun profile(image: String = id, dark: Boolean = false) = ImeThemes.profile(
        ConfigSchema.defaults + mapOf(
            ConfigManager.KEY_STYLE_ENABLED to true,
            ConfigManager.KEY_PERSONAL_DICTIONARY_ENTRIES to "secret phrase",
            AppearanceProfiles.ACTIVE_DARK to dark,
            ConfigManager.KEY_KEYCAP_STYLES to """{"letters":{"background":{"fill":"IMAGE","image":"$image"}}}"""
        )
    )

    @Test fun appModesOverrideManualAndSystemAndResetAcrossEditors() {
        val light = profile()
        val dark = profile(dark = true)
        val modes = mapOf("example.light" to false, "example.dark" to true)
        for (manual in listOf(null, false, true)) {
            val themes = ImeThemes(light, dark, manual, modes)
            val restored = ImeThemes.decode(themes.encode())
            assertEquals(themes, restored)
            for (night in listOf(false, true)) {
                val fallback = if (manual ?: night) dark else light
                assertEquals(dark, restored.selected(night, "example.dark"))
                assertEquals(fallback, restored.selected(night, "example.dark.other"))
                assertEquals(light, restored.selected(night, "example.light"))
                assertEquals(fallback, restored.selected(night, null))
            }
        }
    }

    @Test fun paletteTracksActiveSkinAndNativeOverrideIndependently() {
        val themes = ImeThemes(profile(), profile(dark = true), appModes = mapOf("light" to false))
        val initial = themes.paletteState(false, null)
        assertNotEquals(initial, themes.paletteState(true, null))
        assertNotEquals(initial, themes.copy(manualDark = true).paletteState(false, null))
        assertNotEquals(initial, themes.paletteState(false, "light"))
        val recolored = themes.light + (ConfigManager.KEY_TEXT_COLOR to "#445566")
        assertNotEquals(initial, themes.copy(light = recolored).paletteState(false, null))
        assertEquals(initial, themes.copy(dark = recolored).paletteState(false, null))
    }

    @Test fun malformedModesAndLegacyCacheUseGlobalSettings() {
        assertTrue(AppearanceProfiles.appModes("broken").isEmpty())
        assertEquals(mapOf("app" to false),
            AppearanceProfiles.appModes("""{"app":false,"other":"false","":true}"""))
        val old = org.json.JSONObject(ImeThemes(profile(), profile()).encode()).apply { remove("apps") }
        assertEquals(profile(), ImeThemes.decode(old.toString()).selected(true, "app"))
    }

    @Test fun coldStartUsesBothProfilesAndOnlyDownloadsOnce() {
        val themes = ImeThemes(profile(), profile(dark = true))
        var requests = 0
        repeat(2) {
            cache.save(themes, { requests++; data }, {})
            assertEquals(themes, cache.restore())
        }
        assertEquals(1, requests)
        assertFalse(themes.encode().contains("secret phrase"))
        assertEquals(0L, cache.restore()!![true][ConfigManager.KEY_BG_IMAGE_VERSION])
    }

    @Test fun interruptedOrInvalidDownloadPreservesOldManifestAndFiles() {
        val old = ImeThemes(profile(), profile())
        cache.save(old, { data }, {})
        val next = old.copy(dark = profile("f".repeat(64), true))
        assertThrows(IllegalStateException::class.java) { cache.save(next, { error("offline") }, {}) }
        assertThrows(IllegalStateException::class.java) { cache.save(next, { data }, {}) }
        assertEquals(old, cache.restore())
    }

    @Test fun repairsCorruptionAndPrunesUnusedImagesAfterCommit() {
        val old = ImeThemes(profile(), profile())
        cache.save(old, { data }, {})
        val file = File(temp.root, "$id.png")
        file.writeText("damaged")
        cache.save(old, { data }, {})
        assertArrayEquals(data, file.readBytes())
        file.delete()
        assertNull(cache.restore())
        cache.save(old, { data }, {})
        val empty = profile() + (ConfigManager.KEY_KEYCAP_STYLES to "")
        cache.save(ImeThemes(empty, empty), { error("no assets") }, {})
        assertFalse(file.exists())
        File(temp.root, "themes.json").writeText("{")
        assertNull(cache.restore())
    }

    @Test fun supersededUpdateDoesNotReplaceTheLastCompleteTheme() {
        val empty = profile() + (ConfigManager.KEY_KEYCAP_STYLES to "")
        val old = ImeThemes(empty, empty)
        cache.save(old, { error("no assets") }, {})
        var current = true
        cache.save(ImeThemes(profile(), profile()), { current = false; data }, {}, { current })
        assertEquals(old, cache.restore())
    }
}
