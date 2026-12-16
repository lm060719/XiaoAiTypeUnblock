package io.mo.xatype.ui

import android.app.Dialog
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.Window
import android.widget.Button
import android.widget.LinearLayout
import android.widget.LinearLayout.LayoutParams
import androidx.appcompat.widget.AppCompatEditText
import androidx.core.view.ViewCompat
import androidx.core.widget.NestedScrollView
import io.mo.xatype.R

internal fun SettingsKit.rounded(fill: Int, radius: Int = R.dimen.radius_md) =
    GradientDrawable().apply {
        setColor(color(fill))
        cornerRadius = dimen(radius).toFloat()
    }

internal fun SettingsKit.pressable(fill: Int, radius: Int = R.dimen.radius_md) =
    RippleDrawable(ColorStateList.valueOf(color(R.color.ripple)), rounded(fill, radius), null)

internal fun SettingsKit.editorInput() = AppCompatEditText(context).apply {
    val inset = dimen(R.dimen.space_lg)
    backgroundTintList = null
    background = rounded(R.color.background_light)
    setPadding(inset, dimen(R.dimen.space_sm), inset, dimen(R.dimen.space_sm))
    minHeight = dimen(R.dimen.settings_touch_height)
    setTextColor(color(R.color.text_primary))
    setHintTextColor(color(R.color.text_secondary))
}

internal class EditorDialog(
    private val kit: SettingsKit,
    title: String,
    content: View? = null,
    message: String? = null,
    confirm: String = "完成",
    cancel: String? = null,
    onCancelButton: () -> Unit = {},
    destructive: Boolean = false,
    onConfirm: () -> Unit = {}
) : Dialog(kit.context) {
    private val gap = kit.dimen(R.dimen.space_md)
    private val inset = kit.dimen(R.dimen.space_lg)
    private val body = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    val positive = action(confirm, true, destructive, onConfirm)

    init {
        requestWindowFeature(Window.FEATURE_NO_TITLE)
        setTitle(title)
        setCanceledOnTouchOutside(true)
        window!!.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        if (message != null) body.addView(kit.resourceLabel(message, R.dimen.settings_title_size,
            R.color.text_secondary).apply {
            gravity = Gravity.CENTER
            setPadding(inset, 0, inset, if (content == null) 0 else gap)
        })
        if (content != null) body.addView(content, LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
            if (content is AppCompatEditText) setMargins(inset, 0, inset, 0)
        })
        val actions = LinearLayout(context).apply {
            setPadding(inset, gap, inset, inset)
            if (cancel != null) addView(action(cancel, false, false, onCancelButton),
                LayoutParams(0, WRAP_CONTENT, 1f).apply { marginEnd = gap })
            addView(positive, LayoutParams(0, WRAP_CONTENT, 1f))
        }
        setContentView(LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = kit.rounded(R.color.surface_light, R.dimen.radius_lg)
            clipToOutline = true
            addView(kit.resourceLabel(title, R.dimen.settings_chord_preview_size, R.color.text_primary, true).apply {
                gravity = Gravity.CENTER
                setPadding(inset, kit.dimen(R.dimen.space_xl), inset, inset)
                ViewCompat.setAccessibilityHeading(this, true)
            })
            // Only the body shrinks when the keyboard opens or the screen is short.
            addView(NestedScrollView(context).apply { addView(body) }, LayoutParams(MATCH_PARENT, WRAP_CONTENT, 1f))
            addView(actions)
        })
    }

    override fun onStart() {
        super.onStart()
        val width = kit.context.resources.configuration.screenWidthDp
        window!!.setLayout(minOf(kit.dp(width) - 2 * inset, kit.dimen(R.dimen.editor_dialog_width)), WRAP_CONTENT)
    }

    fun removeAction(label: String, remove: () -> Unit) {
        body.addView(action(label, false, true, remove), LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
            setMargins(inset, gap, inset, 0)
        })
    }

    private fun action(label: String, primary: Boolean, danger: Boolean, click: () -> Unit) =
        Button(context).apply {
            text = label
            isAllCaps = false
            stateListAnimator = null
            minHeight = kit.dimen(R.dimen.settings_touch_height)
            setPadding(gap, 0, gap, 0)
            backgroundTintList = null
            background = kit.pressable(when {
                danger && primary -> R.color.editor_danger
                primary -> R.color.primary
                else -> R.color.background_light
            }, R.dimen.radius_lg)
            setTextColor(kit.color(when {
                danger && primary -> android.R.color.white
                danger -> R.color.editor_danger_text
                primary -> R.color.on_primary
                else -> R.color.text_primary
            }))
            setOnClickListener { dismiss(); click() }
        }
}
