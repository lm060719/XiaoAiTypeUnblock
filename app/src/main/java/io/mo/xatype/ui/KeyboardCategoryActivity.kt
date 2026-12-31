package io.mo.xatype.ui

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.widget.Toolbar
import androidx.core.view.ViewCompat
import androidx.core.widget.NestedScrollView
import io.mo.xatype.R
import io.mo.xatype.config.ConfigManager
import io.mo.xatype.keyboard.ClipboardSourcePosition
import io.mo.xatype.keyboard.KeyboardHaptics
import io.mo.xatype.keyboard.KeyboardPositions
import io.mo.xatype.keyboard.PredictionMode
import io.mo.xatype.keyboard.T9ShuangpinScheme
import kotlin.math.roundToInt

internal enum class KeyboardCategory(val title: String) {
    BEHAVIOR("输入与候选"), SHORTCUTS("快捷操作与编辑"), CLIPBOARD("剪贴板"),
    LAYOUT("键位与布局"), HEIGHT("高度与间距"), HAPTICS("按键振动"),
    T9("九键双拼"), HANDWRITING("键盘手写")
}

/** Secondary settings pages for grouped keyboard options, supporting both classic and Miuix styles. */
class KeyboardCategoryActivity : SettingsActivity() {

    private lateinit var kit: SettingsKit
    private lateinit var prefs: SharedPreferences
    private var restartNeeded = false

    private val editShortcuts = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (it.resultCode == RESULT_OK) markRestartNeeded()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        restartNeeded = savedInstanceState?.getBoolean(STATE_RESTART_NEEDED) == true
        if (restartNeeded) setResult(RESULT_OK)
        kit = SettingsKit(this)
        prefs = ConfigManager.getLocalPrefs(this)

        val name = intent.getStringExtra(EXTRA_CATEGORY)
        val category = KeyboardCategory.entries.firstOrNull { it.name == name } ?: KeyboardCategory.SHORTCUTS

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(kit.color(R.color.background_light))
        }
        val toolbar = Toolbar(this).apply {
            title = category.title
            setTitleTextColor(kit.color(R.color.text_primary))
            setBackgroundColor(kit.color(R.color.surface_light))
            setNavigationIcon(R.drawable.ic_arrow_back)
            navigationIcon?.setTint(kit.color(R.color.text_primary))
            setNavigationContentDescription("返回")
            setNavigationOnClickListener { finish() }
        }
        root.addView(toolbar, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, kit.dp(56)
        ))
        if (!kit.miuiX) {
            root.addView(View(this).apply {
                setBackgroundColor(kit.color(R.color.card_stroke))
            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, kit.dp(1)))
        }

        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val side = if (kit.miuiX) kit.dp(12) else kit.dimen(R.dimen.space_lg)
            val top = if (kit.miuiX) kit.dp(8) else kit.dimen(R.dimen.space_sm)
            setPadding(side, top, side, kit.dimen(R.dimen.space_xl))
        }
        val scroll = NestedScrollView(this).apply {
            isFillViewport = true
            addView(body, FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT
            ))
        }
        root.addView(scroll, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
        ))

        when (category) {
            KeyboardCategory.BEHAVIOR -> buildBehavior(body)
            KeyboardCategory.LAYOUT -> buildLayout(body)
            KeyboardCategory.SHORTCUTS -> buildShortcuts(body)
            KeyboardCategory.CLIPBOARD -> kit.group(body, null,
                FeatureCatalog.clipboardFeatures.map { feature ->
                    if (feature.key == ConfigManager.KEY_CLIPBOARD_SOURCE) {
                        featureControls(feature, clipboardSourcePositionRow())
                    } else featureSwitch(feature).view
                })
            KeyboardCategory.HEIGHT -> kit.group(body, null, listOf(
                featureSwitch(FeatureCatalog.keyboardHeight).view, toolbarHeightRow(), bottomSpacingRow()
            ))
            KeyboardCategory.HAPTICS -> kit.group(body, null, listOf(keyboardHapticsRow()))
            KeyboardCategory.HANDWRITING -> kit.group(body, null, listOf(
                featureSwitch(FeatureCatalog.toolbarHandwriting).view, handwritingRow()
            ))
            KeyboardCategory.T9 -> kit.group(body, null, listOf(
                featureControls(FeatureCatalog.t9Shuangpin, t9ShuangpinSchemeRow()),
                kit.positionsRow(KeyboardPositions.NINE)
            ))
        }

        setContentView(root)
        SettingsWindow.applyPage(window, root, toolbar, onBack = ::finish)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean(STATE_RESTART_NEEDED, restartNeeded)
        super.onSaveInstanceState(outState)
    }

    private fun markRestartNeeded() {
        restartNeeded = true
        setResult(RESULT_OK)
    }

    private fun buildShortcuts(root: LinearLayout) {
        kit.group(root, "触控与手势", listOf(
            featureSwitch(FeatureCatalog.disableAntiMistouch).view,
            featureSwitch(FeatureCatalog.shiftLock).view,
            kit.navRow("下滑快捷操作", R.drawable.ic_nav_keyboard) {
                editShortcuts.launch(Intent(this, ShortcutKeysActivity::class.java))
            }
        ), first = true)

        kit.group(root, "退格与编辑", listOf(
            featureSwitch(FeatureCatalog.disableBackspaceSwipeUp).view,
            featureSwitch(FeatureCatalog.backspaceSwipeClear).view,
            featureSwitch(FeatureCatalog.slideDelete).view,
            kit.choiceRow("长按删除速度", R.drawable.ic_nav_keyboard, null,
                listOf("慢", "默认", "快"), { prefs.getInt(ConfigManager.KEY_DELETE_SPEED, 1).coerceIn(0, 2) }) {
                prefs.edit().putInt(ConfigManager.KEY_DELETE_SPEED, it).apply()
            },
            featureSwitch(FeatureCatalog.textEditPanel).view
        ))
    }

    private fun buildBehavior(root: LinearLayout) {
        kit.group(root, "拼音与候选", listOf(
            featureSwitch(FeatureCatalog.inlinePinyin).view,
            featureSwitch(FeatureCatalog.fuzzyPinyin).view,
            featureSwitch(FeatureCatalog.emojiCandidates).view,
            featureSwitch(FeatureCatalog.matchExpandedCandidateTextSize).view,
            predictionModeRow()
        ), first = true)

        kit.group(root, "英文输入", listOf(
            featureSwitch(FeatureCatalog.disableEnglishAutoSpace).view,
            featureSwitch(FeatureCatalog.disableEnglishPrediction).view
        ))
    }

    private fun buildLayout(root: LinearLayout) {
        val minimal = FeatureCatalog.minimalQwerty
        val wechat = FeatureCatalog.wechatQwerty
        if (prefs.getBoolean(minimal.key, false) && prefs.getBoolean(wechat.key, false)) {
            prefs.edit().putBoolean(wechat.key, false).apply()
            markRestartNeeded()
        }

        fun styleRow(feature: Feature, other: Feature, otherRow: () -> SettingsKit.SwitchRow) =
            kit.switchRow(feature.title, prefs.getBoolean(feature.key, false), detail = feature.detail) { checked ->
                // Updating the other switch also invokes its listener. Persist both flags in one edit.
                if (prefs.getBoolean(feature.key, false) == checked) return@switchRow
                val edit = prefs.edit().putBoolean(feature.key, checked)
                if (checked) edit.putBoolean(other.key, false)
                edit.apply()
                if (checked) otherRow().switch.isChecked = false
                markRestartNeeded()
            }

        lateinit var wechatRow: SettingsKit.SwitchRow
        val minimalRow = styleRow(minimal, wechat) { wechatRow }
        wechatRow = styleRow(wechat, minimal) { minimalRow }
        kit.group(root, "键位与样式", listOf(
            kit.positionsRow(),
            minimalRow.view,
            wechatRow.view,
            featureControls(FeatureCatalog.qwertyNumberRow, featureSwitch(FeatureCatalog.numberRowCornerHints).view)
        ), first = true)

        kit.group(root, "大屏与横屏", listOf(
            featureSwitch(FeatureCatalog.tabletQwerty).view,
            featureSwitch(FeatureCatalog.landscapeSplit).view
        ))
    }

    private fun keyboardHapticsRow(): View {
        val modes = KeyboardHaptics.Mode.entries
        fun selected() = ConfigManager.keyboardHapticsMode(prefs)
        val controls = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(kit.settingSlider("振动强度", KeyboardHaptics.AMPLITUDE_RANGE,
                prefs.getInt(ConfigManager.KEY_HAPTIC_AMPLITUDE, KeyboardHaptics.DEFAULT_AMPLITUDE),
                "单次按键振动的马达振幅", { "${(it * 100 + 127) / 255}%" }, tickStep = 51,
                onCommit = { previewKeyboardHaptics() }) {
                prefs.edit().putInt(ConfigManager.KEY_HAPTIC_AMPLITUDE, it).apply()
            })
            addView(kit.settingSlider("振动时长", KeyboardHaptics.DURATION_RANGE_MS,
                prefs.getInt(ConfigManager.KEY_HAPTIC_DURATION, KeyboardHaptics.DEFAULT_DURATION_MS),
                "单次按键振动的持续时间", { "$it ms" }, tickStep = 5,
                onCommit = { previewKeyboardHaptics() }) {
                prefs.edit().putInt(ConfigManager.KEY_HAPTIC_DURATION, it).apply()
            })
            addView(kit.navRow("试振", R.drawable.ic_nav_keyboard) { previewKeyboardHaptics(showUnavailable = true) })
        }
        val panel = HapticControlsPanel(this, selected() == KeyboardHaptics.Mode.ONE_SHOT).apply {
            addView(controls, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        val choice = kit.choiceRow("振动模式", R.drawable.ic_nav_keyboard, null,
            modes.map { it.title }, { selected().ordinal }) { index ->
            val previous = selected()
            val next = modes[index]
            if (next != previous) {
                prefs.edit().putString(ConfigManager.KEY_KEYBOARD_HAPTICS_MODE, next.name).apply()
                panel.setExpanded(next == KeyboardHaptics.Mode.ONE_SHOT)
                if (previous == KeyboardHaptics.Mode.NATIVE_200 || next == KeyboardHaptics.Mode.NATIVE_200) {
                    markRestartNeeded()
                }
            }
        }
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(choice)
            addView(panel)
        }
    }

    /** The controls keep their natural height while their visible area expands. */
    private class HapticControlsPanel(context: Context, private var expanded: Boolean) : FrameLayout(context) {
        private var progress = if (expanded) 1f else 0f
        private val spring = SpringAnimator(SpringAnimator.STANDARD_STIFFNESS, SpringAnimator.STANDARD_DAMPING,
            precision = 0.005f, onUpdate = ::showProgress).apply {
            onEnd = { if (!expanded) visibility = View.GONE }
        }

        init {
            visibility = if (expanded) View.VISIBLE else View.GONE
        }

        fun setExpanded(next: Boolean) {
            if (expanded == next) return
            expanded = next
            if (next) {
                alpha = progress
                visibility = View.VISIBLE
            }
            importantForAccessibility = if (next) View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
                else View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            spring.start(progress, if (next) 1f else 0f)
        }

        private fun showProgress(value: Float) {
            progress = value.coerceIn(0f, 1f)
            alpha = progress
            requestLayout()
        }

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
            if (progress < 1f) {
                setMeasuredDimension(measuredWidthAndState,
                    resolveSize((measuredHeight * progress).roundToInt(), heightMeasureSpec))
            }
        }

        override fun onDetachedFromWindow() {
            spring.stop()
            showProgress(if (expanded) 1f else 0f)
            visibility = if (expanded) View.VISIBLE else View.GONE
            super.onDetachedFromWindow()
        }
    }

    private fun previewKeyboardHaptics(showUnavailable: Boolean = false) {
        val played = runCatching {
            KeyboardHaptics.playOneShot(this,
                prefs.getInt(ConfigManager.KEY_HAPTIC_AMPLITUDE, KeyboardHaptics.DEFAULT_AMPLITUDE),
                prefs.getInt(ConfigManager.KEY_HAPTIC_DURATION, KeyboardHaptics.DEFAULT_DURATION_MS))
        }.getOrDefault(false)
        if (!played && showUnavailable) Toast.makeText(this, "当前设备无法试振", Toast.LENGTH_SHORT).show()
    }

    private fun t9ShuangpinSchemeRow(): View {
        val schemes = T9ShuangpinScheme.entries
        fun selected() = T9ShuangpinScheme.resolve(
            prefs.getString(ConfigManager.KEY_T9_SHUANGPIN_SCHEME, null))
        return kit.choiceRow("九键双拼方案", R.drawable.ic_nav_keyboard, null,
            schemes.map { it.title }, { schemes.indexOf(selected()) }) { index ->
            val scheme = schemes[index]
            if (scheme != selected()) {
                prefs.edit().putString(ConfigManager.KEY_T9_SHUANGPIN_SCHEME, scheme.name).apply()
                markRestartNeeded()
            }
        }
    }

    private fun clipboardSourcePositionRow(): View {
        val key = ConfigManager.KEY_CLIPBOARD_SOURCE_POSITION
        return kit.choiceRow("来源显示位置", R.drawable.ic_nav_keyboard, null,
            ClipboardSourcePosition.entries.map { it.title },
            { ClipboardSourcePosition.resolve(prefs.getInt(key, 0)).ordinal }
        ) { index -> prefs.edit().putInt(key, index).apply() }
    }

    private fun predictionModeRow(): View {
        val modes = PredictionMode.entries
        fun selected() = PredictionMode.resolve(prefs.getString(ConfigManager.KEY_PREDICTION_MODE, null))
        return kit.choiceRow("上屏后联想", R.drawable.ic_text_fields, null,
            modes.map { it.title }, { selected().ordinal }) { index ->
            if (modes[index] != selected()) {
                prefs.edit().putString(ConfigManager.KEY_PREDICTION_MODE, modes[index].name).apply()
                markRestartNeeded()
            }
        }
    }

    private fun handwritingRow(): View = featureControls(FeatureCatalog.keyboardHandwriting,
        kit.settingSlider("上下滑动起笔距离", ConfigManager.HANDWRITING_UP_DISTANCE_RANGE,
            prefs.getInt(ConfigManager.KEY_HANDWRITING_UP_DISTANCE, ConfigManager.HANDWRITING_UP_DISTANCE_DEFAULT),
            "上下滑动起笔距离（dp）", { "$it dp" }, onCommit = ::markRestartNeeded) { distance ->
            prefs.edit().putInt(ConfigManager.KEY_HANDWRITING_UP_DISTANCE, distance).apply()
        },
        kit.settingSlider("左右起笔距离", ConfigManager.HANDWRITING_SIDE_DISTANCE_RANGE,
            prefs.getInt(ConfigManager.KEY_HANDWRITING_SIDE_DISTANCE, ConfigManager.HANDWRITING_SIDE_DISTANCE_DEFAULT),
            "左右起笔距离（dp）", { "$it dp" }, onCommit = ::markRestartNeeded) { distance ->
            prefs.edit().putInt(ConfigManager.KEY_HANDWRITING_SIDE_DISTANCE, distance).apply()
        }
    )

    private fun toolbarHeightRow(): View = featureControls(FeatureCatalog.toolbarHeight,
        kit.settingSlider("高度", ConfigManager.TOOLBAR_HEIGHT_RANGE,
            prefs.getInt(ConfigManager.KEY_TOOLBAR_HEIGHT, ConfigManager.TOOLBAR_HEIGHT_DEFAULT),
            "顶部功能栏高度（dp）", { "$it dp" }, tickStep = 4, onCommit = ::markRestartNeeded) {
            prefs.edit().putInt(ConfigManager.KEY_TOOLBAR_HEIGHT, it).apply()
        }
    )

    private fun bottomSpacingRow(): View = featureControls(FeatureCatalog.bottomSpacing,
        kit.settingSlider("间距", 0..100, prefs.getInt(ConfigManager.KEY_BOTTOM_SPACING, 0),
            "键盘底部间距（dp）", { "$it dp" }, tickStep = 10, onCommit = ::markRestartNeeded) {
            prefs.edit().putInt(ConfigManager.KEY_BOTTOM_SPACING, it).apply()
        }
    )

    private fun featureSwitch(feature: Feature, onChange: ((Boolean) -> Unit)? = null) =
        kit.switchRow(feature.title, prefs.getBoolean(feature.key, false), detail = feature.detail) { checked ->
            prefs.edit().putBoolean(feature.key, checked).apply()
            onChange?.invoke(checked)
            if (feature.key == ConfigManager.KEY_SCREENSHOT_CLIPBOARD) {
                contentResolver.notifyChange(ConfigManager.SCREENSHOT_CONFIG_URI, null)
            } else {
                markRestartNeeded()
            }
        }

    private fun featureControls(feature: Feature, vararg controls: View): View {
        val children = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            controls.forEach { addView(it) }
        }
        val toggle = featureSwitch(feature) { checked ->
            children.visibility = if (checked) View.VISIBLE else View.GONE
        }
        children.visibility = if (toggle.switch.isChecked) View.VISIBLE else View.GONE
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(toggle.view)
            addView(children)
        }
    }

    companion object {
        const val EXTRA_CATEGORY = "keyboard_category"
        private const val STATE_RESTART_NEEDED = "restart_needed"
    }
}

/** Shared dual-style slider row (Miuix Compose slider vs. classic SeekBar). */
internal fun SettingsKit.settingSlider(
    title: String,
    range: IntRange,
    initial: Int,
    description: String,
    format: (Int) -> String,
    tickStep: Int = 8,
    onCommit: () -> Unit,
    save: (Int) -> Unit
): View {
    if (miuiX) {
        var lastTick = (initial.coerceIn(range) - range.first) / tickStep
        lateinit var sliderView: View
        sliderView = settingsSliderView(context, title, range, initial, format, description, onCommit) { value ->
            save(value)
            val tick = (value - range.first) / tickStep
            if (tick != lastTick) SettingsKit.tickHaptic(sliderView)
            lastTick = tick
        }.apply {
            val side = dimen(R.dimen.settings_row_padding)
            setPadding(side, 0, side, 0)
        }
        return sliderView
    }
    val column = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    val head = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        val pad = dimen(R.dimen.settings_row_padding)
        setPadding(pad, dimen(R.dimen.space_sm), pad, 0)
    }
    head.addView(label(title, 14f, R.color.text_primary),
        LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
    val currentValue = format(initial.coerceIn(range))
    val value = rowValue(currentValue)
    head.addView(value)
    column.addView(head)
    val seek = seekBar(range.last - range.first,
        (initial - range.first).coerceIn(0, range.last - range.first), description)
    ViewCompat.setStateDescription(seek, currentValue)
    head.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS)
    val body = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        val pad = dimen(R.dimen.settings_row_padding)
        setPadding(pad - dp(8), 0, pad, 0)
    }
    body.addView(seek, LinearLayout.LayoutParams(0, dimen(R.dimen.settings_touch_height), 1f))
    column.addView(body)
    var lastTick = seek.progress / tickStep
    var trackingTouch = false
    seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
        override fun onProgressChanged(seekBar: SeekBar, progress: Int, fromUser: Boolean) {
            val current = range.first + progress
            val formatted = format(current)
            value.text = formatted
            ViewCompat.setStateDescription(seekBar, formatted)
            if (!fromUser) return
            save(current)
            if (!trackingTouch) onCommit()
            if (progress / tickStep != lastTick) {
                lastTick = progress / tickStep
                SettingsKit.tickHaptic(seekBar)
            }
        }

        override fun onStartTrackingTouch(seekBar: SeekBar) {
            trackingTouch = true
        }

        override fun onStopTrackingTouch(seekBar: SeekBar) {
            trackingTouch = false
            onCommit()
        }
    })
    return column
}
