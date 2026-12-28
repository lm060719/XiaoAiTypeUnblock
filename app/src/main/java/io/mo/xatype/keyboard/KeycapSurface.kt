package io.mo.xatype.keyboard

import android.graphics.*
import io.mo.xatype.hooks.KeyboardContrast
import kotlin.math.*

// Legacy themes follow the diagonal. Explicit angles use screen coordinates, clockwise from up.
internal fun shadowOffset(width: Float, height: Float, angle: Int?): Pair<Float, Float> {
    if (angle == null) return width / 2f to height / 2f
    val radians = Math.toRadians(angle.toDouble())
    val x = sin(radians).toFloat()
    val y = -cos(radians).toFloat()
    val extent = (abs(x) * width + abs(y) * height) / 2f
    return x * extent to y * extent
}

internal class KeycapSurface {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val src = Rect()
    private val dst = RectF()

    fun gradient(b: RectF, bg: KeycapBackground): Shader {
        val a = bg.color
        val z = bg.end
        return when (bg.finish) {
            Finish.RADIAL -> RadialGradient(b.centerX(), b.centerY(), b.width().coerceAtLeast(b.height()) * .6f,
                a, z, Shader.TileMode.CLAMP)
            Finish.SIDE -> LinearGradient(b.left, b.top, b.right, b.top, a, z, Shader.TileMode.CLAMP)
            Finish.METAL -> LinearGradient(b.left, b.top, b.left, b.bottom,
                intArrayOf(a, z, a, z), floatArrayOf(0f, .45f, .52f, 1f), Shader.TileMode.CLAMP)
            else -> LinearGradient(b.left, b.top, b.left, b.bottom, a, z, Shader.TileMode.CLAMP)
        }
    }

    fun edges(c: Canvas, b: RectF, path: Path, bg: KeycapBackground, alpha: Float) {
        val unit = min(b.width(), b.height()) / 100f
        val save = c.save()
        try {
            c.clipPath(path)
            paint.style = Paint.Style.STROKE
            if (bg.light + bg.depth > 0) {
                val (dx, dy) = shadowOffset(b.width(), b.height(), bg.depthAngle)
                paint.shader = LinearGradient(
                    b.centerX() - dx, b.centerY() - dy,
                    b.centerX() + dx, b.centerY() + dy,
                    Color.argb((bg.light * 2.55f).roundToInt(), 255, 255, 255),
                    Color.argb((bg.depth * 1.8f).roundToInt(), 0, 0, 0), Shader.TileMode.CLAMP)
                for (i in 3 downTo 1) {
                    paint.alpha = (alpha * 255 / (i * i)).roundToInt()
                    paint.strokeWidth = unit * 5 * i
                    c.drawPath(path, paint)
                }
                paint.shader = null
            }
            if (bg.border > 0) {
                paint.color = bg.edge
                paint.alpha = (alpha * 255).roundToInt()
                paint.strokeWidth = unit * bg.border * 2
                c.drawPath(path, paint)
            }
        } finally {
            paint.style = Paint.Style.FILL
            c.restoreToCount(save)
        }
    }

    // Expand two narrow strips inside the edges, keeping both corners and the legend intact.
    fun wideSlice(c: Canvas, path: Path, image: Bitmap, slice: KeycapImageSlice, b: RectF,
                  aspect: Float, alpha: Float): Boolean {
        val sx = image.width.toFloat() / KeycapImageSlice.SCALE
        val sy = image.height.toFloat() / KeycapImageSlice.SCALE
        val left = (slice.left * sx).roundToInt()
        val right = (slice.right * sx).roundToInt()
        val top = (slice.top * sy).roundToInt()
        val bottom = (slice.bottom * sy).roundToInt()
        val width = right - left
        if (width < 32 || bottom - top < 16) return false
        val rim = (bottom - top) / 7
        val inset = rim * b.height() / (bottom - top)
        val edge = width / 24
        val band = max(1, width / 60)
        val scale = b.height() * aspect / width
        val outer = edge * scale
        val inner = (width / 2f - edge - band) * scale
        fun draw(x0: Int, x1: Int, start: Float, end: Float) {
            src.set(x0, top + rim, x1, bottom - rim)
            dst.set(start, b.top + inset, end, b.bottom - inset)
            c.drawBitmap(image, src, dst, paint)
        }
        val saved = c.save()
        try {
            c.clipPath(path)
            paint.alpha = (alpha * 255).roundToInt()
            // Keep the original continuous rounded outline above and below the text.
            src.set(left, top, right, top + rim)
            dst.set(b.left, b.top, b.right, b.top + inset)
            c.drawBitmap(image, src, dst, paint)
            src.set(left, bottom - rim, right, bottom)
            dst.set(b.left, b.bottom - inset, b.right, b.bottom)
            c.drawBitmap(image, src, dst, paint)
            draw(left, left + edge, b.left, b.left + outer)
            draw(left + edge, left + edge + band, b.left + outer, b.centerX() - inner)
            draw(left + edge + band, right - edge - band, b.centerX() - inner, b.centerX() + inner)
            draw(right - edge - band, right - edge, b.centerX() + inner, b.right - outer)
            draw(right - edge, right, b.right - outer, b.right)
        } finally { c.restoreToCount(saved) }
        return true
    }

    // Symmetric fixed margins for ordinary PNGs. Never enlarge corners beyond half a key.
    fun patch(c: Canvas, b: RectF, path: Path, image: Bitmap, percent: Int, alpha: Float) {
        val m = (min(image.width, image.height) * percent / 100).coerceAtLeast(1)
        val d = min(m.toFloat(), min(b.width(), b.height()) / 2)
        val sx = intArrayOf(0, m, image.width - m, image.width)
        val sy = intArrayOf(0, m, image.height - m, image.height)
        val dx = floatArrayOf(b.left, b.left + d, b.right - d, b.right)
        val dy = floatArrayOf(b.top, b.top + d, b.bottom - d, b.bottom)
        val save = c.save()
        try {
            c.clipPath(path)
            paint.alpha = (alpha * 255).roundToInt()
            for (x in 0..2) for (y in 0..2) {
                src.set(sx[x], sy[y], sx[x+1], sy[y+1])
                dst.set(dx[x], dy[y], dx[x+1], dy[y+1])
                if (!dst.isEmpty) c.drawBitmap(image, src, dst, paint)
            }
        } finally { c.restoreToCount(save) }
    }

    fun feedback(c: Canvas, b: RectF, path: Path, effect: PressEffect, amount: Float, ink: Int) {
        val save = c.save()
        try {
            c.clipPath(path)
            paint.color = ink
            paint.alpha = (amount * 145).roundToInt()
            paint.strokeWidth = b.height() * .035f
            val radius = min(b.width(), b.height()) * .45f * amount
            if (effect == PressEffect.SPARK) {
                for (i in 0..7) {
                    c.rotate(45f, b.centerX(), b.centerY())
                    c.drawLine(b.centerX(), b.centerY() - radius, b.centerX(), b.centerY() - radius * .72f, paint)
                }
            } else {
                paint.style = Paint.Style.STROKE
                if (effect == PressEffect.RIPPLE) c.drawCircle(b.centerX(), b.centerY(), radius, paint)
                else {
                    paint.strokeWidth *= 3 * amount
                    c.drawPath(path, paint)
                }
            }
        } finally {
            paint.style = Paint.Style.FILL
            c.restoreToCount(save)
        }
    }
}

internal fun drawKeyLegend(c: Canvas, b: RectF, label: KeycapLabel?, fallback: String, color: Int,
                           icon: Bitmap?, mainColor: Int = color): Boolean {
    if (label == null || !label.custom) return false
    if (label.hidden) return true
    val main = label.displayMain(fallback)
    if (icon == null && main.isBlank() && label.hint.isEmpty()) return false
    val save = c.save()
    try {
        c.clipRect(b)
        val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        p.typeface = when (label.font) {
            1 -> Typeface.SERIF
            2 -> Typeface.MONOSPACE
            3 -> Typeface.create("sans-serif-condensed", Typeface.NORMAL)
            else -> Typeface.DEFAULT
        }
        p.isFakeBoldText = label.bold
        p.textAlign = Paint.Align.CENTER
        val unit = min(b.width(), b.height()) / 100f
        fun text(s: String, size: Int, x: Float, y: Float, tint: Int) {
            if (s.isEmpty()) return
            p.textSize = unit * size * .38f
            p.textSize *= min(1f, b.width() * .95f / p.measureText(s).coerceAtLeast(1f))
            val baseline = y - (p.ascent() + p.descent()) / 2
            if (label.outline) {
                p.color = if (KeyboardContrast.isDark(tint)) Color.WHITE else Color.BLACK
                p.style = Paint.Style.STROKE
                p.strokeWidth = unit * 3
                c.drawText(s, x, baseline, p)
                p.style = Paint.Style.FILL
            }
            p.color = tint
            c.drawText(s, x, baseline, p)
        }
        val x = b.centerX() + b.width() * label.x / 100
        val y = b.centerY() + b.height() * label.y / 100
        if (icon != null) {
            val scale = unit * label.size * .36f / max(icon.width, icon.height)
            val w = icon.width * scale
            val h = icon.height * scale
            c.drawBitmap(icon, null, RectF(x-w, y-h, x+w, y+h), p)
        } else text(main, label.size, x, y, mainColor)
        text(label.displayHint(fallback), label.hintSize, b.centerX() + b.width() * label.hintX / 100,
            b.centerY() + b.height() * label.hintY / 100, label.hintColor ?: color)
    } finally { c.restoreToCount(save) }
    return true
}
