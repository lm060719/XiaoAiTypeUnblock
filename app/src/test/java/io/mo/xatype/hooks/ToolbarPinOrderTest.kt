package io.mo.xatype.hooks

import org.junit.Assert.assertEquals
import org.junit.Test

class ToolbarPinOrderTest {
    private val native = listOf("clipboard", "keyboard_layout")
    private val extras = mapOf("xatype_text_edit" to "edit", "xatype_one_hand" to "hand")

    private val withWrite = extras + ("xatype_handwriting" to "write")

    @Test fun handwritingDefaultsToFirstForExistingUsers() {
        assertEquals(listOf("write") + native,
            ToolbarPinOrder.restore("clipboard,keyboard_layout", native, withWrite, "write") { it })
    }

    @Test fun savedHandwritingPositionOverridesDefaultWithoutDuplicates() {
        assertEquals(listOf("clipboard", "hand", "write", "keyboard_layout"),
            ToolbarPinOrder.restore("clipboard,xatype_one_hand,xatype_handwriting,keyboard_layout,xatype_handwriting",
                native, withWrite, "write") { it })
    }

    @Test fun handwritingCanBeRemovedAndAddedBackAtEnd() {
        assertEquals(native, ToolbarPinOrder.restore("clipboard,keyboard_layout", native, withWrite) { it })
        assertEquals(native + "write", ToolbarPinOrder.restore(
            "clipboard,keyboard_layout,xatype_handwriting", native, withWrite) { it })
        assertEquals(native, ToolbarPinOrder.restore(
            "clipboard,keyboard_layout,xatype_handwriting", native, extras) { it })
    }

    @Test fun keepsBothPinsAndNativeToolsInSavedOrder() {
        assertEquals(listOf("edit", "clipboard", "hand", "keyboard_layout"),
            ToolbarPinOrder.restore("xatype_text_edit,clipboard,xatype_one_hand,keyboard_layout", native, extras) { it })
    }

    @Test fun removedAndDisabledToolsStayOut() {
        assertEquals(native, ToolbarPinOrder.restore("clipboard,xatype_text_edit,keyboard_layout", native,
            extras - "xatype_text_edit") { it })
    }

    @Test fun ignoresDuplicatesAndUnavailableItems() {
        assertEquals(native + "hand", ToolbarPinOrder.restore(
            "clipboard,hidden,keyboard_layout,xatype_one_hand, xatype_one_hand", native, extras) { it })
    }

    @Test fun onlyCustomPins() {
        assertEquals(listOf("hand", "edit"), ToolbarPinOrder.restore(
            "xatype_one_hand,xatype_text_edit", emptyList(), extras) { it })
    }
}
