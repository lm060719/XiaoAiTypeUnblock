package io.mo.xatype.hooks

import android.os.SystemClock
import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.inputmethod.InputConnection

/**
 * Stateful cursor movement, selection extension, and clipboard actions for [TextEditPanel].
 * Works through standard [InputConnection] calls so it behaves consistently across editors.
 */
internal class TextEditController {
    enum class Direction(val keyCode: Int) {
        UP(KeyEvent.KEYCODE_DPAD_UP),
        DOWN(KeyEvent.KEYCODE_DPAD_DOWN),
        LEFT(KeyEvent.KEYCODE_DPAD_LEFT),
        RIGHT(KeyEvent.KEYCODE_DPAD_RIGHT)
    }

    var selecting: Boolean = false
        private set

    fun reset() {
        selecting = false
    }

    fun toggleSelection() {
        selecting = !selecting
    }

    fun hasSelection(connection: InputConnection?): Boolean {
        if (connection == null) return false
        return runCatching { !connection.getSelectedText(0).isNullOrEmpty() }.getOrDefault(false)
    }

    fun move(connection: InputConnection, direction: Direction) {
        connection.finishComposingText()
        if (selecting) {
            sendShiftedKey(connection, direction.keyCode)
        } else {
            sendKey(connection, direction.keyCode)
        }
    }

    fun moveLineBoundary(connection: InputConnection, end: Boolean) {
        connection.finishComposingText()
        // Only the editor knows where soft-wrapped lines start and end.
        val keyCode = if (end) KeyEvent.KEYCODE_MOVE_END else KeyEvent.KEYCODE_MOVE_HOME
        if (selecting) sendShiftedKey(connection, keyCode) else sendKey(connection, keyCode)
    }

    fun selectAll(connection: InputConnection) {
        connection.finishComposingText()
        connection.performContextMenuAction(android.R.id.selectAll)
        selecting = false
    }

    fun backspace(connection: InputConnection) {
        connection.finishComposingText()
        sendKey(connection, KeyEvent.KEYCODE_DEL)
        selecting = false
    }

    fun copy(connection: InputConnection): Boolean {
        connection.finishComposingText()
        val ok = connection.performContextMenuAction(android.R.id.copy)
        selecting = false
        return ok
    }

    fun cut(connection: InputConnection): Boolean {
        connection.finishComposingText()
        val ok = connection.performContextMenuAction(android.R.id.cut)
        selecting = false
        return ok
    }

    fun paste(connection: InputConnection): Boolean {
        connection.finishComposingText()
        val ok = connection.performContextMenuAction(android.R.id.paste)
        selecting = false
        return ok
    }

    private fun sendKey(connection: InputConnection, keyCode: Int) {
        val downTime = SystemClock.uptimeMillis()
        val flags = KeyEvent.FLAG_SOFT_KEYBOARD or KeyEvent.FLAG_KEEP_TOUCH_MODE
        connection.sendKeyEvent(
            KeyEvent(downTime, downTime, KeyEvent.ACTION_DOWN, keyCode, 0, 0,
                KeyCharacterMap.VIRTUAL_KEYBOARD, 0, flags)
        )
        connection.sendKeyEvent(
            KeyEvent(downTime, SystemClock.uptimeMillis(), KeyEvent.ACTION_UP, keyCode, 0, 0,
                KeyCharacterMap.VIRTUAL_KEYBOARD, 0, flags)
        )
    }

    private fun sendShiftedKey(connection: InputConnection, keyCode: Int) {
        val downTime = SystemClock.uptimeMillis()
        val meta = KeyEvent.META_SHIFT_ON or KeyEvent.META_SHIFT_LEFT_ON
        val flags = KeyEvent.FLAG_SOFT_KEYBOARD or KeyEvent.FLAG_KEEP_TOUCH_MODE
        connection.sendKeyEvent(
            KeyEvent(downTime, downTime, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_SHIFT_LEFT, 0, meta,
                KeyCharacterMap.VIRTUAL_KEYBOARD, 0, flags)
        )
        connection.sendKeyEvent(
            KeyEvent(downTime, SystemClock.uptimeMillis(), KeyEvent.ACTION_DOWN, keyCode, 0, meta,
                KeyCharacterMap.VIRTUAL_KEYBOARD, 0, flags)
        )
        connection.sendKeyEvent(
            KeyEvent(downTime, SystemClock.uptimeMillis(), KeyEvent.ACTION_UP, keyCode, 0, meta,
                KeyCharacterMap.VIRTUAL_KEYBOARD, 0, flags)
        )
        connection.sendKeyEvent(
            KeyEvent(downTime, SystemClock.uptimeMillis(), KeyEvent.ACTION_UP, KeyEvent.KEYCODE_SHIFT_LEFT, 0, 0,
                KeyCharacterMap.VIRTUAL_KEYBOARD, 0, flags)
        )
    }
}
