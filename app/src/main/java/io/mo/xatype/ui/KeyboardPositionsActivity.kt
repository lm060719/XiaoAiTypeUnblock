package io.mo.xatype.ui

import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.widget.Toolbar
import androidx.core.content.edit
import androidx.core.widget.NestedScrollView
import io.mo.xatype.R
import io.mo.xatype.config.ConfigManager
import io.mo.xatype.keyboard.KeyboardPositions
import io.mo.xatype.keyboard.PositionKey
import io.mo.xatype.keyboard.T9SidebarSymbols
import java.util.Collections

class KeyboardPositionsActivity : SettingsActivity() {
    private val prefs by lazy { ConfigManager.getLocalPrefs(this) }
    private lateinit var kit: SettingsKit
    private lateinit var instructions: TextView
    private lateinit var nineNote: TextView
    private lateinit var t9SidebarGroup: View
    private lateinit var t9SidebarValue: TextView
    private lateinit var keyboard: LinearLayout
    private lateinit var reset: View
    private var profile = KeyboardPositions.QWERTY
    private var selectedSlot = -1
    private var order = mutableListOf<Int>()
    private data class PreviewKey(val button: Button, val hint: TextView?)
    private val buttons = mutableListOf<PreviewKey>()
    private var sidebarColumn: LinearLayout? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        kit = SettingsKit(this)
        profile = KeyboardPositions.entries.firstOrNull { it.name == savedInstanceState?.getString(STATE_PROFILE) }
            ?: KeyboardPositions.QWERTY
        selectedSlot = savedInstanceState?.getInt(STATE_SLOT, -1) ?: -1

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(kit.color(R.color.background_light))
        }
        val toolbar = Toolbar(this).apply {
            setTitle(R.string.key_positions_title)
            val color = kit.color(R.color.text_primary)
            setTitleTextColor(color)
            setNavigationIcon(R.drawable.ic_arrow_back)
            navigationIcon?.setTint(color)
            setNavigationContentDescription(R.string.key_positions_back)
            setNavigationOnClickListener { finish() }
        }
        root.addView(toolbar, LinearLayout.LayoutParams(-1, kit.dp(ShapeUiStyle.BUTTON)))

        val side = kit.dimen(R.dimen.space_lg)
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(side, kit.dimen(R.dimen.space_sm), side, kit.dimen(R.dimen.space_xl))
        }
        root.addView(NestedScrollView(this).apply { addView(body) }, LinearLayout.LayoutParams(-1, 0, 1f))

        val profiles = KeyboardPositions.entries
        kit.group(body, null, listOf(kit.choiceRow(getString(R.string.key_positions_layout),
            R.drawable.ic_nav_keyboard, null, profiles.map { it.title }, { profile.ordinal }) { index ->
            if (profile != profiles[index]) {
                profile = profiles[index]
                selectedSlot = -1
                showLayout()
            }
        }))
        instructions = kit.resourceLabel("", R.dimen.settings_title_size, R.color.text_secondary).apply {
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        body.addView(instructions, spaced())
        keyboard = kit.card().apply {
            val padding = kit.dimen(R.dimen.space_xs)
            setPadding(padding, padding, padding, padding)
        }
        body.addView(keyboard, spaced(R.dimen.space_sm))
        nineNote = kit.resourceLabel(getString(R.string.key_positions_nine_note),
            R.dimen.settings_description_size, R.color.text_secondary)
        body.addView(nineNote, spaced(R.dimen.space_sm))
        t9SidebarValue = kit.rowValue("")
        val visibleCounts = T9SidebarSymbols.VISIBLE_COUNT_RANGE.toList()
        val visibleLabels = visibleCounts.map { count ->
            if (count == T9SidebarSymbols.DEFAULT_VISIBLE_COUNT) "${count} 个（默认）" else "${count} 个"
        }
        t9SidebarGroup = kit.group(body, null, listOf(
            kit.navRow(
                getString(R.string.key_positions_t9_sidebar_title),
                R.drawable.ic_text_fields,
                value = t9SidebarValue,
                summary = getString(R.string.key_positions_t9_sidebar_summary)
            ) { editT9Sidebar() },
            kit.choiceRow(
                getString(R.string.key_positions_t9_sidebar_count_title),
                R.drawable.ic_open_in_full,
                getString(R.string.key_positions_t9_sidebar_count_summary),
                visibleLabels,
                {
                    val saved = prefs.getInt(ConfigManager.KEY_T9_SIDEBAR_VISIBLE_COUNT, T9SidebarSymbols.DEFAULT_VISIBLE_COUNT)
                    visibleCounts.indexOf(saved).coerceAtLeast(0)
                }
            ) { index ->
                val chosen = visibleCounts[index]
                prefs.edit {
                    if (chosen == T9SidebarSymbols.DEFAULT_VISIBLE_COUNT) remove(ConfigManager.KEY_T9_SIDEBAR_VISIBLE_COUNT)
                    else putInt(ConfigManager.KEY_T9_SIDEBAR_VISIBLE_COUNT, chosen)
                }
                updateSidebarPreview()
                SettingsKit.confirmHaptic(t9SidebarGroup)
            }
        )).apply {
            layoutParams = spaced(R.dimen.space_sm)
        }
        reset = kit.navRow(getString(R.string.key_positions_reset), R.drawable.ic_shape_restore) {
            selectedSlot = -1
            order = profile.defaultOrder.toMutableList()
            prefs.edit { remove(profile.prefKey) }
            SettingsKit.confirmHaptic(reset)
            updateKeys()
        }
        kit.group(body, null, listOf(reset)).layoutParams = spaced()

        val footer = LinearLayout(this).apply {
            setPadding(side, kit.dimen(R.dimen.space_sm), side, kit.dimen(R.dimen.space_sm))
        }
        footer.addView(Button(this).apply {
            setText(R.string.key_positions_apply)
            isAllCaps = false
            setTextColor(kit.color(R.color.on_primary))
            kit.primaryButton(this)
            stateListAnimator = null
            minHeight = kit.dimen(R.dimen.settings_touch_height)
            setOnClickListener { button ->
                button.isEnabled = false
                ImeRestarter.restart(this@KeyboardPositionsActivity) {
                    if (!isDestroyed) button.isEnabled = true
                }
            }
        }, LinearLayout.LayoutParams(-1, -2))
        root.addView(footer)
        setContentView(root)
        SettingsWindow.applyPage(window, root, toolbar, footer, onBack = ::finish)
        showLayout()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString(STATE_PROFILE, profile.name)
        outState.putInt(STATE_SLOT, selectedSlot)
        super.onSaveInstanceState(outState)
    }

    private fun showLayout() {
        val isNine = profile == KeyboardPositions.NINE
        nineNote.visibility = if (isNine) View.VISIBLE else View.GONE
        t9SidebarGroup.visibility = if (isNine) View.VISIBLE else View.GONE
        order = profile.decode(prefs.getString(profile.prefKey, null)).toMutableList()
        if (selectedSlot !in order.indices) selectedSlot = -1
        keyboard.removeAllViews()
        buttons.clear()
        sidebarColumn = null
        val main = if (isNine) {
            val strip = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = kit.rounded(R.color.background_light, R.dimen.radius_sm)
                setOnClickListener { editT9Sidebar() }
            }
            sidebarColumn = strip
            val keys = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            val gap = kit.dimen(R.dimen.space_xs) / 2
            keyboard.addView(LinearLayout(this).apply {
                addView(strip, LinearLayout.LayoutParams(0, -1, NINE_SIDEBAR_WEIGHT).apply {
                    setMargins(gap, gap, gap, gap)
                })
                addView(keys, LinearLayout.LayoutParams(0, -2, rowWeight(profile.rows.first()) - NINE_SIDEBAR_WEIGHT))
            }, LinearLayout.LayoutParams(-1, -2))
            keys
        } else keyboard
        val across = profile.rows.maxOf { rowWeight(it) }
        for (source in profile.rows) {
            val hasSidebar = isNine && source.first() == null
            val row = if (hasSidebar) source.drop(1) else source
            val line = LinearLayout(this).apply {
                gravity = Gravity.CENTER
                weightSum = if (profile == KeyboardPositions.QWERTY) across else rowWeight(row)
            }
            for (slot in row) {
                val button = if (slot == null) {
                    kit.rowValue("1").apply {
                        gravity = Gravity.CENTER
                        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                    }
                } else createPreviewKey(slot)
                val gap = kit.dimen(R.dimen.space_xs) / 2
                line.addView(button, LinearLayout.LayoutParams(0, -2, slotWeight(slot)).apply {
                    setMargins(gap, gap, gap, gap)
                })
            }
            (if (hasSidebar) main else keyboard).addView(line, LinearLayout.LayoutParams(-1, -2))
        }
        updateSidebarPreview()
        updateKeys()
    }

    private fun editT9Sidebar() {
        val current = T9SidebarSymbols.parse(prefs.getString(ConfigManager.KEY_T9_SIDEBAR_SYMBOLS, null))
            .joinToString("")
        val input = kit.editorInput().apply {
            setText(current)
            setSelection(current.length)
            hint = getString(R.string.key_positions_t9_sidebar_hint)
            isSingleLine = true
        }
        val dialog = EditorDialog(
            kit = kit,
            title = getString(R.string.key_positions_t9_sidebar_title),
            content = input,
            message = getString(R.string.key_positions_t9_sidebar_dialog_message),
            cancel = getString(R.string.key_positions_back)
        ) {
            val normalized = T9SidebarSymbols.normalize(input.text?.toString())
            prefs.edit {
                if (normalized == null) remove(ConfigManager.KEY_T9_SIDEBAR_SYMBOLS)
                else putString(ConfigManager.KEY_T9_SIDEBAR_SYMBOLS, normalized)
            }
            updateSidebarPreview()
            SettingsKit.confirmHaptic(t9SidebarGroup)
        }
        if (prefs.contains(ConfigManager.KEY_T9_SIDEBAR_SYMBOLS)) {
            dialog.removeAction(getString(R.string.key_positions_t9_sidebar_reset)) {
                prefs.edit { remove(ConfigManager.KEY_T9_SIDEBAR_SYMBOLS) }
                updateSidebarPreview()
                SettingsKit.confirmHaptic(t9SidebarGroup)
            }
        }
        dialog.show()
    }

    private fun updateSidebarPreview() {
        val symbols = T9SidebarSymbols.parse(prefs.getString(ConfigManager.KEY_T9_SIDEBAR_SYMBOLS, null))
        val previewText = symbols.joinToString("")
        t9SidebarValue.text = if (previewText.length > 8) previewText.take(8) + "…" else previewText
        val column = sidebarColumn ?: return
        val count = prefs.getInt(ConfigManager.KEY_T9_SIDEBAR_VISIBLE_COUNT, T9SidebarSymbols.DEFAULT_VISIBLE_COUNT)
        column.removeAllViews()
        for (key in T9SidebarSymbols.preview(previewText, count)) {
            column.addView(kit.rowValue(key.label).apply {
                gravity = Gravity.CENTER
                includeFontPadding = false
            }, LinearLayout.LayoutParams(-1, 0, 1f))
        }
    }

    private fun createPreviewKey(slot: PositionKey): View {
        val index = buttons.size
        val hint = slot.hint?.let {
            kit.resourceLabel(it, R.dimen.settings_description_size, R.color.text_secondary).apply {
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }
        }
        val button = Button(this).apply {
            isAllCaps = false
            minWidth = 0
            minimumWidth = 0
            minHeight = kit.dimen(if (hint == null) R.dimen.settings_touch_height else R.dimen.key_positions_hinted_height)
            val hintSpace = hint?.let { resources.getDimensionPixelSize(R.dimen.settings_description_size) } ?: 0
            setPadding(0, hintSpace, 0, 0)
            stateListAnimator = null
            setBackgroundResource(R.drawable.bg_position_key)
            backgroundTintList = null
            setTextColor(kit.color(R.color.text_primary))
            setTextSize(TypedValue.COMPLEX_UNIT_PX, resources.getDimension(R.dimen.settings_title_size))
            setOnClickListener { select(index, it) }
        }
        buttons += PreviewKey(button, hint)
        if (hint == null) return button
        return FrameLayout(this).apply {
            addView(button, FrameLayout.LayoutParams(-1, -2))
            addView(hint, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.END).apply {
                topMargin = kit.dimen(R.dimen.space_xs)
                marginEnd = kit.dimen(R.dimen.space_sm)
            })
        }
    }

    private fun select(slot: Int, view: View) {
        val first = selectedSlot
        selectedSlot = if (first < 0) slot else -1
        if (first >= 0 && first != slot) {
            Collections.swap(order, first, slot)
            prefs.edit {
                if (order == profile.defaultOrder) remove(profile.prefKey)
                else putString(profile.prefKey, order.joinToString(","))
            }
            SettingsKit.confirmHaptic(view)
        }
        updateKeys()
    }

    private fun updateKeys() {
        buttons.forEachIndexed { index, (button, hint) ->
            val key = profile.keys.getValue(order[index])
            button.text = key.label
            button.contentDescription = hint?.text?.let {
                getString(R.string.key_positions_key_with_hint, key.spokenLabel, it)
            } ?: key.spokenLabel
            button.isSelected = index == selectedSlot
        }
        instructions.text = order.getOrNull(selectedSlot)?.let { id ->
            getString(R.string.key_positions_selected, profile.keys.getValue(id).spokenLabel)
        } ?: getString(R.string.key_positions_instructions)
        reset.isEnabled = order != profile.defaultOrder
        reset.alpha = if (reset.isEnabled) 1f else DISABLED_ALPHA
    }

    private fun slotWeight(slot: PositionKey?) = slot?.weight ?: if (profile == KeyboardPositions.NINE) NINE_SIDEBAR_WEIGHT else 1f

    private fun rowWeight(row: List<PositionKey?>) = row.sumOf { slotWeight(it).toDouble() }.toFloat()

    private fun spaced(gap: Int = R.dimen.space_lg) = LinearLayout.LayoutParams(-1, -2).apply {
        topMargin = kit.dimen(gap)
    }

    private companion object {
        const val STATE_PROFILE = "key_positions_profile"
        const val STATE_SLOT = "key_positions_slot"
        const val DISABLED_ALPHA = 0.5f
        const val NINE_SIDEBAR_WEIGHT = 65f
    }
}
