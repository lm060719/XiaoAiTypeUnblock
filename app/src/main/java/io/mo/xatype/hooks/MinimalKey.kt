package io.mo.xatype.hooks

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import io.mo.xatype.keyboard.KeycapBackground
import io.mo.xatype.keyboard.KeycapEdges
import io.mo.xatype.keyboard.KeycapFill
import io.mo.xatype.keyboard.KeycapInsets
import io.mo.xatype.keyboard.KeycapLabel
import io.mo.xatype.keyboard.KeycapShape
import io.mo.xatype.keyboard.KeycapStyle
import io.mo.xatype.keyboard.KeycapText
import io.mo.xatype.keyboard.PositionKeyCode
import io.mo.xatype.keyboard.WechatQwerty
import kotlin.math.min

/** Paint only the padded key surface. The host owns all hit targets and actions. */
internal class MinimalKey(private val kind: String, private val code: Int, private val letter: Boolean,
                          private val dark: Boolean, private val atStart: () -> Boolean) {
    val spaceHalf = when {
        kind == "SPACE" -> SpaceHalf.SPACE
        code == PositionKeyCode.LANGUAGE -> SpaceHalf.LANGUAGE
        else -> null
    }

    enum class SpaceHalf { SPACE, LANGUAGE }

    private val enter = kind == "ENTER"
    private val ink = if (dark || enter) Color.WHITE else Color.BLACK
    private val fill = when {
        dark && enter -> 0xff797979.toInt()
        enter -> 0xff007aff.toInt()
        dark -> 0xff434343.toInt()
        else -> Color.WHITE
    }
    // Extend the language tile into the gutter to form one continuous space bar.
    private val shape = when (spaceHalf) {
        SpaceHalf.SPACE -> KeycapShape(corners = KeycapEdges(34, 0, 0, 34))
        SpaceHalf.LANGUAGE -> KeycapShape(corners = KeycapEdges(0, 34, 34, 0),
            insets = KeycapInsets(left = -22))
        null -> KeycapShape(corners = KeycapEdges.all(if (letter) 48 else 34))
    }
    val style = KeycapStyle(shape, KeycapBackground(KeycapFill.SOLID, fill),
        label = KeycapLabel(KeycapText.CUSTOM, ink), mainColor = ink)

    fun draw(canvas: Canvas, bounds: RectF, paint: Paint, caption: String, language: String?): Boolean {
        val x = bounds.centerX()
        val y = bounds.centerY()
        val unit = min(bounds.width(), bounds.height())
        paint.reset()
        paint.isAntiAlias = true
        paint.color = ink
        paint.textAlign = Paint.Align.CENTER
        fun text(value: String, size: Float, cx: Float = x, cy: Float = y) {
            paint.textSize = unit * size
            paint.textSize *= min(1f, bounds.width() * .9f / paint.measureText(value).coerceAtLeast(1f))
            canvas.drawText(value, cx, cy - (paint.ascent() + paint.descent()) / 2, paint)
        }
        when {
            letter -> text(if (KeyboardShortcutsHook.languageMode() == "PINYIN") caption.lowercase() else caption, .72f)
            code == PositionKeyCode.NUMBERS -> text("123", .41f)
            kind == "SPACE" -> Unit
            code == PositionKeyCode.LANGUAGE -> {
                paint.color = if (dark) 0xff888888.toInt() else 0xffb7babd.toInt()
                text(language ?: if (KeyboardShortcutsHook.languageMode() == "ENGLISH") "英" else "拼",
                    .3f, x + unit * .2f, bounds.bottom - unit * .26f)
            }
            code == WechatQwerty.EMOJI -> {
                paint.style = if (dark) Paint.Style.FILL else Paint.Style.STROKE
                paint.strokeWidth = unit * .036f
                paint.strokeCap = Paint.Cap.ROUND
                canvas.drawCircle(x, y, unit * (if (dark) .225f else .21f), paint)
                if (dark) paint.color = fill
                paint.style = Paint.Style.STROKE
                val r = unit * .125f
                canvas.drawArc(x - r, y - r, x + r, y + r, 20f, 140f, false, paint)
                paint.style = Paint.Style.FILL
                for (side in -1..1 step 2) canvas.drawCircle(x + side * .07f * unit, y - unit * .055f, unit * .028f, paint)
            }
            enter && KeyboardShortcutsHook.searchAction() -> {
                paint.style = Paint.Style.STROKE
                if (dark && atStart()) paint.color = 0xff919191.toInt()
                paint.strokeWidth = unit * .039f
                paint.strokeCap = Paint.Cap.ROUND
                canvas.drawCircle(x - .04f * unit, y - .04f * unit, unit * .15f, paint)
                canvas.drawLine(x + .07f * unit, y + .07f * unit, x + .2f * unit, y + .2f * unit, paint)
            }
            else -> return false
        }
        return true
    }
}
