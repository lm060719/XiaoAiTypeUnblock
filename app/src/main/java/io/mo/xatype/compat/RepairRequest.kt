package io.mo.xatype.compat

internal object RepairRequest {
    private val pending = java.util.concurrent.atomic.AtomicReference<String>()

    fun create(): String = java.util.UUID.randomUUID().toString().also { pending.set(it) }
    fun cancel() = pending.set(null)
    fun claim(token: String?): Boolean {
        val expected = pending.get() ?: return false
        return expected == token && pending.compareAndSet(expected, null)
    }

    fun outdated(previous: String?, current: String): Boolean {
        val old = previous?.split(':')?.map { it.toLongOrNull() ?: return false } ?: return false
        val version = current.substringBefore(':').toLongOrNull() ?: return false
        return old.size == 3 && old[0] in 1..version && old[1] >= 0 && old[2] >= 0 && previous != current
    }
}
