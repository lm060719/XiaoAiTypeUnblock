package io.mo.xatype.hooks

import android.graphics.Path
import android.graphics.RectF
import io.github.libxposed.api.XposedModule
import io.mo.xatype.compat.DataClassLabels
import io.mo.xatype.compat.ModernKeyboardProfile
import io.mo.xatype.config.ConfigManager
import io.mo.xatype.keyboard.ShortcutSwipeHostBridge
import io.mo.xatype.keyboard.SymbolColor
import io.mo.xatype.util.XposedUtils

/** The symbol grid and category rail consume the same KeyboardColors instance. */
internal class SymbolPanelHook private constructor(
    private val module: XposedModule,
    private val type: Class<*>,
    private val profile: ModernKeyboardProfile
) {
    private val composer = ThreadLocal<Any>()
    private val pendingPadding = ThreadLocal<Any>()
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

    // The first four-sided padding in the symbol root surrounds both the rail and grid.
    // Attach inside that padding so the host still measures and handles touches as usual.
    private fun installCorners(loader: ClassLoader) {
        val bridge = ShortcutSwipeHostBridge(loader)
        val current = type.name == "hq2"
        val owner = if (current) "km2" else "androidx.compose.foundation.layout.c"
        val padding = Class.forName(owner, false, loader).getDeclaredMethod(
            if (current) "T" else "k", bridge.modifier,
            Float::class.javaPrimitiveType, Float::class.javaPrimitiveType,
            Float::class.javaPrimitiveType, Float::class.javaPrimitiveType
        )
        module.hook(padding).intercept { chain ->
            val caller = pendingPadding.get() ?: return@intercept chain.proceed()
            pendingPadding.remove()
            val padded = chain.proceed() ?: return@intercept null
            runCatching {
                val view = bridge.view(caller)
                val density = view.resources.displayMetrics.density
                val rtl = view.layoutDirection == android.view.View.LAYOUT_DIRECTION_RTL
                val left = (chain.getArg(if (rtl) 3 else 1) as Float) * density
                val right = (chain.getArg(if (rtl) 1 else 3) as Float) * density
                val top = (chain.getArg(2) as Float) * density
                val bounds = RectF()
                val path = Path()
                val radii = FloatArray(8)
                bridge.drawing(padded) { scope ->
                    val radius = if (ConfigManager.isAppearanceEnabled()) KeyboardSurfaceOutline.radius(view) else 0f
                    bridge.drawBounds(scope, bounds)
                    if (bounds.isEmpty || !symbolCorners(radii, radius, left, top, right)) {
                        bridge.drawContent(scope)
                    } else {
                        path.rewind()
                        path.addRoundRect(bounds, radii, Path.Direction.CW)
                        val canvas = bridge.hostCanvas(scope)
                        val save = canvas.save()
                        try {
                            canvas.clipPath(path)
                            bridge.drawContent(scope)
                        } finally {
                            canvas.restoreToCount(save)
                        }
                    }
                }
            }.getOrDefault(padded)
        }
    }

    companion object {
        internal fun symbolCorners(out: FloatArray, radius: Float, left: Float, top: Float, right: Float): Boolean {
            val y = (radius - top).coerceAtLeast(0f)
            out[0] = (radius - left).coerceAtLeast(0f)
            out[1] = y
            out[2] = (radius - right).coerceAtLeast(0f)
            out[3] = y
            return y > 0f && (out[0] > 0f || out[2] > 0f)
        }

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
            runCatching { hook.installCorners(loader) }
                .onFailure { XposedUtils.logWarn(module, "Symbol corners unavailable: $it") }
            for (target in targets) {
                val owner = XposedUtils.findClass(target.owner, loader) ?: continue
                val method = owner.declaredMethods.singleOrNull {
                    it.name == target.method && it.parameterTypes.contentEquals(arrayOf(Any::class.java, Any::class.java))
                } ?: continue
                val state = Class.forName(target.state, false, loader)
                val captures = owner.declaredFields.filter { it.type == Any::class.java }.onEach { it.isAccessible = true }
                if (captures.size != 4) continue
                module.hook(method).intercept { chain ->
                    if (captures.none { state.isInstance(it.get(chain.thisObject)) } || !ConfigManager.isAppearanceEnabled())
                        return@intercept chain.proceed()
                    val previous = hook.composer.get()
                    val previousPadding = hook.pendingPadding.get()
                    hook.pendingPadding.set(chain.getArg(0))
                    hook.composer.set(chain.getArg(0))
                    try {
                        chain.proceed()
                    } finally {
                        if (previousPadding == null) hook.pendingPadding.remove() else hook.pendingPadding.set(previousPadding)
                        if (previous == null) hook.composer.remove() else hook.composer.set(previous)
                    }
                }
            }
            return hook
        }
    }
}
