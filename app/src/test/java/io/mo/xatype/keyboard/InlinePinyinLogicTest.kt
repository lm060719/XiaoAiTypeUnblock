package io.mo.xatype.keyboard

import android.text.InputType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InlinePinyinLogicTest {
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

    @Test fun continuationCoversTypingBackspaceCorrectionAndPartialCommit() {
        assertTrue(InlinePinyinLogic.isContinuation("ni", "nih"))
        assertTrue(InlinePinyinLogic.isContinuation("n", "ni"))
        assertTrue(InlinePinyinLogic.isContinuation("nihao", "niha"))
        assertTrue(InlinePinyinLogic.isContinuation("nihao", "nihao"))
        assertTrue(InlinePinyinLogic.isContinuation("nihaoma", "ma"))
        assertTrue(InlinePinyinLogic.isContinuation("nihao", "hao"))
        assertTrue(InlinePinyinLogic.isContinuation("nihao", "nihaoo"))
        assertFalse(InlinePinyinLogic.isContinuation("apple", "apply"))
        assertFalse(InlinePinyinLogic.isContinuation("hello", "world"))
        assertFalse(InlinePinyinLogic.isContinuation("nihao", "xiexie"))
        assertFalse(InlinePinyinLogic.isContinuation("", "ni"))
        assertFalse(InlinePinyinLogic.isContinuation("n", "nihaoma"))
    }

    @Test fun promoteHasNoRestrictions() {
        assertTrue(InlinePinyinLogic.shouldPromote(0, true, "n"))
        assertTrue(InlinePinyinLogic.shouldPromote(0, true, "ni"))
        assertTrue(InlinePinyinLogic.shouldPromote(0, false, "hello"))
        assertTrue(InlinePinyinLogic.shouldPromote(0, false, "a".repeat(200)))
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

    @Test fun drawCandidateRejectsKeyLabelsAndHanziInPreCheck() {
        assertTrue(InlinePinyinLogic.isDrawCandidate("nihao"))
        assertTrue(InlinePinyinLogic.isDrawCandidate("ni hao"))
        assertTrue(InlinePinyinLogic.isDrawCandidate("n"))
        assertTrue(InlinePinyinLogic.isDrawCandidate("a".repeat(200)))
        assertTrue(InlinePinyinLogic.isDrawCandidate("ni'hao"))
        assertTrue(InlinePinyinLogic.isDrawCandidate("n'"))
        assertTrue(InlinePinyinLogic.isDrawCandidate("xni'haoy", 1, 7))
        assertTrue(InlinePinyinLogic.isDrawCandidate("nihao".toCharArray(), 0, 5))
        assertTrue(InlinePinyinLogic.isDrawCandidate("xnihaoy".toCharArray(), 1, 5))
        assertFalse(InlinePinyinLogic.isDrawCandidate("你好"))
        assertFalse(InlinePinyinLogic.isDrawCandidate("Hello"))
        assertFalse(InlinePinyinLogic.isDrawCandidate(" ni"))
        assertFalse(InlinePinyinLogic.isDrawCandidate("你好世界", 0, 4))
        assertFalse(InlinePinyinLogic.isDrawCandidate("nihao", 0, 99))
        assertFalse(InlinePinyinLogic.isDrawCandidate(null as CharSequence?, 0, 2))
        assertFalse(InlinePinyinLogic.isDrawCandidate("nihao".toCharArray(), 3, 5))
        assertFalse(InlinePinyinLogic.isDrawCandidate("你好".toCharArray(), 0, 2))
    }

    @Test fun everySightingSyncsImmediately() {
        val tracker = InlinePinyinLogic.SequenceTracker()
        assertTrue(tracker.feed("n", 0, 4000))
        assertTrue(tracker.feed("ni", 100, 4000))
        assertTrue(tracker.feed("nih", 200, 4000))
        assertTrue(tracker.feed("niha", 300, 4000))
        assertTrue(tracker.feed("nihao", 400, 4000))
        assertTrue(tracker.feed("niha", 500, 4000))
        assertTrue(tracker.feed("nih", 600, 4000))
        assertTrue(tracker.feed("ni", 700, 4000))
        assertTrue(tracker.feed("n", 800, 4000))
        tracker.reset()
        assertTrue(tracker.feed("n", 0, 4000, false))

        val english = InlinePinyinLogic.SequenceTracker()
        assertTrue(english.feed("hello", 0, 4000))
        assertTrue(english.feed("helloworld", 100, 4000))
    }

    @Test fun hostClearScheduleOnlyWhenOurLettersArePresent() {
        assertTrue(InlinePinyinLogic.shouldScheduleClearOnHostClear(true, false, 2))
        assertTrue(InlinePinyinLogic.shouldScheduleClearOnHostClear(true, false, 1))
        assertFalse(InlinePinyinLogic.shouldScheduleClearOnHostClear(true, false, 0))
        assertFalse(InlinePinyinLogic.shouldScheduleClearOnHostClear(true, true, 2))
        assertFalse(InlinePinyinLogic.shouldScheduleClearOnHostClear(false, false, 2))
    }

    @Test fun categorizeReportsCategoriesOnly() {
        assertEquals("lower+sep", InlinePinyinLogic.categorize("ni'hao"))
        assertEquals("hanzi", InlinePinyinLogic.categorize("你好"))
        assertEquals("lower+upper+digit+hanzi", InlinePinyinLogic.categorize("Ni好1"))
        assertEquals("empty", InlinePinyinLogic.categorize(""))
    }
}
