package io.mo.xatype.hooks

import io.github.libxposed.api.XposedModule
import io.mo.xatype.compat.HostSymbols
import io.mo.xatype.compat.KeyboardAbi
import io.mo.xatype.config.ConfigManager
import io.mo.xatype.keyboard.HostComposeState
import io.mo.xatype.util.XposedUtils

/** The host reuses its composition across editors, even when the app overrides night mode. */
internal object KeyboardPaletteState {
    private class Binding(val states: HostComposeState) {
        var mode = ConfigManager.appDarkOverride()
        val snapshot = states.create(mode)
    }

    private var binding: Binding? = null

    fun install(module: XposedModule, loader: ClassLoader, modern: Boolean) {
        binding = runCatching {
            Binding(if (modern) HostComposeState(KeyboardAbi.require(loader, HostSymbols.KEYBOARD_SWIPE))
                    else HostComposeState(loader))
        }.onFailure { XposedUtils.logWarn(module, "Keyboard palette observation unavailable: $it") }
            .getOrNull()
    }

    // Read even for the default mode so entering an overridden app invalidates these scopes.
    fun observe() {
        binding?.let { it.states.read(it.snapshot) }
    }

    fun sync() {
        val current = binding ?: return
        val mode = ConfigManager.appDarkOverride()
        if (mode == current.mode) return
        current.states.write(current.snapshot, mode)
        current.mode = mode
    }
}
