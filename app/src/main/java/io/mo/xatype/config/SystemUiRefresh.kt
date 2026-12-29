package io.mo.xatype.config

import java.util.concurrent.atomic.AtomicBoolean

/** Collapse repeated navigation callbacks while a provider read is queued or blocked. */
internal class SystemUiRefresh(private val enqueue: (() -> Unit) -> Unit) {
    private val pending = AtomicBoolean()

    fun request(refresh: () -> Unit) {
        if (!pending.compareAndSet(false, true)) return
        enqueue {
            try {
                refresh()
            } finally {
                pending.set(false)
            }
        }
    }
}
