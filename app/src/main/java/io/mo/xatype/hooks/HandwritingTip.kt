package io.mo.xatype.hooks

/** The displayed row and decoder output are separate. Equal words from a later
 * recognition are still a different row and must never inherit this reading. */
internal class HandwritingTip(private val entries: List<*>, private val batch: Any) {
    private var active = true

    fun owns(displayed: Any?, reading: Any?) =
        active && displayed === entries && (reading == null || reading === batch)

    /** Return false once another row or a native handwriting batch takes over. */
    fun refresh(displayed: Any?, reading: Any?, write: (Any?) -> Unit): Boolean {
        if (!active) return false
        if (!owns(displayed, reading)) {
            active = false
            if (reading === batch) write(null)
            return false
        }
        if (reading == null) write(batch)
        return true
    }
}
