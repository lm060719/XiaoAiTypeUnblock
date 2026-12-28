package io.mo.xatype.hooks

import io.github.libxposed.api.XposedModule
import io.mo.xatype.config.ConfigManager
import io.mo.xatype.util.HookLifetime
import io.mo.xatype.util.XposedUtils
import kotlin.math.pow

/** HyperOS tints both buttons with the same normal/pressed ColorStateList. */
internal data class BottomIcons(val normal: Int, val pressed: Int) {
    companion object {
        private val linear = DoubleArray(256) {
            val c = it / 255.0
            if (c <= 0.04045) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)
        }

        private fun luminance(color: Int) = 0.2126 * linear[color ushr 16 and 255] +
            0.7152 * linear[color ushr 8 and 255] + 0.0722 * linear[color and 255]

        fun resolve(background: Int, dark: Boolean, preferred: Int?): BottomIcons {
            // Transparent areas show content outside the IME. Estimate it from the active profile.
            val surface = KeyboardContrast.opaqueOver(background, if (dark) 0xff181818.toInt() else -1)
            val base = luminance(surface) + 0.05
            fun readable(color: Int): Boolean {
                val ink = luminance(KeyboardContrast.opaqueOver(color, surface)) + 0.05
                return maxOf(ink, base) >= 3 * minOf(ink, base)
            }
            val fallback = if (1.05 / base > base / 0.05) -1 else 0xff000000.toInt()
            val normal = preferred?.takeIf(::readable) ?: fallback
            val pressed = BackgroundOpacity.argb(normal, 75).takeIf(::readable)
                ?: if (normal != fallback) fallback else normal
            return BottomIcons(normal, pressed)
        }
    }
}

// The modern docked window already paints the surface beneath the HyperOS buttons.
// Reapplying a translucent tint here would composite it twice.
internal fun modernBottomBarOverlay(surface: Int): Int =
    if (surface ushr 24 == 255) surface else 0

internal object SystemBottomBar {
    private val customize by lazy {
        runCatching {
            val injector = Class.forName("android.inputmethodservice.InputMethodServiceInjector")
            val name = "customizeBottomViewColor"
            val method = try {
                injector.getDeclaredMethod(name, java.lang.Boolean.TYPE, Integer.TYPE, Integer.TYPE, Integer.TYPE)
            } catch (_: NoSuchMethodException) {
                // Older builds only expose background customization.
                injector.getDeclaredMethod(name, java.lang.Boolean.TYPE, Integer.TYPE)
            }
            method.apply { isAccessible = true }
        }.getOrNull()
    }

    private data class Style(val background: Int, val icons: BottomIcons)
    @Volatile private var active: Style? = null

    // Modern hosts can re-submit their original palette after the window has been styled.
    fun installModern(module: XposedModule) {
        val method = customize ?: return
        if (method.parameterCount != 4) return
        HookLifetime.onMainCleanup { active = null }
        runCatching {
            module.hook(method).intercept { chain ->
                val style = active
                if (style == null || !ConfigManager.isStyleEnabled() || chain.getArg(0) != true) {
                    chain.proceed()
                } else {
                    chain.proceed(arrayOf<Any>(true, style.background, style.icons.normal, style.icons.pressed))
                }
            }
        }.onFailure { XposedUtils.logWarn(module, "Bottom bar hook unavailable: $it") }
    }

    fun clear() { active = null }

    fun apply(background: Int, icons: BottomIcons) {
        val method = customize ?: return
        if (method.parameterCount == 2) {
            runCatching { method.invoke(null, true, background) }
            return
        }
        active = Style(background, icons)
        runCatching { method.invoke(null, true, background, icons.normal, icons.pressed) }
    }
}
