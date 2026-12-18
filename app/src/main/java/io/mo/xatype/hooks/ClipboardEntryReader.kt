package io.mo.xatype.hooks

import java.lang.reflect.Modifier

/** Resolve once at hook installation. Never read the system clipboard or retain its contents. */
internal fun clipboardEntryReader(monitor: Class<*>): (Any) -> Boolean {
    fun Class<*>.valueGetter() = methods.firstOrNull {
        it.name == "getValue" && it.parameterCount == 0 && !Modifier.isStatic(it.modifiers)
    }
    val accessor = monitor.declaredMethods.singleOrNull {
        it.parameterCount == 0 && !it.returnType.isPrimitive && it.returnType.valueGetter() != null
    }
    if (accessor != null) {
        accessor.isAccessible = true
        val value = accessor.returnType.getMethod("getValue")
        return { value.invoke(accessor.invoke(it)) != null }
    }

    // 0.2.1788 inlines the accessor. The UI reads the read-only flow wrapping
    // the mutable flow on the same monitor. Both expose getValue().
    val flows = monitor.declaredFields.filter {
        !Modifier.isStatic(it.modifiers) && it.type.valueGetter() != null
    }
    val entry = flows.single { wrapper ->
        wrapper.type.declaredFields.any { delegate ->
            !Modifier.isStatic(delegate.modifiers) && delegate.type.valueGetter() != null &&
                flows.any { it != wrapper && delegate.type.isAssignableFrom(it.type) }
        }
    }
    entry.isAccessible = true
    val value = entry.type.getMethod("getValue")
    return { value.invoke(entry.get(it)) != null }
}
