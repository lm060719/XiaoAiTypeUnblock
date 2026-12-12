package io.mo.xatype.keyboard

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import androidx.core.graphics.ColorUtils
import io.mo.xatype.hooks.KeyboardContrast
import kotlin.math.roundToInt

internal data class KeyboardArtwork(
    val background: KeycapBackground,
    val keyOpacity: Int = 0,
    val overlayOpacity: Int = 100
) {
    init {
        require(background.fill == KeycapFill.IMAGE && background.image != null)
        require(keyOpacity in 0..100)
        require(overlayOpacity in 0..100)
    }

    fun keyStyle(style: KeycapStyle): KeycapStyle {
        val fill = style.background?.let(::scaleOverlay) ?: nativeOverlay
        return style.copy(background = fill, pressed = style.pressed?.takeIf { overlayOpacity > 0 }?.let(::scaleOverlay),
            label = style.label ?: KeycapLabel(KeycapText.AUTO, outline = true))
    }

    private val nativeOverlay = if (keyOpacity == 0) CLEAR else
        KeycapBackground(KeycapFill.NATIVE, nativeOpacity = keyOpacity)

    private fun scaleOverlay(fill: KeycapBackground): KeycapBackground = when (overlayOpacity) {
        0 -> CLEAR
        100 -> fill
        else -> if (fill.fill == KeycapFill.NATIVE) fill.copy(nativeOpacity = overlayOpacity)
            else fill.copy(opacity = (fill.opacity * overlayOpacity / 100f).roundToInt())
    }

    private companion object {
        val CLEAR = KeycapBackground(KeycapFill.CLEAR)
    }
}

internal class KeyboardArtworkColors(dark: Boolean) {
    val base = if (dark) 0xff17191e.toInt() else 0xfff2f3f5.toInt()
    val ink = if (dark) Color.WHITE else Color.BLACK
    val popup = if (dark) 0xff252831.toInt() else 0xfffafafa.toInt()
    val selected = if (dark) 0xff414858.toInt() else 0xffdce5f2.toInt()
    val scrim = if (dark) 0xb3000000.toInt() else 0xb3ffffff.toInt()
    val candidateChip = if (dark) 0x26ffffff else 0x26000000
    private val lightestInDark = 0xff676767.toInt()
    private val darkestInLight = 0xff989898.toInt()
    private val minimumSurface = if (dark) lightestInDark else darkestInLight

    fun surfaceInk(custom: Int?): Int = custom?.takeIf {
        contrast(it, minimumSurface) >= 4.5 &&
            contrast(it, if (ink == Color.WHITE) Color.BLACK else Color.WHITE) >= 4.5
    } ?: ink

    companion object {
        private val light = KeyboardArtworkColors(false)
        private val dark = KeyboardArtworkColors(true)

        fun forDark(enabled: Boolean) = if (enabled) dark else light

        fun contrastText(surface: Int): Int = if (contrast(Color.WHITE, surface) > contrast(Color.BLACK, surface))
            Color.WHITE else Color.BLACK

        fun contrast(text: Int, surface: Int): Double =
            ColorUtils.calculateContrast(KeyboardContrast.opaqueOver(text, surface), surface)

        fun popupColors(theme: KeyboardArtworkColors, background: Int?, selected: Int?, label: Int?): Triple<Int, Int, Int> {
            val bg = background?.let { KeyboardContrast.opaqueOver(it, theme.popup) } ?: theme.popup
            val highlight = selected?.let { KeyboardContrast.opaqueOver(it, bg) } ?: theme.selected
            val ink = label?.takeIf { contrast(it, bg) >= 4.5 } ?: contrastText(bg)
            val checked = if (contrast(ink, highlight) >= 4.5) highlight else {
                val adjusted = ColorUtils.blendARGB(highlight, bg, .85f)
                if (contrast(ink, adjusted) >= 4.5) adjusted else bg
            }
            return Triple(bg, checked, ink)
        }
    }
}

/** The frame stays fixed while the content above it changes between input states. */
internal class KeyboardArtworkDrawing {
    private val drawing = KeycapDrawing()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    fun draw(canvas: Canvas, bounds: RectF, artwork: KeyboardArtwork, bitmap: Bitmap?, colors: KeyboardArtworkColors,
             header: Float, footer: Float, fade: Float) {
        if (bounds.isEmpty) return
        paint.color = colors.base
        canvas.drawRect(bounds, paint)
        drawing.geometry(bounds, null, 0f)
        drawing.fill(canvas, artwork.background, bitmap, colors.base)
        if (header > 0f) {
            val edge = (bounds.top + header).coerceAtMost(bounds.bottom)
            paint.color = colors.scrim
            canvas.drawRect(bounds.left, bounds.top, bounds.right, edge, paint)
            if (edge < bounds.bottom) gradient(canvas, bounds, edge, (edge + fade).coerceAtMost(bounds.bottom),
                colors.scrim, colors.scrim and 0xffffff)
        }
        if (footer > 0f) {
            val edge = (bounds.bottom - footer).coerceAtLeast(bounds.top)
            paint.color = colors.scrim
            canvas.drawRect(bounds.left, edge, bounds.right, bounds.bottom, paint)
            if (edge > bounds.top) gradient(canvas, bounds, (edge - fade).coerceAtLeast(bounds.top), edge,
                colors.scrim and 0xffffff, colors.scrim)
        }
    }

    private fun gradient(canvas: Canvas, bounds: RectF, top: Float, bottom: Float, start: Int, end: Int) {
        if (bottom <= top) return
        paint.color = Color.WHITE
        paint.shader = LinearGradient(0f, top, 0f, bottom, start, end, Shader.TileMode.CLAMP)
        canvas.drawRect(bounds.left, top, bounds.right, bottom, paint)
        paint.shader = null
    }

    companion object {
        const val FADE_DP = 16f
        const val FOOTER_DP = 12f
    }
}
