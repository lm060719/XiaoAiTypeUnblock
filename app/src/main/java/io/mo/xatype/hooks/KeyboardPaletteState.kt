package io.mo.xatype.hooks

import android.os.Handler
import android.os.Looper
import io.github.libxposed.api.XposedModule
import io.mo.xatype.compat.HostSymbols
import io.mo.xatype.compat.KeyboardAbi
import io.mo.xatype.config.ConfigManager
import io.mo.xatype.keyboard.HostComposeState
import io.mo.xatype.util.XposedUtils
import io.mo.xatype.util.HookLifetime

/** The host reuses its composition across editors, even when the app overrides night mode. */
internal object KeyboardPaletteState {
    private class Binding(val states: HostComposeState) {
        var palette = ConfigManager.paletteState()
        val snapshot = states.create(palette)
        val minimal = states.create(KeyboardPositionsHook.minimalDark)
    }

    private var binding: Binding? = null

    fun install(module: XposedModule, loader: ClassLoader, modern: Boolean) {
        binding = runCatching {
            Binding(if (modern) HostComposeState(KeyboardAbi.require(loader, HostSymbols.KEYBOARD_SWIPE))
                    else HostComposeState(KeyboardAbi.binding(loader, HostSymbols.LEGACY_APPEARANCE)))
        }.onFailure { XposedUtils.logWarn(module, "Keyboard palette observation unavailable: $it") }
            .getOrNull()
        if (binding != null) {
            // Skin assets finish loading on a worker, sometimes after the keyboard opens.
            val main = Handler(Looper.getMainLooper())
            ConfigManager.onThemesUpdated = {
                main.post { if (!HookLifetime.retired) sync() }
            }
            HookLifetime.onMainCleanup { ConfigManager.onThemesUpdated = null }
        }
    }

    // Read even for the default mode so entering an overridden app invalidates these scopes.
    fun observe() {
        binding?.let { it.states.read(it.snapshot) }
    }

    var onMinimalChanged: (() -> Unit)? = null

    fun observeMinimal() {
        binding?.let { it.states.read(it.minimal) }
    }

    fun syncMinimal() {
        val current = binding ?: return
        val dark = KeyboardPositionsHook.minimalDark
        if (current.states.read(current.minimal) == dark) return
        current.states.write(current.minimal, dark)
        onMinimalChanged?.invoke()
    }

    fun sync() {
        val current = binding ?: return
        val palette = ConfigManager.paletteState()
        if (palette == current.palette) return
        current.states.write(current.snapshot, palette)
        current.palette = palette
    }
}
