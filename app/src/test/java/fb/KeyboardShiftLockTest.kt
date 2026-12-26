@file:Suppress("UNUSED_PARAMETER", "ClassName")

package fb

import io.mo.xatype.hooks.KeyboardShiftLock
import io.mo.xatype.hooks.shiftDispatcher
import org.junit.Assert.assertEquals
import org.junit.Test

// Match the callback ABI of 0.2.1358.
internal class n1 {
    enum class Mode { ENGLISH, PINYIN }
    enum class Shift { OFF, ON, LOCKED }
    var language = Mode.ENGLISH
    var shift = Shift.OFF
    fun O() { shift = Shift.entries[(shift.ordinal + 1) % 3] }
}

class KeyboardShiftLockTest {
    private class Legacy {
        fun c(key: String, callbacks: n1) = callbacks.O()
    }
    private class CoroutineHost {
        fun c(key: String, callbacks: n1, continuation: Any): Any = Unit
        fun f(key: String, callbacks: n1, continuation: Any): Any = callbacks.O()
    }
    private class TimedHost {
        fun c(key: String, callbacks: n1, continuation: Any): Any = Unit
        fun f(key: String, callbacks: n1, timing: Map<String, Long>, continuation: Any): Any = callbacks.O()
    }

    @Test fun selectsDispatcherInsteadOfCharacterBranch() {
        for ((type, name) in listOf(Legacy::class.java to "c", CoroutineHost::class.java to "f",
            TimedHost::class.java to "f")) {
            assertEquals(name, shiftDispatcher(type.declaredMethods.single { it.name == "c" }).name)
        }
    }

    @Test fun oneTapLocksNextTapUnlocksInEnglishAndChinese() {
        val host = CoroutineHost()
        val callbacks = n1()
        val lock = KeyboardShiftLock(host.javaClass.declaredMethods.single { it.name == "c" })
        fun press() {
            lock.dispatch.invoke(host, "SHIFT", callbacks, Unit)
            lock.afterPress(callbacks)
        }
        for (language in n1.Mode.entries) {
            callbacks.language = language
            press()
            assertEquals(language.name, n1.Shift.LOCKED, callbacks.shift)
            press()
            assertEquals(language.name, n1.Shift.OFF, callbacks.shift)
        }
    }
}
