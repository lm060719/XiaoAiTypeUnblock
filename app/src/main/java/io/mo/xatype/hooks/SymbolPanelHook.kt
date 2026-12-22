package io.mo.xatype.hooks

import io.github.libxposed.api.XposedModule
import io.mo.xatype.compat.DataClassLabels
import io.mo.xatype.compat.ModernKeyboardProfile
import io.mo.xatype.config.ConfigManager
import io.mo.xatype.keyboard.SymbolColor
import io.mo.xatype.util.XposedUtils

/** The symbol grid and category rail consume the same KeyboardColors instance. */
internal class SymbolPanelHook private constructor(
    private val module: XposedModule,
    private val type: Class<*>,
    private val profile: ModernKeyboardProfile
) {
    private val composer = ThreadLocal<Any>()
    private val copy by lazy { DataClassLabels.copier(type) }
    private val divider by lazy { DataClassLabels.resolve(type)["dividerColor"] }
    private var failed = false

    fun palette(caller: Any?, original: Any): Any? {
        if (caller == null || composer.get() !== caller || failed) return null
        // Only the root lookup belongs to us. Nested composables may read the shared palette.
        composer.remove()
        return runCatching {
            val colors = KeyboardThemeRuntime.styles().symbolColors
            if (colors.isEmpty()) return null
            val result = copy(original)
            for ((role, color) in colors) {
                val name = if (role == SymbolColor.DIVIDER) divider ?: continue else profile.palette(role.field)
                type.getDeclaredField(name).apply { isAccessible = true }.setLong(result, color.toLong() shl 32)
            }
            result
        }.onFailure {
            failed = true
            XposedUtils.logWarn(module, "Symbol palette unavailable: $it")
        }.getOrNull()
    }

    companion object {
        // R8 merges unrelated Compose lambdas. Check both the palette and the captured
        // symbol state before intercepting the accessor for this composition.
        private data class Target(val owner: String, val method: String, val state: String)

        fun install(module: XposedModule, loader: ClassLoader, profile: ModernKeyboardProfile, type: Class<*>): SymbolPanelHook? {
            val targets = when (type.name) {
                "ma.k" -> listOf(Target("z9.c3", "m", "w5.i"))
                "va.j" -> listOf(Target("ja.u4", "n", "w5.i"))
                "ra.j" -> listOf(Target("fa.d5", "n", "r5.i"), Target("fa.j5", "n", "r5.i"))
                "ta.j" -> listOf(Target("ha.h5", "m", "r5.i"))
                "hq2" -> listOf(Target("ae5", "m", "d86"))
                else -> return null
            }
            val hook = SymbolPanelHook(module, type, profile)
            for (target in targets) {
                val owner = XposedUtils.findClass(target.owner, loader) ?: continue
                val method = owner.declaredMethods.singleOrNull {
                    it.name == target.method && it.parameterTypes.contentEquals(arrayOf(Any::class.java, Any::class.java))
                } ?: continue
                val state = Class.forName(target.state, false, loader)
                val captures = owner.declaredFields.filter { it.type == Any::class.java }.onEach { it.isAccessible = true }
                if (captures.size != 4) continue
                module.hook(method).intercept { chain ->
                    if (captures.none { state.isInstance(it.get(chain.thisObject)) } || !ConfigManager.isStyleEnabled())
                        return@intercept chain.proceed()
                    val previous = hook.composer.get()
                    hook.composer.set(chain.getArg(0))
                    try {
                        chain.proceed()
                    } finally {
                        if (previous == null) hook.composer.remove() else hook.composer.set(previous)
                    }
                }
            }
            return hook
        }
    }
}
