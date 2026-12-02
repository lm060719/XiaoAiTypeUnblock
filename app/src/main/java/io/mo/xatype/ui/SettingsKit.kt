package io.mo.xatype.ui

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.os.Build
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import androidx.appcompat.widget.SwitchCompat
import androidx.core.view.ViewCompat
import io.mo.xatype.R
import kotlin.math.roundToInt

/** Builds the grouped settings rows shared by the main tabs. Every size and color comes from resources. */
internal class SettingsKit(val context: Context) {

    private val appearance = SettingsTheme(context)
    val miuiX = MiuiXStyle.enabled(context)

    fun dp(value: Int): Int = (value * context.resources.displayMetrics.density).roundToInt()
    fun dimen(res: Int): Int = context.resources.getDimensionPixelSize(res)
    fun color(res: Int): Int = if (!miuiX) context.getColor(res) else when (res) {
        R.color.primary -> appearance.accent
        R.color.background_light -> appearance.canvas
        R.color.surface_light -> appearance.surface
        R.color.on_primary -> context.getColor(R.color.miui_switch_knob)
        else -> context.getColor(res)
    }

    fun primaryButton(button: android.widget.Button) {
        button.setBackgroundResource(if (miuiX) R.drawable.bg_miuix_action else R.drawable.bg_button_primary)
        if (miuiX) button.backgroundTintList = ColorStateList.valueOf(appearance.accent)
    }

    fun resourceLabel(text: CharSequence, sizeRes: Int, colorRes: Int, bold: Boolean = false) = TextView(context).apply {
        this.text = text
        setTextSize(TypedValue.COMPLEX_UNIT_PX, context.resources.getDimension(sizeRes))
        setTextColor(color(colorRes))
        if (bold) typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }

    fun label(text: CharSequence, sizeSp: Float, colorRes: Int, bold: Boolean = false) = TextView(context).apply {
        this.text = text
        textSize = sizeSp
        setTextColor(color(colorRes))
        if (bold) typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }

    fun sectionHeader(title: String, first: Boolean = false) = label(title, if (miuiX) 14f else 13f, R.color.text_secondary, bold = true).apply {
        setPadding(dimen(R.dimen.space_xs), if (first) dimen(R.dimen.space_sm) else dimen(R.dimen.space_xl),
            dimen(R.dimen.space_xs), dimen(R.dimen.space_sm))
        ViewCompat.setAccessibilityHeading(this, true)
    }

    fun card() = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        if (miuiX) background = MiuiXStyle.surface(context) else setBackgroundResource(R.drawable.bg_card)
        clipToOutline = true
    }

    fun divider() = View(context).apply {
        setBackgroundColor(color(R.color.card_stroke))
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dimen(R.dimen.settings_divider_height)).apply {
            marginStart = dimen(R.dimen.settings_row_padding)
            marginEnd = dimen(R.dimen.settings_row_padding)
        }
    }

    /** A titled card of rows separated by hairlines. */
    fun group(parent: LinearLayout, title: String?, rows: List<View>, first: Boolean = false): LinearLayout {
        title?.let { parent.addView(sectionHeader(it, first)) }
        val card = card()
        rows.forEachIndexed { index, row ->
            if (index > 0 && !miuiX) card.addView(divider())
            card.addView(row)
        }
        parent.addView(card)
        return card
    }

    fun row() = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = dp(if (miuiX) 72 else 60)
        val padding = dimen(R.dimen.settings_row_padding)
        setPadding(padding, dimen(R.dimen.space_xs), padding, dimen(R.dimen.space_xs))
        isClickable = true
        isFocusable = true
        foreground = selectableBackground()
    }

    fun selectableBackground() = TypedValue().let {
        context.theme.resolveAttribute(android.R.attr.selectableItemBackground, it, true)
        context.getDrawable(it.resourceId)
    }

    fun rowTitle(title: CharSequence) = resourceLabel(title, R.dimen.settings_title_size, R.color.text_primary, bold = true)

    fun rowValue(text: CharSequence) = resourceLabel(text, R.dimen.settings_description_size, R.color.text_secondary).apply {
        gravity = Gravity.END
        maxWidth = dimen(R.dimen.settings_value_width)
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            marginStart = dimen(R.dimen.space_sm)
        }
    }

    fun iconTile(iconRes: Int) = ImageView(context).apply {
        setImageResource(iconRes)
        imageTintList = ColorStateList.valueOf(color(R.color.primary))
        setBackgroundResource(R.drawable.bg_icon_tile)
        val pad = dp(9)
        setPadding(pad, pad, pad, pad)
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    private fun addLeading(row: LinearLayout, iconRes: Int?) {
        iconRes ?: return
        val size = if (miuiX) dp(24) else dimen(R.dimen.icon_tile)
        val icon = if (miuiX) ImageView(context).apply {
            setImageResource(iconRes)
            imageTintList = ColorStateList.valueOf(color(R.color.text_primary))
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        } else iconTile(iconRes)
        row.addView(icon, LinearLayout.LayoutParams(size, size).apply {
            marginEnd = dimen(R.dimen.space_md)
        })
    }

    private fun rowText(title: CharSequence, summary: CharSequence?): View {
        if (!miuiX) return rowTitle(title)
        val heading = label(title, 17f, R.color.text_primary)
        if (summary.isNullOrBlank()) return heading
        return LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(10), 0, dp(10))
            addView(heading)
            addView(label(summary, 14f, R.color.text_secondary).apply {
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
            })
        }
    }

    /** The full explanation of a setting, shown in an [InfoSheet] instead of under its title. */
    class Detail(
        val about: CharSequence,
        val notes: List<CharSequence> = emptyList(),
        /** Extra content placed after [about], such as a key map. */
        val extra: ((SettingsKit) -> View)? = null
    )

    private fun trailingIcon(iconRes: Int) = ImageView(context).apply {
        setImageResource(iconRes)
        scaleType = ImageView.ScaleType.CENTER
        imageTintList = ColorStateList.valueOf(color(R.color.text_secondary))
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    /** A 48dp target that opens the detail sheet without toggling the row. */
    private fun infoButton(title: CharSequence, detail: Detail) = ImageButton(context).apply {
        setImageResource(R.drawable.ic_info)
        imageTintList = ColorStateList.valueOf(color(R.color.text_secondary))
        scaleType = ImageView.ScaleType.CENTER_INSIDE
        val pad = dp(14)
        setPadding(pad, pad, pad, pad)
        background = TypedValue().let {
            context.theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, it, true)
            context.getDrawable(it.resourceId)
        }
        contentDescription = "$title 说明"
        setOnClickListener { InfoSheet.show(context, title, detail) }
    }

    class SwitchRow(val view: LinearLayout, val switch: SwitchCompat)

    fun themedSwitch() = SwitchCompat(context).apply {
        if (miuiX) {
            setTrackResource(R.drawable.miui_switch_track)
            setThumbResource(R.drawable.miui_switch_thumb)
            trackTintList = ColorStateList(
                arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                intArrayOf(color(R.color.primary), color(R.color.miui_switch_off)),
            )
            thumbTintList = null
            switchMinWidth = dp(48)
            splitTrack = false
            showText = false
        }
    }

    /** The whole row toggles; [onChange] fires on every change after creation. */
    fun switchRow(
        title: CharSequence,
        checked: Boolean,
        iconRes: Int? = null,
        detail: Detail? = null,
        summary: CharSequence? = null,
        onChange: (Boolean) -> Unit
    ): SwitchRow {
        val row = row()
        addLeading(row, iconRes)
        row.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        row.isFocusable = false
        row.addView(rowText(title, summary ?: detail?.about).apply { importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS },
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        val target = dimen(R.dimen.settings_touch_height)
        detail?.let { row.addView(infoButton(title, it), LinearLayout.LayoutParams(target, target)) }
        val switch = themedSwitch().apply {
            isChecked = checked
            setPadding(0, 0, 0, 0)
            contentDescription = if (miuiX && summary != null) "$title，$summary" else title
            setOnCheckedChangeListener { view, value ->
                confirmHaptic(view)
                onChange(value)
            }
        }
        row.addView(FrameLayout(context).apply {
            addView(switch, FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.MATCH_PARENT, Gravity.CENTER))
        }, LinearLayout.LayoutParams(dimen(R.dimen.settings_trailing_width), target))
        row.setOnClickListener { switch.toggle() }
        return SwitchRow(row, switch)
    }

    fun navRow(
        title: CharSequence,
        iconRes: Int? = null,
        detail: Detail? = null,
        value: TextView? = null,
        summary: CharSequence? = null,
        onClick: () -> Unit
    ): LinearLayout {
        val row = row()
        addLeading(row, iconRes)
        row.addView(rowText(title, summary ?: detail?.about), LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        value?.let { row.addView(it) }
        val target = dimen(R.dimen.settings_touch_height)
        detail?.let { row.addView(infoButton(title, it), LinearLayout.LayoutParams(target, target)) }
        row.addView(trailingIcon(R.drawable.ic_shape_chevron),
            LinearLayout.LayoutParams(dimen(R.dimen.settings_chevron_width), target))
        ViewCompat.setScreenReaderFocusable(row, true)
        row.setOnClickListener { onClick() }
        return row
    }

    fun seekBar(max: Int, value: Int, description: String) = SeekBar(context).apply {
        this.max = max
        progress = value
        contentDescription = description
        progressTintList = ColorStateList.valueOf(color(R.color.primary))
        thumbTintList = ColorStateList.valueOf(color(R.color.primary))
    }

    companion object {
        fun confirmHaptic(view: View) {
            view.performHapticFeedback(
                if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.CONFIRM
                else HapticFeedbackConstants.VIRTUAL_KEY
            )
        }

        fun tickHaptic(view: View) {
            view.performHapticFeedback(
                if (Build.VERSION.SDK_INT >= 27) HapticFeedbackConstants.KEYBOARD_RELEASE
                else HapticFeedbackConstants.CLOCK_TICK
            )
        }
    }
}
