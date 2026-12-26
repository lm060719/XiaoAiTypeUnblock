package io.mo.xatype.ui

import android.content.SharedPreferences
import io.mo.xatype.config.ConfigManager
import io.mo.xatype.keyboard.KeyboardPositions
import io.mo.xatype.keyboard.PredictionMode
import io.mo.xatype.keyboard.ShortcutKeyboard
import io.mo.xatype.keyboard.Sidebar
import io.mo.xatype.keyboard.T9ShuangpinScheme

internal class KeyboardSummaries(private val prefs: SharedPreferences) {
    fun forPage(page: KeyboardCategory): String = when (page) {
        KeyboardCategory.SHORTCUTS -> shortcuts()
        KeyboardCategory.BEHAVIOR -> behavior()
        KeyboardCategory.LAYOUT -> layout()
        KeyboardCategory.HEIGHT -> summary(FeatureCatalog.heightFeatures)
        KeyboardCategory.CLIPBOARD -> summary(FeatureCatalog.clipboardFeatures)
        KeyboardCategory.HAPTICS -> ConfigManager.keyboardHapticsMode(prefs).title
        KeyboardCategory.HANDWRITING -> summary(listOf(FeatureCatalog.keyboardHandwriting, FeatureCatalog.toolbarHandwriting))
        KeyboardCategory.T9 -> if (prefs.getBoolean(ConfigManager.KEY_T9_SHUANGPIN, false)) {
            T9ShuangpinScheme.resolve(
                prefs.getString(ConfigManager.KEY_T9_SHUANGPIN_SCHEME, null)).title
        } else "未开启"
    }

    fun shortcuts() = summary(
        FeatureCatalog.keyboardShortcutFeatures,
        prefs.getInt(ConfigManager.KEY_DELETE_SPEED, 1) != 1,
        ShortcutKeyboard.entries.any { it.decode(prefs.getString(it.prefKey, null)) != it.defaults }
    )

    fun behavior() = summary(
        FeatureCatalog.keyboardBehaviorFeatures,
        PredictionMode.resolve(prefs.getString(ConfigManager.KEY_PREDICTION_MODE, null)) != PredictionMode.KEEP
    )

    // All keyboard profiles and sidebars share one settings row.
    fun layout() = summary(
        FeatureCatalog.keyboardLayoutFeatures,
        KeyboardPositions.entries.any { profile ->
            val raw = prefs.getString(profile.prefKey, null) ?: return@any false
            val saved = profile.saved(raw)
            saved.order != profile.defaultOrder || saved.hidden.isNotEmpty()
        } || Sidebar.entries.any { sidebar ->
            sidebar.normalize(prefs.getString(sidebar.symbolsKey, null)) != null ||
                prefs.getInt(sidebar.countKey, Sidebar.DEFAULT_VISIBLE_COUNT) != Sidebar.DEFAULT_VISIBLE_COUNT
        }
    )

    private fun summary(features: List<Feature>, vararg customized: Boolean): String {
        val enabled = FeatureCatalog.enabledCount(prefs, features)
        val changed = customized.count { it }
        return when {
            changed > 0 -> "已配置 ${enabled + changed} 项"
            enabled > 0 -> "已开 $enabled 项"
            else -> "未开启"
        }
    }
}
