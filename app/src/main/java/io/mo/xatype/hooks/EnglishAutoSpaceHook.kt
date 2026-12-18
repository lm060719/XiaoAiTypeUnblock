package io.mo.xatype.hooks

import io.mo.xatype.compat.imeMethod

import io.github.libxposed.api.XposedInterface
import io.mo.xatype.compat.HostSymbols
import io.mo.xatype.compat.KeyboardAbi
import io.mo.xatype.config.ConfigManager

object EnglishAutoSpaceHook {
    fun install(module: XposedInterface, loader: ClassLoader) {
        val abi = KeyboardAbi.require(loader, HostSymbols.KEYBOARD_ACTIONS, HostSymbols.KEYBOARD_ENGINE)
        if (!abi.hasType("candidate.Select")) return
        val select = abi.namedMethods(abi.type("candidate.Select"), "select").single()
        val service = select.parameterTypes.first()
        val manager = service.imeMethod("getEngineManager")
        val handle = abi.type("engine.Handle")
        val mode = abi.type("z8.g")
        val current = manager.returnType.declaredMethods.single {
            it.parameterCount == 0 && it.returnType == handle
        }.apply { isAccessible = true }
        val kind = handle.declaredMethods.single {
            it.parameterCount == 0 && it.returnType == mode
        }.apply { isAccessible = true }

        // The selection flag also participates in non-English candidate handling.
        // Only override it when the active engine is positively identified.
        module.hook(select).intercept { chain ->
            if (chain.args[2] != true || !ConfigManager.isEnglishAutoSpaceDisabled())
                return@intercept chain.proceed()
            val english = runCatching {
                val active = current.invoke(manager.invoke(chain.args[0])) ?: return@runCatching false
                (kind.invoke(active) as? Enum<*>)?.name == "ENGLISH"
            }.getOrDefault(false)
            if (english) chain.proceed(arrayOf(chain.args[0], chain.args[1], false, chain.args[3]))
            else chain.proceed()
        }
        module.deoptimize(select)
    }
}
