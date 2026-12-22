package io.mo.xatype.hooks

internal object TextEditBounds {
    fun height(host: Int, top: Int?, window: Int, fallback: Int): Int {
        if (host <= 0) return 0
        if (top != null && top in 1 until host && (window <= 0 || host - top <= window * 0.8f)) return host - top
        // Cap an unmeasured full-screen root while the IME reports no usable inset.
        return if (window > 0 && host > window * 0.8f) {
            minOf(host, window * 2 / 3, fallback)
        } else host.coerceAtMost(fallback)
    }
}
