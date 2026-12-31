package io.mo.xatype.hooks

import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.inputmethodservice.InputMethodService
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.ImageButton
import androidx.core.graphics.PathParser
import android.widget.Toast
import io.mo.xatype.keyboard.PersonalDictionary
import kotlin.math.roundToInt

/** Extend the native reveal pane so its measured width still controls the swipe distance. */
internal object ClipboardAddActions {
    private class Actions(context: Context, val originalMargin: Int, val size: Int) : LinearLayout(context) {
        private val density = resources.displayMetrics.density
        val gap = (8 * density).roundToInt()
        var launch: ((Boolean) -> Unit)? = null

        init {
            button("常用语", 0xFF1672DD.toInt(), false)
            button("个人字典", 0xFF008570.toInt(), true)
        }

        private fun button(label: String, color: Int, dictionary: Boolean) {
            val circle = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(color)
            }
            val action = AddButton(context, dictionary).apply {
                contentDescription = "添加到$label"
                tooltipText = contentDescription
                setPadding(0, 0, 0, 0)
                background = RippleDrawable(ColorStateList.valueOf(0x44FFFFFF), circle, null)
                setOnClickListener { this@Actions.launch?.invoke(dictionary) }
            }
            addView(action, LayoutParams(size, size).apply { marginEnd = gap })
        }
    }

    // The host cannot resolve the module's drawable IDs. Both paths use a 24-unit viewport.
    private class AddButton(context: Context, dictionary: Boolean) : ImageButton(context) {
        private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.STROKE
            strokeWidth = 1.85f
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        private val icon = PathParser.createPathFromPathData(
            if (dictionary) {
                "M20 17H6.5C3 17 3 22 6.5 22H20M4 19.5V5Q4 2 7 2H18.5Q20 2 20 3.5V17" +
                    "M18.5 17V22M9 9.5H15M12 6.5V12.5"
            } else {
                "M6 18Q2 18 2 14V7Q2 3 6 3H18Q22 3 22 7V14Q22 18 18 18H12L6 22Z" +
                    "M9 10.5H15M12 7.5V13.5"
            }
        )

        override fun onDraw(canvas: Canvas) {
            val scale = minOf(width, height) / 52f
            canvas.save()
            canvas.translate(width / 2f - 12 * scale, height / 2f - 12 * scale)
            canvas.scale(scale, scale)
            canvas.drawPath(icon, stroke)
            canvas.restore()
        }
    }

    fun bind(delete: View, enabled: Boolean, launch: (Boolean) -> Unit) {
        val pane = delete.parent as? FrameLayout ?: return
        val params = delete.layoutParams as? FrameLayout.LayoutParams ?: return
        val existing = pane.getChildAt(1) as? Actions
        if (!enabled) {
            if (existing != null) {
                pane.removeView(existing)
                params.marginStart = existing.originalMargin
                delete.layoutParams = params
            }
            return
        }
        val actions = existing ?: run {
            if (pane.childCount != 1 || pane.getChildAt(0) !== delete) return
            val size = params.width.takeIf { it > 0 } ?: (58 * pane.resources.displayMetrics.density).roundToInt()
            val row = Actions(pane.context, params.marginStart, size)
            pane.addView(row, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER_VERTICAL).apply {
                marginStart = row.originalMargin
            })
            params.marginStart = row.originalMargin + 2 * (row.size + row.gap)
            delete.layoutParams = params
            row
        }
        actions.launch = launch
    }

    fun open(service: InputMethodService, popup: PopupWindow, dictionary: Boolean, raw: String?) {
        val text = raw.orEmpty().trim()
        val limit = if (dictionary) PersonalDictionary.MAX_PHRASE else 256
        fun notify(message: String) = Toast.makeText(service, message, Toast.LENGTH_SHORT).show()
        if (text.isBlank()) return notify("没有可添加的文字")
        if (text.length > limit) return notify("最多支持 $limit 个字符，请先拆分文字")
        runCatching {
            if (dictionary) {
                ClipboardDictionaryPanel.show(service, popup, text)
                return
            } else {
                service.startActivity(Intent().setClassName("com.miui.phrase", "com.miui.phrase.AddPhraseActivity")
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    .putExtra("phrase_list", text))
            }
            popup.dismiss()
        }.onFailure { notify(if (dictionary) "无法打开个人字典" else "无法打开常用语") }
    }
}
