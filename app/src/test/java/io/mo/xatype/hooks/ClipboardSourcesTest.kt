package io.mo.xatype.hooks

import io.mo.xatype.keyboard.ClipboardSourcePosition
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ClipboardSourcesTest {
    @Test fun sourcePositionDefaultsToTopLeftAndSupportsAllFourCorners() {
        assertEquals(ClipboardSourcePosition.TOP_LEFT, ClipboardSourcePosition.resolve(-1))
        assertEquals(ClipboardSourcePosition.TOP_LEFT, ClipboardSourcePosition.resolve(4))
        val positions = (0..3).map { ClipboardSourcePosition.resolve(it) }
        assertEquals(listOf("左上", "右上", "右下", "左下"), positions.map { it.title })
        assertEquals(listOf(false, true, true, false), positions.map { it.right })
        assertEquals(listOf(false, false, true, true), positions.map { it.bottom })
    }

    @Test fun sourceAndTextAreCombined() {
        val readings = mapOf('小'.code to "xiao", '米'.code to "mi")
        assertTrue(clipboardRecordMatches("a", "a", "小米", "xm") { readings })
        assertFalse(clipboardRecordMatches("a", "b", "小米", "xm") { error("must skip") })
        assertFalse(clipboardRecordMatches("a", "a", "小米", "xyz") { readings })
        assertTrue(clipboardRecordMatches(null, "remote", "file", "") { emptyMap() })
        assertTrue(clipboardRecordMatches("", "", "old", "") { emptyMap() })
        assertFalse(clipboardRecordMatches("", "remote", "text", "") { emptyMap() })
    }

    @Test fun onlyNewNonSensitiveRemoteEventsQualify() {
        assertTrue(remoteTextAllowed("universalClipData", 10, 11, false))
        assertFalse(remoteTextAllowed("universalClipData", 11, 11, false))
        assertFalse(remoteTextAllowed("universalClipData", 10, 11, true))
        assertFalse(remoteTextAllowed("universalClipData", 10, 0, false))
        assertFalse(remoteTextAllowed("local", 10, 11, false))
        assertFalse(remoteTextAllowed(null, 10, 11, false))
    }

    @Test fun oldAndNewSourceRecordsResolveToTheSamePackage() {
        assertTrue(clipboardSourcePackage("~com.example") == "com.example")
        assertTrue(clipboardSourcePackage("com.example") == "com.example")
    }
}
