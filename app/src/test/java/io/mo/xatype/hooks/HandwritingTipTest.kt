package io.mo.xatype.hooks

import org.junit.Assert.*
import org.junit.Test

class HandwritingTipTest {
    private val row = listOf("人", "八", "入")
    private val batch = Any()
    private val tip = HandwritingTip(row, batch)

    @Test fun restoresClearedReadingWhileTheSameRowIsShown() {
        assertTrue(tip.owns(row, batch))
        assertTrue(tip.refresh(row, batch) { fail("unchanged reading") })
        var reading: Any? = null
        assertTrue(tip.refresh(row, reading) { reading = it })
        assertSame(batch, reading)
        assertTrue(tip.refresh(row, reading) { fail("duplicate write") })
    }

    @Test fun equalReplacementRowEndsOwnershipAndClearsOnlyOurTip() {
        var reading: Any? = batch
        assertFalse(tip.refresh(row.toList(), reading) { reading = it })
        assertNull(reading)
        assertFalse(tip.refresh(row, null) { fail("stale reading") })
        assertFalse(tip.owns(row, null))
    }

    @Test fun nativeReadingTakesPriorityEvenBeforeTheRowChanges() {
        assertFalse(tip.refresh(row, Any()) { fail("native reading overwritten") })
        assertFalse(tip.refresh(row, null) { fail("old reading restored") })
    }
}
