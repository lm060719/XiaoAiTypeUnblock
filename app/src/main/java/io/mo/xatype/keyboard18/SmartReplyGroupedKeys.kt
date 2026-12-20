package io.mo.xatype.keyboard18

/** The host shares its punctuation check with translation. Only exempt this AI panel's exact key. */
internal class SmartReplyGroupedKeys {
    private val current = ThreadLocal<Any>()

    fun matches(key: Any?): Boolean = key != null && current.get() === key

    fun <T> dispatch(key: Any, layout: GroupedKeys, code: Int, kind: String, proceed: () -> T): T {
        val previous = current.get()
        if (kind == "CHAR" && layout.group(code) != null) current.set(key) else current.remove()
        try {
            return proceed()
        } finally {
            // A suspended dispatch also returns here. Never carry an exemption across the suspension.
            if (previous == null) current.remove() else current.set(previous)
        }
    }
}
