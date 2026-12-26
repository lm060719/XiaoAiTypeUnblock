package io.mo.xatype.hooks

internal object ToolbarPinOrder {
    fun <T : Any> withFixedPin(items: List<T>, pin: T): List<T> =
        listOf(pin) + items.filterNot { it == pin }

    fun <T : Any> restore(raw: String, native: List<T>, extras: Map<String, T>, id: (T) -> String): List<T> {
        val remaining = native.associateBy(id).toMutableMap()
        remaining.putAll(extras)
        val result = raw.split(',').mapNotNull { remaining.remove(it.trim()) }.toMutableList()
        result.addAll(native.filter { id(it) in remaining && id(it) !in extras })
        return result
    }
}
