package io.mo.xatype.hooks

import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import io.github.libxposed.api.XposedInterface
import io.mo.xatype.compat.HostSymbols
import io.mo.xatype.compat.KeyboardAbi
import io.mo.xatype.config.ConfigManager
import io.mo.xatype.keyboard.KeyboardPositionsHostLayout
import io.mo.xatype.keyboard.KeyboardChoice
import io.mo.xatype.keyboard.Sidebar
import io.mo.xatype.keyboard.landscapeSplitGap
import io.mo.xatype.util.XposedUtils

internal object KeyboardPositionsHook {
    @Volatile private var layoutAdapter: KeyboardPositionsHostLayout? = null
    @Volatile var minimalActive = false
        private set
    @Volatile var minimalDark = false
        private set
    @Volatile var numberRowActive = false
        private set
    @Volatile private var currentLayoutId: String? = null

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

    private fun installSidebar(module: XposedInterface) {
        val panel = HostSymbols.method(HostSymbols.T9_SIDEBAR_PANEL) ?: return
        module.hook(panel).intercept { chain ->
            val sidebar = Sidebar.forHost(currentLayoutId) ?: return@intercept chain.proceed()
            val raw = ConfigManager.getSidebarSymbols(sidebar)
            val visibleCount = ConfigManager.getSidebarVisibleCount(sidebar)
            val hasCustomSymbols = !raw.isNullOrEmpty()
            val hasCustomCount = visibleCount != Sidebar.DEFAULT_VISIBLE_COUNT
            if (!hasCustomSymbols && !hasCustomCount) return@intercept chain.proceed()

            val args = chain.args.toTypedArray()
            var changed = false

            if (hasCustomSymbols) {
                val original = chain.getArg(4) as? List<*>
                if (original != null) {
                    val custom = sidebar.parse(raw)
                    val replacement: List<Any>? = when (original.firstOrNull()) {
                        null, is Char -> custom
                        is String -> custom.map(Char::toString)
                        else -> null
                    }
                    if (replacement != null) {
                        args[4] = replacement
                        changed = true
                    }
                }
            }

            if (hasCustomCount && (chain.getArg(5) as? List<*>)?.isEmpty() != false) {
                val nativeHeight = chain.getArg(2) as? Float
                val spacing = chain.getArg(3) as? Float
                if (nativeHeight != null && spacing != null) {
                    args[2] = Sidebar.itemHeight(nativeHeight, spacing, visibleCount)
                    changed = true
                }
            }

            if (changed) chain.proceed(args) else chain.proceed()
        }
        module.deoptimize(panel)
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
            JapaneseLayout.visible = false
            JapaneseLayout.kana = false
            minimalActive = false
            minimalDark = false
            numberRowActive = false
            splitActive = false
            val incoming = chain.getArg(0) ?: return@intercept chain.proceed()
            currentLayoutId = runCatching { layouts.layoutId(incoming) }.getOrNull()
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
                val japanese = currentLayoutId == "qwerty" && KeyboardShortcutsHook.pinyinLayout() &&
                    KeyboardSelectionHook.selected(host) == KeyboardChoice.JAPANESE
                JapaneseLayout.visible = japanese
                if (japanese && JapaneseLayout.flick()) layouts.japanese(incoming).also {
                    JapaneseLayout.kana = layouts.isKana(it)
                }
                else layouts.reorder(incoming, ConfigManager.isWechatQwertyEnabled(), gap,
                    ConfigManager.isTabletQwertyEnabled(), ConfigManager.isQwertyNumberRowEnabled(),
                    ConfigManager.isMinimalQwertyEnabled() && !japanese, ConfigManager::getKeyboardPositions)
                    .also {
                        minimalActive = layouts.isMinimal(it)
                        minimalDark = minimalActive && (ConfigManager.appDarkOverride() ?:
                            (config.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES))
                        splitActive = gap != null && layouts.isSplit(it)
                        numberRowActive = layouts.hasNumberRow(it)
                    }
            }.onFailure { XposedUtils.logError(module, "Could not apply custom key positions", it) }
                .getOrDefault(incoming)
            try {
                if (layout === incoming) chain.proceed() else chain.proceed(arrayOf(layout))
            } catch (failure: Throwable) {
                minimalActive = false
                minimalDark = false
                numberRowActive = false
                splitActive = false
                throw failure
            } finally {
                KeyboardPaletteState.syncMinimal()
            }
        }
        module.deoptimize(setLayout)
        layoutAdapter = layouts
        runCatching { installSplitInsets(module) }
            .onFailure { XposedUtils.logError(module, "Could not adjust split keyboard margins", it) }
        runCatching { installSidebar(module) }
            .onFailure { XposedUtils.logError(module, "Could not apply custom sidebar symbols", it) }
    }
}
