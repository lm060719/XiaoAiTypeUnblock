package io.mo.xatype.keyboard

import org.junit.Assert.*
import org.junit.Test

class ShortcutSwipeGestureTest {
    @Test fun `blocked upward backspace stays cancelled even after sliding left`() {
        for (left in listOf(false, true)) {
            val gesture = BackspaceSwipeGesture(blockUp = true, allowLeft = left)
            gesture.move(1f, -3f)
            assertFalse(gesture.blockedUp)
            gesture.move(4f, -12f)
            assertTrue(gesture.blockedUp)
            gesture.move(-50f, 0f)
            assertFalse(gesture.dragging)
            assertEquals(BackspaceSwipeGesture.Release.CANCEL, gesture.release())
        }
    }

    @Test fun `upward block keeps other directions native unless left drag enabled`() {
        for ((x, y) in listOf(0f to 0f, -45f to 0f, 0f to 40f, 33f to -9f)) {
            val gesture = BackspaceSwipeGesture(blockUp = true, allowLeft = false)
            gesture.move(x, y)
            assertFalse(gesture.blockedUp)
            assertEquals(BackspaceSwipeGesture.Release.NATIVE, gesture.release())
        }
        val left = BackspaceSwipeGesture(blockUp = true)
        left.move(-42f, 0f)
        assertEquals(BackspaceSwipeGesture.Release.CLEAR, left.release())
    }

    @Test fun `tap and small hand jitter keep native input`() {
        val gesture = ShortcutSwipeGesture()
        assertFalse(gesture.move(2f, 4f))
        assertEquals(0f, gesture.progress, 0f)
        assertEquals(ShortcutSwipeGesture.Release.NATIVE, gesture.release())
    }
    @Test fun `downward distance continuously crossfades instead of switching at the trigger`() {
        val gesture = ShortcutSwipeGesture()
        val samples = listOf(7f, 12f, 18f, 24f, 30f, 36f, 42f, 48f).map { y ->
            assertTrue(gesture.move(0f, y))
            gesture.progress
        }
        assertTrue(samples.zipWithNext().all { (a, b) -> b > a })
        assertEquals(1f, samples.last(), 0f)
        assertTrue(samples.dropLast(1).all { it > 0f && it < 1f })
        assertEquals(ShortcutSwipeGesture.Release.ACTION, gesture.release())
    }
    @Test fun `sliding back lowers opacity and disarms the release`() {
        val gesture = ShortcutSwipeGesture()
        gesture.move(0f, 48f)
        assertTrue(gesture.armed)
        gesture.move(0f, 20f)
        assertTrue(gesture.progress in 0.1f..0.9f)
        assertFalse(gesture.armed)
        gesture.move(0f, 0f)
        assertEquals(0f, gesture.progress, 0f)
        assertEquals(ShortcutSwipeGesture.Release.CANCEL, gesture.release())
    }
    @Test fun `short downward drags cancel instead of typing a letter`() {
        val gesture = ShortcutSwipeGesture()
        gesture.move(0f, 12f)
        assertEquals(ShortcutSwipeGesture.Release.CANCEL, gesture.release())
    }
    @Test fun `horizontal and upward gestures stay with the native keyboard`() {
        for ((x, y) in listOf(20f to 1f, 0f to -20f)) {
            val gesture = ShortcutSwipeGesture()
            assertFalse(gesture.move(x, y))
            assertFalse(gesture.move(0f, 48f))
            assertEquals(ShortcutSwipeGesture.Release.NATIVE, gesture.release())
        }
    }
    @Test fun `moving sideways out of an active drag cancels the action`() {
        val gesture = ShortcutSwipeGesture()
        gesture.move(0f, 48f)
        gesture.move(60f, 48f)
        assertEquals(0f, gesture.progress, 0f)
        assertEquals(ShortcutSwipeGesture.Release.CANCEL, gesture.release())
    }
    @Test fun `cancel including multitouch can never execute on a later release`() {
        val gesture = ShortcutSwipeGesture()
        gesture.move(0f, 48f)
        gesture.cancel()
        gesture.move(0f, 80f)
        assertEquals(0f, gesture.progress, 0f)
        assertEquals(ShortcutSwipeGesture.Release.CANCEL, gesture.release())
    }
    @Test fun `release executes only once and ignores subsequent movement`() {
        val gesture = ShortcutSwipeGesture()
        gesture.move(0f, 48f)
        assertEquals(ShortcutSwipeGesture.Release.ACTION, gesture.release())
        assertEquals(ShortcutSwipeGesture.Release.CANCEL, gesture.release())
        assertFalse(gesture.move(0f, 60f))
    }
    @Test fun `invalid motion data cancels and overscroll clamps the blend`() {
        val gesture = ShortcutSwipeGesture()
        gesture.move(0f, 1000f)
        assertEquals(1f, gesture.progress, 0f)
        gesture.move(Float.NaN, 20f)
        assertEquals(ShortcutSwipeGesture.Release.CANCEL, gesture.release())
    }

    @Test fun `backspace left swipe arms and clears pending input`() {
        val gesture = BackspaceSwipeGesture()
        assertFalse(gesture.move(-4f, 0f))
        assertTrue(gesture.move(-12f, 2f))
        assertTrue(gesture.dragging)
        assertFalse(gesture.armed)
        assertTrue(gesture.move(-36f, 4f))
        assertTrue(gesture.armed)
        assertEquals(BackspaceSwipeGesture.Release.CLEAR, gesture.release())
        assertEquals(BackspaceSwipeGesture.Release.CANCEL, gesture.release())
    }

    @Test fun `backspace tap and non-left gestures stay native`() {
        val tap = BackspaceSwipeGesture()
        assertFalse(tap.move(-2f, 1f))
        assertEquals(BackspaceSwipeGesture.Release.NATIVE, tap.release())
        for ((x, y) in listOf(16f to 0f, 0f to 16f, 0f to -16f)) {
            val g = BackspaceSwipeGesture()
            assertFalse(g.move(x, y))
            assertFalse(g.move(-48f, 0f))
            assertEquals(BackspaceSwipeGesture.Release.NATIVE, g.release())
        }
    }

    @Test fun `backspace left swipe disarms when sliding back or drifting vertically`() {
        val g = BackspaceSwipeGesture()
        g.move(-40f, 0f)
        assertTrue(g.armed)
        g.move(-10f, 0f)
        assertFalse(g.armed)
        assertEquals(BackspaceSwipeGesture.Release.CANCEL, g.release())

        val drift = BackspaceSwipeGesture()
        drift.move(-40f, 0f)
        drift.move(-40f, 60f)
        assertFalse(drift.armed)
        assertEquals(BackspaceSwipeGesture.Release.CANCEL, drift.release())
    }
}
