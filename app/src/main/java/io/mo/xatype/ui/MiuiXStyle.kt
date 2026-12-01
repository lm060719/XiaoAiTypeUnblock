package io.mo.xatype.ui

import android.content.Context
import android.graphics.drawable.GradientDrawable
import androidx.appcompat.widget.Toolbar
import io.mo.xatype.R
import kotlin.math.roundToInt

internal object MiuiXStyle {
    private fun preferences(context: Context) =
        context.getSharedPreferences("settings_appearance", Context.MODE_PRIVATE)

    fun enabled(context: Context) = preferences(context).getBoolean("miui_x", false)

    fun setEnabled(context: Context, enabled: Boolean) {
        preferences(context).edit().putBoolean("miui_x", enabled).apply()
    }

    fun surface(context: Context) = GradientDrawable().apply {
        setColor(context.getColor(R.color.surface_light))
        cornerRadius = 24f * context.resources.displayMetrics.density
    }

    fun styleToolbar(toolbar: Toolbar) {
        val context = toolbar.context
        toolbar.setBackgroundColor(context.getColor(R.color.miui_canvas))
        toolbar.setTitleTextAppearance(context, R.style.MiuiXToolbarTitle)
        val height = if (context.resources.configuration.screenHeightDp < 480) 56 else 76
        toolbar.layoutParams.height = (height * context.resources.displayMetrics.density).roundToInt()
    }
}
