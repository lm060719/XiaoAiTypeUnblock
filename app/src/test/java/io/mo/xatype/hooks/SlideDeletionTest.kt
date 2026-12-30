package io.mo.xatype.hooks

import android.view.inputmethod.InputConnection
import java.lang.reflect.Proxy
import org.junit.Assert.assertEquals
import org.junit.Test

class SlideDeletionTest {
    private var text = "你好👩‍💻"
    private var selected: String? = null
    private var connected = true

    private fun drag(): SlideDeletion {
        val type = InputConnection::class.java
        val editor = Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { _, method, args ->
            when (method.name) {
                "getTextBeforeCursor" -> text.takeLast(args!![0] as Int)
                "getSelectedText" -> selected
                "deleteSurroundingText" -> { text = text.dropLast(args!![0] as Int); true }
                "commitText" -> { text += args!![0]; true }
                else -> error(method.name)
            }
        } as InputConnection
        return SlideDeletion({ editor.takeIf { connected } }, text, listOf(text.length, 2, 1, 0))
    }

    @Test fun restoreOnlyTheCurrentDragIncludingJoinedEmoji() {
        val drag = drag()
        drag.move(1)
        assertEquals("你好", text)
        drag.move(10)
        assertEquals("", text)
        drag.move(2)
        assertEquals("你", text)
        drag.move(0)
        assertEquals("你好👩‍💻", text)
    }

    @Test fun changedCursorStopsTheDrag() {
        val drag = drag()
        drag.move(1)
        text = "别的内容"
        drag.move(2)
        drag.move(0)
        assertEquals("别的内容", text)
    }

    @Test fun leaveSelectionsAndNewEditorsAlone() {
        val first = drag()
        selected = "好"
        first.move(1)
        assertEquals("你好👩‍💻", text)
        selected = null
        val second = drag()
        second.move(1)
        connected = false
        second.move(0)
        assertEquals("你好", text)
    }

    @Test fun inlineDragKeepsRightSideAndStopsAfterPanelChange() {
        val original = text + "右侧"
        val writes = mutableListOf<Pair<String, Int>>()
        var active = true
        val drag = SlideDeletion.inline(original, text.length, listOf(text.length, 2, 1, 0)) { next, cursor ->
            if (active) writes.add(next to cursor)
            active
        }
        drag.move(1)
        drag.move(3)
        drag.move(0)
        active = false
        drag.move(2)
        active = true
        drag.move(1)
        assertEquals(listOf("你好右侧" to 2, "右侧" to 0, original to text.length), writes)
    }

    @Test fun slideLeftThenBack() {
        assertEquals(listOf(0, 1, 4, 2, 0), listOf(-7f, -18f, -48f, -28f, 2f).map { slideDeleteCount(it, 0f) })
    }

    @Test fun verticalEscapeAndInvalidPositionsCancel() {
        assertEquals(0, slideDeleteCount(-60f, 81f))
        assertEquals(0, slideDeleteCount(Float.NEGATIVE_INFINITY, 0f))
        assertEquals(128, slideDeleteCount(-2000f, 0f))
    }
}
