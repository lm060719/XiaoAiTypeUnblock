package io.mo.xatype.keyboard

/** Only a docked, full-width MAIN row shares the material's top edge and width. */
internal enum class ToolbarSurface {
    NONE, TOP_ONLY, PANEL;

    companion object {
        inline fun resolve(mode: String?, floating: Boolean, oneHand: Boolean,
                           occupied: () -> Boolean): ToolbarSurface = when {
            mode != "MAIN" || floating || oneHand -> NONE
            occupied() -> TOP_ONLY
            else -> PANEL
        }
    }
}
