package io.mo.xatype.keyboard18

import org.junit.Assert.*
import org.junit.Test

class SmartReplyGroupedKeysTest {
    companion object {
        fun checkNihao(engine: Keyboard18Engine) {
            val layout = engine.keys
            for (letter in "nihao") {
                val group = layout.groups.single { letter in it }
                val host = layout.hostCode(group)
                assertTrue(Character.isLetterOrDigit(host.toChar()))
                val code = GroupedKeys.engineCode(host, Keyboard18Style.label(group, true))
                assertNull(engine.input(code.toChar()).commit)
            }
            assertEquals(5, engine.raw.length)
            val index = engine.candidates.indexOfFirst { it.text == "你好" }
            assertTrue(layout.title, index >= 0)
            assertEquals("你好", engine.select(index))
        }
    }

    @Test fun everyGroupSurvivesHostClassificationAndRoundTrips() {
        val seen = mutableSetOf<Int>()
        for (layout in GroupedKeys.all) for (group in layout.groups) {
            val host = layout.hostCode(group)
            assertTrue(seen.add(host))
            assertTrue(Character.isLetterOrDigit(host.toChar()))
            val label = Keyboard18Style.label(group, true)
            assertEquals(layout.code(group), GroupedKeys.engineCode(host, label))
            assertEquals(host, GroupedKeys.engineCode(host, host.toChar().toString()))
            for (native in listOf(group.first().code, 39, 44, -8, -2, -1, layout.code(group))) {
                assertEquals(native, GroupedKeys.engineCode(native, label))
            }
        }
    }
}
