package io.mo.xatype.config

import android.content.SharedPreferences
import io.mo.xatype.keyboard.KeyboardArtwork
import io.mo.xatype.keyboard.KeycapBackground
import io.mo.xatype.keyboard.KeycapFill
import io.mo.xatype.keyboard.KeycapImageSlice
import io.mo.xatype.keyboard.KeycapStyles
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.lang.reflect.Proxy
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class AppearanceSchemeFileTest {
    @Test fun alreadyEditedSchemeCanBeCopiedForSubmissionWithoutRebindingOriginal() {
        val prefs = preferences()
        AppearanceProfiles.initialize(prefs)
        assertTrue(AppearancePresetStore.save(prefs, "本地修改"))
        val local = AppearancePresetStore.saved(prefs).single()
        val source = AppearancePresetStore.ForkSource("source-id", "原作", 2)
        val document = AppearanceSchemeFile.Document(local.name, local.snapshot)
        val copy = AppearancePresetStore.importScheme(prefs, document, source, modified = true)!!
        val saved = AppearancePresetStore.saved(prefs)
        assertNull(saved.single { it.id == local.id }.source)
        val fork = saved.single { it.id == copy.id }
        assertEquals(source, fork.source)
        assertFalse(fork.unchangedFork())
        assertNotEquals(local.name, fork.name)
    }

    @Test fun forkSurvivesRenameAndOverwriteWithoutChangingOriginalOrExportingAttribution() {
        val prefs = preferences()
        AppearanceProfiles.initialize(prefs)
        assertTrue(AppearancePresetStore.save(prefs, "原作"))
        val original = AppearancePresetStore.saved(prefs).single()
        val document = AppearanceSchemeFile.Document(original.name, original.snapshot)
        val source = AppearancePresetStore.ForkSource("source-id", "原作", 7)
        val fork = AppearancePresetStore.importScheme(prefs, document, source)!!
        assertNotEquals(original.id, fork.id)
        assertTrue(AppearancePresetStore.rename(prefs, fork.id, "新名字"))
        fun reload() = AppearancePresetStore.saved(prefs).single { it.id == fork.id }
        assertTrue(reload().unchangedFork())
        prefs.edit().putBoolean(ConfigManager.KEY_STYLE_ENABLED, !original.snapshot.getBoolean("enabled")).apply()
        assertTrue(AppearancePresetStore.overwrite(prefs, fork.id))
        assertEquals(source, reload().source)
        assertFalse(reload().unchangedFork())
        assertFalse(AppearanceSchemeFile.encode(reload()).contains("source-id"))
        assertTrue(AppearancePresetStore.delete(prefs, fork.id))
        val remaining = AppearancePresetStore.saved(prefs).single()
        assertNull(remaining.source)
        assertEquals(original.snapshot.toString(), remaining.snapshot.toString())
    }

    @Test fun themeAssetsAndPerLayoutCropsSurviveSavedSchemeAndPortableRoundTrip() {
        val backdrop = "a".repeat(64)
        val cover = "b".repeat(64)
        val tiles = "c".repeat(64)
        val artwork = KeyboardArtwork(KeycapBackground(KeycapFill.IMAGE, image = backdrop, zoom = 170, x = 42),
            keyOpacity = 34, overlayOpacity = 50)
        val qwerty = KeycapBackground(KeycapFill.IMAGE, image = tiles, slice = KeycapImageSlice(0, 0, 600, 2500))
        val t9 = qwerty.copy(slice = KeycapImageSlice(2400, 0, 5800, 2500))
        val light = KeycapStyles(artwork = artwork, cover = cover).withBackgrounds(mapOf("QWERTY:97" to qwerty, "T9:50" to t9))
        val dark = KeycapStyles(artwork = artwork.copy(keyOpacity = 0))
        val source = preferences()
        AppearanceProfiles.initialize(source)
        AppearanceProfiles.forProfile(source, false).edit().putString(ConfigManager.KEY_KEYCAP_STYLES, light.encode()).apply()
        AppearanceProfiles.forProfile(source, true).edit().putString(ConfigManager.KEY_KEYCAP_STYLES, dark.encode()).apply()
        assertTrue(AppearancePresetStore.save(source, "主题"))
        val document = read(AppearanceSchemeFile.encode(AppearancePresetStore.saved(source).single()))

        assertEquals(setOf(backdrop, cover, tiles), AppearanceSchemeFile.imageIds(document.snapshot))
        assertEquals(cover, AppearanceSchemeFile.coverImage(document.snapshot, systemDark = false))
        val target = preferences()
        AppearanceProfiles.initialize(target)
        val scheme = checkNotNull(AppearancePresetStore.importScheme(target, document))
        assertTrue(AppearancePresetStore.applySaved(target, scheme.id))
        assertEquals(light, KeycapStyles.parse(AppearanceProfiles.forProfile(target, false)
            .getString(ConfigManager.KEY_KEYCAP_STYLES, "").orEmpty()))
        assertEquals(dark, KeycapStyles.parse(AppearanceProfiles.forProfile(target, true)
            .getString(ConfigManager.KEY_KEYCAP_STYLES, "").orEmpty()))
    }

    @Test fun savedSchemeRoundTripPreservesBothProfilesWithoutChangingLiveSettingsOnImport() {
        val source = preferences()
        AppearanceProfiles.initialize(source)
        AppearancePresetStore.applyPreset(source, false, "cream")
        AppearancePresetStore.applyPreset(source, true, AppearancePresetStore.OFFICIAL)
        AppearanceProfiles.forProfile(source, true).edit()
            .putInt(ConfigManager.KEY_CORNER_RADIUS, 32)
            .putInt(ConfigManager.KEY_RIM_POINT, 812345)
            .putLong(ConfigManager.KEY_BG_IMAGE_VERSION, 123L).apply()
        source.edit().putBoolean(AppearanceProfiles.FOLLOW_SYSTEM, true)
            .putBoolean(AppearanceProfiles.MANUAL_DARK, true)
            .putBoolean(ConfigManager.KEY_SCRIM_ENABLED, false).apply()
        assertTrue(AppearancePresetStore.save(source, "日常 / 深夜"))
        val original = AppearancePresetStore.saved(source).single()
        AppearancePresetStore.applyPreset(source, false, "neon")
        val encoded = AppearanceSchemeFile.encode(original)
        val document = read(encoded)
        assertEquals(original.name, document.name)
        assertEquals(snapshotValues(original.snapshot), snapshotValues(document.snapshot))
        assertFalse(encoded.contains(original.id))
        assertFalse(encoded.contains(ConfigManager.KEY_BG_IMAGE_VERSION))

        val target = preferences()
        AppearanceProfiles.initialize(target)
        target.edit().putBoolean(ConfigManager.KEY_AI_SAFETY, true).apply()
        AppearanceProfiles.forProfile(target, true).edit()
            .putLong(ConfigManager.KEY_BG_IMAGE_VERSION, 456L).apply()
        val before = target.all
        val imported = AppearancePresetStore.importScheme(target, document)!!
        assertNotEquals(original.id, imported.id)
        assertEquals(before, target.all.filterKeys { it != AppearancePresetStore.STORAGE_KEY })
        assertTrue(AppearancePresetStore.applySaved(target, imported.id))
        assertEquals(snapshotValues(original.snapshot), snapshotValues(AppearancePresetStore.capture(target)))
        assertTrue(target.getBoolean(ConfigManager.KEY_AI_SAFETY, false))
        assertEquals(812345, AppearanceProfiles.forProfile(target, true).getInt(ConfigManager.KEY_RIM_POINT, -1))
        assertEquals(-1, AppearanceProfiles.forProfile(target, false).getInt(ConfigManager.KEY_RIM_POINT, -1))
        assertEquals(456L, AppearanceProfiles.forProfile(target, true)
            .getLong(ConfigManager.KEY_BG_IMAGE_VERSION, 0))
    }

    @Test fun duplicateImportsKeepExistingArchivesAndGenerateUniqueNamesWithinTheLimit() {
        val prefs = preferences()
        AppearanceProfiles.initialize(prefs)
        val name = "A".repeat(AppearancePresetStore.MAX_NAME_LENGTH)
        assertTrue(AppearancePresetStore.save(prefs, name))
        val original = AppearancePresetStore.saved(prefs).single()
        val document = read(AppearanceSchemeFile.encode(original))
        val second = AppearancePresetStore.importScheme(prefs, document)!!
        val third = AppearancePresetStore.importScheme(prefs, document.copy(name = name.lowercase()))!!
        assertEquals("A".repeat(26) + " (2)", second.name)
        assertEquals("a".repeat(26) + " (3)", third.name)
        val saved = AppearancePresetStore.saved(prefs)
        assertEquals(3, saved.map { it.id }.toSet().size)
        assertEquals(original.name, saved.first().name)
        assertEquals(snapshotValues(original.snapshot), snapshotValues(saved.first().snapshot))
    }

    @Test fun invalidFilesAndUnsupportedVersionsAreRejected() {
        val mutations = listOf<(JSONObject) -> Unit>(
            { it.put("format", "another-app") },
            { it.put("version", 2) },
            { it.put("version", "1") },
            { it.put("name", " ") },
            { it.put("name", "名".repeat(31)) },
            { it.remove("snapshot") },
            { it.getJSONObject("snapshot").put("version", 2) },
            { it.getJSONObject("snapshot").remove("dark") },
            { it.getJSONObject("snapshot").put("enabled", "true") }
        )
        for (mutation in mutations) {
            val json = validFile()
            mutation(json)
            expectRejected { read(json.toString()) }
        }
        for (text in listOf("", "not json", "[]", "{", validFile().toString() + "garbage")) {
            expectRejected { read(text) }
        }
    }

    @Test fun invalidAppearanceValuesAreRejectedBeforeTheyCanBeSaved() {
        val invalid = listOf(
            ConfigManager.KEY_OPACITY to "85",
            ConfigManager.KEY_OPACITY to true,
            ConfigManager.KEY_OPACITY to 100.5,
            ConfigManager.KEY_OPACITY to Long.MAX_VALUE,
            ConfigManager.KEY_OPACITY to -1,
            ConfigManager.KEY_OPACITY to 101,
            ConfigManager.KEY_CORNER_RADIUS to 41,
            ConfigManager.KEY_BLUR_RADIUS to 19,
            ConfigManager.KEY_BLUR_RADIUS to 101,
            ConfigManager.KEY_BG_TYPE to 2,
            ConfigManager.KEY_RIM_LIGHT to 3,
            ConfigManager.KEY_TEXT_COLOR to "#xyzxyz",
            ConfigManager.KEY_TEXT_COLOR to JSONObject.NULL,
            ConfigManager.KEY_APPEARANCE_MODE to "unknown"
        )
        for ((key, value) in invalid) {
            val json = validFile()
            json.getJSONObject("snapshot").getJSONObject("light").put(key, value)
            expectRejected { read(json.toString()) }
        }
        val prefs = preferences()
        val before = prefs.all
        val malformed = validFile().getJSONObject("snapshot").apply { remove("dark") }
        expectRejected {
            AppearancePresetStore.importScheme(prefs, AppearanceSchemeFile.Document("无效配置", malformed))
        }
        assertEquals(before, prefs.all)
    }

    @Test fun olderOptionalValuesUseDefaultsAndUnknownOrDeviceLocalValuesAreDiscarded() {
        val json = validFile()
        val snapshot = json.getJSONObject("snapshot")
        for (profile in listOf("light", "dark")) {
            snapshot.getJSONObject(profile).apply {
                remove(ConfigManager.KEY_APPEARANCE_MODE)
                remove(ConfigManager.KEY_KEY_POPUP_TEXT)
                put(ConfigManager.KEY_BG_IMAGE_VERSION, 999L)
                put(ConfigManager.KEY_AI_SAFETY, true)
                put("future_setting", "unused")
            }
        }
        snapshot.put("future_switch", true)
        val document = read("\uFEFF" + json.toString())
        val light = document.snapshot.getJSONObject("light")
        assertEquals("", light.getString(ConfigManager.KEY_APPEARANCE_MODE))
        assertEquals("", light.getString(ConfigManager.KEY_KEY_POPUP_TEXT))
        assertFalse(light.has(ConfigManager.KEY_BG_IMAGE_VERSION))
        assertFalse(light.has(ConfigManager.KEY_AI_SAFETY))
        assertFalse(light.has("future_setting"))
        assertFalse(document.snapshot.has("future_switch"))
    }

    @Test fun oversizedStreamsStopAfterTheLimitEvenWithoutAReportedFileSize() {
        var readCount = 0
        val endless = object : InputStream() {
            override fun read(): Int { readCount++; return ' '.code }
            override fun read(bytes: ByteArray, offset: Int, length: Int): Int {
                bytes.fill(' '.code.toByte(), offset, offset + length)
                readCount += length
                return length
            }
        }
        expectRejected { AppearanceSchemeFile.read(endless) }
        assertEquals(AppearanceSchemeFile.MAX_FILE_BYTES + 1, readCount)
        val valid = validFile().toString().toByteArray(Charsets.UTF_8)
        val padded = valid.copyOf(AppearanceSchemeFile.MAX_FILE_BYTES)
        padded.fill(' '.code.toByte(), valid.size)
        assertEquals("通透", AppearanceSchemeFile.read(ByteArrayInputStream(padded)).name)
    }

    @Test fun aFailedStorageCommitDoesNotReportASuccessfulImport() {
        val prefs = preferences(commitSucceeds = false)
        val document = read(validFile().toString())
        assertNull(AppearancePresetStore.importScheme(prefs, document))
        assertTrue(prefs.all.isEmpty())
    }

    @Test fun suggestedFileNamesCannotContainPathsOrControlCharacters() {
        assertEquals("日常 _ 深夜.json", AppearanceSchemeFile.fileName("日常 / 深夜"))
        assertEquals("a_b_c_d_e_f_g_h_i_j_k.json", AppearanceSchemeFile.fileName("a\\b/c:d*e?f\"g<h>i|j\nk"))
        assertEquals("外观配置.json", AppearanceSchemeFile.fileName("..."))
    }

    private fun snapshotValues(snapshot: JSONObject): Map<String, Any?> =
        snapshot.keys().asSequence().associateWith { key ->
            val value = snapshot.get(key)
            if (value is JSONObject) snapshotValues(value) else value
        }

    private fun read(text: String) = ByteArrayInputStream(text.toByteArray(Charsets.UTF_8))
        .use { AppearanceSchemeFile.read(it) }

    private fun validFile(): JSONObject {
        val prefs = preferences()
        AppearanceProfiles.initialize(prefs)
        return JSONObject(AppearanceSchemeFile.encode(
            AppearancePresetStore.Scheme("local-id", "通透", AppearancePresetStore.capture(prefs))))
    }

    private fun expectRejected(action: () -> Any?) {
        try {
            action()
            fail("Expected an invalid appearance file to be rejected")
        } catch (expected: IllegalArgumentException) {
            assertFalse(expected.message.isNullOrBlank())
        }
    }

    private fun preferences(commitSucceeds: Boolean = true): SharedPreferences {
        val values = mutableMapOf<String, Any?>()
        return Proxy.newProxyInstance(SharedPreferences::class.java.classLoader,
            arrayOf(SharedPreferences::class.java)) { _, method, args ->
            when (method.name) {
                "getAll" -> values.toMap()
                "contains" -> values.containsKey(args!![0])
                "edit" -> {
                    val pending = mutableMapOf<String, Any?>()
                    Proxy.newProxyInstance(SharedPreferences.Editor::class.java.classLoader,
                        arrayOf(SharedPreferences.Editor::class.java)) { editor, action, params ->
                        when (action.name) {
                            "apply", "commit" -> {
                                if (action.name == "apply" || commitSucceeds) values.putAll(pending)
                                commitSucceeds
                            }
                            else -> {
                                check(action.name.startsWith("put"))
                                pending[params!![0] as String] = params[1]
                                editor
                            }
                        }
                    }
                }
                else -> {
                    check(method.name.startsWith("get"))
                    values[args!![0]] ?: args[1]
                }
            }
        } as SharedPreferences
    }
}
