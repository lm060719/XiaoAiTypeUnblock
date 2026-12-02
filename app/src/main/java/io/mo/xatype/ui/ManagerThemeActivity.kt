package io.mo.xatype.ui

import android.os.Build
import android.os.Bundle
import androidx.compose.ui.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.content.res.ColorStateList
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import io.mo.xatype.R
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.SmallTopAppBar
import top.yukonga.miuix.kmp.blur.*
import top.yukonga.miuix.kmp.material.isRuntimeShaderSupported

class ManagerThemeActivity : SettingsActivity() {
    private lateinit var themeOptions: SettingsTheme
    private lateinit var kit: SettingsKit
    private lateinit var scroll: ScrollView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        themeOptions = SettingsTheme(this)
        kit = SettingsKit(this)
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(kit.dp(12), kit.dp(76), kit.dp(12), kit.dp(20))
        }
        scroll = ScrollView(this).apply { addView(body) }
        body.addView(preview(), LinearLayout.LayoutParams(kit.dp(150), kit.dp(90)).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            bottomMargin = kit.dp(20)
        })
        val modes = listOf("跟随系统" to AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM,
            "浅色" to AppCompatDelegate.MODE_NIGHT_NO, "深色" to AppCompatDelegate.MODE_NIGHT_YES)
        val row = LinearLayout(this)
        for ((label, mode) in modes) {
            row.addView(Button(this).apply {
                text = label
                isSelected = themeOptions.nightMode == mode
                setTextColor(if (isSelected) themeOptions.accent else getColor(R.color.text_secondary))
                background = GradientDrawable().apply {
                    cornerRadius = kit.dp(12).toFloat()
                    setColor(if (mode == themeOptions.nightMode) themeOptions.surface else themeOptions.canvas)
                    if (mode != themeOptions.nightMode) setStroke(kit.dp(1), getColor(R.color.card_stroke))
                }
                setOnClickListener { if (!isSelected) { themeOptions.prefs.edit().putInt("mode", mode).apply(); recreate() } }
            }, LinearLayout.LayoutParams(0, kit.dp(44), 1f).apply { setMargins(kit.dp(2), 0, kit.dp(2), 0) })
        }
        body.addView(row)
        fun section(vararg views: android.view.View) {
            kit.group(body, null, views.toList()).also {
                (it.layoutParams as LinearLayout.LayoutParams).topMargin = kit.dp(12)
            }
        }
        section(toggle(ThemeOption.MONET, "使用系统壁纸配色", Build.VERSION.SDK_INT >= 31),
            kit.navRow("强调色", R.drawable.ic_nav_palette,
                value = kit.rowValue(SettingsTheme.accentNames.getOrElse(themeOptions.prefs.getInt("accent", 0)) { "默认" })) {
                InfoSheet.choose(this, "强调色", SettingsTheme.accentNames, themeOptions.prefs.getInt("accent", 0)) { index ->
                    themeOptions.prefs.edit().putInt("accent", index).apply()
                    recreate()
                }
            })
        section(toggle(ThemeOption.BLUR, "模糊顶栏和底栏后方的内容", Build.VERSION.SDK_INT >= 33),
            toggle(ThemeOption.FLOAT, "将底栏悬浮在页面上方"),
            toggle(ThemeOption.GLASS, "在悬浮底栏使用玻璃折射效果", themeOptions[ThemeOption.FLOAT] && Build.VERSION.SDK_INT >= 33),
            toggle(ThemeOption.BADGES, "显示净化和键盘页已开启的功能数"))
        section(toggle(ThemeOption.PREDICT, "返回时随系统手势进度预览动画", Build.VERSION.SDK_INT >= 34),
            toggle(ThemeOption.SWIPE, "从屏幕边缘向内滑动返回"))
        val host = ComposeView(this)
        host.setContent {
            ManagerTheme {
                val canvas = Color(themeOptions.canvas)
                val backdrop = if (themeOptions[ThemeOption.BLUR] && isRuntimeShaderSupported()) rememberLayerBackdrop() else null
                Box(Modifier.fillMaxSize()) {
                    Box(Modifier.fillMaxSize().then(if (backdrop != null) Modifier.layerBackdrop(backdrop) else Modifier).background(canvas)) {
                        AndroidView(factory = { scroll }, modifier = Modifier.fillMaxSize())
                    }
                    SmallTopAppBar(title = "主题设置", defaultWindowInsetsPadding = false,
                        modifier = if (backdrop != null) Modifier.drawBackdrop(backdrop, { RectangleShape }, { blur(12.dp.toPx()) }) else Modifier,
                        color = if (backdrop != null) canvas.copy(alpha = 0.68f) else canvas,
                        navigationIcon = { IconButton(onClick = ::finish) {
                            Icon(painterResource(R.drawable.ic_arrow_back), "返回", tint = colorResource(R.color.text_primary))
                        } })
                }
            }
        }
        setContentView(host)
        SettingsWindow.apply(window, host)
        scroll.post { scroll.scrollTo(0, savedInstanceState?.getInt("scroll") ?: 0) }
    }

    private fun preview() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.BOTTOM
        val pad = kit.dp(8)
        setPadding(pad, pad, pad, pad)
        background = GradientDrawable().apply {
            setColor(themeOptions.canvas)
            cornerRadius = kit.dp(16).toFloat()
            setStroke(kit.dp(1), getColor(R.color.text_secondary))
        }
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        val card = View(context).apply { background = MiuiXStyle.surface(context) }
        addView(card, LinearLayout.LayoutParams(-1, 0, 1f).apply { bottomMargin = pad })
        val floating = themeOptions[ThemeOption.FLOAT]
        val tabs = LinearLayout(context).apply {
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                setColor(themeOptions.surface)
                cornerRadius = if (floating) kit.dp(12).toFloat() else 0f
            }
        }
        for ((index, icon) in listOf(R.drawable.ic_miuix_home, R.drawable.ic_miuix_shield,
                R.drawable.ic_nav_keyboard, R.drawable.ic_miuix_palette).withIndex()) {
            tabs.addView(ImageView(context).apply {
                setImageResource(icon)
                imageTintList = ColorStateList.valueOf(if (index == 0) themeOptions.accent else getColor(R.color.text_secondary))
            }, LinearLayout.LayoutParams(0, kit.dp(14), 1f))
        }
        addView(tabs, LinearLayout.LayoutParams(-1, kit.dp(25)).apply {
            if (floating) setMargins(pad, 0, pad, 0)
        })
    }

    private fun toggle(option: ThemeOption, summary: String, available: Boolean = true): android.view.View {
        val icon = when (option) {
            ThemeOption.MONET -> R.drawable.ic_miuix_palette
            ThemeOption.BLUR -> R.drawable.ic_drag_indicator
            ThemeOption.FLOAT -> R.drawable.ic_nav_keyboard_outline
            ThemeOption.GLASS -> R.drawable.ic_miuix_palette
            ThemeOption.BADGES -> R.drawable.ic_info
            ThemeOption.PREDICT -> R.drawable.ic_shape_restore
            ThemeOption.SWIPE -> R.drawable.ic_arrow_back
        }
        val toggle = kit.switchRow(option.label, available && themeOptions[option], iconRes = icon, summary = summary) {
            themeOptions.prefs.edit().putBoolean(option.name, it).apply()
            recreate()
        }
        toggle.switch.isEnabled = available
        toggle.view.isEnabled = available
        if (!available) toggle.view.alpha = 0.45f
        return toggle.view
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putInt("scroll", scroll.scrollY)
        super.onSaveInstanceState(outState)
    }
}
