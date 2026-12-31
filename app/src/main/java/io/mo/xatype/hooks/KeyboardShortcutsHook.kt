package io.mo.xatype.hooks

import io.mo.xatype.compat.imeMethod

import android.graphics.RectF
import android.inputmethodservice.InputMethodService
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import io.github.libxposed.api.XposedInterface
import io.mo.xatype.compat.HostCoroutines
import io.mo.xatype.compat.HostSymbols
import io.mo.xatype.compat.KeyboardAbi
import io.mo.xatype.compat.abiField
import io.mo.xatype.compat.abiMethod
import io.mo.xatype.config.ConfigManager
import io.mo.xatype.keyboard.HandwritingRecognizer
import io.mo.xatype.keyboard.WechatQwerty
import io.mo.xatype.keyboard.CustomKey
import io.mo.xatype.keyboard.PositionKeyCode
import io.mo.xatype.keyboard.KeyboardChoice
import io.mo.xatype.keyboard.KeyboardShortcutActions
import io.mo.xatype.keyboard.KeyboardShortcutHostActions
import io.mo.xatype.keyboard.KeyboardShortcutHostLayout
import io.mo.xatype.keyboard.KeyboardShortcutLayout
import io.mo.xatype.keyboard.KeyboardShortcuts
import io.mo.xatype.keyboard.ToolbarSurface
import io.mo.xatype.util.XposedUtils
import io.mo.xatype.util.HookLifetime

/** Native nine/26-key integration; does not load or require either experimental decoder. */
object KeyboardShortcutsHook {
    private var writer: KeyboardHandwriting? = null

    internal fun hasHandwriting() = writer != null

    internal fun toggleHandwriting(ime: InputMethodService) {
        if (!ConfigManager.isToolbarHandwritingEnabled()) return
        if (writer?.toggle(ime) != true) {
            android.widget.Toast.makeText(ime, "请在中文键盘中使用单字手写", android.widget.Toast.LENGTH_SHORT).show()
        }
    }

    /**
     * Keyboards whose visible keys come from the native layouts. The shape (虎码/五笔) keyboard
     * replaces only the PINYIN engine and keeps the native 26-key layout and candidate callbacks.
     */
    private val shortcutKeyboards = setOf(KeyboardChoice.PINYIN, KeyboardChoice.KEYBOARD18,
        KeyboardChoice.KEYBOARD14, KeyboardChoice.SHAPE, KeyboardChoice.JAPANESE)

    @Volatile private var service: InputMethodService? = null
    @Volatile private var supported: Boolean? = null
    @Volatile private var layoutMode = "PINYIN"
    @Volatile private var nativeLayoutId = ""

    @Volatile private var swipeInstalled = false
    internal fun searchAction(): Boolean {
        val options = service?.currentInputEditorInfo?.imeOptions ?: return false
        return options and EditorInfo.IME_MASK_ACTION == EditorInfo.IME_ACTION_SEARCH &&
            options and EditorInfo.IME_FLAG_NO_ENTER_ACTION == 0
    }

    internal fun languageMode() = layoutMode
    internal fun pinyinLayout() = swipeInstalled && layoutMode == "PINYIN"

    private var readSurface: (InputMethodService) -> ToolbarSurface = { ToolbarSurface.NONE }

    internal fun toolbarSurface(): ToolbarSurface {
        val ime = service ?: return ToolbarSurface.NONE
        return runCatching { readSurface(ime) }.getOrDefault(ToolbarSurface.NONE)
    }

    // Resolve the monitor's read-only StateFlow once. Only test whether a suggestion exists.
    private fun clipboardSuggestion(host: Class<*>): ((InputMethodService) -> Boolean)? = runCatching {
        val monitor = host.imeMethod("getClipboardMonitor")
        val hasSuggestion = clipboardEntryReader(monitor.returnType)
        val visible: (InputMethodService) -> Boolean = { ime ->
            hasSuggestion(monitor.invoke(ime)!!)
        }
        visible
    }.getOrNull()

    private fun singleHandLayout(ime: InputMethodService): Boolean {
        if (ConfigManager.getOneHandSide() == OneHandPolicy.OFF) return false
        val config = ime.resources.configuration
        return config.orientation == android.content.res.Configuration.ORIENTATION_PORTRAIT &&
            !ime.isFullscreenMode
    }

    fun install(module: XposedInterface, loader: ClassLoader) {
        val abi = KeyboardAbi.require(loader, HostSymbols.KEYBOARD_LAYOUT, HostSymbols.KEYBOARD_ACTIONS, HostSymbols.KEYBOARD_SWIPE)
        val layouts = KeyboardShortcutHostLayout(loader, abi)
        val actions = KeyboardShortcutHostActions(loader, abi)
        val hostService = abi.type("com.mi.ime.MiInputMethodService")
        val manager = abi.type("ab.p1")
        val context = manager.declaredFields.single { hostService.isAssignableFrom(it.type) }
            .apply { isAccessible = true }
        val engineType = abi.type("z8.g")
        val factory = KeyboardAbi.qwertyFactory(abi)
        val callbacks = abi.type("ab.b1")
        val handler = abi.namedMethods(abi.type("ab.f1"), "c").single {
            it.parameterCount >= 2 && it.parameterTypes[0] == layouts.key && it.parameterTypes[1] == callbacks
        }
        // From 0.2.1358 the handler is a suspend function: (key, callbacks, continuation) -> Object.
        val coroutines = if (handler.parameterCount == 3) HostCoroutines(loader) else null
        require((coroutines == null) == !actions.suspending)
        val mainCallbacks = if (coroutines != null)
            hostService.imeMethod("getKeyHandlerCallbacks") else null
        val callbackGetter = mainCallbacks ?: runCatching {
            hostService.imeMethod("getKeyHandlerCallbacks")
        }.getOrNull()
        val clipboard = clipboardSuggestion(hostService)
        // The idle suggestion row has its own candidate list, independent of engine composition.
        val suggestionManager = hostService.methods.firstOrNull {
            (it.name == "getCandidateManager\$app_iflytekFullRelease" || it.name == "getCandidateManager\$app") && it.parameterCount == 0
        }
        val suggestions = suggestionManager?.returnType?.fields?.firstOrNull { it.name == "j" }
        val suggestionValue = suggestions?.type?.methods?.firstOrNull { it.name == "getValue" && it.parameterCount == 0 }
        val label = layouts.key.abiField(abi, "b").apply { isAccessible = true }
        val kind = layouts.key.abiField(abi, "f").apply { isAccessible = true }
        val popup = layouts.key.abiField(abi, "i").apply { isAccessible = true }
        val mode = callbacks.abiMethod(abi, "m")
        val layoutId = callbacks.abiMethod(abi, "A")
        val visibleLayoutId = layouts.layout.abiField(abi, "a").apply { isAccessible = true }
        // The setter also sees T9 and temporary number panels, which bypass the QWERTY factory.
        val setLayout = manager.declaredMethods.single {
            it.returnType == Void.TYPE && it.parameterTypes.contentEquals(arrayOf(layouts.layout))
        }.apply { isAccessible = true }
        require(factory.returnType == layouts.layout && (handler.returnType == Void.TYPE || coroutines != null))

        fun visibleLayout(): KeyboardShortcutLayout? {
            val selected = service?.let { KeyboardSelectionHook.selected(it) }
            return KeyboardShortcutLayout.fromHost(layoutMode, nativeLayoutId,
                keyboard18 = selected == KeyboardChoice.KEYBOARD18, keyboard14 = selected == KeyboardChoice.KEYBOARD14)
        }
        var swipe: ShortcutSwipeHostHook? = null
        val handwriting = installHandwriting(module, loader, hostService, actions, coroutines, ::visibleLayout) { swipe }

        if (handwriting != null && coroutines != null && abi.hasType("candidate.Select")) {
            runCatching {
                handwriting.nativeCandidates = HandwritingCandidates(module, abi, coroutines.unit, handwriting::choose)
            }.onFailure {
                HostSymbols.markUnavailable(HostSymbols.HANDWRITING, it)
                XposedUtils.logWarn(module, "Native handwriting row unavailable: $it")
            }
        }

        fun captureManager(instance: Any) {
            service = context.get(instance) as InputMethodService
            supported = true
            handwriting?.let { writer -> service?.let(writer::attach) }
        }

        val modeChange = manager.abiMethod(abi, "H", engineType,
            android.view.inputmethod.EditorInfo::class.java, Boolean::class.javaPrimitiveType)
        val editorChange = manager.abiMethod(abi, "G", android.view.inputmethod.EditorInfo::class.java, engineType)
        for ((method, index) in listOf(modeChange to 0, editorChange to 1)) {
            module.hook(method).intercept { chain ->
                handwriting?.reset()
                captureManager(chain.thisObject!!)
                (chain.getArg(index) as? Enum<*>)?.let { layoutMode = it.name }
                service?.currentInputEditorInfo?.let {
                    KeycapStyleHook.updateSearch?.invoke(it.initialSelStart, it.initialSelEnd)
                }
                KeycapStyleHook.refreshLanguageLabel(service)
                chain.proceed()
            }
            module.deoptimize(method)
        }
        module.hook(factory).intercept { chain ->
            captureManager(chain.thisObject!!)
            chain.proceed()
        }
        module.deoptimize(factory)
        module.hook(setLayout).intercept { chain ->
            captureManager(chain.thisObject!!)
            val nextLayout = visibleLayoutId.get(chain.getArg(0)) as String
            if (nativeLayoutId != nextLayout) handwriting?.reset()
            nativeLayoutId = nextLayout
            KeycapStyleHook.refreshLanguageLabel(service)
            chain.proceed()
        }
        module.deoptimize(setLayout)
        val uiManager = HostSymbols.method(HostSymbols.UI_MANAGER)
        val modeGetter = HostSymbols.method(HostSymbols.UI_MODE)
        val uiFloating = HostSymbols.method(HostSymbols.UI_FLOATING)
        if (uiManager != null && modeGetter != null && uiFloating != null) readSurface = { ime ->
            val ui = uiManager.invoke(ime)
            ToolbarSurface.resolve((modeGetter.invoke(ui) as? Enum<*>)?.name,
                uiFloating.invoke(ui) != false, singleHandLayout(ime)) {
                callbackGetter?.invoke(ime)?.let(actions::showsCandidates) == true ||
                    clipboard?.invoke(ime) == true || (suggestionValue?.invoke(
                        suggestions.get(suggestionManager.invoke(ime))) as? Collection<*>)?.isNotEmpty() == true
            }
        }
        val uiMode = modeGetter?.returnType
        val emojiMode = uiMode?.enumConstants?.firstOrNull { (it as Enum<*>).name == "EMOJI" }
        val setMode = uiManager?.returnType?.declaredMethods?.singleOrNull {
            it.returnType == Void.TYPE && it.parameterTypes.contentEquals(arrayOf(uiMode, Boolean::class.javaPrimitiveType))
        }?.apply { isAccessible = true }
        if (handwriting != null && setMode != null && ConfigManager.isToolbarHandwritingEnabled()) {
            module.hook(setMode).intercept { chain ->
                if ((chain.getArg(0) as? Enum<*>)?.name != "MAIN") handwriting.leaveToolbarMode()
                chain.proceed()
            }
            module.deoptimize(setMode)
        }
        runCatching {
            val shift = KeyboardShiftLock(handler)
            module.hook(shift.dispatch).intercept { chain ->
                val key = chain.args[0] ?: return@intercept chain.proceed()
                if ((kind.get(key) as? Enum<*>)?.name != "SHIFT" || !ConfigManager.isShiftLockEnabled())
                    return@intercept chain.proceed()
                val target = chain.args[1] ?: return@intercept chain.proceed()
                val result = chain.proceed()
                runCatching { shift.afterPress(target) }
                    .onFailure { XposedUtils.logWarn(module, "Shift lock unavailable: $it") }
                result
            }
            module.deoptimize(shift.dispatch)
        }.onFailure { XposedUtils.logWarn(module, "Cannot bind Shift dispatcher: $it") }
        module.hook(handler).intercept { chain ->
            // A null key resumes the native handler's own state machine.
            val key = chain.args[0] ?: return@intercept chain.proceed()
            val code = layouts.code(key)
            // Accessibility clicks can arrive without a MotionEvent.
            if (code == PositionKeyCode.LANGUAGE) {
                service?.let { ime ->
                    KeyboardSelectionHook.languageCycle(ime)?.let { cycle ->
                        KeyboardSelectionHook.switchLanguage(module, ime, cycle, cycle.next)
                        return@intercept coroutines?.unit
                    }
                }
            }
            if (code == io.mo.xatype.language.KanaFlick.GLOBE.code && JapaneseLayout.visible) {
                service?.let { KeyboardSelectionHook.returnToPinyin(module, it) }
                return@intercept coroutines?.unit
            }
            if (CustomKey.isCustom(code)) {
                val text = CustomKey.textFor(code, ConfigManager::getKeyboardPositions)
                    ?.takeIf { it.caption == layouts.label(key) } ?: return@intercept coroutines?.unit
                val target = chain.getArg(1) ?: return@intercept coroutines?.unit
                fun failed(error: Throwable) = XposedUtils.logError(module, "Custom key input failed", error)
                if (coroutines == null) {
                    runCatching {
                        if (actions.hasPending(target)) actions.finishInput(target)
                        actions.commitText(target, text.value)
                    }.onFailure(::failed)
                    return@intercept null
                }
                val caller = chain.args[2]!!
                val ime = service
                val editor = ime?.currentInputEditorInfo
                return@intercept coroutines.suspendHook(caller, ::failed) { finish ->
                    val context = coroutines.context(caller)
                    fun commit() {
                        if (ime?.currentInputEditorInfo !== editor) return finish(Result.success(null))
                        coroutines.start(context, { actions.commitText(target, text.value, it) }, finish)
                    }
                    if (ime != null && mainCallbacks?.invoke(ime) === target && actions.hasPending(target)) {
                        actions.finishInput(coroutines, context, ime, target) { result ->
                            if (result.isSuccess) commit() else finish(result)
                        }
                    } else commit()
                }
            }
            if (code == WechatQwerty.EMOJI) {
                val ime = service ?: return@intercept coroutines?.unit
                runCatching {
                    checkNotNull(setMode).invoke(checkNotNull(uiManager).invoke(ime), checkNotNull(emojiMode), false)
                }.onFailure {
                    XposedUtils.logError(module, "Could not open emoji panel", it)
                    android.widget.Toast.makeText(ime, "请从顶部工具栏打开表情", android.widget.Toast.LENGTH_SHORT).show()
                }
                return@intercept coroutines?.unit
            }
            val action = label.get(key) as String
            if (!KeyboardShortcuts.isAction(action) || (kind.get(key) as Enum<*>).name != "CHAR" ||
                (popup.get(key) as? List<*>)?.contains(action) != true)
                return@intercept chain.proceed()
            val ime = service ?: return@intercept chain.proceed()
            val target = chain.getArg(1)!!
            val selectedKeyboard = KeyboardSelectionHook.selected(ime)
            val currentMode = (mode.invoke(target) as? Enum<*>)?.name
            // Chinese 18/14-key owns its decoder; English uses the native engine and must
            // finish native composition here before dispatching any editor action.
            if (selectedKeyboard.grouped && currentMode != "ENGLISH")
                return@intercept chain.proceed()
            if (supported != true || selectedKeyboard !in shortcutKeyboards ||
                KeyboardShortcutLayout.fromHost(currentMode,
                    layoutId.invoke(target) as? String, keyboard18 = false) == null) return@intercept coroutines?.unit
            // Consume stale popup actions after disabling as well, never insert their labels.
            if (!ConfigManager.isKeyboardShortcutsEnabled()) return@intercept coroutines?.unit
            if (ClipboardShortcutHook.perform(module, ime, action)) return@intercept coroutines?.unit
            if (TextEditHook.perform(module, ime, action)) return@intercept coroutines?.unit
            if (OneHandHook.perform(ime, action)) return@intercept coroutines?.unit
            if (coroutines == null) {
                runCatching {
                    val connection = ime.currentInputConnection ?: return@runCatching
                    if (KeyboardShortcuts.cancelsPending(action) && actions.hasPending(target)) {
                        actions.cancelInput(target)
                    } else {
                        actions.finishInput(target)
                        KeyboardShortcutActions.perform(connection, action)
                    }
                }.onFailure { XposedUtils.logError(module, "Key shortcut failed: $action", it) }
                return@intercept null
            }
            val editor = ime.currentInputEditorInfo
            fun act() = runCatching {
                if (ime.currentInputEditorInfo === editor)
                    ime.currentInputConnection?.let { KeyboardShortcutActions.perform(it, action) }
            }.onFailure { XposedUtils.logError(module, "Key shortcut failed: $action", it) }
            val caller = chain.args[2]!!
            coroutines.suspendHook(caller, { XposedUtils.logError(module, "Key shortcut failed: $action", it) }) { finish ->
                // Selecting candidates is the main input's pipeline; reply/translation boxes act directly.
                if (KeyboardShortcuts.cancelsPending(action) && actions.hasPending(target)) {
                    actions.cancelInput(coroutines, coroutines.context(caller), target, finish)
                } else if (mainCallbacks?.invoke(ime) !== target) {
                    act()
                    finish(Result.success(null))
                } else actions.finishInput(coroutines, coroutines.context(caller), ime, target) { result ->
                    if (result.isSuccess) act()
                    finish(result)
                }
            }
        }
        module.deoptimize(handler)
        // The floating keyboard shrinks its keys; labels follow (see ShortcutSwipeHostHook).
        fun floating(): Boolean {
            val ime = service ?: return false
            if (uiManager == null || uiFloating == null) return false
            return runCatching { uiManager.invoke(ime)?.let(uiFloating::invoke) == true }.getOrDefault(false)
        }
        fun swipeEnabled() =
            supported == true && ConfigManager.isKeyboardShortcutsEnabled() &&
                service?.let { KeyboardSelectionHook.selected(it) in shortcutKeyboards } == true
        val serviceScope = if (coroutines != null) runCatching { hostService.imeMethod("getServiceScope") }.getOrNull() else null
        fun hasPendingInput(): Boolean {
            val ime = service ?: return false
            val target = callbackGetter?.let { runCatching { it.invoke(ime) }.getOrNull() } ?: return false
            return runCatching { actions.hasPending(target) }.getOrDefault(false)
        }
        fun clearPendingInput() {
            val ime = service ?: return
            val target = callbackGetter?.let { runCatching { it.invoke(ime) }.getOrNull() } ?: return
            runCatching {
                if (!actions.hasPending(target)) return
                if (coroutines == null) {
                    actions.cancelInput(target)
                } else {
                    val ctx = serviceScope?.invoke(ime)?.let(coroutines::scopeContext) ?: return
                    actions.cancelInput(coroutines, ctx, target) { result ->
                        result.exceptionOrNull()?.let { XposedUtils.logError(module, "Backspace swipe clear failed", it) }
                    }
                }
            }.onFailure { XposedUtils.logError(module, "Backspace swipe clear failed", it) }
        }
        swipe = ShortcutSwipeHostHook(floating = ::floating, enabled = ::swipeEnabled,
            layout = ::visibleLayout, geometry = {
                handwriting != null && supported == true &&
                    (ConfigManager.isKeyboardHandwritingEnabled() || ConfigManager.isToolbarHandwritingEnabled())
            }, suppress = { handwriting?.suppressing == true },
            blockBackspaceUp = { supported == true && ConfigManager.isBackspaceSwipeUpDisabled() },
            backspaceSwipe = { supported == true && ConfigManager.isBackspaceSwipeClearEnabled() },
            slideDelete = { supported == true && ConfigManager.isSlideDeleteEnabled() },
            editor = { service },
            hasPendingInput = ::hasPendingInput,
            onBackspaceClear = ::clearPendingInput)
        swipe.install(module, loader)
        swipeInstalled = true
        runCatching {
            KeycapStyleHook.install(module, loader, ::swipeEnabled) { io.mo.xatype.keyboard.KeycapLayout.fromHost(visibleLayout(), nativeLayoutId) }
            KeycapStyleHook.refreshLanguageLabel(service)
        }.onFailure {
            HostSymbols.markUnavailable(HostSymbols.KEYCAP, it)
            XposedUtils.logError(module, "Per-key appearance is unavailable for this host", it)
        }
        XposedUtils.log(module, "Independent downward swipe shortcut hooks installed (resolved ABI)")
    }

    /** Handwriting on the letter keys; needs the host's handwriting SDK, otherwise skipped. */
    private fun installHandwriting(module: XposedInterface, loader: ClassLoader, hostService: Class<*>,
                                   actions: KeyboardShortcutHostActions, coroutines: HostCoroutines?,
                                   layout: () -> KeyboardShortcutLayout?, swipe: () -> ShortcutSwipeHostHook?): KeyboardHandwriting? {
        val recognizer = try {
            HandwritingRecognizer(loader).also { it.install(module) }
        } catch (failure: Throwable) {
            XposedUtils.logError(module, "Keyboard handwriting unavailable", failure)
            return null
        }
        val keyCallbacks = runCatching { hostService.imeMethod("getKeyHandlerCallbacks") }.getOrNull()
        val scope = if (coroutines != null) runCatching { hostService.imeMethod("getServiceScope") }.getOrNull() else null
        fun target(ime: InputMethodService): Any? = keyCallbacks?.let { runCatching { it.invoke(ime) }.getOrNull() }
        fun scopeContext(ime: InputMethodService): Any? =
            if (coroutines == null || scope == null) null else runCatching { coroutines.scopeContext(scope.invoke(ime)!!) }.getOrNull()
        val writer = KeyboardHandwriting(module, object : KeyboardHandwriting.Host {
            override fun active(): Boolean = supported == true &&
                (layoutMode == "PINYIN" || layoutMode == "T9") && layout() != null

            override fun blocksHandwriting(): Boolean {
                val ime = service ?: return true
                val target = target(ime) ?: return true
                return runCatching { actions.hasPending(target) }.getOrDefault(true) &&
                    KeyboardSelectionHook.selected(ime) != KeyboardChoice.SHAPE
            }

            override fun keyBounds(lettersOnly: Boolean): List<RectF> = swipe()?.keyBounds(lettersOnly).orEmpty()

            override fun swipeTracking(): Boolean = swipe()?.tracking() == true
            override fun verticalClaimDp(): Float = ConfigManager.getHandwritingUpDistance().toFloat()
            override fun sideClaimDp(): Float = ConfigManager.getHandwritingSideDistance().toFloat()

            override fun finishComposing(done: () -> Unit) {
                val ime = service ?: return done()
                if (KeyboardSelectionHook.selected(ime) != KeyboardChoice.SHAPE) return done()
                val target = target(ime) ?: return done()
                try {
                    if (!actions.hasPending(target)) return done()
                    if (coroutines == null) {
                        actions.finishInput(target)
                        return done()
                    }
                    val context = scopeContext(ime) ?: return done()
                    actions.finishInput(coroutines, context, ime, target) { result ->
                        result.exceptionOrNull()?.let { XposedUtils.logError(module, "Handwriting: finishing input failed", it) }
                        done()
                    }
                } catch (failure: Throwable) {
                    XposedUtils.logError(module, "Handwriting: finishing input failed", failure)
                    done()
                }
            }

            override fun commit(text: String) {
                val ime = service ?: return
                fun direct() { ime.currentInputConnection?.commitText(text, 1) }
                val target = target(ime) ?: return direct()
                try {
                    if (coroutines == null) return actions.commitText(target, text)
                    val context = scopeContext(ime) ?: return direct()
                    coroutines.start(context, { actions.commitText(target, text, it) }) { result ->
                        result.exceptionOrNull()?.let {
                            XposedUtils.logError(module, "Handwriting: native commit failed, committing directly", it)
                            direct()
                        }
                    }
                } catch (failure: Throwable) {
                    XposedUtils.logError(module, "Handwriting: native commit failed, committing directly", failure)
                    direct()
                }
            }

            override fun connection(): InputConnection? = service?.currentInputConnection
        }, recognizer)
        this.writer = writer
        HookLifetime.onMainCleanup {
            if (this.writer === writer) this.writer = null
            writer.detach()
        }
        val hide = InputMethodService::class.java.getDeclaredMethod("hideWindow")
        module.hook(hide).intercept { chain ->
            writer.reset()
            chain.proceed()
        }
        XposedUtils.log(module, "Keyboard handwriting hooks installed")
        return writer
    }
}
