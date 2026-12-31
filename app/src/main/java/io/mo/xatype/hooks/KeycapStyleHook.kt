package io.mo.xatype.hooks

import io.mo.xatype.keyboard.Sidebar
import io.mo.xatype.keyboard.WechatQwerty
import io.mo.xatype.keyboard.drawKeyLegend
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.RectF
import android.inputmethodservice.InputMethodService
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.view.View
import io.github.libxposed.api.XposedInterface
import io.mo.xatype.compat.HostSymbols
import io.mo.xatype.compat.KeyboardAbi
import io.mo.xatype.compat.TargetCompatibility
import io.mo.xatype.compat.TargetGeneration
import io.mo.xatype.compat.abiField
import io.mo.xatype.config.ConfigManager
import io.mo.xatype.keyboard.KeycapDrawing
import io.mo.xatype.keyboard.KeycapFill
import io.mo.xatype.keyboard.KeycapKeys
import io.mo.xatype.keyboard.PositionKeyCode
import io.mo.xatype.keyboard.KeycapLayout
import io.mo.xatype.keyboard.KeycapStyle
import io.mo.xatype.keyboard.SymbolColor
import io.mo.xatype.keyboard.KeycapStyles
import io.mo.xatype.keyboard.KeycapText
import io.mo.xatype.keyboard.KeycapLabel
import io.mo.xatype.keyboard.ShortcutSwipeHostBridge
import io.mo.xatype.util.HookLifetime
import io.mo.xatype.util.XposedUtils
import java.lang.ref.WeakReference
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import java.util.WeakHashMap

/** Work inside the native keycap's padded Compose layer. The outer key node still handles input. */
internal object KeycapStyleHook {
    var languageSurface: Int? = null
        private set

    var updateSearch: ((Int, Int) -> Unit)? = null
        private set
    private var updateLanguage: ((InputMethodService) -> Unit)? = null

    fun refreshLanguageLabel(ime: InputMethodService?) {
        if (ime != null) updateLanguage?.invoke(ime)
    }

    private const val CLIP_SHAPE_DEFAULTS = 124927

    private val active = ThreadLocal<Render?>()

    // Translate the host text nodes so their font, hint visibility and swipe animation survive.
    internal fun positionText(bridge: ShortcutSwipeHostBridge, text: String, modifier: Any): Any? {
        val render = active.get() ?: return null
        val legend = render.legend
        // Hide only the drawn hint. The native swipe and popup still use the original key.
        if (text == legend?.hiddenHint) return bridge.drawing(modifier) { }
        val main = text.isNotBlank() && text.equals(render.caption, ignoreCase = true)
        // The host can apply Shift when composing text, after constructing the key.
        if (main && render.caption.length == 1) render.displayCaption = text
        val scale = if (main) render.nativeScale ?: 1f else 1f
        val separateColor = render.style.mainColor != null && text.isNotBlank()
        if (separateColor) render.hasText = true
        if (!separateColor && scale == 1f && (legend == null || (main && legend.letterY == null))) return null
        val offset = when {
            main -> legend?.letterY
            text.isNotBlank() && text == legend?.hint -> if (legend.corner) WechatQwerty.CORNER_Y else WechatQwerty.HINT_Y
            separateColor -> null
            else -> return null
        }
        val tintPaint = if (separateColor) Paint() else null
        var coordinates: Any? = null
        val positioned = if (legend == null) modifier else bridge.positioned(modifier) { coordinates = it }
        val local = RectF()
        return bridge.drawing(positioned) { scope ->
            // Read both positions in one frame. Floating window movement can otherwise
            // leave one screen-space snapshot a frame behind the other.
            val cap = legend?.cap?.let(bridge::bounds)
            val node = coordinates?.let(bridge::bounds)
            val canvas = bridge.hostCanvas(scope)
            val save = canvas.save()
            try {
                if (cap != null && node != null && offset != null) {
                    val dx = when {
                        !main && legend.corner -> cap.centerX() + cap.width() * WechatQwerty.CORNER_X / 100f - node.centerX()
                        legend.hint != null && (!main || legend.stack) -> cap.centerX() - node.centerX()
                        else -> 0f
                    }
                    canvas.translate(dx,
                        cap.centerY() + cap.height() * offset / 100f - node.centerY())
                }
                if (scale != 1f) {
                    bridge.drawBounds(scope, local)
                    canvas.scale(scale, scale, local.centerX(), local.centerY())
                }
                val tint = if (main || render.caption.isBlank()) render.style.mainColor else render.secondaryTint
                if (tintPaint != null && tint != null) {
                    tintPaint.colorFilter = PorterDuffColorFilter(tint, PorterDuff.Mode.SRC_IN)
                    bridge.drawBounds(scope, local)
                    canvas.saveLayer(local, tintPaint)
                }
                bridge.drawContent(scope)
            } finally { canvas.restoreToCount(save) }
        }
    }

    private class Legend(val hint: String?, val letterY: Int?, val hiddenHint: String? = null,
        val corner: Boolean = false, val stack: Boolean = false) {
        var cap: Any? = null
    }

    private class Render(
        val style: KeycapStyle, val owner: View, val normal: Any?, val pressed: Any?,
        val surface: Int, var nativeColor: Int, val nativeGradient: Int?, val nativeText: Int, val caption: String, val icon: Any?
    ) {
        var minimal: MinimalKey? = null
        var displayCaption = caption
        val nativeScale = style.label?.nativeTextScale?.takeIf { caption.isNotBlank() }
        var hasText = false
        var secondaryTint: Int? = null
        var languageKey = false
        var tintLanguageIcon = false
        var nativeShift = false
        var compactShift = false
        var legend: Legend? = null
        var portraitAspect: Float? = null
        var reachedCap = false
        var reachedPress = false
        var gradient = false
        val replacesBackground get() = style.shape != null || style.pressed != null || style.background != null
        val hidesNativeShadow get() = style.shape != null || style.background?.fill == KeycapFill.CLEAR ||
            (style.background?.nativeOpacity ?: 100) < 100
        val hidesNativeBorder get() = hidesNativeShadow || style.label != null ||
            style.background?.fill in CUSTOM_FILL || style.pressed?.fill in CUSTOM_FILL
    }

    private class Progress(private val from: Field, private val read: Method) {
        fun amount(callback: Any): Float = (read.invoke(from.get(callback)) as Float).coerceIn(0f, 1f)
    }

    // Both draw nodes read both host animations, so Compose invalidates them together.
    // Keep only weak references here: a host callback can retain the keyboard view.
    private class SpacePress {
        private val sources = mutableMapOf<MinimalKey.SpaceHalf, WeakReference<() -> Float>>()

        fun bind(half: MinimalKey.SpaceHalf, source: () -> Float): () -> Float {
            sources[half] = WeakReference(source)
            val other = if (half == MinimalKey.SpaceHalf.SPACE) MinimalKey.SpaceHalf.LANGUAGE
                else MinimalKey.SpaceHalf.SPACE
            return { maxOf(source(), sources[other]?.get()?.invoke() ?: 0f) }
        }
    }

    private class SidebarRender(val style: KeycapStyle, val bitmap: Any?, val surface: Int, val text: Int,
                                val themed: Boolean, val native: Int, val outline: Float, val caption: String, val icon: Any?, val row: Int, val panelOwnsFill: Boolean) {
        var attached = false
    }

    private val CUSTOM_FILL = setOf(KeycapFill.SOLID, KeycapFill.IMAGE, KeycapFill.CLEAR)

    private class Images(owner: View, private val bridge: ShortcutSwipeHostBridge) {
        private val assets = KeyboardThemeRuntime.assets(owner.context)
        private val states = LruCache<String, Any>(48)
        private val main = Handler(Looper.getMainLooper())
        private val decode = HookLifetime.worker("xatype-keycap-images")

        fun state(id: String?): Any? {
            if (id == null) return null
            states.get(id)?.let { return it }
            val state = bridge.mutableState(null)
            states.put(id, state)
            decode {
                val image = assets.get(id)
                if (image != null) main.post {
                    if (!HookLifetime.retired) bridge.stateValue(state, image)
                }
            }
            return state
        }
    }

    fun install(module: XposedInterface, loader: ClassLoader, swipeEnabled: () -> Boolean,
                layout: () -> KeycapLayout) {
        val abi = KeyboardAbi.require(loader, HostSymbols.KEYBOARD_SWIPE)
        val profile = checkNotNull(TargetCompatibility.modernKeyboardProfile(loader))
        val bridge = ShortcutSwipeHostBridge(loader, abi)
        val key = bridge.key
        val code = key.abiField(abi, "a")
        val kind = key.abiField(abi, "f")
        val renderer = abi.namedMethods(abi.type("z9.w5"), "a").single {
            it.parameterCount >= 30 && it.parameterTypes.first() == key
        }
        val composer = renderer.parameterTypes.indexOf(abi.type("s0.p"))
        check(composer > 0)
        val current = TargetCompatibility.detect(loader) == TargetGeneration.V21788
        // 21788 clips through a dedicated wrapper. Its graphicsLayer mask also changed.
        val caps = KeyboardAbi.binding(loader, HostSymbols.KEYCAP)
        fun operation(owner: String, name: String) = caps.namedMethods(owner, name).single().also {
            require(Modifier.isStatic(it.modifiers) && it.returnType == bridge.modifier &&
                it.parameterTypes.first() == bridge.modifier)
        }
        val graphics = operation(if (current) "z9.u7" else "binding.graphics", "clip")
        val shape = graphics.parameterTypes[if (current) 1 else 5]
        val foundation = if (current) caps.type("binding.background").declaredMethods else emptyArray()
        val solid = if (!current) operation("binding.base", "solid") else foundation.single {
            it.parameterCount == 3 && it.parameterTypes[0] == bridge.modifier &&
                it.parameterTypes[1] == Long::class.javaPrimitiveType && it.parameterTypes[2] == shape }
        val brush = if (!current) operation("binding.base", "brush") else foundation.single {
            it.parameterCount == 4 && it.parameterTypes[0] == bridge.modifier &&
                it.parameterTypes[2] == shape && it.parameterTypes[3] == Int::class.javaPrimitiveType }
        val drawBehind = operation(if (current) "androidx.compose.ui.draw.a" else "binding.drawing", "drawBehind")
        require(drawBehind.parameterTypes[1] == bridge.callback)
        val defaults = if (current) operation("binding.background", "background") else null
        val shadow = if (current) operation("binding.shadow", "shadow") else null
        val border = if (current) operation("binding.border", "border") else null
        val palette = renderer.parameterTypes[1]
        val paletteFields = listOf("keyboardBackground", "keyBackgroundDefault", "keyBackgroundSpecial",
            "keyBackgroundEnter", "keyBackgroundEnterGradientEnd", "keyTextColor", "keyTextColorEnter").associateWith {
            palette.getDeclaredField(profile.palette(it)).apply { isAccessible = true }
        }
        fun paletteColor(value: Any, name: String, original: Boolean = false): Int {
            val field = paletteFields.getValue(name)
            val raw = if (original) KeyboardStyleV209Hook.originalKeycapColor(value, field.name) else null
            return bridge.argb(raw ?: field.getLong(value))
        }
        val hint = key.abiField(abi, "g").apply { isAccessible = true }
        val nativeStyles = KeycapStyles()
        val sidebar = ThreadLocal<SidebarRender?>()
        val progress = mutableMapOf<Class<*>, Progress?>()
        val spacePresses = WeakHashMap<View, SpacePress>()
        var images: Images? = null
        var drawFailureReported = false
        var pressUnavailableReported = false

        fun imageCache(composer: Any): Images = images ?: Images(bridge.view(composer), bridge).also { images = it }

        val sidebarPanel = HostSymbols.method(HostSymbols.T9_SIDEBAR_PANEL)?.takeIf {
            it.parameterTypes[0] == bridge.modifier && it.parameterTypes[1] == palette &&
                it.parameterTypes[12] == abi.type("s0.p")
        }

        fun sidebarStyle(style: KeycapStyle, styles: KeycapStyles, colors: Any, composer: Any, caption: String = "",
                         currentLayout: KeycapLayout = KeycapLayout.T9, panelOwnsFill: Boolean = false): SidebarRender {
            val base = KeyboardThemeRuntime.colors().base
            val native = paletteColor(colors, "keyBackgroundSpecial")
            val resolved = styles.artwork?.keyStyle(style) ?: style
            return SidebarRender(resolved, imageCache(composer).state(resolved.background?.image),
                if (styles.artwork == null) native else base, paletteColor(colors, "keyTextColor"),
                styles.artwork != null || !style.empty, native, bridge.view(composer).resources.displayMetrics.density,
                caption, imageCache(composer).state(resolved.label?.icon),
                if (styles.continuousSidebar(currentLayout) && sidebarPanel == null) KeycapKeys.sidebar(currentLayout).indexOfFirst { it.label == caption } else -1,
                caption.isNotEmpty() && (styles.continuousSidebar(currentLayout) || panelOwnsFill) && sidebarPanel != null)
        }

        fun renderSidebar(render: SidebarRender, proceed: () -> Any?): Any? {
            val previous = sidebar.get()
            sidebar.set(render)
            return try { proceed() } finally {
                if (previous == null) sidebar.remove() else sidebar.set(previous)
            }
        }

        // Switching between Chinese and Japanese can reuse the same QWERTY node.
        val languageState = bridge.mutableState(null)
        updateLanguage = { ime ->
            runCatching { bridge.stateValue(languageState, KeyboardSelectionHook.languageCycle(ime)?.keyLabel) }
                .onFailure { XposedUtils.logError(module, "Could not update language key", it) }
        }
        // Invalidate just the search glyph without reading editor contents on the draw thread.
        val atStart = bridge.mutableState(true)
        updateSearch = { start, end -> bridge.stateValue(atStart, start == 0 && end == 0) }
        HookLifetime.onMainCleanup {
            updateLanguage = null
            updateSearch = null
        }
        module.hook(renderer).intercept { chain ->
            val themed = ConfigManager.isStyleEnabled()
            val wechat = ConfigManager.isWechatQwertyEnabled() || KeyboardPositionsHook.splitActive
            val labels = ConfigManager.isShortcutLabelsEnabled() && ConfigManager.isKeyboardShortcutsEnabled()
            val numberRow = KeyboardPositionsHook.numberRowActive
            val hideHints = ConfigManager.hideKeyHints()
            val source = chain.getArg(0)!!
            val rawCode = code.getInt(source)
            val kanaReturn = JapaneseLayout.kana && rawCode == io.mo.xatype.language.KanaFlick.GLOBE.code
            val languageKey = kanaReturn ||
                (rawCode == PositionKeyCode.LANGUAGE && KeyboardSelectionHook.hasExtraLanguages())
            // Official presets also switch palettes per app, while the native 中/英
            // drawable follows the system theme. Use the selected palette's text color.
            val tintLanguageIcon = rawCode == PositionKeyCode.LANGUAGE && ConfigManager.isAppearanceEnabled()
            val styleKey = KeyboardPositionsHook.minimalActive || themed || languageKey || tintLanguageIcon
            if (drawFailureReported || (!styleKey && !wechat && !labels && !numberRow && !hideHints)) return@intercept chain.proceed()
            val styles = if (themed) KeyboardThemeRuntime.styles() else nativeStyles
            val keyKind = (kind.get(source) as Enum<*>).name
            val kana = JapaneseLayout.kana
            val currentLayout = if (kana) KeycapLayout.T9 else layout()
            val kanaSlot = if (kana) io.mo.xatype.language.KanaFlick.slot(rawCode) else -1
            val keyCode = when (kanaSlot) {
                0 -> KeycapKeys.T9_SYMBOLS
                in 1..8 -> '1'.code + kanaSlot
                else -> rawCode
            }
            val caption = if (keyKind == "CHAR") bridge.label(source) else ""
            val id = KeycapKeys.id(currentLayout, keyCode, keyKind, caption) ?: return@intercept chain.proceed()
            val qwertyLetter = WechatQwerty.applies(currentLayout, keyKind, caption)
            val stack = wechat && qwertyLetter
            val hintText = (hint.get(source) as? String)?.takeIf { it.isNotBlank() }
            val hiddenHint = KeycapKeys.hiddenHint(caption, hintText, hideHints, numberRow && qwertyLetter)
            val corner = numberRow && qwertyLetter && !hideHints && ConfigManager.numberRowCornerHints()
            if (!styleKey && !stack && !corner && !(labels && qwertyLetter) && hiddenHint == null) return@intercept chain.proceed()
            val isLetter = kanaSlot >= 0 || KeycapKeys.letter(currentLayout, keyCode, caption, isCharacter = keyKind == "CHAR")
            val slot = styles.resolve(id, isLetter)
            // Some skins bake a static arrow into the Shift tile. Use the unlabelled
            // function tile from that same sheet so the live glyph has a clean background.
            val blank = if (keyKind == "SHIFT" && slot.label?.hidden == true &&
                slot.background?.fill == KeycapFill.IMAGE && slot.background.slice != null) {
                styles.get(KeycapStyles.FUNCTIONS).takeIf {
                    it.label?.hidden != true && it.background?.fill == KeycapFill.IMAGE &&
                        it.background.image != null && it.background.image == slot.background.image &&
                        it.background.slice != null && it.background.slice != slot.background.slice
                }
            } else null
            val resolved = if (blank == null) slot else slot.copy(
                background = slot.background?.copy(slice = blank.background?.slice), label = blank.label)
            val base = styles.artwork?.keyStyle(resolved) ?: resolved
            val owner = bridge.view(chain.getArg(composer)!!)
            val shortcutLabels = qwertyLetter && labels &&
                owner.resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_PORTRAIT &&
                swipeEnabled()
            val arranged = if ((stack || corner) && !hideHints)
                WechatQwerty.arrange(base, shortcutLabels, numberRow, corner, stack) else base
            // Extra languages change the legend at draw time. Chinese and English
            // keep the same skin and palette as when no language packs are installed.
            val minimal = if (KeyboardPositionsHook.minimalActive && currentLayout == KeycapLayout.QWERTY)
                MinimalKey(keyKind, rawCode, qwertyLetter, dark = KeyboardPositionsHook.minimalDark) {
                    bridge.stateValue(atStart) == true
                }
            else null
            val style = minimal?.style ?: arranged.withoutHints(hideHints, hiddenHint)
            val letterY = WechatQwerty.letterY(shortcutLabels, numberRow || hideHints)
            val legend = if (hiddenHint != null) Legend(null, if (shortcutLabels) letterY else 0, hiddenHint)
            else if ((stack || shortcutLabels || corner) && (style.label == null || style.label.nativeTextScale != null)) {
                if (hintText != null || ((numberRow || hideHints) && shortcutLabels))
                    Legend(if (stack || corner) hintText else null, letterY.takeIf { stack || shortcutLabels },
                        corner = corner, stack = stack)
                else null
            } else null
            if (style.empty && legend == null && !languageKey && !tintLanguageIcon) return@intercept chain.proceed()
            val cache = imageCache(chain.getArg(composer)!!)
            val colors = chain.getArg(1)!!
            val enter = keyKind == "ENTER"
            val field = when {
                enter -> "keyBackgroundEnter"
                isLetter || keyKind == "SPACE" -> "keyBackgroundDefault"
                else -> "keyBackgroundSpecial"
            }
            val useNative = resolved.background?.fill == KeycapFill.NATIVE
            val render = Render(style, owner, cache.state(style.background?.image), cache.state(style.pressed?.image),
                if (styles.artwork == null) paletteColor(colors, "keyboardBackground")
                else KeyboardThemeRuntime.colors().base,
                paletteColor(colors, field, useNative),
                if (enter) paletteColor(colors, "keyBackgroundEnterGradientEnd", useNative) else null,
                paletteColor(colors, if (enter) "keyTextColorEnter" else "keyTextColor"),
                caption, cache.state(style.label?.icon))
            render.languageKey = languageKey
            render.tintLanguageIcon = tintLanguageIcon
            if (languageKey) languageSurface = render.surface
            render.nativeShift = keyKind == "SHIFT"
            render.compactShift = blank != null
            render.minimal = minimal
            render.legend = legend.takeIf { minimal == null }
            if (currentLayout == KeycapLayout.QWERTY) {
                render.portraitAspect = io.mo.xatype.keyboard.KeycapCollage.portraitAspect(keyCode)
            }
            val previous = active.get()
            active.set(render)
            try { chain.proceed() } finally {
                if (previous == null) active.remove() else active.set(previous)
            }
        }
        fun customSidebarEnabled(currentLayout: KeycapLayout): Boolean {
            val sidebar = currentLayout.positions?.sidebar ?: return false
            return !ConfigManager.getSidebarSymbols(sidebar).isNullOrEmpty() ||
                ConfigManager.getSidebarVisibleCount(sidebar) != Sidebar.DEFAULT_VISIBLE_COUNT
        }

        HostSymbols.method(HostSymbols.T9_SIDEBAR_KEY)?.takeIf {
            it.parameterTypes[3] == palette && it.parameterTypes[8] == abi.type("s0.p")
        }?.let { renderer ->
            module.hook(renderer).intercept { chain ->
                val currentLayout = layout()
                if (!ConfigManager.isStyleEnabled() || !currentLayout.hasSidebar) return@intercept chain.proceed()
                val ch = chain.getArg(1) as Char
                val id = KeycapKeys.sidebarId(currentLayout, ch.code)
                    ?: KeycapKeys.id(currentLayout, ch.code, "CHAR")
                    ?: return@intercept chain.proceed()
                val styles = KeyboardThemeRuntime.styles()
                val customSidebar = customSidebarEnabled(currentLayout)
                val style = if (customSidebar && sidebarPanel != null && styles.sidebarBackground(currentLayout) != null) {
                    styles.get(KeycapStyles.sidebarId(currentLayout))
                        .copy(background = styles.sidebarPanel(currentLayout).background)
                        .inherit(styles.get(id))
                } else styles.sidebarCell(id, currentLayout)
                if (styles.artwork == null && style.empty) return@intercept chain.proceed()
                val colors = chain.getArg(3)!!
                val panelOwned = customSidebar && sidebarPanel != null && styles.sidebarBackground(currentLayout) != null
                val cell = sidebarStyle(style, styles, colors, chain.getArg(8)!!, ch.toString(), currentLayout, panelOwned)
                renderSidebar(cell) { chain.proceed() }
            }
            module.deoptimize(renderer)
        }
        sidebarPanel?.let { panel ->
            module.hook(panel).intercept { chain ->
                val currentLayout = layout()
                if (!ConfigManager.isStyleEnabled() || !currentLayout.hasSidebar) return@intercept chain.proceed()
                val styles = KeyboardThemeRuntime.styles()
                val useContinuous = (chain.getArg(5) as List<*>).isNotEmpty() ||
                    (customSidebarEnabled(currentLayout) && styles.sidebarBackground(currentLayout) != null)
                if (!styles.useSidebarPanel(useContinuous, currentLayout)) return@intercept chain.proceed()
                val panelStyle = styles.sidebarPanel(currentLayout)
                if (panelStyle.empty && styles.artwork == null) return@intercept chain.proceed()
                val colors = chain.getArg(1)!!
                val style = panelStyle.copy(
                    label = if (styles.artwork == null) KeycapLabel() else null)
                val render = sidebarStyle(style, styles, colors, chain.getArg(12)!!, currentLayout = currentLayout)
                renderSidebar(render) { chain.proceed() }
            }
            module.deoptimize(panel)
        }
        module.hook(graphics).intercept { chain ->
            val render = active.get()
            if (render == null || render.reachedCap || (!current && chain.getArg(6) != CLIP_SHAPE_DEFAULTS))
                return@intercept chain.proceed()
            // Observe inside the key's own Compose group. The host can reuse the
            // same palette object while a different skin supplies the icon tint.
            if (render.tintLanguageIcon) KeyboardPaletteState.observe()
            render.reachedCap = true
            val modifier = if (render.style.shape == null) chain.proceed() else chain.getArg(0)
            val legend = render.legend ?: return@intercept modifier
            bridge.positioned(checkNotNull(modifier)) { legend.cap = it }
        }
        val symbolRail = ThreadLocal<SidebarRender>()
        for (background in listOf(solid, brush)) {
            module.hook(background).intercept { chain ->
                if (background == solid) symbolRail.get()?.let { rail ->
                    symbolRail.remove()
                    return@intercept drawSymbol(bridge, chain.proceed()!!, rail, false)
                }
                val cell = sidebar.get()
                if (background == solid && cell != null && !cell.attached) {
                    cell.attached = true
                    val modifier = if (cell.themed) chain.getArg(0) else chain.proceed()
                    return@intercept drawSidebar(bridge, checkNotNull(modifier), cell)
                }
                val render = active.get()
                if (render == null || !render.reachedCap || render.reachedPress || !render.replacesBackground)
                    return@intercept chain.proceed()
                if (background == solid) {
                    if (render.style.background?.fill != KeycapFill.NATIVE)
                        render.nativeColor = bridge.argb(chain.getArg(1) as Long)
                }
                else render.gradient = true
                chain.getArg(0)
            }
        }
        module.hook(drawBehind).intercept { chain ->
            val render = active.get()
            if (render == null || !render.reachedCap || render.reachedPress)
                return@intercept chain.proceed()
            render.reachedPress = true
            if (render.style.empty && !render.languageKey && !render.tintLanguageIcon) return@intercept chain.proceed()
            val original = chain.getArg(1)!!
            val pressed = render.style.pressed?.takeUnless { it.fill == KeycapFill.NATIVE }
            val pressedProgress = if (render.replacesBackground) progress.getOrPutNullable(original) else null
            val spacePress = render.minimal?.spaceHalf?.let { half ->
                spacePresses.getOrPut(render.owner) { SpacePress() }.bind(half) {
                    pressedProgress?.amount(original) ?: 0f
                }
            }
            if (render.replacesBackground && pressedProgress == null && !pressUnavailableReported) {
                pressUnavailableReported = true
                XposedUtils.logWarn(module, "Per-key press progress unavailable for this key renderer")
            }
            val drawing = KeycapDrawing()
            val bounds = RectF()
            val outlineBounds = RectF()
            val paint = Paint()
            val modifier = if (render.replacesBackground) chain.getArg(0) else chain.proceed()
            bridge.drawing(checkNotNull(modifier)) { scope ->
                var tinted = false
                try {
                    bridge.drawBounds(scope, bounds)
                    if (!bounds.isEmpty) {
                        val canvas = bridge.hostCanvas(scope)
                        drawing.portraitAspect = render.portraitAspect.takeIf {
                            render.owner.resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
                        }
                        drawing.geometry(bounds, render.style.shape, 0f)
                        val amount = spacePress?.invoke() ?: pressedProgress?.amount(original) ?: 0f
                        val normalBitmap = render.normal?.let(bridge::stateValue) as? Bitmap
                        val pressedBitmap = render.pressed?.let(bridge::stateValue) as? Bitmap
                        val showingPress = pressed != null && amount > .5f
                        val effective = if (showingPress) render.style.copy(background = pressed) else render.style
                        val currentBitmap = if (showingPress) pressedBitmap else normalBitmap
                        val color = drawing.labelColor(effective, currentBitmap, render.nativeColor, render.surface,
                            render.nativeText)
                        if (render.replacesBackground) {
                            val gradient = render.nativeGradient?.takeIf { render.gradient }
                            val normalAmount = if (pressed == null) 1f else 1f - amount
                            drawing.fill(canvas, render.style.background, normalBitmap, render.nativeColor, normalAmount, gradient)
                            if (pressed == null) {
                                // The original callback can draw a complete opaque fill even at rest.
                                // Use its animation state with a tint over the chosen material.
                                if (amount > 0f) drawing.pressHighlight(canvas, color, amount)
                            } else {
                                drawing.fill(canvas, pressed, pressedBitmap, render.nativeColor, amount)
                            }
                        }
                        // The host switches the Shift glyph for one-shot uppercase and Caps Lock.
                        val label = effective.label
                        val background = effective.background?.fill
                        val tint = label?.mode == KeycapText.AUTO || label?.mode == KeycapText.CUSTOM ||
                            label == null && (background == KeycapFill.SOLID || background == KeycapFill.IMAGE)
                        // A filter on the whole key would also recolor native hint and swipe nodes.
                        val mainColor = effective.mainColor
                        render.secondaryTint = color.takeIf { tint }
                        val tintContent = (tint || render.tintLanguageIcon) && !render.hasText
                        drawing.feedback(canvas, render.style.background, amount, color)
                        val languageLabel = if (render.languageKey) bridge.stateValue(languageState) as? String else null
                        if (render.minimal?.draw(canvas, bounds, paint, render.displayCaption, languageLabel) == true) {
                            tinted = true
                        } else if (languageLabel != null) {
                            drawLanguageLabel(canvas, bounds, paint, mainColor ?: color, languageLabel)
                            tinted = true
                        } else if (!render.nativeShift && render.nativeScale == null && drawKeyLegend(canvas, bounds, label, render.displayCaption, color,
                                render.icon?.let(bridge::stateValue) as? Bitmap, mainColor ?: color)) {
                            tinted = true
                        } else if (render.compactShift || tintContent || label?.outline == true) {
                            val save = if (render.compactShift) canvas.save() else null
                            try {
                                if (save != null) canvas.scale(.76f, .76f, bounds.centerX(), bounds.centerY())
                                val ink = if (render.tintLanguageIcon) mainColor ?: color else color
                                drawForeground(bridge, scope, canvas, paint, bounds, outlineBounds, ink, tintContent,
                                    if (label?.outline == true) render.owner.resources.displayMetrics.density else 0f)
                            } finally { if (save != null) canvas.restoreToCount(save) }
                            tinted = true
                        }
                    }
                } catch (failure: Exception) {
                    if (!drawFailureReported) {
                        drawFailureReported = true
                        XposedUtils.logError(module, "Could not draw the custom keycap", failure)
                    }
                }
                if (!tinted) bridge.drawContent(scope)
            }
        }

        if (shadow != null && border != null) {
            // The modifier element constructors are inlined. Skip only the corresponding modifier.
            module.hook(shadow).intercept { chain ->
                val render = active.get()
                if (render != null && render.hidesNativeShadow && !render.reachedCap) chain.getArg(0)
                else chain.proceed()
            }
            module.hook(border).intercept { chain ->
                val render = active.get()
                if (render != null && render.hidesNativeBorder && render.reachedPress) chain.getArg(0)
                else chain.proceed()
            }
        } else suppressNativeElevation(module, loader, active)
        for (method in listOfNotNull(renderer, graphics, solid, brush, drawBehind, defaults, shadow, border))
            module.deoptimize(method)
        runCatching {
            installSymbolCells(module, KeyboardAbi.binding(loader, HostSymbols.SYMBOL_CELLS), current, bridge, symbolRail, ::imageCache) { colors, name ->
                paletteColor(colors, name)
            }
        }.onFailure {
            HostSymbols.markUnavailable(HostSymbols.SYMBOL_CELLS, it)
            XposedUtils.logWarn(module, "Symbol cell appearance unavailable: $it")
        }
        XposedUtils.log(module, "Per-key appearance installed")
    }

    private fun installSymbolCells(module: XposedInterface, abi: KeyboardAbi, current: Boolean,
                                   bridge: ShortcutSwipeHostBridge, legacyRail: ThreadLocal<SidebarRender>,
                                   images: (Any) -> Images,
                                   color: (Any, String) -> Int) {
        val symbol = abi.namedMethods("binding.symbol", "symbol").single()
        val box = abi.namedMethods("binding.symbol", "box").single()
        val rail = abi.namedMethods("binding.symbol", "rail").single()
        val composer = symbol.parameterTypes[8]
        require(box.parameterTypes[0] == bridge.modifier && box.parameterTypes[5] == composer)
        require(rail.parameterTypes[if (current) 1 else 3] == bridge.modifier && rail.parameterTypes[5] == composer)

        // The grid box also draws dividers. Only decorate the immediate call from a symbol.
        val gridCell = ThreadLocal<SidebarRender>()
        val railCell = if (current) ThreadLocal<SidebarRender>() else legacyRail
        // 21788 selects either a brush or a solid before adding the click handler.
        if (current) {
            val clickable = abi.namedMethods("binding.click", "click").single()
            require(clickable.parameterTypes.first() == bridge.modifier && clickable.returnType == bridge.modifier)
            module.hook(clickable).intercept { chain ->
                val render = railCell.get() ?: return@intercept chain.proceed()
                railCell.remove()
                val args = chain.args.toTypedArray()
                args[0] = drawSymbol(bridge, args[0]!!, render, false)
                chain.proceed(args)
            }
        }
        fun cell(grid: Boolean, colors: Any?, owner: Any, caption: String): SidebarRender? {
            if (!ConfigManager.isStyleEnabled()) return null
            val styles = KeyboardThemeRuntime.styles()
            val style = styles.get(if (grid) KeycapStyles.SYMBOL_GRID else KeycapStyles.SYMBOL_RAIL)
            if (style.empty) return null
            val surface = colors?.let { color(it, "keyboardBackground") } ?: styles.symbolColors[SymbolColor.PANEL]
                ?: if (ConfigManager.isDarkAppearance()) Color.BLACK else Color.WHITE
            val ink = colors?.let { color(it, "keyTextColor") } ?: styles.symbolColors[SymbolColor.TEXT]
                ?: if (KeyboardContrast.isDark(surface)) Color.WHITE else Color.BLACK
            val native = colors?.let { color(it, if (grid) "keyBackgroundDefault" else "keyBackgroundSpecial") }
                ?: styles.symbolColors[SymbolColor.SIDEBAR] ?: surface
            return SidebarRender(style, style.background?.image?.let { images(owner).state(it) },
                surface, ink, true, native, 1f, caption, null, 0, false)
        }
        module.hook(symbol).intercept { chain ->
            val render = cell(true, chain.getArg(2), chain.getArg(8)!!, chain.getArg(0) as String)
                ?: return@intercept chain.proceed()
            gridCell.set(render)
            try { chain.proceed() } finally { gridCell.remove() }
        }
        module.hook(box).intercept { chain ->
            val render = gridCell.get() ?: return@intercept chain.proceed()
            gridCell.remove()
            val args = chain.args.toTypedArray()
            args[0] = drawSymbol(bridge, args[0]!!, render, true)
            chain.proceed(args)
        }
        module.hook(rail).intercept { chain ->
            val render = cell(false, if (current) null else chain.getArg(1), chain.getArg(5)!!, "")
                ?: return@intercept chain.proceed()
            railCell.set(render)
            try { chain.proceed() } finally { railCell.remove() }
        }
    }

    private fun drawSymbol(bridge: ShortcutSwipeHostBridge, modifier: Any, cell: SidebarRender, grid: Boolean): Any {
        val drawing = KeycapDrawing()
        val rect = RectF()
        val expanded = RectF()
        val paint = Paint()
        val style = cell.style
        val label = style.label
        val legend = if (grid && (label != null || style.background?.fill in CUSTOM_FILL))
            (label ?: KeycapLabel()).copy(text = cell.caption) else null
        return bridge.drawing(modifier) { scope ->
            bridge.drawBounds(scope, rect)
            val canvas = bridge.hostCanvas(scope)
            val bitmap = cell.bitmap?.let(bridge::stateValue) as? Bitmap
            val save = canvas.save()
            try {
                canvas.clipRect(rect)
                val ink = drawing.symbolCell(canvas, rect, style, bitmap, cell.native, cell.surface, cell.text)
                if (legend != null) {
                    if (drawKeyLegend(canvas, rect, legend, cell.caption, ink, null)) {
                        val edge = minOf(rect.width(), rect.height()) * .04f
                        canvas.clipOutRect(rect.left + edge, rect.top + edge, rect.right - edge, rect.bottom - edge)
                    }
                    bridge.drawContent(scope)
                } else if (label?.hidden != true) {
                    val unit = minOf(rect.width(), rect.height()) / 100f
                    val scale = (label?.size ?: 100) / 100f
                    canvas.translate((label?.x ?: 0) * rect.width() / 100, (label?.y ?: 0) * rect.height() / 100)
                    canvas.scale(scale, scale, rect.centerX(), rect.centerY())
                    fun content() = drawForeground(bridge, scope, canvas, paint, rect, expanded, ink,
                        style.mainColor != null || label?.mode == KeycapText.CUSTOM || label?.mode == KeycapText.AUTO ||
                            (label == null && style.background?.fill in CUSTOM_FILL),
                        if (label?.outline == true) unit * 2 else 0f)
                    content()
                    if (label?.bold == true) {
                        canvas.translate(unit, 0f)
                        content()
                    }
                }
            } finally { canvas.restoreToCount(save) }
        }
    }

    private fun drawSidebar(bridge: ShortcutSwipeHostBridge, modifier: Any, cell: SidebarRender): Any {
        val drawing = KeycapDrawing()
        val bounds = RectF()
        val expanded = RectF()
        val paint = Paint()
        return bridge.drawing(modifier) { scope ->
            val bitmap = cell.bitmap?.let(bridge::stateValue) as? Bitmap
            bridge.drawBounds(scope, bounds)
            if ((bitmap != null || cell.themed) && !bounds.isEmpty) {
                val canvas = bridge.hostCanvas(scope)
                if (cell.row >= 0) drawing.sidebarFill(canvas, bounds, cell.row, cell.style, bitmap, cell.native)
                else if (!cell.panelOwnsFill) {
                    drawing.geometry(bounds, cell.style.shape, 0f)
                    drawing.fill(canvas, cell.style.background, bitmap, cell.native)
                }
                if (cell.style.mainColor != null || cell.style.label?.mode != KeycapText.DEFAULT || cell.style.label.outline || cell.style.label.custom) {
                    val color = drawing.labelColor(cell.style, bitmap, cell.native, cell.surface, cell.text)
                    if (drawKeyLegend(canvas, bounds, cell.style.label, cell.caption, color,
                            cell.icon?.let(bridge::stateValue) as? Bitmap, cell.style.mainColor ?: color)) return@drawing
                    drawForeground(bridge, scope, canvas, paint, bounds, expanded, cell.style.mainColor ?: color,
                        cell.style.mainColor != null || cell.style.label?.mode != KeycapText.DEFAULT,
                        if (cell.style.label?.outline == true) cell.outline else 0f)
                    return@drawing
                }
            }
            bridge.drawContent(scope)
        }
    }

    private fun suppressNativeElevation(module: XposedInterface, loader: ClassLoader, active: ThreadLocal<Render?>) {
        val targets = listOf("androidx.compose.ui.draw.ShadowGraphicsLayerElement" to 0f,
            "androidx.compose.foundation.BorderModifierNodeElement" to -1f)
        for ((name, width) in targets) {
            val constructor = runCatching {
                Class.forName(name, false, loader).declaredConstructors.single {
                    it.parameterTypes.firstOrNull() == Float::class.javaPrimitiveType
                }
            }.getOrNull() ?: continue
            module.hook(constructor).intercept { chain ->
                val render = active.get()
                val shadow = width == 0f
                val suppress = render != null && if (shadow) render.hidesNativeShadow && !render.reachedCap
                    else render.hidesNativeBorder && render.reachedPress
                if (!suppress) return@intercept chain.proceed()
                val args = chain.args.toTypedArray()
                args[0] = width
                if (shadow && args.getOrNull(2) is Boolean) args[2] = false
                chain.proceed(args)
            }
        }
    }

    private fun drawLanguageLabel(canvas: Canvas, bounds: RectF, paint: Paint, ink: Int, label: String) {
        paint.isAntiAlias = true
        paint.style = Paint.Style.FILL
        paint.color = ink
        paint.textAlign = Paint.Align.CENTER
        paint.textSize = minOf(bounds.width(), bounds.height()) * .52f
        val baseline = bounds.centerY() - (paint.ascent() + paint.descent()) / 2
        canvas.drawText(label, bounds.centerX(), baseline, paint)
    }

    private fun drawForeground(bridge: ShortcutSwipeHostBridge, scope: Any, canvas: Canvas, paint: Paint,
                               bounds: RectF, expanded: RectF, color: Int, tint: Boolean, step: Float) {
        if (step > 0f) {
            expanded.set(bounds)
            expanded.inset(-step, -step)
            paint.colorFilter = PorterDuffColorFilter(if (KeyboardContrast.isDark(color)) Color.WHITE else Color.BLACK,
                PorterDuff.Mode.SRC_IN)
            val layer = canvas.saveLayer(expanded, paint)
            try {
                outlineText(step) { dx, dy ->
                    val save = canvas.save()
                    try { canvas.translate(dx, dy); bridge.drawContent(scope) }
                    finally { canvas.restoreToCount(save) }
                }
            } finally {
                canvas.restoreToCount(layer)
            }
        }
        if (!tint) {
            bridge.drawContent(scope)
            return
        }
        paint.colorFilter = PorterDuffColorFilter(color, PorterDuff.Mode.SRC_IN)
        val layer = canvas.saveLayer(bounds, paint)
        try { bridge.drawContent(scope) } finally { canvas.restoreToCount(layer) }
    }

    private fun MutableMap<Class<*>, Progress?>.getOrPutNullable(callback: Any): Progress? {
        val type = callback.javaClass
        if (containsKey(type)) return get(type)
        val result = type.declaredFields.asSequence().filterNot { it.type.isPrimitive || Modifier.isStatic(it.modifiers) }
            .mapNotNull { field ->
                field.isAccessible = true
                val target = field.get(callback)?.javaClass ?: return@mapNotNull null
                if (target.declaredFields.none { it.type == Float::class.javaPrimitiveType && !Modifier.isStatic(it.modifiers) })
                    return@mapNotNull null
                val method = target.declaredMethods.singleOrNull { it.parameterCount == 0 &&
                    it.returnType == Float::class.javaPrimitiveType && !Modifier.isStatic(it.modifiers) }
                    ?: return@mapNotNull null
                method.isAccessible = true
                Progress(field, method)
            }.firstOrNull()
        put(type, result)
        return result
    }

    private inline fun outlineText(step: Float, draw: (Float, Float) -> Unit) {
        draw(-step, 0f)
        draw(step, 0f)
        draw(0f, -step)
        draw(0f, step)
    }
}
