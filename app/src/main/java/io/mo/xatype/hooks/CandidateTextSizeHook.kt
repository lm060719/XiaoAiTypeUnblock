package io.mo.xatype.hooks

import io.github.libxposed.api.XposedInterface
import io.mo.xatype.compat.HostSymbols
import io.mo.xatype.config.ConfigManager
import io.mo.xatype.util.XposedUtils
import org.luckypray.dexkit.wrap.DexField

object CandidateTextSizeHook {
    private class ExpandedLayout(val composer: Any?, var textSize: Long? = null)

    fun install(module: XposedInterface, classLoader: ClassLoader) {
        val key = HostSymbols.KEYBOARD_CANDIDATE_TEXT_SIZE
        val descriptors = HostSymbols.strings(key) ?: return
        if (descriptors.size == 1) return // Native layout already uses the collapsed size.
        val methods = HostSymbols.methods(key)
        check(methods.size == if (descriptors.size == 5) 4 else 3) { "Incomplete candidate text size binding" }
        val (expanded, collapsed, scale) = methods
        val composerIndex = if (expanded.returnType == Void.TYPE) {
            expanded.parameterTypes.indices.single { expanded.parameterTypes[it] == collapsed.parameterTypes.single() }
        } else 1
        val dimension = methods.getOrNull(3)
        val minimumResource = descriptors.getOrNull(4)?.let {
            DexField(it).getFieldInstance(classLoader).apply { isAccessible = true }.getInt(null)
        }
        val activeLayout = ThreadLocal<ExpandedLayout>()
        module.deoptimize(expanded)
        module.hook(scale).intercept { chain ->
            val layout = activeLayout.get() ?: return@intercept chain.proceed()
            if (chain.getArg(1) !== layout.composer) return@intercept chain.proceed()
            // The collapsed getter uses the same composer and calls the native scale helper.
            activeLayout.remove()
            try {
                (collapsed.invoke(null, layout.composer) as Long).also { layout.textSize = it }
            } finally {
                activeLayout.set(layout)
            }
        }
        if (dimension != null) {
            module.hook(dimension).intercept { chain ->
                val layout = activeLayout.get()
                // The panel clamps its base size and may shrink long words to this minimum.
                // Use the matched size for both reads, preserving the resource's Compose groups.
                val replacement = layout?.textSize?.takeIf {
                    chain.getArg(0) == minimumResource && chain.getArg(1) === layout.composer
                }
                val nativeSize = chain.proceed()
                replacement ?: nativeSize
            }
        }
        module.hook(expanded).intercept { chain ->
            if (!ConfigManager.shouldMatchExpandedCandidateTextSize()) return@intercept chain.proceed()
            val previous = activeLayout.get()
            activeLayout.set(ExpandedLayout(chain.getArg(composerIndex)))
            try {
                chain.proceed()
            } finally {
                if (previous == null) activeLayout.remove() else activeLayout.set(previous)
            }
        }
        XposedUtils.log(module, "CandidateTextSizeHook: hooked expanded candidate layout")
    }
}
