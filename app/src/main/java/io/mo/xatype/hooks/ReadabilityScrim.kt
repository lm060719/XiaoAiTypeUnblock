package io.mo.xatype.hooks

import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.LayerDrawable
import android.view.View
import android.view.ViewTreeObserver
import io.mo.xatype.config.ConfigManager
import io.mo.xatype.util.HookLifetime
import io.mo.xatype.keyboard.ToolbarPanelDrawable
import java.util.WeakHashMap

/**
 * A readability tint beneath solid/image backgrounds, or over the native glass
 * tint. Labels, candidates and toolbar icons are drawn above the combined surface.
 */
internal object ReadabilityScrim {
    const val DARK = 0xff121212.toInt()
    const val LIGHT = 0xfff5f5f5.toInt()
    // The Compose candidate row can change without redrawing the underlying material.
    // Observe only attached panels, invalidating the drawable on state transitions.
    private class Foreground(val original: Drawable?, var applied: Drawable?) :
        View.OnAttachStateChangeListener, ViewTreeObserver.OnPreDrawListener {
        private var panel: ToolbarPanelDrawable? = null

        fun watch(view: View, next: ToolbarPanelDrawable?) {
            if (panel != null && next == null) {
                view.removeOnAttachStateChangeListener(this)
                if (view.isAttachedToWindow) onViewDetachedFromWindow(view)
            } else if (panel == null && next != null) {
                view.addOnAttachStateChangeListener(this)
                if (view.isAttachedToWindow) onViewAttachedToWindow(view)
            }
            panel = next
        }

        override fun onViewAttachedToWindow(v: View) {
            v.viewTreeObserver.addOnPreDrawListener(this)
        }

        override fun onViewDetachedFromWindow(v: View) {
            v.viewTreeObserver.removeOnPreDrawListener(this)
        }

        override fun onPreDraw(): Boolean {
            if (!HookLifetime.retired) panel?.let {
                it.setVisible(!KeyboardShortcutsHook.showsSymbols(), false)
                it.showingCandidates = KeyboardShortcutsHook.showsCandidates()
            }
            return true
        }
    }
    private val materials = WeakHashMap<View, Foreground>()

    fun clear() {
        materials.forEach { (view, foreground) ->
            foreground.watch(view, null)
            if (view.foreground === foreground.applied) view.foreground = foreground.original
        }
        materials.clear()
    }

    /** Light labels get a dark scrim and dark labels a light one. */
    fun autoColor(textColor: Int?, surfaceDark: Boolean): Int {
        val lightText = textColor?.let { luma(it) >= 128 } ?: surfaceDark
        return if (lightText) DARK else LIGHT
    }

    /** [base] composited over [scrim] at [percent] opacity (source-over). */
    fun under(base: Int, scrim: Int, percent: Int): Int {
        val sa = (scrim ushr 24) * percent.coerceIn(0, 100) / 100
        if (sa == 0) return base
        val ba = base ushr 24
        val sw = sa * (255 - ba) / 255
        val oa = ba + sw
        if (oa == 0) return base
        fun channel(shift: Int): Int =
            (((base shr shift) and 0xff) * ba + ((scrim shr shift) and 0xff) * sw + oa / 2) / oa
        return (oa shl 24) or (channel(16) shl 16) or (channel(8) shl 8) or channel(0)
    }

    private fun luma(color: Int): Int =
        (299 * ((color shr 16) and 0xff) + 587 * ((color shr 8) and 0xff) + 114 * (color and 0xff)) / 1000

    /** The configured scrim with its alpha applied, or null when disabled. */
    fun current(context: Context): Int? {
        if (!ConfigManager.isStyleEnabled() || !ConfigManager.isScrimEnabled()) return null
        val percent = ConfigManager.getScrimOpacity()
        if (percent == 0) return null
        val custom = parse(ConfigManager.getScrimColor())
        val rgb = custom ?: autoColor(parse(ConfigManager.getTextColor()), surfaceDark(context))
        return BackgroundOpacity.argb(rgb or (0xff shl 24), percent)
    }

    /** Whether the keyboard background reads as dark. */
    fun surfaceDark(context: Context): Boolean = if (ConfigManager.getBgType() == 1) {
        // Matches the automatic label contrast used for solid backgrounds.
        parse(ConfigManager.getBgColor())?.let { luma(it) < 150 } ?: true
    } else {
        (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
    }

    fun apply(context: Context, base: Int): Int =
        current(context)?.let { under(base, it, 100) } ?: base

    /** Glass draws the readability tint over the native tint, exactly once. */
    fun glassColor(base: Int, scrim: Int?): Int =
        scrim?.let { under(it, base, 100) } ?: base

    /** Image backgrounds keep their own alpha; the scrim sits beneath the bitmap. */
    fun behind(context: Context, drawable: Drawable): Drawable =
        current(context)?.let { LayerDrawable(arrayOf(ColorDrawable(it), drawable)) } ?: drawable

    /**
     * The keyboard material's foreground. Dynamic glass: Xiaomi's material
     * apply clears the material background about 20 ms later, so the scrim
     * and optional [glassBase] live here instead. The edge highlight ([GlassRim]) joins it for every
     * background type. The material sits below the key layer, so labels still
     * draw above both.
     */
    fun overlay(material: View, roundBottom: Boolean = false, includeTint: () -> Boolean = { true },
                glassBase: (() -> Int)? = null) {
        fun apply() {
            if (HookLifetime.retired) return
            // The modern host clears background after applying native material. Keep
            // both glass tints here so that clear cannot discard the opacity setting.
            // Legacy hosts draw the native tint on a separate container instead.
            val scrim = if (includeTint() && ConfigManager.isStyleEnabled() && ConfigManager.getBgType() == 0) {
                glassColor(glassBase?.invoke() ?: Color.TRANSPARENT, current(material.context))
                    .takeIf { it ushr 24 != 0 }
            } else null
            val rim = GlassRim.spec(material, roundBottom)
            val existing = material.foreground
            val base = when {
                rim != null -> if (existing is GlassRim.Overlay && existing.matches(scrim, rim)) {
                    existing
                } else GlassRim.Overlay(scrim, rim)
                scrim != null -> ColorDrawable(scrim)
                else -> null
            }
            val theme = if (ConfigManager.isStyleEnabled()) KeyboardThemeRuntime.styles() else null
            val panel = if (theme != null && theme.toolbar.enabled) {
                val density = material.resources.displayMetrics.density
                ToolbarPanelDrawable(theme, density, KeyboardThemeRuntime.headerDp * density,
                    ConfigManager.isDarkAppearance())
            } else null
            material.foreground = when {
                panel == null -> base
                base == null -> panel
                else -> LayerDrawable(arrayOf(base, panel))
            }
            val tracked = materials[material]
            val state = if (tracked != null && existing === tracked.applied) {
                tracked.applied = material.foreground
                tracked
            } else {
                tracked?.watch(material, null)
                Foreground(existing, material.foreground).also { materials[material] = it }
            }
            state.watch(material, panel)
        }
        apply()
        material.postDelayed(::apply, 48L)
    }

    private fun parse(value: String): Int? = value.takeIf { it.isNotBlank() }?.let {
        try {
            Color.parseColor(it)
        } catch (_: Throwable) {
            null
        }
    }
}
