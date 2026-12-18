package io.mo.xatype.hooks

import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import io.github.libxposed.api.XposedInterface
import io.mo.xatype.compat.HostSymbols
import io.mo.xatype.compat.KeyboardAbi
import io.mo.xatype.config.ConfigManager
import io.mo.xatype.keyboard.KeyboardPositionsHostLayout
import io.mo.xatype.keyboard.landscapeSplitGap
import io.mo.xatype.util.XposedUtils

internal object KeyboardPositionsHook {
    @Volatile private var layoutAdapter: KeyboardPositionsHostLayout? = null

    @Volatile var splitActive = false
        private set

    private data class SplitInsets(val content: Int, val container: Int)
    @Volatile private var insets: SplitInsets? = null

    // The phone host adds 80dp around the panel and another 40dp around the key rows.
    // Keep a single proportional inset. The first and last keycaps add their own gutter.
    private fun installSplitInsets(module: XposedInterface) {
        val dimension = Resources::class.java.getMethod("getDimension", Int::class.javaPrimitiveType)
        module.hook(dimension).intercept { chain ->
            val ids = insets
            if (!splitActive || ids == null) return@intercept chain.proceed()
            val id = chain.getArg(0) as Int
            if (id == 0 || (id != ids.content && id != ids.container)) return@intercept chain.proceed()
            val resources = chain.thisObject as Resources
            val config = resources.configuration
            if (config.orientation != Configuration.ORIENTATION_LANDSCAPE) return@intercept chain.proceed()
            if (id == ids.container) 0f else config.screenWidthDp * resources.displayMetrics.density * 0.034f
        }
    }

    fun originalSlot(key: Any): Any = layoutAdapter?.originalSlot(key) ?: key

    fun install(module: XposedInterface, loader: ClassLoader) {
        val abi = KeyboardAbi.require(loader, HostSymbols.KEYBOARD_LAYOUT)
        val layouts = KeyboardPositionsHostLayout(loader, abi)
        val manager = abi.type("ab.p1")
        val service = abi.type("com.mi.ime.MiInputMethodService")
        val context = manager.declaredFields.single { service.isAssignableFrom(it.type) }
            .apply { isAccessible = true }
        val uiManager = HostSymbols.method(HostSymbols.UI_MANAGER)
        val floating = HostSymbols.method(HostSymbols.UI_FLOATING)
        val setLayout = manager.declaredMethods.single {
            it.returnType == Void.TYPE && it.parameterTypes.contentEquals(arrayOf(layouts.layout))
        }.apply { isAccessible = true }
        module.hook(setLayout).intercept { chain ->
            splitActive = false
            val incoming = chain.getArg(0) ?: return@intercept chain.proceed()
            val layout = runCatching {
                val host = context.get(chain.thisObject) as Context
                ConfigManager.syncFromProvider(host)
                val config = host.resources.configuration
                val gap = if (ConfigManager.isLandscapeSplitEnabled() &&
                    config.orientation == Configuration.ORIENTATION_LANDSCAPE
                ) {
                    val isFloating = runCatching {
                        uiManager?.invoke(host)?.let { floating?.invoke(it) as? Boolean }
                    }.getOrNull()
                    landscapeSplitGap(config.screenWidthDp, isFloating)
                } else null
                if (gap != null && insets == null) {
                    fun dimen(name: String) = host.resources.getIdentifier(name, "dimen", host.packageName)
                    insets = SplitInsets(dimen("keyboard_phone_landscape_content_padding"),
                        dimen("keyboard_container_horizontal_padding_landscape"))
                }
                layouts.reorder(incoming, ConfigManager.isWechatQwertyEnabled(), gap,
                    ConfigManager.isTabletQwertyEnabled(), ConfigManager::getKeyboardPositions)
                    .also { splitActive = gap != null && layouts.isSplit(it) }
            }.onFailure { XposedUtils.logError(module, "Could not apply custom key positions", it) }
                .getOrDefault(incoming)
            try {
                if (layout === incoming) chain.proceed() else chain.proceed(arrayOf(layout))
            } catch (failure: Throwable) {
                splitActive = false
                throw failure
            }
        }
        module.deoptimize(setLayout)
        layoutAdapter = layouts
        runCatching { installSplitInsets(module) }
            .onFailure { XposedUtils.logError(module, "Could not adjust split keyboard margins", it) }
    }
}
