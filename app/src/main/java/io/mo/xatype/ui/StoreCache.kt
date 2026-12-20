package io.mo.xatype.ui

import java.util.concurrent.ExecutionException
import java.util.concurrent.FutureTask

/** Call get on an IO thread. Concurrent requests for a key share one load. */
internal class StoreCache<K, V : Any>(
    private val limit: Int,
    private val ttlMillis: Long,
    private val weight: (V) -> Int = { 1 },
    private val now: () -> Long = { System.nanoTime() / 1_000_000 }
) {
    private class Entry<V>(val value: V, val expires: Long, val size: Int)
    private val entries = LinkedHashMap<K, Entry<V>>(16, .75f, true)
    private val pending = mutableMapOf<K, FutureTask<V>>()
    private var used = 0

    @Synchronized
    fun peek(key: K): V? {
        val entry = entries[key] ?: return null
        if (now() < entry.expires) return entry.value
        entries.remove(key)
        used -= entry.size
        return null
    }

    fun get(key: K, load: () -> V): V {
        val task = synchronized(this) {
            peek(key)?.let { return it }
            pending.getOrPut(key) { FutureTask { load() } }
        }
        task.run()
        val value = try {
            task.get()
        } catch (e: ExecutionException) {
            synchronized(this) { pending.remove(key, task) }
            throw e.cause ?: e
        }
        synchronized(this) {
            // A mutation may have invalidated the request while it was running.
            if (pending.remove(key, task)) {
                val size = weight(value)
                if (size <= limit) {
                    entries[key] = Entry(value, now() + ttlMillis, size)
                    used += size
                    val oldest = entries.values.iterator()
                    while (used > limit) {
                        used -= oldest.next().size
                        oldest.remove()
                    }
                }
            }
        }
        return value
    }

    @Synchronized
    fun removeMatching(matches: (K) -> Boolean) {
        pending.keys.removeAll(matches)
        val iterator = entries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            if (matches(entry.key)) {
                used -= entry.value.size
                iterator.remove()
            }
        }
    }

    @Synchronized
    fun clear() {
        entries.clear()
        pending.clear()
        used = 0
    }
}
