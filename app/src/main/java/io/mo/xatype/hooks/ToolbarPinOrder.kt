package io.mo.xatype.hooks

internal object ToolbarPinOrder {
    fun <T : Any> restore(
        raw: String, native: List<T>, extras: Map<String, T>, defaultPin: T? = null, id: (T) -> String
    ): List<T> {
        val remaining = native.associateBy(id).toMutableMap()
        remaining.putAll(extras)
        val result = raw.split(',').mapNotNull { remaining.remove(it.trim()) }.toMutableList()
        result.addAll(native.filter { id(it) in remaining && id(it) !in extras })
        if (defaultPin != null && defaultPin !in result) result.add(0, defaultPin)
        return result
    }
}
