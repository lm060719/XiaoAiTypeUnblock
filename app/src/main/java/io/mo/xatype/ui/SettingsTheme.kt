package io.mo.xatype.ui

import android.content.Context
import android.content.res.Configuration
import android.os.Build
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import top.yukonga.miuix.kmp.theme.platformDynamicColors
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.darkColorScheme
import top.yukonga.miuix.kmp.theme.lightColorScheme
import io.mo.xatype.R

internal enum class ThemeOption(val label: String, val default: Boolean) {
    MONET("启用 Monet 颜色", false), BLUR("模糊", true), FLOAT("悬浮底栏", true),
    GLASS("液态玻璃", true), BADGES("导航栏角标", true),
    PREDICT("预测性返回手势", false), SWIPE("横移返回手势", true)
}

internal class SettingsTheme(val context: Context) {
    val prefs = context.getSharedPreferences("manager_theme", Context.MODE_PRIVATE)
    val active = MiuiXStyle.enabled(context)
    val nightMode get() = if (active) prefs.getInt("mode", AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM)
        else AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
    operator fun get(option: ThemeOption) = active && prefs.getBoolean(option.name, option.default)
    private val dark get() = context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
    val monet get() = Build.VERSION.SDK_INT >= 31 && this[ThemeOption.MONET]
    val canvas get() = context.getColor(if (!monet) R.color.miui_canvas else if (dark)
        android.R.color.system_neutral1_900 else android.R.color.system_neutral1_50)
    val surface get() = context.getColor(if (!monet) R.color.miui_surface else if (dark)
        android.R.color.system_neutral2_800 else android.R.color.system_neutral1_10)
    val accent: Int get() {
        val custom = prefs.getInt("accent", 0)
        if (custom in 1 until accentNames.size) {
            return android.graphics.Color.parseColor((if (dark) darkColors else lightColors)[custom - 1])
        }
        if (monet)
            return context.getColor(if (dark) android.R.color.system_accent1_200 else android.R.color.system_accent1_600)
        return context.getColor(R.color.miui_accent)
    }
    companion object {
        val accentNames = listOf("默认", "蓝色", "绿色", "紫色", "橙色")
        private val lightColors = listOf("#275FA6", "#246B48", "#6947A2", "#914800")
        private val darkColors = listOf("#ACCEFF", "#9BD8B0", "#D3BAFF", "#FFBD86")
    }
}

@Composable
internal fun ManagerTheme(content: @Composable () -> Unit) {
    val settings = SettingsTheme(LocalContext.current)
    val primary = Color(settings.accent)
    val colors = if (settings.monet) platformDynamicColors(isSystemInDarkTheme()).copy(primary = primary, primaryVariant = primary)
        else if (isSystemInDarkTheme()) darkColorScheme(primary = primary, primaryVariant = primary)
        else lightColorScheme(primary = primary, primaryVariant = primary)
    MiuixTheme(colors = colors, content = content)
}
