package io.mo.xatype.keyboard

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import io.mo.xatype.hooks.KeyboardContrast
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Canvas geometry is shared by the editor and the host. The bounds are the visible key, in pixels. */
internal class KeycapDrawing {
    var portraitAspect: Float? = null
    val outline = Path()
    private val baseBounds = RectF()
    private val bounds = RectF()
    private val imageBounds = RectF()
    private val imageClip = RectF()
    private val shaderMatrix = Matrix()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val radii = FloatArray(8)

    fun sidebarLabels(canvas: Canvas, area: RectF, label: KeycapLabel?, color: Int,
                      symbols: List<PositionKey> = KeycapKeys.t9Sidebar) {
        if (symbols.isEmpty()) return
        val height = area.height() / symbols.size
        val row = RectF(area.left, area.top, area.right, area.top + height)
        val base = label ?: KeycapLabel()
        for (symbol in symbols) {
            drawKeyLegend(canvas, row, base.copy(text = symbol.label), symbol.label, color, null)
            row.offset(0f, height)
        }
    }

    // Each punctuation cell draws its clipped part of the same full-height column.
    fun sidebarFill(canvas: Canvas, cell: RectF, index: Int, style: KeycapStyle, bitmap: Bitmap?, native: Int,
                    count: Int = KeycapKeys.t9Sidebar.size) {
        val save = canvas.save()
        try {
            canvas.clipRect(cell)
            val top = cell.top - index * cell.height()
            geometry(RectF(cell.left, top, cell.right, top + count * cell.height()), style.shape, 0f)
            fill(canvas, style.background, bitmap, native)
        } finally {
            canvas.restoreToCount(save)
        }
    }

    fun symbolCell(canvas: Canvas, cell: RectF, style: KeycapStyle, image: Bitmap?, native: Int,
                   surface: Int, ink: Int): Int {
        if (style.shape != null || style.background != null) {
            val gap = min(cell.width(), cell.height()) * .045f
            cell.inset(gap, gap)
            geometry(cell, style.shape, gap * 2)
            // A native symbol grid is one flat surface. Give shape-only tiles visible contrast.
            val base = if (style.background == null) (ink and 0xffffff) or 0x20000000 else native
            fill(canvas, style.background, image, base)
        }
        return style.mainColor ?: labelColor(style, image, native, surface, ink)
    }

    fun geometry(base: RectF, shape: KeycapShape?, nativeRadius: Float) {
        baseBounds.set(base)
        bounds.set(base)
        outline.rewind()
        if (shape == null) {
            val radius = nativeRadius.coerceIn(0f, min(bounds.width(), bounds.height()) / 2)
            outline.addRoundRect(bounds, radius, radius, Path.Direction.CW)
            return
        }
        val w = base.width() / 100f
        val h = base.height() / 100f
        val inset = shape.insets
        bounds.set(base.left + w * inset.left, base.top + h * inset.top,
            base.right - w * inset.right, base.bottom - h * inset.bottom)
        val half = min(bounds.width(), bounds.height()) / 2
        when (shape.outline) {
            KeycapOutline.RECTANGLE -> outline.addRect(bounds, Path.Direction.CW)
            KeycapOutline.CAPSULE -> outline.addRoundRect(bounds, half, half, Path.Direction.CW)
            KeycapOutline.OVAL -> outline.addOval(bounds, Path.Direction.CW)
            KeycapOutline.FREEFORM -> freeform(shape.contour)
            KeycapOutline.ROUNDED, KeycapOutline.CUT -> {
                val corners = shape.corners
                setRadius(0, corners.topLeft, half)
                setRadius(2, corners.topRight, half)
                setRadius(4, corners.bottomRight, half)
                setRadius(6, corners.bottomLeft, half)
                if (shape.outline == KeycapOutline.ROUNDED) outline.addRoundRect(bounds, radii, Path.Direction.CW)
                else cutCorners()
            }
        }
    }

    fun copyInsetBounds(out: RectF) = out.set(bounds)

    private fun freeform(contour: KeycapContour) {
        val points = contour.points
        val sx = bounds.width() / KeycapContour.SCALE
        val sy = bounds.height() / KeycapContour.SCALE
        fun x(p: ContourPoint) = bounds.left + p.x * sx
        fun y(p: ContourPoint) = bounds.top + p.y * sy
        // Adjacent curves meet at the midpoint with a common tangent.
        outline.moveTo((x(points.last()) + x(points.first())) / 2, (y(points.last()) + y(points.first())) / 2)
        for (i in points.indices) {
            val p = points[i]
            val next = points[(i + 1) % points.size]
            val mx = (x(p) + x(next)) / 2
            val my = (y(p) + y(next)) / 2
            if (p.smooth) outline.quadTo(x(p), y(p), mx, my)
            else {
                outline.lineTo(x(p), y(p))
                outline.lineTo(mx, my)
            }
        }
        outline.close()
    }

    private fun setRadius(index: Int, percent: Int, half: Float) {
        radii[index] = half * percent / 100f
        radii[index + 1] = radii[index]
    }

    private fun cutCorners() {
        val tl = radii[0]
        val tr = radii[2]
        val br = radii[4]
        val bl = radii[6]
        outline.moveTo(bounds.left + tl, bounds.top)
        outline.lineTo(bounds.right - tr, bounds.top)
        outline.lineTo(bounds.right, bounds.top + tr)
        outline.lineTo(bounds.right, bounds.bottom - br)
        outline.lineTo(bounds.right - br, bounds.bottom)
        outline.lineTo(bounds.left + bl, bounds.bottom)
        outline.lineTo(bounds.left, bounds.bottom - bl)
        outline.lineTo(bounds.left, bounds.top + tl)
        outline.close()
    }

    private val surface by lazy(LazyThreadSafetyMode.NONE) { KeycapSurface() }

    fun feedback(canvas: Canvas, bg: KeycapBackground?, amount: Float, ink: Int) {
        if (bg != null && bg.effect != PressEffect.DEFAULT && amount > 0f && !bounds.isEmpty)
            surface.feedback(canvas, bounds, outline, bg.effect, amount, ink)
    }

    fun fill(canvas: Canvas, background: KeycapBackground?, bitmap: Bitmap?, native: Int, amount: Float = 1f,
             nativeGradient: Int? = null) {
        if (amount <= 0f || bounds.isEmpty || background?.fill == KeycapFill.CLEAR) return
        val alpha = amount * (background?.drawingOpacity ?: 100) / 100f
        if (background?.fill == KeycapFill.SOLID && background.finish != Finish.FLAT) {
            paint.shader = surface.gradient(bounds, background)
            paint.alpha = (alpha * 255).roundToInt()
            canvas.drawPath(outline, paint)
            paint.shader = null
        } else if (background?.fill == KeycapFill.IMAGE && bitmap != null && background.patch > 0 &&
            background.slice == null && min(bitmap.width, bitmap.height) >= 3) {
            surface.patch(canvas, bounds, outline, bitmap, background.patch, alpha)
        } else baseFill(canvas, background, bitmap, native, amount, nativeGradient)
        if (background != null && background.border + background.light + background.depth > 0)
            surface.edges(canvas, bounds, outline, background, alpha)
    }

    private fun baseFill(canvas: Canvas, background: KeycapBackground?, bitmap: Bitmap?, native: Int, amount: Float = 1f,
             nativeGradient: Int? = null) {
        if (amount <= 0f || background?.fill == KeycapFill.CLEAR) return
        if (background?.fill == KeycapFill.IMAGE && bitmap != null) {
            imageGeometry(background, bitmap)
            val aspect = portraitAspect
            if (aspect != null && background.slice != null && background.fillBounds &&
                imageClip.width() > imageClip.height() * aspect &&
                surface.wideSlice(canvas, outline, bitmap, background.slice, imageClip, aspect,
                    amount * background.opacity / 100f)) return
            shaderMatrix.setScale(imageBounds.width() / bitmap.width, imageBounds.height() / bitmap.height)
            shaderMatrix.postTranslate(imageBounds.left, imageBounds.top)
            paint.shader = BitmapShader(bitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
                setLocalMatrix(shaderMatrix)
            }
            paint.alpha = (255 * amount * background.opacity / 100).roundToInt()
            // The path is the mask, including its anti-aliased edge.
            val saved = canvas.save()
            try {
                canvas.clipRect(imageClip)
                canvas.drawPath(outline, paint)
            } finally {
                canvas.restoreToCount(saved)
            }
            paint.shader = null
            return
        }
        val color = if (background?.fill == KeycapFill.SOLID) background.color else native
        val opacity = background?.drawingOpacity ?: 100
        if (nativeGradient != null && background?.fill != KeycapFill.SOLID) {
            paint.color = Color.WHITE
            paint.shader = LinearGradient(bounds.left, bounds.top, bounds.left, bounds.bottom,
                withAlpha(native, opacity, amount), withAlpha(nativeGradient, opacity, amount), Shader.TileMode.CLAMP)
            canvas.drawPath(outline, paint)
            paint.shader = null
            return
        }
        paint.color = withAlpha(color, opacity, amount)
        canvas.drawPath(outline, paint)
    }

    fun labelColor(style: KeycapStyle, bitmap: Bitmap?, native: Int, surface: Int, normalText: Int): Int {
        val label = style.label?.mode ?: if (style.background?.fill == KeycapFill.IMAGE ||
            style.background?.fill == KeycapFill.SOLID) KeycapText.AUTO else KeycapText.DEFAULT
        return when (label) {
            KeycapText.DEFAULT -> normalText
            KeycapText.CUSTOM -> style.label?.color ?: normalText
            KeycapText.AUTO -> {
                val background = style.background
                val sample = when (background?.fill) {
                    KeycapFill.SOLID -> background.color
                    KeycapFill.CLEAR -> Color.TRANSPARENT
                    KeycapFill.IMAGE -> if (bitmap != null) sampleImage(background, bitmap, surface) else native
                    else -> native
                }
                val opacity = background?.drawingOpacity ?: 100
                val composed = KeyboardContrast.opaqueOver(withAlpha(sample, opacity, 1f), surface)
                KeyboardArtworkColors.contrastText(composed)
            }
        }
    }

    fun pressHighlight(canvas: Canvas, ink: Int, amount: Float) {
        val color = if (KeyboardContrast.isDark(ink)) Color.BLACK else Color.WHITE
        paint.color = withAlpha(color, PRESS_OPACITY, amount)
        canvas.drawPath(outline, paint)
    }

    private fun sampleImage(background: KeycapBackground, bitmap: Bitmap, surface: Int): Int {
        imageGeometry(background, bitmap)
        var r = 0
        var g = 0
        var b = 0
        for (row in -1..1) {
            val y = bounds.centerY() + row * bounds.height() * .1f
            val iy = ((y - imageBounds.top) / imageBounds.height() * bitmap.height).toInt()
            for (column in -1..1) {
                val x = bounds.centerX() + column * bounds.width() * .1f
                val ix = ((x - imageBounds.left) / imageBounds.width() * bitmap.width).toInt()
                val color = if (imageClip.contains(x, y) && ix in 0 until bitmap.width && iy in 0 until bitmap.height)
                    KeyboardContrast.opaqueOver(bitmap.getPixel(ix, iy), surface) else surface
                r += Color.red(color)
                g += Color.green(color)
                b += Color.blue(color)
            }
        }
        return Color.rgb(r / 9, g / 9, b / 9)
    }

    private fun imageGeometry(background: KeycapBackground, bitmap: Bitmap) {
        background.slice?.let {
            slicedGeometry(background, bitmap, it)
            return
        }
        val scaleX = bounds.width() / bitmap.width
        val scaleY = bounds.height() / bitmap.height
        val scale = (if (background.fillBounds) max(scaleX, scaleY) else min(scaleX, scaleY)) *
            background.zoom / 100f
        val w = bitmap.width * scale
        val h = bitmap.height * scale
        val dx = (if (background.fillBounds) max(0f, w - bounds.width()) else max(w, bounds.width())) *
            background.x / 200f
        val dy = (if (background.fillBounds) max(0f, h - bounds.height()) else max(h, bounds.height())) *
            background.y / 200f
        val left = bounds.centerX() - w / 2 + dx
        val top = bounds.centerY() - h / 2 + dy
        imageBounds.set(left, top, left + w, top + h)
        imageClip.set(imageBounds)
    }

    private fun slicedGeometry(background: KeycapBackground, bitmap: Bitmap, slice: KeycapImageSlice) {
        val sourceX = bitmap.width.toFloat() / KeycapImageSlice.SCALE
        val sourceY = bitmap.height.toFloat() / KeycapImageSlice.SCALE
        val sourceW = (slice.right - slice.left) * sourceX
        val sourceH = (slice.bottom - slice.top) * sourceY
        val zoom = background.zoom / 100f
        val fit = min(baseBounds.width() / sourceW, baseBounds.height() / sourceH) * zoom
        val w = if (background.fillBounds) baseBounds.width() * zoom else sourceW * fit
        val h = if (background.fillBounds) baseBounds.height() * zoom else sourceH * fit
        val dx = max(0f, w - baseBounds.width()) * background.x / 200f
        val dy = max(0f, h - baseBounds.height()) * background.y / 200f
        val left = baseBounds.centerX() - w / 2 + dx
        val top = baseBounds.centerY() - h / 2 + dy
        imageClip.set(left, top, left + w, top + h)
        val scaleX = w / sourceW
        val scaleY = h / sourceH
        val bitmapX = left - slice.left * sourceX * scaleX
        val bitmapY = top - slice.top * sourceY * scaleY
        imageBounds.set(bitmapX, bitmapY, bitmapX + bitmap.width * scaleX, bitmapY + bitmap.height * scaleY)
    }

    private fun withAlpha(color: Int, percent: Int, amount: Float): Int =
        (color and 0x00ffffff) or ((Color.alpha(color) * percent / 100f * amount).roundToInt() shl 24)

    private companion object {
        const val PRESS_OPACITY = 18
    }
}
