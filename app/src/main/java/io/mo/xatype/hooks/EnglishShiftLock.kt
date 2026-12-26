package io.mo.xatype.hooks

import java.lang.reflect.Method

/** Shift is consumed before the character handler on coroutine-based hosts. */
internal class EnglishShiftLock(handler: Method, private val mode: Method) {
    val dispatch = shiftDispatcher(handler)
    private val callbacks = handler.parameterTypes[1]
    private val advance = callbacks.getDeclaredMethod(when (callbacks.name) {
        "jb.t0" -> "N"
        "fb.n1", "fb.l1", "ie2" -> "O"
        "hb.p1" -> "P"
        else -> error("Unknown Shift callbacks: ${callbacks.name}")
    }).apply { isAccessible = true }
    private val state = callbacks.declaredMethods.single {
        it.parameterCount == 0 && it.returnType.isEnum &&
            it.returnType.enumConstants.map { value -> (value as Enum<*>).name } == listOf("OFF", "ON", "LOCKED")
    }.apply { isAccessible = true }

    // Only promote one-shot uppercase. A second tap has already returned LOCKED to OFF.
    fun afterPress(target: Any) {
        if ((mode.invoke(target) as? Enum<*>)?.name == "ENGLISH" &&
            (state.invoke(target) as? Enum<*>)?.name == "ON") advance.invoke(target)
    }
}

internal fun shiftDispatcher(handler: Method): Method {
    val args = handler.parameterTypes
    if (args.size == 2) return handler
    // 0.2.1788 adds a timing map before the continuation.
    return handler.declaringClass.declaredMethods.single {
        val types = it.parameterTypes
        it.name == "f" && it.returnType == handler.returnType &&
            (types.contentEquals(args) || types.size == 4 && types[0] == args[0] && types[1] == args[1] &&
                types[2] == Map::class.java && types[3] == args.last())
    }
}
