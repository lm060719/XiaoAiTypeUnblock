package io.mo.xatype.keyboard

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF

/** Canvas paths avoid emoji/font substitutions and inherit the native letter color. */
object ShortcutGlyph {
    fun draw(canvas: Canvas, action: String, cx: Float, cy: Float, size: Float, color: Int, alpha: Float) {
        if (alpha <= 0f || size <= 0f) return
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            this.alpha = (android.graphics.Color.alpha(color) * alpha.coerceIn(0f, 1f)).toInt()
            style = Paint.Style.STROKE
            strokeWidth = ShortcutSwipeGesture.ICON_STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        val save = canvas.save()
        try {
            canvas.translate(cx - size / 2f, cy - size / 2f)
            canvas.scale(size / ShortcutSwipeGesture.ICON_SIZE, size / ShortcutSwipeGesture.ICON_SIZE)
            fun line(x1: Float, y1: Float, x2: Float, y2: Float) = canvas.drawLine(x1, y1, x2, y2, paint)
            fun box(l: Float, t: Float, r: Float, b: Float) = canvas.drawRoundRect(RectF(l, t, r, b), 1.8f, 1.8f, paint)
            when (action) {
                io.mo.xatype.hooks.OneHandPolicy.LEFT_ACTION, io.mo.xatype.hooks.OneHandPolicy.RIGHT_ACTION -> {
                    if (action == io.mo.xatype.hooks.OneHandPolicy.RIGHT_ACTION) {
                        canvas.translate(24f, 0f); canvas.scale(-1f, 1f)
                    }
                    // Keep the frame hollow even when the host fills stroked round rects.
                    paint.style = Paint.Style.FILL
                    canvas.drawPath(Path().apply {
                        fillType = Path.FillType.EVEN_ODD
                        addRoundRect(4.5f, 1f, 19.5f, 23f, 2.75f, 2.75f, Path.Direction.CW)
                        addRoundRect(6f, 2.5f, 18f, 21.5f, 1.25f, 1.25f, Path.Direction.CW)
                        addRoundRect(7f, 10f, 13.5f, 20.5f, 1f, 1f, Path.Direction.CW)
                    }, paint)
                    paint.style = Paint.Style.STROKE
                    paint.strokeWidth = 1.25f
                    canvas.drawPath(Path().apply {
                        moveTo(16f, 5.125f)
                        lineTo(13.125f, 8f)
                        moveTo(13.125f, 5.825f)
                        lineTo(13.125f, 8f)
                        lineTo(15.3f, 8f)
                    }, paint)
                }
                "复制" -> { box(8f, 8f, 20f, 21f); line(16f, 4f, 4f, 4f); line(4f, 4f, 4f, 16f) }
                "粘贴" -> {
                    box(5f, 5f, 19f, 21f); box(9f, 3f, 15f, 7f)
                    line(9f, 12f, 15f, 12f); line(9f, 16f, 15f, 16f)
                }
                KeyboardShortcuts.CLIPBOARD -> {
                    box(4f, 5f, 20f, 21f)
                    box(8f, 3f, 16f, 7f)
                    line(8f, 12f, 16f, 12f)
                    line(8f, 16f, 16f, 16f)
                }
                KeyboardShortcuts.TEXT_EDIT -> {
                    line(12f, 4f, 12f, 20f)
                    line(9.5f, 4f, 14.5f, 4f)
                    line(9.5f, 20f, 14.5f, 20f)
                    line(4f, 12f, 8.5f, 12f)
                    line(4f, 12f, 6.8f, 9.2f)
                    line(4f, 12f, 6.8f, 14.8f)
                    line(20f, 12f, 15.5f, 12f)
                    line(20f, 12f, 17.2f, 9.2f)
                    line(20f, 12f, 17.2f, 14.8f)
                }
                KeyboardShortcuts.PHRASES -> {
                    val bubble = Path().apply {
                        moveTo(6f, 17f)
                        quadTo(3f, 17f, 3f, 14f)
                        lineTo(3f, 7f)
                        quadTo(3f, 4f, 6f, 4f)
                        lineTo(18f, 4f)
                        quadTo(21f, 4f, 21f, 7f)
                        lineTo(21f, 14f)
                        quadTo(21f, 17f, 18f, 17f)
                        lineTo(11f, 17f)
                        lineTo(6f, 21f)
                        close()
                    }
                    canvas.drawPath(bubble, paint)
                    line(7f, 9f, 17f, 9f)
                    line(7f, 13f, 14f, 13f)
                }
                "剪切" -> {
                    canvas.drawCircle(7f, 18.5f, 3f, paint); canvas.drawCircle(17f, 18.5f, 3f, paint)
                    line(8.6f, 16f, 20f, 3f); line(15.4f, 16f, 4f, 3f)
                }
                "全选" -> {
                    line(3f, 8f, 3f, 3f); line(3f, 3f, 8f, 3f)
                    line(16f, 3f, 21f, 3f); line(21f, 3f, 21f, 8f)
                    line(3f, 16f, 3f, 21f); line(3f, 21f, 8f, 21f)
                    line(16f, 21f, 21f, 21f); line(21f, 21f, 21f, 16f)
                    line(8f, 9f, 16f, 9f); line(8f, 15f, 16f, 15f)
                }
                "段首", "段尾" -> {
                    if (action == "段尾") { canvas.translate(24f, 0f); canvas.scale(-1f, 1f) }
                    line(4f, 5f, 4f, 19f); line(8f, 12f, 20f, 12f)
                    line(8f, 12f, 12f, 8f); line(8f, 12f, 12f, 16f)
                }
                "向左", "向右", "向上", "向下" -> {
                    canvas.rotate(when (action) { "向右" -> 180f; "向上" -> 90f; "向下" -> -90f; else -> 0f }, 12f, 12f)
                    line(4f, 12f, 20f, 12f); line(4f, 12f, 10f, 6f); line(4f, 12f, 10f, 18f)
                }
                "撤销", "恢复" -> {
                    if (action == "恢复") { canvas.translate(24f, 0f); canvas.scale(-1f, 1f) }
                    canvas.drawArc(RectF(5f, 7f, 20f, 21f), 200f, 230f, false, paint)
                    line(4f, 5f, 4f, 12f); line(4f, 12f, 11f, 12f)
                }
                else -> {
                    box(2f, 5f, 22f, 20f)
                    val chord = KeyboardShortcuts.chord(action)
                    val label = when { chord?.ctrl == true -> "Ctrl"; chord?.alt == true -> "Alt"
                        chord?.shift == true -> "Shift"; else -> chord?.key ?: "Key" }
                    paint.style = Paint.Style.FILL
                    paint.textAlign = Paint.Align.CENTER
                    paint.typeface = android.graphics.Typeface.DEFAULT_BOLD
                    paint.textSize = if (label.length > 3) 6f else 8f
                    canvas.drawText(label, 12f, 15f, paint)
                }
            }
        } finally { canvas.restoreToCount(save) }
    }
}
