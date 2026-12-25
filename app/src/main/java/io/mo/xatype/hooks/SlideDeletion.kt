package io.mo.xatype.hooks

import android.icu.text.BreakIterator
import android.inputmethodservice.InputMethodService
import android.text.InputType
import android.view.inputmethod.InputConnection
import kotlin.math.abs

internal fun slideDeleteCount(dx: Float, dy: Float): Int =
    if (!dx.isFinite() || !dy.isFinite() || abs(dy) > 80f) 0
    else ((-dx - 8f) / 10f).toInt().coerceIn(0, 128)

/** Keep only this drag's suffix. Stop on an editor change, selection or unexpected cursor text. */
internal class SlideDeletion(
    private val current: () -> InputConnection?,
    private val before: String,
    private val offsets: List<Int>
) {
    private var count = 0
    private var stopped = false

    fun move(requested: Int) {
        val next = requested.coerceIn(0, offsets.lastIndex)
        if (stopped || next == count) return
        stopped = !runCatching {
            val connection = current() ?: return@runCatching false
            val end = offsets[count]
            val start = offsets[next]
            val expected = before.substring((end - maxOf(16, end - start)).coerceAtLeast(0), end)
            if (!connection.getSelectedText(0).isNullOrEmpty() ||
                connection.getTextBeforeCursor(maxOf(1, expected.length), 0)?.toString() != expected)
                return@runCatching false
            if (start < end) connection.deleteSurroundingText(end - start, 0)
            else connection.commitText(before.substring(end, start), 1)
        }.getOrDefault(false)
        if (!stopped) count = next
    }

    companion object {
        fun start(editor: () -> InputMethodService?): SlideDeletion? = runCatching {
            val ime = editor() ?: return null
            val info = ime.currentInputEditorInfo ?: return null
            val type = info.inputType and (InputType.TYPE_MASK_CLASS or InputType.TYPE_MASK_VARIATION)
            if (type == InputType.TYPE_NULL ||
                type == (InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD) ||
                type == (InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD) ||
                type == (InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD) ||
                type == (InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD)) return null
            val connection = ime.currentInputConnection ?: return null
            val before = connection.getTextBeforeCursor(512, 0)?.toString() ?: return null
            val iterator = BreakIterator.getCharacterInstance().apply { setText(before) }
            val offsets = mutableListOf(iterator.last())
            while (offsets.size <= 128) {
                val index = iterator.previous()
                if (index == BreakIterator.DONE || index == 0 && before.length == 512) break
                offsets.add(index)
            }
            SlideDeletion({
                connection.takeIf { editor() === ime && ime.currentInputEditorInfo === info &&
                    ime.currentInputConnection === it }
            }, before, offsets)
        }.getOrNull()
    }
}
