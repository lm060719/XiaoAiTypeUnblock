package io.mo.xatype.hooks

import android.graphics.Canvas
import android.graphics.Paint

internal object HandwritingLabel {
    /** The word stays centered in its hit box. Only its first glyph anchors the pronunciation. */
    fun draw(canvas: Canvas, text: Paint, pinyin: Paint, word: String, reading: String,
             x: Float, baseline: Float, density: Float) {
        val rise = pinyin.descent() - pinyin.ascent() + density
        val wordY = baseline + rise / 2f
        val charWidth = text.measureText(word, 0, Character.charCount(word.codePointAt(0)))
        val center = x - (text.measureText(word) - charWidth) / 2f
        pinyin.textScaleX = 1f
        pinyin.textScaleX = minOf(1f, (charWidth + 24 * density) / pinyin.measureText(reading))
        canvas.drawText(reading, center, wordY + text.ascent() - density - pinyin.descent(), pinyin)
        canvas.drawText(word, x, wordY, text)
    }
}
