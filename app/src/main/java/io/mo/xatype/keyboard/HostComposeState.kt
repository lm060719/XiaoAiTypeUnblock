package io.mo.xatype.keyboard

import io.mo.xatype.compat.KeyboardAbi
import io.mo.xatype.compat.abiField
import io.mo.xatype.compat.abiMethod
import java.lang.reflect.Method

/** State must belong to the IME's Compose runtime for its snapshot observer to see reads. */
internal class HostComposeState private constructor(
    private val factory: Method,
    private val policy: Any?,
    private val getter: Method,
    private val setter: Method
) {
    constructor(abi: KeyboardAbi) : this(
        abi.namedMethods("s0.d", "R").single(),
        if (abi.hasType("s0.o0")) abi.type("s0.o0").abiField(abi, "f").get(null) else null,
        abi.type("s0.h2").abiMethod(abi, "getValue"),
        abi.type("s0.v0").abiMethod(abi, "setValue", Any::class.java)
    )

    // The legacy na.m.w palette predates the resolved keyboard ABI.
    constructor(loader: ClassLoader) : this(
        loader.loadClass("s0.d").getDeclaredMethod("R", Any::class.java),
        null,
        loader.loadClass("s0.h2").getMethod("getValue"),
        loader.loadClass("s0.v0").getMethod("setValue", Any::class.java)
    )

    fun create(initial: Any?): Any = checkNotNull(
        if (factory.parameterCount == 1) factory.invoke(null, initial)
        else factory.invoke(null, initial, policy)
    )

    fun read(state: Any): Any? = getter.invoke(state)
    fun write(state: Any, value: Any?) { setter.invoke(state, value) }
}
