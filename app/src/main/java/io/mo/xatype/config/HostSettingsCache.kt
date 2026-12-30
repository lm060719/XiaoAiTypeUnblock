package io.mo.xatype.config

import android.content.Context
import io.mo.xatype.XiaoAiTypeModule
import org.json.JSONObject
import java.io.File

/** Only the small set of flags actually used outside the IME. No clipboard or dictionary text. */
internal class HostSettingsCache(private val file: File, systemUi: Boolean) {
    private val keys = if (systemUi) setOf(
        ConfigManager.KEY_SCREENSHOT_CLIPBOARD, ConfigManager.KEY_STYLE_ENABLED,
        ConfigManager.KEY_APPEARANCE_MODE, ConfigManager.KEY_OPACITY, ConfigManager.KEY_BLUR_RADIUS,
        ConfigManager.KEY_BG_TYPE, ConfigManager.KEY_BG_COLOR
    ) else setOf(ConfigManager.KEY_CLIPBOARD_PERMANENT, ConfigManager.KEY_VERBOSE_LOG)

    fun read(): Map<String, Any?>? {
        val json = ImeRuntimeCache.readJson(file) ?: return null
        if (!keys.all(json::has)) return null
        return ConfigSchema.normalize(keys.associateWith(json::opt)).filterKeys(keys::contains)
    }

    fun save(values: Map<String, Any?>) {
        ImeRuntimeCache.saveJson(file, JSONObject(values.filterKeys(keys::contains)))
    }

    companion object {
        fun forHost(context: Context, systemUi: Boolean): HostSettingsCache {
            val app = context.applicationContext ?: context
            val expected = if (systemUi) XiaoAiTypeModule.SYSTEM_UI_PACKAGE else XiaoAiTypeModule.PHRASE_PACKAGE
            check(app.packageName == expected)
            val dir = app.createDeviceProtectedStorageContext().noBackupFilesDir
            return HostSettingsCache(File(dir, "xatype/host-settings-v1.json"), systemUi)
        }
    }
}
