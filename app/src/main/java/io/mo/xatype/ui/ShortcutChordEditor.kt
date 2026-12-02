package io.mo.xatype.ui

import android.app.Dialog
import android.content.Context
import android.widget.LinearLayout
import androidx.appcompat.widget.AppCompatCheckBox
import io.mo.xatype.R
import io.mo.xatype.keyboard.ShortcutKeyChord

internal object ShortcutChordEditor {
    fun show(context: Context, stored: String?, onSave: (String) -> Unit) {
        val kit = SettingsKit(context)
        val initial = stored?.let(ShortcutKeyChord::parse) ?: ShortcutKeyChord("Z", ctrl = true)
        val body = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        val preview = kit.resourceLabel(initial.label, R.dimen.settings_chord_preview_size, R.color.primary, bold = true)
        body.addView(preview)
        val names = ShortcutKeyChord.keys.keys.toList()
        var keyIndex = names.indexOf(initial.key)
        val modifiers = listOf("Ctrl" to initial.ctrl, "Alt" to initial.alt, "Shift" to initial.shift).map { (name, checked) ->
            AppCompatCheckBox(context).apply {
                text = name
                setTextColor(kit.color(R.color.text_primary))
                minHeight = kit.dimen(R.dimen.settings_touch_height)
                isChecked = checked
                body.addView(this)
            }
        }
        fun chord() = ShortcutKeyChord(names[keyIndex], modifiers[0].isChecked,
            modifiers[1].isChecked, modifiers[2].isChecked)
        modifiers.forEach { it.setOnCheckedChangeListener { _, _ -> preview.text = chord().label } }
        body.addView(kit.choiceRow("组合键主键", R.drawable.ic_nav_keyboard, null, names, { keyIndex }) { index ->
            keyIndex = index
            preview.text = chord().label
        })
        lateinit var dialog: Dialog
        dialog = InfoSheet.withAction(context, "自定义组合键", body, "保存", "取消") { button ->
            onSave(chord().encoded)
            SettingsKit.confirmHaptic(button)
            dialog.dismiss()
        }
    }
}
