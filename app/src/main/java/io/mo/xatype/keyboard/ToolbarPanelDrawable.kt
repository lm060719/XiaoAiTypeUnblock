package io.mo.xatype.keyboard

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.drawable.Drawable

/** The host and the trial keyboard share the same non-interactive header surface. */
internal class ToolbarPanelDrawable(
    theme: KeycapStyles,
    private val density: Float,
    private val header: Float,
    dark: Boolean
) : Drawable() {
    private val panel = theme.toolbar
    private val top = theme.barColors[BarColor.TOP]
    private val fill = theme.barColors[BarColor.BAR] ?: if (dark) 0xff383838.toInt() else Color.WHITE
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var opacity = 255

    var surface = ToolbarSurface.PANEL
        set(value) {
            if (field == value) return
            field = value
            invalidateSelf()
        }

    override fun draw(canvas: Canvas) {
        if (!isVisible || surface == ToolbarSurface.NONE) return
        val height = minOf(header, bounds.height().toFloat())
        if (height <= 0 || bounds.isEmpty) return
        val x = minOf(panel.horizontal * density, bounds.width() / 4f)
        val y = minOf(panel.vertical * density, height / 3f)
        val radius = minOf(panel.radius * density, (height - 2 * y) / 2)
        val shadow = minOf(panel.shadow * density, height / 5f)
        val left = bounds.left + x
        val right = bounds.right - x
        val bottom = bounds.top + height
        top?.let {
            paint.color = it
            paint.alpha = Color.alpha(it) * opacity / 255
            canvas.drawRect(bounds.left.toFloat(), bounds.top.toFloat(), bounds.right.toFloat(), bottom, paint)
        }
        if (surface == ToolbarSurface.TOP_ONLY) return
        // Keep the header tint fixed and shifted panels out of the first key row.
        val shifted = panel.offsetX != 0 || panel.offsetY != 0
        if (shifted) {
            canvas.save()
            canvas.clipRect(bounds.left.toFloat(), bounds.top.toFloat(), bounds.right.toFloat(), bottom)
            canvas.translate(panel.offsetX * density, panel.offsetY * density)
        }
        // Stacked edges work on hardware canvases without an offscreen blur.
        if (shadow > 0) {
            paint.color = Color.BLACK
            for (step in 4 downTo 1) {
                paint.alpha = (5 - step) * 6 * opacity / 255
                val dy = shadow * step / 4
                canvas.drawRoundRect(left, bounds.top + y + dy, right, bottom - y + dy, radius, radius, paint)
            }
        }
        paint.color = fill
        paint.alpha = Color.alpha(fill) * opacity / 255
        canvas.drawRoundRect(left, bounds.top + y, right, bottom - y, radius, radius, paint)
        if (shifted) canvas.restore()
    }

    override fun setAlpha(alpha: Int) { opacity = alpha; invalidateSelf() }
    override fun setColorFilter(filter: ColorFilter?) { paint.colorFilter = filter; invalidateSelf() }
    @Deprecated("Deprecated in Android")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}
