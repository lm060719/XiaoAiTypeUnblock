package io.mo.xatype.ui

import android.graphics.Color
import android.text.InputFilter
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.SeekBar
import androidx.core.graphics.toColorInt
import androidx.core.widget.doAfterTextChanged
import io.mo.xatype.R
import kotlin.math.roundToInt

internal fun SettingsKit.chooseColor(color: Int, saveColor: (Int) -> Unit) {
    val kit = this
    val content = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        val spacing = kit.dimen(R.dimen.space_lg)
        setPadding(spacing, kit.dimen(R.dimen.space_sm), spacing, 0)
    }
    val input = kit.editorInput().apply {
        setText(rgbHex(color))
        hint = "#RRGGBB"
        filters = arrayOf(InputFilter.LengthFilter(7))
        maxLines = 1
    }
    content.addView(input)
    val wheel = ColorWheelView(context).apply { setColor(color) }
    val size = kit.dimen(R.dimen.keycap_color_wheel_size)
    content.addView(wheel, LinearLayout.LayoutParams(size, size).apply { gravity = Gravity.CENTER_HORIZONTAL })
    val initial = FloatArray(3).also { Color.colorToHSV(color, it) }
    val brightness = kit.seekBar(100, (initial[2] * 100).roundToInt(), "明度")
    content.addView(brightness, LinearLayout.LayoutParams(-1, kit.dimen(R.dimen.settings_touch_height)))
    wheel.onColorChangedListener = { current, _, _, value, fromUser ->
        brightness.progress = (value * 100).roundToInt()
        if (fromUser && rgbHex(current) != input.text.toString()) {
            input.setText(rgbHex(current))
            input.setSelection(input.length())
        }
    }
    input.doAfterTextChanged {
        val typed = it?.toString()?.trim()?.removePrefix("#").orEmpty()
        if (typed.length == 6 && typed.toIntOrNull(16) != null) {
            val current = "#$typed".toColorInt()
            if (current != wheel.getColor()) wheel.setColor(current)
        }
    }
    brightness.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
        override fun onStartTrackingTouch(bar: SeekBar) = Unit
        override fun onStopTrackingTouch(bar: SeekBar) = Unit
        override fun onProgressChanged(bar: SeekBar, progress: Int, fromUser: Boolean) {
            if (fromUser) wheel.setBrightness(progress / 100f, fromUser = true)
        }
    })
    val dialog = EditorDialog(kit, "颜色", content, confirm = "确定", cancel = "取消")
    dialog.show()
    dialog.positive.setOnClickListener {
        val text = input.text.toString().trim().removePrefix("#")
        if (text.length != 6 || text.toIntOrNull(16) == null) input.error = "请输入 6 位十六进制颜色"
        else {
            saveColor("#$text".toColorInt())
            dialog.dismiss()
        }
    }
}

internal fun rgbHex(value: Int) = "#%06X".format(value and 0xffffff)
