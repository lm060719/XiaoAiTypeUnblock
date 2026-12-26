package io.mo.xatype.ui

import android.content.SharedPreferences
import io.mo.xatype.config.ConfigManager
import io.mo.xatype.keyboard.KeyboardPositions
import io.mo.xatype.keyboard.ShortcutKeyboard
import io.mo.xatype.keyboard.Sidebar
import org.junit.Assert.assertEquals
import org.junit.Test
import java.lang.reflect.Proxy

class KeyboardSummariesTest {
    private val values = mutableMapOf<String, Any>()
    private val prefs = Proxy.newProxyInstance(
        SharedPreferences::class.java.classLoader, arrayOf(SharedPreferences::class.java)
    ) { _, method, args ->
        when (method.name) {
            "getInt", "getString", "getBoolean" -> values[args[0] as String] ?: args[1]
            else -> error(method.name)
        }
    } as SharedPreferences
    private val summaries = KeyboardSummaries(prefs)

    @Test fun movedOptionsBelongToTheirNewPagesOnly() {
        val pages = listOf(KeyboardCategory.BEHAVIOR, KeyboardCategory.SHORTCUTS,
            KeyboardCategory.CLIPBOARD, KeyboardCategory.LAYOUT, KeyboardCategory.HEIGHT,
            KeyboardCategory.HANDWRITING, KeyboardCategory.T9)
        val options = mapOf(
            FeatureCatalog.matchExpandedCandidateTextSize to KeyboardCategory.BEHAVIOR,
            FeatureCatalog.disableAntiMistouch to KeyboardCategory.SHORTCUTS,
            FeatureCatalog.keyboardHeight to KeyboardCategory.HEIGHT,
            FeatureCatalog.toolbarHandwriting to KeyboardCategory.HANDWRITING,
            FeatureCatalog.keyboardHandwriting to KeyboardCategory.HANDWRITING,
            FeatureCatalog.wechatQwerty to KeyboardCategory.LAYOUT
        ) + FeatureCatalog.clipboardFeatures.associateWith { KeyboardCategory.CLIPBOARD }
        for ((feature, expected) in options) {
            values.clear()
            values[feature.key] = true
            assertEquals(listOf(expected), pages.filter { summaries.forPage(it) != "未开启" })
        }
    }

    @Test fun savedLabelSwitchOnlyCountsWhenSwipeIsEnabled() {
        values[FeatureCatalog.shortcutLabels.key] = true
        assertEquals("未开启", summaries.shortcuts())
        assertEquals(0, FeatureCatalog.enabledCount(prefs, FeatureCatalog.keyboardSwitchFeatures))
        values[FeatureCatalog.keyboardShortcuts.key] = true
        assertEquals("已开 2 项", summaries.shortcuts())
        assertEquals(2, FeatureCatalog.enabledCount(prefs, FeatureCatalog.keyboardSwitchFeatures))
    }

    @Test fun dashboardCountsEachSwitchOnceAndExcludesAppearance() {
        val purify = FeatureCatalog.purifyGroups.flatMap { it.second }
        val keyboard = FeatureCatalog.keyboardSwitchFeatures
        val keys = (purify + keyboard).map { it.key }
        assertEquals(keys.size, keys.toSet().size)
        assertEquals(false, FeatureCatalog.hideKeyHints.key in keys)
        assertEquals(true, keyboard.containsAll(FeatureCatalog.clipboardFeatures))
    }

    @Test fun shortcutsCountChangedRowsAndIgnoreRestoredDefaults() {
        val keyboard = ShortcutKeyboard.QWERTY
        values[ConfigManager.KEY_DELETE_SPEED] = 2
        assertEquals("已配置 1 项", summaries.shortcuts())
        values[keyboard.prefKey] = ""
        assertEquals("已配置 2 项", summaries.shortcuts())
        values[keyboard.prefKey] = keyboard.encode(keyboard.defaults)
        values[ConfigManager.KEY_DELETE_SPEED] = 1
        assertEquals("未开启", summaries.shortcuts())
    }

    @Test fun predictionIncludesLegacyValuesAndCombinesWithSwitches() {
        values[ConfigManager.KEY_PREDICTION_MODE] = "DISABLE"
        assertEquals("已配置 1 项", summaries.behavior())
        values[FeatureCatalog.inlinePinyin.key] = true
        values[ConfigManager.KEY_PREDICTION_MODE] = "DISABLE_NEXT"
        assertEquals("已配置 2 项", summaries.behavior())
        values[ConfigManager.KEY_PREDICTION_MODE] = "KEEP"
        assertEquals("已开 1 项", summaries.behavior())
    }

    @Test fun layoutsAndSidebarsCountAsOneRow() {
        val profile = KeyboardPositions.QWERTY
        values[profile.prefKey] = profile.defaultOrder.reversed().joinToString(",")
        assertEquals("已配置 1 项", summaries.layout())
        values[Sidebar.NUMBER.countKey] = 5
        assertEquals("已配置 1 项", summaries.layout())
        values[profile.prefKey] = "invalid"
        assertEquals("已配置 1 项", summaries.layout())
        values.clear()
        assertEquals("未开启", summaries.layout())
    }
}
