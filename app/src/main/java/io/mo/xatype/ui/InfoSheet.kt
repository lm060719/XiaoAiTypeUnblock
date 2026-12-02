package io.mo.xatype.ui

import android.app.Dialog
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.view.Window
import android.widget.Button
import android.widget.LinearLayout
import android.widget.RadioGroup
import android.widget.ScrollView
import androidx.appcompat.widget.AppCompatRadioButton
import androidx.core.view.ViewCompat
import io.mo.xatype.R

/** Settings explanations and choices share the same themed, scrollable bottom sheet. */
internal object InfoSheet {
    class Action(val label: String, val onClick: () -> Unit)

    fun show(context: Context, title: CharSequence, detail: SettingsKit.Detail) {
        val kit = SettingsKit(context)
        val body = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        body.addView(kit.label(detail.about, 15f, R.color.text_primary).apply {
            setLineSpacing(kit.dp(4).toFloat(), 1f)
        }, spaced(kit, R.dimen.space_md))
        detail.extra?.let { body.addView(it(kit), spaced(kit, R.dimen.space_lg)) }
        detail.notes.forEachIndexed { index, note ->
            body.addView(bullet(context, kit, note), spaced(kit, if (index == 0) R.dimen.space_lg else R.dimen.space_sm))
        }
        present(context, title, body, "知道了")
    }

    fun choose(context: Context, title: CharSequence, labels: List<CharSequence>, selectedIndex: Int = -1,
               onSelected: (Int) -> Unit) {
        val kit = SettingsKit(context)
        val body = RadioGroup(context).apply { orientation = LinearLayout.VERTICAL }
        lateinit var dialog: Dialog
        var chosen = false
        labels.forEachIndexed { index, label ->
            val option = if (selectedIndex >= 0) AppCompatRadioButton(context).apply {
                // RadioGroup reads the checked child's ID before assigning missing IDs.
                id = View.generateViewId()
                isChecked = index == selectedIndex
                buttonTintList = ColorStateList(arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                    intArrayOf(kit.color(R.color.primary), kit.color(R.color.text_secondary)))
                if (isChecked) setBackgroundResource(R.drawable.bg_key_chip)
            } else kit.rowTitle(label)
            option.apply {
                text = label
                textSize = 15f
                setTextColor(kit.color(R.color.text_primary))
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = kit.dp(56)
                setPadding(kit.dp(16), kit.dp(12), kit.dp(16), kit.dp(12))
                isFocusable = true
                foreground = kit.selectableBackground()
                setOnClickListener {
                    if (chosen) return@setOnClickListener
                    chosen = true
                    SettingsKit.confirmHaptic(it)
                    dialog.cancel()
                    onSelected(index)
                }
            }
            body.addView(option, spaced(kit, R.dimen.space_xs))
        }
        dialog = present(context, title, body, "取消")
    }

    /**
     * A sheet with [body] plus a primary button above the dismiss button. [onPrimary] gets the
     * button, so long work can show progress on it; the sheet stays open until dismissed.
     */
    fun withAction(
        context: Context, title: CharSequence, body: View, primary: String, dismiss: String,
        onDismissAction: (() -> Unit)? = null, extraAction: Action? = null,
        onPrimary: (Button) -> Unit,
    ): Dialog = present(context, title, body, dismiss, primary, onPrimary, onDismissAction, extraAction)

    private fun present(
        context: Context, title: CharSequence, body: View, action: String,
        primary: String? = null, onPrimary: ((Button) -> Unit)? = null,
        onDismissAction: (() -> Unit)? = null, extraAction: Action? = null,
    ): Dialog {
        val kit = SettingsKit(context)
        val sheet = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            if (kit.miuiX) background = MiuiXStyle.surface(context) else setBackgroundResource(R.drawable.bg_sheet)
            val pad = kit.dimen(R.dimen.space_xl)
            setPadding(pad, kit.dimen(R.dimen.space_md), pad, kit.dimen(R.dimen.space_lg))
            // Taps on the sheet must not reach the outside-touch dismissal.
            isClickable = true
        }
        sheet.addView(View(context).apply { setBackgroundResource(R.drawable.bg_sheet_handle) },
            LinearLayout.LayoutParams(kit.dp(36), kit.dp(4)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                bottomMargin = kit.dimen(R.dimen.space_lg)
            })
        sheet.addView(kit.label(title, 18f, R.color.text_primary, bold = true).apply {
            ViewCompat.setAccessibilityHeading(this, true)
        })

        val maxBodyHeight = (context.resources.displayMetrics.heightPixels * 0.6f).toInt()
        sheet.addView(BoundedScrollView(context, maxBodyHeight).apply {
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
            addView(body)
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            // Keep all three actions visible when the update notes fill a short window.
            if (extraAction != null) weight = 1f
        })

        val dialog = Sheet(context, sheet)
        if (primary != null && onPrimary != null) sheet.addView(Button(context).apply {
            text = primary
            textSize = 15f
            isAllCaps = false
            setTextColor(kit.color(R.color.on_primary))
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            kit.primaryButton(this)
            stateListAnimator = null
            minHeight = kit.dimen(R.dimen.settings_touch_height)
            setOnClickListener { if (!dialog.leaving) onPrimary(this) }
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            topMargin = kit.dimen(R.dimen.space_xl)
        })
        fun addDismissButton(label: String, spacing: Int, onClick: (() -> Unit)?) {
            val accent = kit.color(R.color.primary)
            sheet.addView(Button(context).apply {
                text = label
                textSize = 15f
                isAllCaps = false
                setTextColor(accent)
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setBackgroundResource(R.drawable.bg_button_outlined)
                // Tint the outline layer while preserving the ripple and the transparent center.
                (background.mutate() as RippleDrawable).getDrawable(0).setTint(accent)
                stateListAnimator = null
                minHeight = kit.dimen(R.dimen.settings_touch_height)
                setOnClickListener {
                    if (dialog.leaving) return@setOnClickListener
                    onClick?.let { action ->
                        SettingsKit.confirmHaptic(this)
                        action()
                    }
                    dialog.cancel()
                }
            }, spaced(kit, spacing))
        }
        addDismissButton(action, if (primary != null) R.dimen.space_sm else R.dimen.space_xl, onDismissAction)
        extraAction?.let { addDismissButton(it.label, R.dimen.space_sm, it.onClick) }
        dialog.show()
        return dialog
    }

    private fun spaced(kit: SettingsKit, topRes: Int) = LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
    ).apply { topMargin = kit.dimen(topRes) }

    private fun bullet(context: Context, kit: SettingsKit, text: CharSequence) = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        addView(kit.label("•", 14f, R.color.text_secondary).apply {
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, LinearLayout.LayoutParams(kit.dimen(R.dimen.space_lg), LinearLayout.LayoutParams.WRAP_CONTENT))
        addView(kit.label(text, 14f, R.color.text_primary).apply {
            setLineSpacing(kit.dp(3).toFloat(), 1f)
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
    }

    /** Scrolls only once its content is taller than [maxHeight]. */
    private class BoundedScrollView(context: Context, private val maxHeight: Int) : ScrollView(context) {
        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val heightSpec = when (MeasureSpec.getMode(heightMeasureSpec)) {
                MeasureSpec.EXACTLY -> heightMeasureSpec
                MeasureSpec.AT_MOST -> MeasureSpec.makeMeasureSpec(
                    minOf(maxHeight, MeasureSpec.getSize(heightMeasureSpec)), MeasureSpec.AT_MOST,
                )
                else -> MeasureSpec.makeMeasureSpec(maxHeight, MeasureSpec.AT_MOST)
            }
            super.onMeasure(widthMeasureSpec, heightSpec)
        }
    }

    /** Slides [panel] up on open and back down before every dismissal by back, outside tap or button. */
    private class Sheet(context: Context, private val panel: View) : Dialog(context, R.style.Theme_XiaoAiTypeUnblock_Sheet) {
        private val spring = SpringAnimator(SpringAnimator.STANDARD_STIFFNESS, SpringAnimator.STANDARD_DAMPING) {
            panel.translationY = it
        }
        var leaving = false
            private set

        init {
            requestWindowFeature(Window.FEATURE_NO_TITLE)
            setContentView(panel)
            setCanceledOnTouchOutside(true)
            window?.apply {
                setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
                setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                setGravity(Gravity.BOTTOM)
                setWindowAnimations(R.style.Animation_XiaoAiTypeUnblock_Sheet)
                SettingsWindow.apply(this, panel, insetTop = false)
            }
            // Start below the screen on the first frame so the panel never flashes in place.
            panel.viewTreeObserver.addOnPreDrawListener(object : ViewTreeObserver.OnPreDrawListener {
                override fun onPreDraw(): Boolean {
                    panel.viewTreeObserver.removeOnPreDrawListener(this)
                    panel.translationY = panel.height.toFloat()
                    spring.start(panel.height.toFloat(), 0f)
                    return true
                }
            })
        }

        override fun onStop() {
            spring.stop()
            super.onStop()
        }

        override fun cancel() {
            if (leaving) return
            leaving = true
            spring.onEnd = ::close
            spring.start(panel.translationY, panel.height.toFloat())
        }

        private fun close() {
            spring.onEnd = null
            if (isShowing) dismiss()
        }
    }
}
