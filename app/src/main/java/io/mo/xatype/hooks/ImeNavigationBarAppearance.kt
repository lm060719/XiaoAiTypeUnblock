package io.mo.xatype.hooks

import android.annotation.SuppressLint
import android.view.Window
import androidx.annotation.RequiresApi

// WindowInsetsController defines these background flags internally, outside the public SDK.
private const val APPEARANCE_OPAQUE_NAVIGATION_BARS = 1 shl 1
private const val APPEARANCE_SEMI_TRANSPARENT_NAVIGATION_BARS = 1 shl 6
internal const val NAV_BAR_BACKGROUND_APPEARANCE_MASK =
    APPEARANCE_OPAQUE_NAVIGATION_BARS or APPEARANCE_SEMI_TRANSPARENT_NAVIGATION_BARS

@RequiresApi(30)
@SuppressLint("WrongConstant")
internal fun Window.clearNavigationBarBackgroundAppearance() {
    insetsController?.setSystemBarsAppearance(0, NAV_BAR_BACKGROUND_APPEARANCE_MASK)
}
