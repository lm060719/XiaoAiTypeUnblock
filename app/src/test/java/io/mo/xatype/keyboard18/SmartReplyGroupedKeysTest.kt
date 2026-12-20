package io.mo.xatype.keyboard18

import org.junit.Assert.*
import org.junit.Test

class SmartReplyGroupedKeysTest {
    private val scope = SmartReplyGroupedKeys()

    companion object {
        fun checkNihao(engine: Keyboard18Engine) {
            val scope = SmartReplyGroupedKeys()
            val layout = engine.keys
            for (letter in "nihao") {
                val code = layout.code(layout.groups.single { letter in it })
                val key = Any()
                scope.dispatch(key, layout, code, "CHAR") {
                    // Simulate the panel committing candidate zero before punctuation.
                    if (engine.raw.isNotEmpty() && !code.toChar().isLetterOrDigit() && !scope.matches(key)) {
                        fail("Premature commit before $letter on ${layout.title}")
                    }
                    assertFalse(scope.matches(Any()))
                    assertNull(engine.input(code.toChar()).commit)
                }
                assertFalse(scope.matches(key))
            }
            assertEquals(5, engine.raw.length)
            val index = engine.candidates.indexOfFirst { it.text == "你好" }
            assertTrue(layout.title, index >= 0)
            assertEquals("你好", engine.select(index))
        }
    }

    @Test fun `native keys and other layouts keep host behavior even in nested calls`() {
        val key = Any()
        val layout = Keyboard18Keys
        val code = layout.code("bn")
        assertThrows(IllegalStateException::class.java) {
            scope.dispatch(key, layout, code, "CHAR") {
                for (other in listOf('a'.code, '1'.code, ','.code, '\''.code, -8, -2, -1, Keyboard14Keys.code("qw"))) {
                    scope.dispatch(key, layout, other, "CHAR") { assertFalse(scope.matches(key)) }
                }
                scope.dispatch(key, layout, code, "BACKSPACE") { assertFalse(scope.matches(key)) }
                assertTrue(scope.matches(key))
                error("Interrupted dispatch")
            }
        }
        assertFalse(scope.matches(key))
    }
}
