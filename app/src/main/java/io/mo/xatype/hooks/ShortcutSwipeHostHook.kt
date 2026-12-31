package io.mo.xatype.hooks

import android.content.res.Configuration
import android.graphics.RectF
import android.util.TypedValue
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import io.github.libxposed.api.XposedInterface
import io.mo.xatype.compat.HostSymbols
import io.mo.xatype.compat.KeyboardAbi
import io.mo.xatype.compat.abiField
import io.mo.xatype.compat.abiMethod
import io.mo.xatype.config.ConfigManager
import io.mo.xatype.language.KanaFlick
import io.mo.xatype.keyboard.BackspaceSwipeGesture
import io.mo.xatype.keyboard.PositionKeyCode
import io.mo.xatype.keyboard.KeyboardShortcutLayout
import io.mo.xatype.keyboard.ShortcutLabelColor
import io.mo.xatype.keyboard.ShortcutSwipeGesture
import io.mo.xatype.keyboard.ShortcutSwipeHostBridge
import io.mo.xatype.util.XposedUtils
import java.lang.ref.WeakReference
import java.util.WeakHashMap
import kotlin.math.min

/**
 * Bind to actual Compose key coordinates; cancel native input only once a downward drag wins.
 * With [geometry], letter keys without a swipe action are tracked too, for keyboard handwriting;
 * their native input is blocked while [suppress] holds (handwriting claimed the touch).
 */
class ShortcutSwipeHostHook(private val enabled: () -> Boolean, private val layout: () -> KeyboardShortcutLayout?,
                            private val floating: () -> Boolean = { false },
                            private val geometry: () -> Boolean = { false },
                            private val suppress: () -> Boolean = { false },
                            private val blockBackspaceUp: () -> Boolean = { false },
                            private val backspaceSwipe: () -> Boolean = { false },
                            private val slideDelete: () -> Boolean = { false },
                            private val editor: () -> android.inputmethodservice.InputMethodService? = { null },
                            private val hasPendingInput: () -> Boolean = { false },
                            private val onBackspaceClear: () -> Unit = {}) {
    /** The last docked key height, the reference for labels on the smaller floating keyboard. */
    @Volatile private var dockedKeyHeight = 0f
    private class Key(val owner: WeakReference<View>, var source: Any, var slot: Any, var action: String?,
                      var callback: Any, val state: Any, var layout: KeyboardShortcutLayout?) {
        var letter = false
        var japanese = false
        var language = false
        var backspace = false
        var coordinates: WeakReference<Any>? = null
        var originalModifier: Any? = null
        var decoratedModifier: Any? = null
        var labelModifier: Any? = null
        @Volatile var labelColor: Int = 0xFFFFFFFF.toInt()
        var width = Float.MAX_VALUE
        var letterCoordinates: WeakReference<Any>? = null
        var blockNative = false
        var lastRendered = 0L
    }
    private class Touch(val key: Key, val pointer: Int, val x: Float, val y: Float, val density: Float,
                        val gesture: ShortcutSwipeGesture = ShortcutSwipeGesture()) {
        var nativeCancelled = false
        var haptic = false
    }
    private class BackspaceTouch(val key: Key, val pointer: Int, val x: Float, val y: Float, val density: Float,
                                 val composing: Boolean,
                                 val gesture: BackspaceSwipeGesture) {
        var nativeCancelled = false
        var haptic = false
        var deletion: SlideDeletion? = null
        var hint: android.widget.TextView? = null

        fun showHint(view: View, show: Boolean) {
            if (view !is android.view.ViewGroup || show == (hint != null)) return
            hint?.let { view.overlay.remove(it) }
            hint = null
            if (!show) return
            val location = IntArray(2).also(view::getLocationOnScreen)
            val w = (74 * density).toInt().coerceAtMost(view.width)
            val h = (42 * density).toInt()
            val left = (x - location[0] - w / 2).toInt().coerceIn(0, view.width - w)
            val top = (y - location[1] - h - 28 * density).toInt().coerceAtLeast(0)
            hint = android.widget.TextView(view.context).apply {
                text = "清除"
                gravity = android.view.Gravity.CENTER
                setTextColor(android.graphics.Color.WHITE)
                textSize = 18f
                background = android.graphics.drawable.GradientDrawable().apply {
                    setColor(0xEE26262A.toInt())
                    cornerRadius = 10 * density
                }
                measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
                layout(left, top, left + w, top + h)
                view.overlay.add(this)
            }
        }
    }
    private val keys = WeakHashMap<View, MutableMap<String, Key>>()
    private val rendering = ThreadLocal<Key?>()
    private var touch: Touch? = null
    private var backspaceTouch: BackspaceTouch? = null
    private var drawFailureReported = false
    private var labelFailureReported = false
    private var renderSequence = 0L

    fun install(module: XposedInterface, loader: ClassLoader) {
        val abi = KeyboardAbi.require(loader, HostSymbols.KEYBOARD_SWIPE)
        val aiEditor by lazy {
            runCatching { AiSlideEditor(loader, abi.type("com.mi.ime.MiInputMethodService")) }
                .onFailure { XposedUtils.logError(module, "AI slide deletion unavailable", it) }.getOrNull()
        }
        val bridge = ShortcutSwipeHostBridge(loader, abi, ConfigManager::getShortcutMapping)
        val renderer = abi.namedMethods(abi.type("z9.w5"), "a").single {
            it.parameterCount >= 30 && it.parameterTypes.first() == bridge.key
        }
        // 0.2.1246 inserted two parameters ahead of onKeyPress, so positions come from types:
        // onKeyPress is the first key callback, and Compose's $changed ints follow the composer
        // with three bits per parameter, ten parameters per int.
        val callbackIndex = renderer.parameterTypes.indexOfFirst { it == bridge.pressCallback }
        val composerIndex = renderer.parameterTypes.indexOfFirst { it == abi.type("s0.p") }
        check(callbackIndex > MODIFIER_INDEX && composerIndex > callbackIndex) { "key renderer layout" }
        fun changedIndex(parameter: Int) = composerIndex + 1 + parameter / 10
        fun changedShift(parameter: Int) = 1 + 3 * (parameter % 10)
        val text = abi.namedMethods(abi.type("p0.n"), "a").single {
            it.parameterCount == 19 && it.parameterTypes[0] == String::class.java &&
                it.parameterTypes[1] == bridge.modifier
        }
        val dispatch = abi.type("d2.w").abiMethod(abi, "dispatchTouchEvent", MotionEvent::class.java)
        installBackspacePopups(module)
        module.hook(renderer).intercept { chain ->
            if (drawFailureReported) return@intercept chain.proceed()
            val swipe = enabled()
            val tracking = geometry()
            val backspaceEnabled = blockBackspaceUp() || backspaceSwipe() || slideDelete()
            val source = chain.getArg(0)!!
            val language = bridge.keyCode(source) == PositionKeyCode.LANGUAGE &&
                editor()?.let(KeyboardSelectionHook::languageCycle) != null
            val japanese = JapaneseLayout.visible && (bridge.isSpace(source) ||
                bridge.keyCode(source) in KanaFlick.groups)
            if (!swipe && !tracking && !backspaceEnabled && !language && !japanese) return@intercept chain.proceed()
            val currentLayout = layout()
            val backspace = backspaceEnabled && bridge.isBackspace(source)
            if (currentLayout == null && !backspace && !language && !japanese) return@intercept chain.proceed()
            val slot = KeyboardPositionsHook.originalSlot(source)
            val action = if (swipe && currentLayout != null) bridge.action(slot, currentLayout) else null
            val letter = tracking && currentLayout != null && bridge.letter(source)
            val trackBounds = letter || (tracking && currentLayout != null && ConfigManager.isToolbarHandwritingEnabled())
            if (action == null && !trackBounds && !backspace && !language && !japanese && keys.isEmpty()) return@intercept chain.proceed()
            val owner = bridge.view(chain.getArg(composerIndex)!!)
            val code = slot.javaClass.abiField(abi, "a").getInt(slot)
            val id = "${currentLayout ?: "ANY"}:${code}:${bridge.label(slot)}"
            if (action == null && !trackBounds && !backspace && !language && !japanese) {
                keys[owner]?.remove(id)
                return@intercept chain.proceed()
            }
            val key = keys.getOrPut(owner) { LinkedHashMap() }.getOrPut(id) {
                Key(WeakReference(owner), source, slot, action, bridge.unwrap(chain.getArg(callbackIndex)!!),
                    bridge.progressState(), currentLayout)
            }
            key.source = source
            key.slot = slot
            key.action = action
            key.language = language
            key.japanese = japanese
            key.letter = letter
            key.backspace = backspace
            key.layout = currentLayout
            key.callback = bridge.unwrap(chain.getArg(callbackIndex)!!)
            key.lastRendered = ++renderSequence
            val args = chain.args.toTypedArray()
            if (args[MODIFIER_INDEX] !== key.decoratedModifier && args[MODIFIER_INDEX] !== key.originalModifier &&
                args[MODIFIER_INDEX] !== key.labelModifier) {
                key.originalModifier = args[MODIFIER_INDEX]
                key.decoratedModifier = bridge.positioned(args[MODIFIER_INDEX]!!) {
                    key.coordinates = WeakReference(it)
                    key.width = bridge.bounds(it)?.width() ?: Float.MAX_VALUE
                }
                // Geometry/parent modifiers change on resize and layout switches.
                key.labelModifier = null
            }
            // Every key that carries a swipe action (nine-key, 18-key, Chinese/English 26-key) can show its label.
            args[MODIFIER_INDEX] = if (action != null && !KeyboardPositionsHook.minimalActive && ConfigManager.isShortcutLabelsEnabled()) {
                if (key.labelModifier == null) key.labelModifier = bridge.drawing(key.decoratedModifier!!) { scope ->
                    try {
                        val resources = key.owner.get()?.resources
                        if (resources == null) { bridge.drawContent(scope); return@drawing }
                        val dm = resources.displayMetrics
                        val reference = if (floating()) dockedKeyHeight.takeIf { it > 0f }
                            ?: REFERENCE_KEY_HEIGHT_DP * dm.density
                        else 0f.also { bridge.keyHeight(scope).takeIf { it > 0f }?.let { dockedKeyHeight = it } }
                        val outline = KeyboardThemeRuntime.artwork() != null
                        val color = ShortcutLabelColor.resolve(key.labelColor, ConfigManager.getShortcutLabelColor(),
                            ConfigManager.getShortcutLabelOpacity(), outline)
                        bridge.drawLabel(scope, key.action?.let(io.mo.xatype.keyboard.KeyboardShortcuts::label) ?: "", color,
                            TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, ConfigManager.getShortcutLabelSize().toFloat(), dm),
                            offsetX = ConfigManager.getShortcutLabelX() * dm.density,
                            bottomInset = (4f - ConfigManager.getShortcutLabelY()) * dm.density,
                            referenceHeight = reference,
                            keyBounds = key.coordinates?.get()?.let(bridge::bounds),
                            letterBounds = key.letterCoordinates?.get()?.let(bridge::bounds),
                            // Portrait letters can move on the canvas without changing their Compose bounds.
                            compact = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE,
                            density = dm.density,
                            minimumTextSizePx = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, MIN_COMPACT_LABEL_SIZE_SP, dm),
                            outline = outline)
                    } catch (failure: Throwable) {
                        if (!labelFailureReported) {
                            labelFailureReported = true
                            XposedUtils.logError(module, "Swipe shortcut label drawing unavailable", failure)
                        }
                    }
                }
                key.labelModifier ?: key.decoratedModifier ?: args[MODIFIER_INDEX]
            } else key.decoratedModifier ?: args[MODIFIER_INDEX]
            // Compose turns a cancelled touch into a release, so a cancelled press still types its key.
            args[callbackIndex] = bridge.guarded(key.callback) { key.blockNative || (key.letter && suppress()) }
            // Re-evaluate the injected modifier and callback without changing the renderer's slot layout.
            for (parameter in listOf(MODIFIER_INDEX, callbackIndex)) {
                val index = changedIndex(parameter)
                args[index] = markDifferent(args[index] as Int, changedShift(parameter))
            }
            val previous = rendering.get()
            rendering.set(key)
            try { chain.proceed(args) } finally {
                if (previous == null) rendering.remove() else rendering.set(previous)
            }
        }
        module.deoptimize(renderer)
        module.hook(text).intercept { chain ->
            val raw = chain.getArg(0) as String
            val stacked = chain.getArg(1)?.let { KeycapStyleHook.positionText(bridge, raw, it) }
            val key = rendering.get()?.takeIf { it.action != null &&
                raw.filterNot(Char::isWhitespace).equals(bridge.label(it.source).filterNot(Char::isWhitespace), ignoreCase = true) }
            if (key == null && stacked == null) return@intercept chain.proceed()
            val args = chain.args.toTypedArray()
            if (stacked != null) args[1] = stacked
            args[16] = markDifferent(args[16] as Int, TEXT_MODIFIER_SHIFT)
            if (key == null) return@intercept chain.proceed(args)
            val action = key.action!!
            val color = bridge.argb(args[2] as Long)
            key.labelColor = color
            // Native staggered rows extend the edge keys' hit regions beyond their keycaps.
            // Anchor the shortcut to the actual letter rather than the larger hit region.
            val positioned = bridge.positioned(args[1]!!) { key.letterCoordinates = WeakReference(it) }
            args[1] = bridge.drawing(positioned) { scope ->
                if (drawFailureReported) { bridge.drawContent(scope); return@drawing }
                try {
                    val density = key.owner.get()?.resources?.displayMetrics?.density ?: 1f
                    bridge.draw(scope, key.state, action, color, min(ShortcutSwipeGesture.ICON_SIZE * density, key.width * 0.65f))
                } catch (failure: Throwable) {
                    if (!drawFailureReported) {
                        drawFailureReported = true
                        XposedUtils.logError(module, "Swipe shortcut drawing unavailable", failure)
                    }
                    bridge.drawContent(scope)
                }
            }
            chain.proceed(args)
        }
        module.deoptimize(text)
        var languageTouch: LanguageKeyGesture? = null
        io.mo.xatype.util.HookLifetime.onMainCleanup { languageTouch?.cancel(); languageTouch = null }
        var japaneseTouch: JapaneseKeyGesture? = null
        io.mo.xatype.util.HookLifetime.onMainCleanup { japaneseTouch?.cancel(); japaneseTouch = null }
        module.hook(dispatch).intercept { chain ->
            val view = chain.thisObject as View
            val event = chain.getArg(0) as MotionEvent
            if (event.actionMasked != MotionEvent.ACTION_DOWN) {
                languageTouch?.takeIf { it.view === view }?.let { gesture ->
                    gesture.event(event)
                    if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
                        languageTouch = null
                    }
                    return@intercept true
                }
                japaneseTouch?.takeIf { it.view === view }?.let { gesture ->
                    gesture.event(event)
                    if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
                        japaneseTouch = null
                    }
                    return@intercept true
                }
            }
            fun reset() {
                touch?.let { current ->
                    bridge.progress(current.key.state, 0f)
                    // Let pending native cancellation callbacks drain before accepting a fresh callback.
                    current.key.owner.get()?.post { current.key.blockNative = false }
                }
                touch = null
                backspaceTouch?.let { current ->
                    current.key.owner.get()?.let { current.showHint(it, false) }
                    current.key.owner.get()?.post { current.key.blockNative = false }
                }
                backspaceTouch = null
            }
            if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                reset()
                japaneseTouch?.cancel()
                japaneseTouch = null
                languageTouch?.cancel()
                languageTouch = null
                if (!drawFailureReported && event.pointerCount == 1) {
                    val hit = keys[view]?.values?.asSequence()?.filter {
                        it.language || (JapaneseLayout.visible && it.japanese)
                    }?.mapNotNull { key ->
                        val rect = key.coordinates?.get()?.let { runCatching { bridge.bounds(it) }.getOrNull() }
                        if (rect?.contains(event.rawX, event.rawY) == true) key to rect else null
                    }?.maxByOrNull { it.first.lastRendered }
                    val ime = if (hit != null) editor() else null
                    if (ime != null && hit != null && hit.first.language) {
                        val cycle = KeyboardSelectionHook.languageCycle(ime)
                        if (cycle != null) {
                            languageTouch = LanguageKeyGesture(module, view, ime, cycle, hit.second, event).also { it.start() }
                            return@intercept true
                        }
                    } else if (ime != null && hit != null) {
                        val (key, rect) = hit
                        val source = key.source
                        val callback = key.callback
                        val group = KanaFlick.groups[bridge.keyCode(source)]
                        if (bridge.isSpace(source) || (group != null && JapaneseLayout.kana)) {
                            val gesture = JapaneseKeyGesture(module, view, ime, group, rect, event) { c ->
                                bridge.dispatch(callback, if (c == null) source else bridge.japaneseKey(source, c))
                            }
                            japaneseTouch = gesture
                            gesture.start()
                            return@intercept true
                        }
                    }
                }
                if (!drawFailureReported && event.pointerCount == 1) {
                    val currentLayout = layout()
                    val key = if (enabled() && currentLayout != null) {
                        // Compose can reuse attached coordinates when case/layout changes. A
                        // cached key from the old case can still share those bounds; guard the
                        // most recently rendered key, not the last key ever added to the map.
                        keys[view]?.values?.filter { candidate ->
                            candidate.action != null && candidate.layout == currentLayout && candidate.coordinates?.get()?.let {
                                bridge.bounds(it)?.contains(event.rawX, event.rawY)
                            } == true
                        }?.maxByOrNull { it.lastRendered }
                    } else null
                    if (key != null) {
                        key.blockNative = false
                        touch = Touch(key, event.getPointerId(0), event.rawX, event.rawY,
                            view.resources.displayMetrics.density)
                    } else if (blockBackspaceUp() || backspaceSwipe() || slideDelete()) {
                        val bsKey = keys[view]?.values?.filter { candidate ->
                            candidate.backspace && candidate.coordinates?.get()?.let {
                                bridge.bounds(it)?.contains(event.rawX, event.rawY)
                            } == true
                        }?.maxByOrNull { it.lastRendered }
                        if (bsKey != null) {
                            val composing = hasPendingInput()
                            val allowLeft = if (composing) backspaceSwipe() else slideDelete()
                            val blockUp = blockBackspaceUp()
                            if (!allowLeft && !blockUp) return@intercept chain.proceed()
                            bsKey.blockNative = false
                            backspaceTouch = BackspaceTouch(bsKey, event.getPointerId(0), event.rawX, event.rawY,
                                view.resources.displayMetrics.density, composing,
                                BackspaceSwipeGesture(blockUp = blockUp, allowLeft = allowLeft))
                        }
                    }
                }
                return@intercept chain.proceed()
            }
            val bs = backspaceTouch?.takeIf { it.key.owner.get() === view }
            if (bs != null) {
                val nativeWasCancelled = bs.nativeCancelled
                if (drawFailureReported || event.pointerCount != 1 ||
                    event.actionMasked == MotionEvent.ACTION_CANCEL || event.findPointerIndex(bs.pointer) < 0) {
                    bs.showHint(view, false)
                    bs.deletion?.move(0)
                    bs.deletion = null
                    bs.gesture.cancel()
                    if (event.actionMasked == MotionEvent.ACTION_CANCEL || event.actionMasked == MotionEvent.ACTION_UP) reset()
                    return@intercept if (nativeWasCancelled) true else chain.proceed()
                }
                if (event.actionMasked == MotionEvent.ACTION_MOVE || event.actionMasked == MotionEvent.ACTION_UP) {
                    val dx = (event.rawX - bs.x) / bs.density
                    val dy = (event.rawY - bs.y) / bs.density
                    val moving = bs.gesture.move(dx, dy)
                    if ((bs.gesture.dragging || bs.gesture.blockedUp) && !bs.nativeCancelled) {
                        val cancel = MotionEvent.obtain(event).apply { action = MotionEvent.ACTION_CANCEL }
                        bs.nativeCancelled = true
                        bs.key.blockNative = true
                        try { chain.proceed(arrayOf(cancel)) } finally { cancel.recycle() }
                        view.parent?.requestDisallowInterceptTouchEvent(true)
                        if (bs.gesture.dragging && !bs.composing && !hasPendingInput()) bs.deletion = SlideDeletion.start(editor) { aiEditor }
                    }
                    if (bs.composing) bs.showHint(view, bs.gesture.armed)
                    else if (moving) bs.deletion?.move(slideDeleteCount(dx, dy))
                    if (bs.gesture.armed && !bs.haptic) {
                        bs.haptic = true
                        view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                    }
                    if (event.actionMasked == MotionEvent.ACTION_UP) {
                        val result = bs.gesture.release()
                        val cancelled = bs.nativeCancelled
                        reset()
                        if (bs.composing && result == BackspaceSwipeGesture.Release.CLEAR) runCatching {
                            onBackspaceClear()
                        }.onFailure { XposedUtils.logError(module, "Backspace swipe clear failed", it) }
                        return@intercept if (cancelled) true else chain.proceed()
                    }
                }
                return@intercept if (bs.nativeCancelled) true else chain.proceed()
            }
            val current = touch?.takeIf { it.key.owner.get() === view } ?: return@intercept chain.proceed()
            val nativeWasCancelled = current.nativeCancelled
            if (drawFailureReported || !enabled() || current.key.layout != layout() || event.pointerCount != 1 ||
                event.actionMasked == MotionEvent.ACTION_CANCEL || event.findPointerIndex(current.pointer) < 0) {
                current.gesture.cancel()
                bridge.progress(current.key.state, 0f)
                if (event.actionMasked == MotionEvent.ACTION_CANCEL || event.actionMasked == MotionEvent.ACTION_UP) reset()
                return@intercept if (nativeWasCancelled) true else chain.proceed()
            }
            if (event.actionMasked == MotionEvent.ACTION_MOVE || event.actionMasked == MotionEvent.ACTION_UP) {
                current.gesture.move((event.rawX - current.x) / current.density, (event.rawY - current.y) / current.density)
                if (current.gesture.dragging && !current.nativeCancelled) {
                    val cancel = MotionEvent.obtain(event).apply { action = MotionEvent.ACTION_CANCEL }
                    current.nativeCancelled = true
                    current.key.blockNative = true
                    try { chain.proceed(arrayOf(cancel)) } finally { cancel.recycle() }
                    view.parent?.requestDisallowInterceptTouchEvent(true)
                }
                bridge.progress(current.key.state, current.gesture.progress)
                if (current.gesture.armed && !current.haptic) {
                    current.haptic = true
                    view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                }
                if (event.actionMasked == MotionEvent.ACTION_UP) {
                    val result = current.gesture.release()
                    val cancelled = current.nativeCancelled
                    reset()
                    if (result == ShortcutSwipeGesture.Release.ACTION) runCatching {
                        val action = current.key.action!!
                        // Layout changes must not wait for the host's next key callback.
                        val ime = if (OneHandPolicy.actionSide(action) != null) OneHandHook.service() else null
                        if (ime != null) OneHandHook.perform(ime, action)
                        else bridge.dispatch(current.key.callback, bridge.actionKey(current.key.slot, action))
                    }.onFailure { XposedUtils.logError(module, "Swipe shortcut failed: ${current.key.action}", it) }
                    return@intercept if (cancelled) true else chain.proceed()
                }
            }
            if (current.nativeCancelled) true else chain.proceed()
        }
        module.deoptimize(dispatch)
        this.bridge = bridge
    }

    private fun installBackspacePopups(module: XposedInterface) {
        val popups = HostSymbols.method(HostSymbols.BACKSPACE_POPUPS) ?: return
        val direction = HostSymbols.field(HostSymbols.BACKSPACE_DIRECTION) ?: return
        runCatching {
            module.hook(popups).intercept { chain ->
                val position = chain.getArg(0)
                // Both backspace paths use this provider. Other key previews
                // use different providers and DOWN is the separate undo popup.
                if (direction.declaringClass.isInstance(position) && blockBackspaceUp() &&
                    (direction.get(position) as? Enum<*>)?.name == "UP") {
                    return@intercept null
                }
                chain.proceed()
            }
            module.deoptimize(popups)
        }.onFailure {
            HostSymbols.markUnavailable(HostSymbols.BACKSPACE_POPUPS, it)
            XposedUtils.logError(module, "Backspace clear popup hook unavailable", it)
        }
    }

    private var bridge: ShortcutSwipeHostBridge? = null

    /** A swipe gesture currently owns the touch (a downward shortcut or backspace gesture). */
    fun tracking(): Boolean = touch != null || backspaceTouch != null

    /** Only the toolbar mode includes number and function keys. */
    fun keyBounds(lettersOnly: Boolean): List<RectF> {
        val bridge = bridge ?: return emptyList()
        val currentLayout = layout() ?: return emptyList()
        return keys.entries.filter { it.key.isAttachedToWindow }.flatMap { (_, byId) ->
            byId.values.filter { (!lettersOnly || it.letter) && it.layout == currentLayout }
                .mapNotNull { key -> key.coordinates?.get()?.let { runCatching { bridge.bounds(it) }.getOrNull() } }
        }
    }

    private companion object {
        /** The key's Modifier, unmoved in every verified renderer. */
        const val MODIFIER_INDEX = 2
        /** A typical docked letter key, used until one has been drawn docked. */
        const val REFERENCE_KEY_HEIGHT_DP = 56f
        const val MIN_COMPACT_LABEL_SIZE_SP = 8f
        /** Text's Modifier is its second parameter. */
        const val TEXT_MODIFIER_SHIFT = 1 + 3 * 1

        /**
         * Compose only calls changed(), which consumes a slot, for parameters the caller left uncertain.
         * Clearing a caller-certified state to uncertain adds slots on hooked keys only, and a host key
         * group reused by an unhooked key (nine-key "ABC" -> number "2") then reads misaligned slots.
         * Mark certified parameters Different instead: the slot layout stays and the value is re-read.
         */
        fun markDifferent(changed: Int, shift: Int): Int {
            val state = (changed shr shift) and 0x7
            if (state and 0x3 == 0) return changed
            return (changed and (0x7 shl shift).inv()) or (((state and 0x4) or 0x2) shl shift)
        }
    }
}
