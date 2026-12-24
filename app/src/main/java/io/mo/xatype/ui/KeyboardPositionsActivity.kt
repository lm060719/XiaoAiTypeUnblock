package io.mo.xatype.ui

import android.content.Intent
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
import androidx.core.widget.doAfterTextChanged
import io.mo.xatype.keyboard.CustomKey
import io.mo.xatype.R
import io.mo.xatype.config.ConfigManager
import io.mo.xatype.keyboard.KeyboardPositions
import io.mo.xatype.keyboard.PositionKey
import io.mo.xatype.keyboard.Sidebar
import java.util.Collections

class KeyboardPositionsActivity : SettingsActivity() {
    private val prefs by lazy { ConfigManager.getLocalPrefs(this) }
    private lateinit var kit: SettingsKit
    private lateinit var instructions: TextView
    private lateinit var nineNote: TextView
    private lateinit var sidebarGroup: LinearLayout
    private lateinit var sidebarValue: TextView
    private lateinit var keyboard: LinearLayout
    private lateinit var slotActions: LinearLayout
    private val custom = mutableMapOf<Int, CustomKey>()
    private val hidden = mutableSetOf<Int>()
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
        val requested = savedInstanceState?.getString(STATE_PROFILE) ?: intent.getStringExtra(STATE_PROFILE)
        profile = KeyboardPositions.entries.firstOrNull { it.name == requested }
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
        slotActions = kit.card()
        body.addView(slotActions, spaced(R.dimen.space_sm))
        nineNote = kit.resourceLabel(getString(R.string.key_positions_nine_note),
            R.dimen.settings_description_size, R.color.text_secondary)
        body.addView(nineNote, spaced(R.dimen.space_sm))
        sidebarGroup = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        body.addView(sidebarGroup, spaced(R.dimen.space_sm))
        reset = kit.navRow(getString(R.string.key_positions_reset), R.drawable.ic_shape_restore) {
            selectedSlot = -1
            order = profile.defaultOrder.toMutableList()
            hidden.clear()
            custom.clear()
            savePositions()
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
        profile.sidebar?.let(::buildSidebar)
        sidebarGroup.visibility = if (profile.sidebar != null) View.VISIBLE else View.GONE
        val raw = prefs.getString(profile.prefKey, null)
        hidden.clear()
        val saved = profile.saved(raw)
        hidden.addAll(saved.hidden)
        custom.clear()
        custom.putAll(saved.custom)
        order = saved.order.toMutableList()
        if (selectedSlot !in order.indices) selectedSlot = -1
        keyboard.removeAllViews()
        buttons.clear()
        sidebarColumn = null
        val main = if (profile.sidebar != null) {
            val strip = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = kit.rounded(R.color.background_light, R.dimen.radius_sm)
                setOnClickListener { editSidebar() }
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
            val hasSidebar = profile.sidebar != null && source.first() == null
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

    private fun buildSidebar(sidebar: Sidebar) {
        sidebarGroup.removeAllViews()
        sidebarValue = kit.rowValue("")
        val visibleCounts = Sidebar.VISIBLE_COUNT_RANGE.toList()
        val visibleLabels = visibleCounts.map { count ->
            if (count == Sidebar.DEFAULT_VISIBLE_COUNT) "${count} 个（默认）" else "${count} 个"
        }
        kit.group(sidebarGroup, null, listOf(
            kit.navRow(
                getString(R.string.key_positions_t9_sidebar_title),
                R.drawable.ic_text_fields,
                value = sidebarValue
            ) { editSidebar() },
            kit.choiceRow(
                getString(R.string.key_positions_t9_sidebar_count_title),
                R.drawable.ic_open_in_full,
                null,
                visibleLabels,
                {
                    val saved = prefs.getInt(sidebar.countKey, Sidebar.DEFAULT_VISIBLE_COUNT)
                    visibleCounts.indexOf(saved).coerceAtLeast(0)
                }
            ) { index ->
                val chosen = visibleCounts[index]
                prefs.edit {
                    if (chosen == Sidebar.DEFAULT_VISIBLE_COUNT) remove(sidebar.countKey)
                    else putInt(sidebar.countKey, chosen)
                }
                updateSidebarPreview()
                SettingsKit.confirmHaptic(sidebarGroup)
            }
        ))
    }

    private fun editSidebar() {
        val sidebar = profile.sidebar ?: return
        val current = prefs.getString(sidebar.symbolsKey, null) ?: if (sidebar == Sidebar.T9) sidebar.defaults else ""
        val input = kit.editorInput().apply {
            setText(current)
            setSelection(current.length)
            hint = sidebar.defaults
            isSingleLine = true
        }
        val dialog = EditorDialog(
            kit = kit,
            title = getString(R.string.key_positions_t9_sidebar_title),
            content = input,
            message = getString(R.string.key_positions_t9_sidebar_dialog_message),
            cancel = getString(R.string.key_positions_back)
        ) {
            val normalized = sidebar.normalize(input.text?.toString())
            prefs.edit {
                if (normalized == null) remove(sidebar.symbolsKey)
                else putString(sidebar.symbolsKey, normalized)
            }
            updateSidebarPreview()
            SettingsKit.confirmHaptic(sidebarGroup)
        }
        if (prefs.contains(sidebar.symbolsKey)) {
            dialog.removeAction(getString(R.string.key_positions_t9_sidebar_reset)) {
                prefs.edit { remove(sidebar.symbolsKey) }
                updateSidebarPreview()
                SettingsKit.confirmHaptic(sidebarGroup)
            }
        }
        dialog.show()
    }

    private fun updateSidebarPreview() {
        val sidebar = profile.sidebar ?: return
        val previewText = prefs.getString(sidebar.symbolsKey, null) ?: sidebar.defaults
        sidebarValue.text = if (previewText.length > 8) previewText.take(8) + "…" else previewText
        val column = sidebarColumn ?: return
        val count = prefs.getInt(sidebar.countKey, Sidebar.DEFAULT_VISIBLE_COUNT)
        column.removeAllViews()
        for (key in sidebar.preview(previewText, count)) {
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
            savePositions()
            SettingsKit.confirmHaptic(view)
        }
        updateKeys()
    }

    private fun savePositions() {
        prefs.edit { putString(profile.prefKey, profile.encode(order, hidden, custom)) }
    }

    private fun setSlot(id: Int, replacement: CustomKey?, restore: Boolean = false) {
        if (restore) hidden.remove(id) else hidden.add(id)
        if (replacement == null) custom.remove(id) else custom[id] = replacement
        selectedSlot = -1
        savePositions()
        SettingsKit.confirmHaptic(keyboard)
        updateKeys()
    }

    private fun editTextKey(id: Int) {
        val input = kit.editorInput().apply {
            isSingleLine = true
            hint = "字符、表情或短语"
            filters = arrayOf(android.text.InputFilter.LengthFilter(CustomKey.MAX_LENGTH))
            setText((custom[id] as? CustomKey.Text)?.value.orEmpty())
            setSelection(length())
        }
        val dialog = EditorDialog(kit, "自定义文本键", content = input, cancel = "取消") {
            setSlot(id, CustomKey.Text(input.text.toString()))
        }
        fun validate() {
            val text = input.text.toString()
            dialog.positive.isEnabled = text.isNotBlank() && text.none(Char::isISOControl)
            dialog.positive.alpha = if (dialog.positive.isEnabled) 1f else DISABLED_ALPHA
        }
        input.doAfterTextChanged { validate() }
        validate()
        dialog.show()
    }

    private fun displayedKey(id: Int) = custom[id]?.let { profile.preview(id, it) } ?: profile.keys.getValue(id)

    private fun updateSlotActions() {
        slotActions.removeAllViews()
        slotActions.visibility = View.GONE
        if (!profile.canHideKeys) return
        val id = order.getOrNull(selectedSlot) ?: return
        val label = profile.keys.getValue(id).spokenLabel
        if (id in hidden) {
            val current = custom[id]
            val title = if (current is CustomKey.Text) "编辑文本键" else "添加自定义文本键"
            slotActions.addView(kit.navRow(title, R.drawable.ic_text_fields) { editTextKey(id) })
            val functions = profile.functions
            slotActions.addView(kit.choiceRow("功能键", R.drawable.ic_nav_keyboard, null,
                functions.map { it.spokenLabel }, { functions.indexOfFirst { it.id == (current as? CustomKey.Function)?.id } },
                emptyLabel = "选择功能") { index ->
                setSlot(id, CustomKey.Function(functions[index].id))
            })
            slotActions.addView(kit.navRow("恢复「$label」", R.drawable.ic_shape_restore) {
                setSlot(id, null, restore = true)
            })
        }
        if (id !in hidden || id in custom) {
            val title = if (id in custom) "删除自定义键并留空" else "删除「$label」并留空"
            slotActions.addView(kit.navRow(title, R.drawable.ic_scheme_delete) { setSlot(id, null) })
        }
        slotActions.visibility = View.VISIBLE
    }

    private fun updateKeys() {
        updateSlotActions()
        buttons.forEachIndexed { index, (button, hint) ->
            val key = displayedKey(order[index])
            if (order[index] in hidden && order[index] !in custom) {
                button.text = ""
                button.contentDescription = "空位，原按键为" + key.spokenLabel
                button.isSelected = index == selectedSlot
                button.alpha = if (button.isSelected) 1f else DISABLED_ALPHA
                return@forEachIndexed
            }
            button.alpha = 1f
            button.text = key.label
            button.contentDescription = hint?.text?.let {
                getString(R.string.key_positions_key_with_hint, key.spokenLabel, it)
            } ?: key.spokenLabel
            button.isSelected = index == selectedSlot
        }
        instructions.text = order.getOrNull(selectedSlot)?.let { id ->
            getString(R.string.key_positions_selected, if (id in hidden && id !in custom) "空位" else displayedKey(id).label)
        } ?: getString(R.string.key_positions_instructions)
        reset.isEnabled = hidden.isNotEmpty() || order != profile.defaultOrder
        reset.alpha = if (reset.isEnabled) 1f else DISABLED_ALPHA
    }

    private fun slotWeight(slot: PositionKey?) = slot?.weight ?: if (profile.sidebar != null) NINE_SIDEBAR_WEIGHT else 1f

    private fun rowWeight(row: List<PositionKey?>) = row.sumOf { slotWeight(it).toDouble() }.toFloat()

    private fun spaced(gap: Int = R.dimen.space_lg) = LinearLayout.LayoutParams(-1, -2).apply {
        topMargin = kit.dimen(gap)
    }

    private companion object {
        const val STATE_SLOT = "key_positions_slot"
        const val DISABLED_ALPHA = 0.5f
        const val NINE_SIDEBAR_WEIGHT = 65f
    }
}

private const val STATE_PROFILE = "key_positions_profile"

internal fun SettingsKit.positionsRow(profile: KeyboardPositions? = null) =
    navRow(context.getString(R.string.key_positions_title), R.drawable.ic_nav_keyboard) {
        context.startActivity(Intent(context, KeyboardPositionsActivity::class.java)
            .putExtra(STATE_PROFILE, profile?.name))
    }
