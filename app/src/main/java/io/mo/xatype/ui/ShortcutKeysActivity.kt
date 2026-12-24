package io.mo.xatype.ui

import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.widget.Toolbar
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import androidx.core.widget.NestedScrollView
import io.mo.xatype.R
import io.mo.xatype.config.ConfigManager
import io.mo.xatype.keyboard.KeyboardShortcuts
import io.mo.xatype.keyboard.ShortcutKeyboard

/** The settings app's view of the swipe-shortcut mappings, stored in the shared settings file. */
internal object ShortcutMappings {
    fun load(context: Context, keyboard: ShortcutKeyboard): Map<String, String> =
        keyboard.decode(ConfigManager.getLocalPrefs(context).getString(keyboard.prefKey, null))

    fun save(context: Context, keyboard: ShortcutKeyboard, mapping: Map<String, String>) {
        ConfigManager.getLocalPrefs(context).edit().putString(keyboard.prefKey, keyboard.encode(mapping)).apply()
    }

    fun reset(context: Context, keyboard: ShortcutKeyboard) {
        ConfigManager.getLocalPrefs(context).edit().remove(keyboard.prefKey).apply()
    }

    /** Keys bound to [action] on [keyboard], e.g. "Z / BN", or "—". */
    fun keysFor(context: Context, keyboard: ShortcutKeyboard, action: String): String {
        val mapping = load(context, keyboard)
        val bound = keyboard.keys.filter { mapping[it] == action }.map { key ->
            if (keyboard == ShortcutKeyboard.NINE) KeyboardShortcuts.t9Letters.entries.first { it.value == key }.key.toString()
            else key.uppercase()
        }
        return if (bound.isEmpty()) "—" else bound.joinToString(" / ")
    }
}

/** Assign any letter key of each keyboard to a downward-swipe action. */
class ShortcutKeysActivity : SettingsActivity() {
    private lateinit var kit: SettingsKit
    private lateinit var body: LinearLayout
    private var changed = false
    private var selected = ShortcutKeyboard.QWERTY

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        kit = SettingsKit(this)
        if (savedInstanceState?.getBoolean("edited") == true) markChanged()
        val style = ShapeUiStyle(this)
        selected = savedInstanceState?.getString(STATE_KEYBOARD)
            ?.let { name -> ShortcutKeyboard.entries.firstOrNull { it.name == name } } ?: ShortcutKeyboard.QWERTY
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(kit.color(R.color.background_light))
        }
        val toolbar = Toolbar(this).apply {
            title = "下滑快捷操作"
            setTitleTextColor(style.primary)
            setNavigationIcon(androidx.appcompat.R.drawable.abc_ic_ab_back_material)
            navigationIcon?.setTint(style.primary)
            setNavigationContentDescription("返回")
            setNavigationOnClickListener { finish() }
        }
        root.addView(toolbar, LinearLayout.LayoutParams(-1, style.dp(ShapeUiStyle.BUTTON)))
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val side = kit.dimen(R.dimen.space_lg)
            setPadding(side, kit.dimen(R.dimen.space_sm), side, kit.dimen(R.dimen.space_xl))
        }
        val prefs = ConfigManager.getLocalPrefs(this)
        val options = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val master = FeatureCatalog.keyboardShortcuts
        val toggle = kit.switchRow("启用下滑快捷操作", prefs.getBoolean(master.key, false),
            detail = master.detail) { checked ->
            prefs.edit().putBoolean(master.key, checked).apply()
            options.visibility = if (checked) View.VISIBLE else View.GONE
            markChanged()
        }
        kit.group(content, null, listOf(toggle.view))
        content.addView(options)
        options.visibility = if (toggle.switch.isChecked) View.VISIBLE else View.GONE
        body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        options.addView(body)
        val labels = FeatureCatalog.shortcutLabels
        val controls = kit.shortcutLabelControls(::markChanged)
        val showLabels = kit.switchRow(labels.title, prefs.getBoolean(labels.key, false)) { checked ->
            prefs.edit().putBoolean(labels.key, checked).apply()
            controls.visibility = if (checked) View.VISIBLE else View.GONE
            markChanged()
        }
        controls.visibility = if (showLabels.switch.isChecked) View.VISIBLE else View.GONE
        kit.group(options, "操作文字", listOf(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(showLabels.view)
            addView(controls)
        }))
        root.addView(NestedScrollView(this).apply { addView(content) }, LinearLayout.LayoutParams(-1, 0, 1f))
        val footer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val side = kit.dimen(R.dimen.space_lg)
            setPadding(side, kit.dimen(R.dimen.space_sm), side, kit.dimen(R.dimen.space_sm))
        }
        footer.addView(Button(this).apply {
            text = "重启输入法并应用"
            textSize = 14f
            isAllCaps = false
            setTextColor(kit.color(R.color.on_primary))
            kit.primaryButton(this)
            stateListAnimator = null
            setOnClickListener { button ->
                button.isEnabled = false
                ImeRestarter.restart(this@ShortcutKeysActivity) {
                    if (it) {
                        changed = false
                        setResult(RESULT_CANCELED)
                    }
                    if (!isDestroyed) button.isEnabled = true
                }
            }
            minHeight = kit.dimen(R.dimen.settings_touch_height)
        }, LinearLayout.LayoutParams(-1, -2))
        root.addView(footer)
        setContentView(root)
        SettingsWindow.applyPage(window, root, toolbar, footer, onBack = ::finish)
        render()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean("edited", changed)
        outState.putString(STATE_KEYBOARD, selected.name)
        super.onSaveInstanceState(outState)
    }

    private fun markChanged() {
        changed = true
        setResult(RESULT_OK)
    }

    private fun render() {
        body.removeAllViews()
        val keyboards = ShortcutKeyboard.entries
        kit.group(body, "快捷键配置", listOf(kit.choiceRow("键盘布局", R.drawable.ic_nav_keyboard, null,
            keyboards.map { it.title }, { selected.ordinal }) { index ->
            if (selected != keyboards[index]) {
                selected = keyboards[index]
                render()
            }
        }))

        val mapping = ShortcutMappings.load(this, selected)
        val card = kit.card().apply {
            val pad = kit.dimen(R.dimen.space_sm)
            setPadding(pad, pad, pad, pad)
        }
        // Shorter rows are centred so every key keeps the width it has on the real keyboard.
        val widest = selected.rows.maxOf { keys -> keys.sumOf { keyWeight(it).toDouble() } }.toFloat()
        selected.rows.forEachIndexed { index, keys ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
                weightSum = widest
            }
            // Nine-key's top row starts with the 1 (separator) key, which takes no shortcut.
            if (selected == ShortcutKeyboard.NINE && index == 0) {
                row.addView(placeholderKey("1"), LinearLayout.LayoutParams(0, kit.dp(56), 1f))
            }
            keys.forEach { key -> row.addView(keyView(key, mapping[key]), LinearLayout.LayoutParams(0, kit.dp(56), keyWeight(key))) }
            card.addView(row, LinearLayout.LayoutParams(-1, -2))
        }
        body.addView(card, LinearLayout.LayoutParams(-1, -2).apply { topMargin = kit.dimen(R.dimen.space_md) })

        kit.group(body, null, listOf(
            kit.navRow("恢复默认快捷键", R.drawable.ic_shape_restore) {
                ShortcutMappings.reset(this, selected)
                markChanged()
                render()
            }
        )).apply {
            (layoutParams as LinearLayout.LayoutParams).topMargin = kit.dimen(R.dimen.space_lg)
        }
    }

    /** Wider keys for grouped letters, so 18/14-key rows keep their shape. */
    private fun keyWeight(key: String) = if (selected == ShortcutKeyboard.NINE) 1f else 1f + (key.length - 1) * 0.35f

    private fun keyView(key: String, action: String?): View {
        val bound = action != null
        val cell = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            background = rounded(kit.color(if (bound) R.color.primary_container else R.color.background_light),
                if (bound) kit.color(R.color.primary) else kit.color(R.color.card_stroke))
            isClickable = true
            isFocusable = true
            foreground = kit.selectableBackground()
            contentDescription = "${selected.keyLabel(key)} 键，" + (action?.let { "下滑${KeyboardShortcuts.label(it)}" } ?: "未设置")
            ViewCompat.replaceAccessibilityAction(this, AccessibilityNodeInfoCompat.AccessibilityActionCompat.ACTION_CLICK,
                "编辑下滑操作") { view, _ -> view.performClick() }
        }
        val label = if (selected == ShortcutKeyboard.NINE) selected.keyLabel(key).replace(' ', '\n') else key.uppercase()
        cell.addView(kit.label(label, if (selected == ShortcutKeyboard.NINE) 12f else 15f, R.color.text_primary, bold = true).apply {
            gravity = Gravity.CENTER
            maxLines = 2
        })
        action?.let {
            cell.addView(kit.label(KeyboardShortcuts.label(it), 10f, R.color.primary, bold = true).apply {
                gravity = Gravity.CENTER
                maxLines = if (it == KeyboardShortcuts.CLIPBOARD || it == KeyboardShortcuts.PHRASES) 2 else 1
                ellipsize = android.text.TextUtils.TruncateAt.END
            })
        }
        return FrameLayout(this).apply {
            cell.setOnClickListener { choose(key, this) }
            val gap = kit.dp(2)
            setPadding(gap, gap, gap, gap)
            addView(cell, FrameLayout.LayoutParams(-1, -1))
        }
    }

    private fun placeholderKey(label: String): View = LinearLayout(this).apply {
        val gap = kit.dp(2)
        setPadding(gap, gap, gap, gap)
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        addView(kit.label(label, 12f, R.color.text_secondary).apply {
            gravity = Gravity.CENTER
            background = rounded(kit.color(R.color.background_light), null)
            alpha = 0.6f
        }, LinearLayout.LayoutParams(-1, -1))
    }

    private fun choose(key: String, anchor: FrameLayout) {
        val mapping = ShortcutMappings.load(this, selected)
        val options = listOf("不设置") + KeyboardShortcuts.actionOrder + "自定义组合键…"
        val current = mapping[key]?.let { options.indexOf(it).takeIf { index -> index >= 0 } ?: options.lastIndex } ?: 0
        anchor.showChoicePopup(options, current) selection@{ index ->
            if (index == options.lastIndex) {
                val keyboard = selected
                ShortcutChordEditor.show(this, mapping[key]) { action ->
                    val updated = ShortcutMappings.load(this, keyboard).toMutableMap()
                    updated[key] = action
                    ShortcutMappings.save(this, keyboard, updated)
                    markChanged()
                    render()
                }
                return@selection
            }
            val updated = mapping.toMutableMap()
            if (index == 0) updated.remove(key) else updated[key] = options[index]
            ShortcutMappings.save(this, selected, updated)
            markChanged()
            render()
        }
    }

    private fun rounded(fill: Int, stroke: Int?) = GradientDrawable().apply {
        cornerRadius = resources.getDimension(R.dimen.radius_sm)
        setColor(fill)
        stroke?.let { setStroke(kit.dp(1), it) }
    }

    private companion object {
        const val STATE_KEYBOARD = "shortcut_keyboard"
    }
}
