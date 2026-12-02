package io.mo.xatype.ui

import android.content.Context
import android.graphics.drawable.GradientDrawable

internal object MiuiXStyle {
    private fun preferences(context: Context) =
        context.getSharedPreferences("settings_appearance", Context.MODE_PRIVATE)

    fun enabled(context: Context) = preferences(context).getBoolean("miui_x", false)

    fun setEnabled(context: Context, enabled: Boolean) {
        preferences(context).edit().putBoolean("miui_x", enabled).apply()
    }

    fun surface(context: Context) = GradientDrawable().apply {
        setColor(SettingsTheme(context).surface)
        cornerRadius = 16f * context.resources.displayMetrics.density
    }
}
