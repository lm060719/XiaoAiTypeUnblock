package io.mo.xatype.hooks

/** Every translucent native background needs blur before its first visible frame. */
internal object GlassTransitionPolicy {
    fun usesCompositor(enabled: Boolean, backgroundType: Int, opacity: Int, blurRadius: Int): Boolean =
        enabled && backgroundType == 0 && opacity.coerceIn(0, 100) < 100 && blurRadius > 0

    /** The main IME surface is hidden/moved by WM after its exit animation.
     * Ancestor View visibility can change before that animation finishes.
     * Popups still follow their own hierarchy visibility.
     */
    fun showSurface(popup: Boolean, materialVisible: Boolean, hierarchyShown: Boolean,
                    width: Int, height: Int): Boolean =
        width > 0 && height > 0 && materialVisible && (!popup || hierarchyShown)

    /** Only a docked keyboard's glass should survive onWindowHidden for the IME exit animation.
     * Floating/popup keyboards dismiss their own window and must run full teardown immediately.
     */
    fun preserveOnHide(
        styleEnabled: Boolean,
        backgroundType: Int,
        hasArtwork: Boolean,
        popupMaterial: Boolean,
        usesCompositor: Boolean,
        compositorRetained: Boolean
    ): Boolean {
        if (!styleEnabled || backgroundType != 0 || hasArtwork || popupMaterial) return false
        return !usesCompositor || compositorRetained
    }

    /** Avoid re-enabling passBlur or HyperMaterial after the IME window has hidden. */
    fun shouldRefreshMaterial(windowHidden: Boolean, attached: Boolean, inputViewShown: Boolean): Boolean =
        !windowHidden && (attached || inputViewShown)
}
