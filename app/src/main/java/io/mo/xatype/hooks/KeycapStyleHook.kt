package io.mo.xatype.hooks

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.RectF
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.view.View
import io.github.libxposed.api.XposedInterface
import io.mo.xatype.compat.HostSymbols
import io.mo.xatype.compat.KeyboardAbi
import io.mo.xatype.compat.TargetCompatibility
import io.mo.xatype.compat.abiField
import io.mo.xatype.config.ConfigManager
import io.mo.xatype.keyboard.KeycapBackground
import io.mo.xatype.keyboard.KeycapDrawing
import io.mo.xatype.keyboard.KeycapFill
import io.mo.xatype.keyboard.KeycapImages
import io.mo.xatype.keyboard.KeycapKeys
import io.mo.xatype.keyboard.KeycapLayout
import io.mo.xatype.keyboard.KeycapStyle
import io.mo.xatype.keyboard.KeycapStyles
import io.mo.xatype.keyboard.KeycapText
import io.mo.xatype.keyboard.ShortcutSwipeHostBridge
import io.mo.xatype.util.HookLifetime
import io.mo.xatype.util.XposedUtils
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.lang.reflect.Modifier

/** Work inside the native keycap's padded Compose layer. The outer key node still handles input. */
internal object KeycapStyleHook {
    private const val CLIP_SHAPE_DEFAULTS = 124927

    private class Render(
        val style: KeycapStyle, val owner: View, val normal: Any?, val pressed: Any?,
        val surface: Int, var nativeColor: Int, val nativeGradient: Int?, val nativeText: Int
    ) {
        var reachedCap = false
        var reachedPress = false
        var gradient = false
        val replacesBackground get() = style.shape != null || style.pressed != null || style.background != null
        val hidesNativeShadow get() = style.shape != null || style.background?.fill == KeycapFill.CLEAR
        val hidesNativeBorder get() = hidesNativeShadow || style.label != null ||
            style.background?.fill in CUSTOM_FILL || style.pressed?.fill in CUSTOM_FILL
    }

    private class Progress(private val from: Field, private val read: Method) {
        fun amount(callback: Any): Float = (read.invoke(from.get(callback)) as Float).coerceIn(0f, 1f)
    }

    private val CUSTOM_FILL = setOf(KeycapFill.SOLID, KeycapFill.IMAGE, KeycapFill.CLEAR)

    private class Images(owner: View, private val bridge: ShortcutSwipeHostBridge) {
        private val assets = KeycapImages.Cache(owner.context.applicationContext, remote = true)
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

    fun install(module: XposedInterface, loader: ClassLoader, layout: () -> KeycapLayout) {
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
        val graphics = Class.forName("androidx.compose.ui.graphics.a", false, loader).declaredMethods.single {
            it.parameterCount == 7 && it.parameterTypes.first() == bridge.modifier &&
                it.parameterTypes.last() == Int::class.javaPrimitiveType
        }
        val shape = graphics.parameterTypes[5]
        val foundation = Class.forName("androidx.compose.foundation.a", false, loader).declaredMethods
        val solid = foundation.single { it.parameterCount == 3 && it.parameterTypes[0] == bridge.modifier &&
            it.parameterTypes[1] == Long::class.javaPrimitiveType && it.parameterTypes[2] == shape }
        val brush = foundation.single { it.parameterCount == 4 && it.parameterTypes[0] == bridge.modifier &&
            it.parameterTypes[2] == shape && it.parameterTypes[3] == Int::class.javaPrimitiveType }
        val drawBehind = Class.forName("androidx.compose.ui.draw.a", false, loader)
            .getDeclaredMethod("a", bridge.modifier, bridge.callback)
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
        val active = ThreadLocal<Render?>()
        val progress = mutableMapOf<Class<*>, Progress?>()
        var images: Images? = null
        var lastRaw = ""
        var styles = KeycapStyles()
        var drawFailureReported = false
        var pressUnavailableReported = false

        module.hook(renderer).intercept { chain ->
            if (drawFailureReported || !ConfigManager.isStyleEnabled()) return@intercept chain.proceed()
            val raw = ConfigManager.getKeycapStyles()
            if (raw.isEmpty()) return@intercept chain.proceed()
            if (lastRaw != raw) {
                styles = KeycapStyles.decode(raw)
                lastRaw = raw
            }
            val source = chain.getArg(0)!!
            val keyKind = (kind.get(source) as Enum<*>).name
            val currentLayout = layout()
            val keyCode = code.getInt(source)
            val id = KeycapKeys.id(currentLayout, keyCode, keyKind) ?: return@intercept chain.proceed()
            val isLetter = keyKind == "CHAR" && KeycapKeys.letter(currentLayout, keyCode, bridge.label(source))
            val style = styles.resolve(id, isLetter)
            if (style.empty) return@intercept chain.proceed()
            val owner = bridge.view(chain.getArg(composer)!!)
            val cache = images ?: Images(owner, bridge).also { images = it }
            val colors = chain.getArg(1)!!
            val enter = keyKind == "ENTER"
            val field = when {
                enter -> "keyBackgroundEnter"
                isLetter || keyKind == "SPACE" -> "keyBackgroundDefault"
                else -> "keyBackgroundSpecial"
            }
            val useNative = style.background?.fill == KeycapFill.NATIVE
            val render = Render(style, owner, cache.state(style.background?.image), cache.state(style.pressed?.image),
                paletteColor(colors, "keyboardBackground"), paletteColor(colors, field, useNative),
                if (enter) paletteColor(colors, "keyBackgroundEnterGradientEnd", useNative) else null,
                paletteColor(colors, if (enter) "keyTextColorEnter" else "keyTextColor"))
            val previous = active.get()
            active.set(render)
            try { chain.proceed() } finally {
                if (previous == null) active.remove() else active.set(previous)
            }
        }
        module.hook(graphics).intercept { chain ->
            val render = active.get()
            if (render == null || render.reachedCap || chain.getArg(6) != CLIP_SHAPE_DEFAULTS)
                return@intercept chain.proceed()
            render.reachedCap = true
            if (render.style.shape == null) chain.proceed() else chain.getArg(0)
        }
        for (background in listOf(solid, brush)) {
            module.hook(background).intercept { chain ->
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
            val original = chain.getArg(1)!!
            val pressed = render.style.pressed?.takeUnless { it.fill == KeycapFill.NATIVE }
            val pressedProgress = if (render.replacesBackground) progress.getOrPutNullable(original) else null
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
                        drawing.geometry(bounds, render.style.shape, 0f)
                        val amount = pressedProgress?.amount(original) ?: 0f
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
                                val highlight = if (KeyboardContrast.isDark(color)) Color.BLACK else Color.WHITE
                                drawing.fill(canvas, KeycapBackground(KeycapFill.SOLID, highlight, opacity = 18),
                                    null, render.nativeColor, amount)
                            } else {
                                drawing.fill(canvas, pressed, pressedBitmap, render.nativeColor, amount)
                            }
                        }
                        val label = effective.label
                        val background = effective.background?.fill
                        val tint = label?.mode == KeycapText.AUTO || label?.mode == KeycapText.CUSTOM ||
                            label == null && (background == KeycapFill.SOLID || background == KeycapFill.IMAGE)
                        if (tint || label?.outline == true) {
                            drawForeground(bridge, scope, canvas, paint, bounds, outlineBounds, color, tint,
                                if (label?.outline == true) render.owner.resources.displayMetrics.density else 0f)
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

        suppressNativeElevation(module, loader, active)
        for (method in listOf(renderer, graphics, solid, brush, drawBehind)) module.deoptimize(method)
        XposedUtils.log(module, "Per-key appearance installed")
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
