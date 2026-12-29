package io.mo.xatype.keyboard

import android.text.InputType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InlinePinyinLogicTest {
    @Test fun panelPreviewReplacesOnlyTheSelectionAndTracksBackspace() {
        fun range(a: Int, b: Int = a) = (a.toLong() shl 32) or b.toLong()
        val text = "🙂你好"
        assertEquals("🙂ni'hao你好" to range(8), InlinePinyinLogic.preview(text, range(2), "ni'hao"))
        assertEquals("🙂n你好" to range(3), InlinePinyinLogic.preview(text, range(2), "n"))
        assertEquals("🙂ni" to range(4), InlinePinyinLogic.preview(text, range(4, 2), "ni"))
        for (s in listOf("", "你好", "A", "1")) assertEquals(null, InlinePinyinLogic.preview(text, 0, s))
        assertEquals(null, InlinePinyinLogic.preview(text, range(5), "ni"))
    }

    @Test fun pinyinLikeAcceptsLowercaseSequencesAndSeparatorsOnly() {
        assertTrue(InlinePinyinLogic.isPinyinLike("nihao"))
        assertTrue(InlinePinyinLogic.isPinyinLike("ni'hao"))
        assertTrue(InlinePinyinLogic.isPinyinLike("ni hao"))
        assertTrue(InlinePinyinLogic.isPinyinLike("n"))
        assertTrue(InlinePinyinLogic.isPinyinLike("ni'"))
        assertTrue(InlinePinyinLogic.isPinyinLike("a".repeat(200)))
        for (raw in listOf("", "Hello", "AI", "123", "你好", "ni好", "'ni", "ni  hao", "ni-hao")) {
            assertFalse(raw, InlinePinyinLogic.isPinyinLike(raw))
        }
        assertFalse(InlinePinyinLogic.isPinyinLike(null))
    }

    @Test fun eligibleInputTypesExcludePasswordsAndNonText() {
        assertTrue(InlinePinyinLogic.isEligibleInputType(InputType.TYPE_CLASS_TEXT))
        assertTrue(InlinePinyinLogic.isEligibleInputType(
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE))
        assertTrue(InlinePinyinLogic.isEligibleInputType(
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS))
        assertFalse(InlinePinyinLogic.isEligibleInputType(
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD))
        assertFalse(InlinePinyinLogic.isEligibleInputType(
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD))
        assertFalse(InlinePinyinLogic.isEligibleInputType(
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD))
        assertFalse(InlinePinyinLogic.isEligibleInputType(InputType.TYPE_NULL))
        assertFalse(InlinePinyinLogic.isEligibleInputType(InputType.TYPE_CLASS_NUMBER))
        assertFalse(InlinePinyinLogic.isEligibleInputType(InputType.TYPE_CLASS_PHONE))
    }

    @Test fun hostClearScheduleOnlyWhenOurLettersArePresent() {
        assertTrue(InlinePinyinLogic.shouldScheduleClearOnHostClear(true, false, 2))
        assertTrue(InlinePinyinLogic.shouldScheduleClearOnHostClear(true, false, 1))
        assertFalse(InlinePinyinLogic.shouldScheduleClearOnHostClear(true, false, 0))
        assertFalse(InlinePinyinLogic.shouldScheduleClearOnHostClear(true, true, 2))
        assertFalse(InlinePinyinLogic.shouldScheduleClearOnHostClear(false, false, 2))
    }

    @Test fun onlyMainPinyinCallbackMaySupplyLetters() {
        val main = Any()
        for (label in listOf("a", "hello")) {
            assertEquals(null, InlinePinyinLogic.candidate(main, Any(), "PINYIN", label))
            assertEquals(null, InlinePinyinLogic.candidate(null, null, "PINYIN", label))
            assertEquals("", InlinePinyinLogic.candidate(main, main, "ENGLISH", label))
            assertEquals(label, InlinePinyinLogic.candidate(main, main, "PINYIN", label))
        }
        assertEquals("ni", InlinePinyinLogic.candidate(main, main, "T9", "ni"))
        assertEquals("", InlinePinyinLogic.candidate(main, main, "PINYIN", "你好"))
    }

    private fun composing() = InlinePinyinSession(Any(), true).apply { applied(candidate("ni")!!) }

    @Test fun leavingPinyinOrReceivingMixedTextClearsOnlyOurExistingLetters() {
        val main = Any()
        for ((mode, input) in listOf("ENGLISH" to "", "ENGLISH" to "hello",
            "PINYIN" to "你hao", "T9" to "你hao")) {
            val session = composing()
            fun refresh(sender: Any) =
                InlinePinyinLogic.candidate(main, sender, mode, input)?.let(session::candidate)

            assertEquals(null, refresh(Any()))
            val clear = refresh(main)!!
            assertEquals("", clear.text)
            session.applied(clear)
            assertEquals(null, refresh(main))
            assertEquals("ni", session.candidate("ni")!!.text)
        }
    }

    @Test fun nextCandidateEvenIfIdenticalCancelsDelayedClear() {
        for (next in listOf("ni", "nin")) {
            val session = composing()
            val clear = session.clear()!!
            session.candidate(next)?.let(session::applied)
            assertFalse(session.valid(clear, session.connection))
        }
    }

    @Test fun commitAndHostCompositionInvalidateQueuedWrites() {
        for (host in listOf(false, true)) {
            val session = composing()
            val clear = session.clear()!!
            session.hostEdit(host)
            assertFalse(session.valid(clear, session.connection))
            assertEquals(null, session.clear())
            assertEquals(!host, session.candidate("ma") != null)
        }
    }

    @Test fun oldSessionCannotWriteEvenWhenConnectionIsReused() {
        for (text in listOf("", "hao")) {
            val old = composing()
            val pending = old.candidate(text)!!
            assertFalse(old.valid(pending, Any()))
            val next = InlinePinyinSession(old.connection, true)
            next.candidate("n")
            next.candidate("ni")
            assertFalse(next.valid(pending, old.connection))
        }
    }

    @Test fun swallowedFinishReturnsBooleanAndClearsOnlyOnce() {
        val session = composing()
        val clear = session.clear()!!
        assertEquals(true, InlinePinyinLogic.interceptClear({ true }, { error("must not finish") }))
        assertTrue(session.valid(clear, session.connection))
        session.applied(clear)
        assertEquals(null, session.clear())
        assertEquals(false, InlinePinyinLogic.interceptClear({ false }, { false }))
    }

    @Test fun subtypeRoundTripRechecksEditor() {
        val text = InputType.TYPE_CLASS_TEXT
        assertTrue(InlinePinyinLogic.eligible(text, "zh-CN"))
        assertFalse(InlinePinyinLogic.eligible(text, "en_US"))
        assertFalse(InlinePinyinLogic.eligible(text, "en-GB"))
        assertTrue(InlinePinyinLogic.eligible(text, "zh_CN"))
        assertFalse(InlinePinyinLogic.eligible(text or InputType.TYPE_TEXT_VARIATION_PASSWORD, "zh"))
    }
}
