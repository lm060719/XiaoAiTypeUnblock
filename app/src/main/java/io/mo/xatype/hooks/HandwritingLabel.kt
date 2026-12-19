package io.mo.xatype.hooks

import android.graphics.Canvas
import android.graphics.Paint

internal object HandwritingLabel {
    fun baseline(centerY: Float, text: Paint, readingHeight: Float): Float =
        centerY + (readingHeight - text.ascent() - text.descent()) / 2f

    /** Only the pronunciation is anchored to the first glyph. All candidates share one baseline. */
    fun draw(canvas: Canvas, text: Paint, pinyin: Paint, word: String, reading: String?,
             x: Float, baseline: Float, density: Float) {
        canvas.drawText(word, x, baseline, text)
        if (reading == null) return
        val charWidth = text.measureText(word, 0, Character.charCount(word.codePointAt(0)))
        val center = x - (text.measureText(word) - charWidth) / 2f
        pinyin.textScaleX = 1f
        pinyin.textScaleX = minOf(1f, (charWidth + 24 * density) / pinyin.measureText(reading))
        canvas.drawText(reading, center, baseline + text.ascent() - density - pinyin.descent(), pinyin)
    }
}
