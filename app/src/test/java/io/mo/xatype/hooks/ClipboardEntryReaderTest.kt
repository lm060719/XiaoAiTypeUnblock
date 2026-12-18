package io.mo.xatype.hooks

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ClipboardEntryReaderTest {
    interface Flow { val value: Any? }
    class Mutable : Flow { override var value: Any? = null }
    class Wrapper(private val source: Flow) : Flow { override val value get() = source.value }
    class Legacy(source: Mutable) {
        private val entry = Wrapper(source)
        fun suggestion() = entry
    }
    class Modern(source: Mutable) {
        @JvmField val mutable = source
        @JvmField val f = Wrapper(mutable)
    }

    @Test fun followsSuggestionVisibilityAcrossCopiesAndDismissals() {
        val source = Mutable()
        for (monitor in listOf(Legacy(source), Modern(source))) {
            val visible = clipboardEntryReader(monitor.javaClass)
            assertFalse(visible(monitor))
            source.value = Any()
            assertTrue(visible(monitor))
            source.value = null
            assertFalse(visible(monitor))
        }
    }
}
