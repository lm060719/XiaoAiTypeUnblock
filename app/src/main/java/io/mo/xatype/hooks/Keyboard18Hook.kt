package io.mo.xatype.hooks

import android.app.Application
import android.app.Instrumentation
import android.content.Context
import android.inputmethodservice.InputMethodService
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import io.github.libxposed.api.XposedInterface
import io.mo.xatype.compat.HostSymbols
import io.mo.xatype.compat.KeyboardAbi
import io.mo.xatype.compat.TargetCompatibility
import io.mo.xatype.compat.TargetGeneration
import io.mo.xatype.compat.abiField
import io.mo.xatype.compat.abiMethod
import io.mo.xatype.config.ConfigManager
import io.mo.xatype.keyboard.HostEngineFactory
import io.mo.xatype.keyboard.HostKeyPath
import io.mo.xatype.keyboard.KeyOp
import io.mo.xatype.keyboard.KeyboardChoice
import io.mo.xatype.keyboard.installMacroGuard
import io.mo.xatype.keyboard.KeyboardShortcutActions
import io.mo.xatype.keyboard.KeyboardShortcuts
import io.mo.xatype.keyboard18.Keyboard18CompositionStore
import io.mo.xatype.keyboard18.Keyboard18Dictionary
import io.mo.xatype.keyboard18.Keyboard18Engine
import io.mo.xatype.keyboard18.Keyboard18HostAppearance
import io.mo.xatype.keyboard18.Keyboard18HostBridge
import io.mo.xatype.keyboard18.Keyboard18HostLayout
import io.mo.xatype.keyboard18.Pinyin18Entry
import io.mo.xatype.keyboard.ShuangpinScheme
import io.mo.xatype.keyboard18.GroupedKeys
import io.mo.xatype.keyboard18.SmartReplyGroupedKeys
import io.mo.xatype.keyboard18.Keyboard14Keys
import io.mo.xatype.keyboard18.Keyboard18Keys
import io.mo.xatype.keyboard18.Keyboard18Store
import io.mo.xatype.keyboard18.Pinyin18Result
import io.mo.xatype.provider.Keyboard18ContentProvider
import io.mo.xatype.util.XposedUtils
import io.mo.xatype.util.HookLifetime
import java.util.concurrent.atomic.AtomicBoolean

/** Opt-in 18/14-key keyboards and independent offline decoder, validated against the resolved host ABI. */
object Keyboard18Hook {
    private val reports = HookLifetime.worker("xatype-keyboard18-report")
    /** Builds dictionary indexes off the IME main thread. */
    private val preloader = HookLifetime.worker("xatype-keyboard18-preload")
    private val main by lazy { Handler(Looper.getMainLooper()) }
    private data class Loaded(val settings: Bundle, val dictionary: Keyboard18Dictionary)
    /** The two groupings share the parsed rows when they use the same spelling scheme. */
    private class Corpus(val scheme: ShuangpinScheme?, val entries: List<Pinyin18Entry>)
    @Volatile private var loaded = emptyMap<GroupedKeys, Loaded>()
    private var corpus: Corpus? = null
    @Volatile private var module: XposedInterface? = null
    @Volatile private var service: InputMethodService? = null
    @Volatile private var layoutMode = "PINYIN"
    @Volatile private var active: Loaded? = null
    @Volatile private var engineRequest: Any? = null
    @Volatile private var installFailure: Throwable? = null
    @Volatile private var reportedLayout: GroupedKeys? = null
    @Volatile private var applicationContext: Context? = null

    fun install(module: XposedInterface, loader: ClassLoader, application: Application? = null) {
        this.module = module
        // Package hooks install before Application exists. Keep this observer independent
        // so even an ABI-resolution failure can reach the module's status page.
        if (application == null) {
            val applicationCreate = Instrumentation::class.java.getDeclaredMethod(
                "callApplicationOnCreate", Application::class.java)
            module.hook(applicationCreate).intercept { chain ->
                val result = chain.proceed()
                (chain.getArg(0) as? Application)?.let { start(it, module) }
                result
            }
            module.deoptimize(applicationCreate)
        }
        applicationContext = application
        try {
            installHostHooks(module, loader)
        } catch (failure: Throwable) {
            installFailure = failure
            applicationContext?.let { reportFailure(it, module, "Hook安装失败", failure) }
            throw failure
        }
        application?.let { start(it, module) }
    }

    private fun start(application: Application, module: XposedInterface) {
        if (application.packageName != "com.xiaomi.type") return
        applicationContext = application
        val failure = installFailure
        if (failure != null) reportFailure(application, module, "Hook安装失败", failure)
        else if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P ||
            Application.getProcessName() == application.packageName) preload(application)
    }

    private fun installHostHooks(module: XposedInterface, loader: ClassLoader) {
        val abi = KeyboardAbi.require(loader, HostSymbols.KEYBOARD_ENGINE)
        val bridge = Keyboard18HostBridge(loader, abi) { type ->
            module.getInvoker(Any::class.java.getDeclaredConstructor()).newInstanceSpecial(type)
        }
        val layouts = Keyboard18HostLayout(loader, abi)
        val engines = HostEngineFactory(abi, bridge.host)
        val hostService = abi.type("com.mi.ime.MiInputMethodService")
        val factory = engines.method
        val keys = HostKeyPath(loader, abi, bridge.host)
        val keyClass = keys.keyClass
        val codeField = keyClass.abiField(abi, "a").apply { isAccessible = true }
        val labelField = keyClass.abiField(abi, "b").apply { isAccessible = true }
        val kindField = keyClass.abiField(abi, "f").apply { isAccessible = true }
        val popupField = keyClass.abiField(abi, "i").apply { isAccessible = true }
        val layoutFactory = KeyboardAbi.qwertyFactory(abi)
        // ab.p1.a is declared as MiInputMethodService, not its Context superclass.
        val layoutContext = layoutFactory.declaringClass.declaredFields.single { hostService.isAssignableFrom(it.type) }
            .apply { isAccessible = true }
        require(layoutFactory.returnType == layouts.layout)

        // Both editor-action refresh and mode changes rebuild QWERTY, including SHUANGPIN.
        // Only replace the selected PINYIN/ENGLISH layout, never other QWERTY-based engines.
        val modeChange = layoutFactory.declaringClass.abiMethod(abi, "H", bridge.engineType,
            android.view.inputmethod.EditorInfo::class.java, Boolean::class.javaPrimitiveType)
        val editorChange = layoutFactory.declaringClass.abiMethod(abi, "G",
            android.view.inputmethod.EditorInfo::class.java, bridge.engineType)
        module.hook(modeChange).intercept { chain ->
            (chain.getArg(0) as? Enum<*>)?.let { layoutMode = it.name }
            chain.proceed()
        }
        module.deoptimize(modeChange)
        module.hook(editorChange).intercept { chain ->
            (chain.getArg(1) as? Enum<*>)?.let { layoutMode = it.name }
            chain.proceed()
        }
        module.deoptimize(editorChange)

        module.hook(keys.handler).intercept { chain ->
            if (keys.resuming(chain)) return@intercept chain.proceed()
            val key = chain.args[0]!!
            val callbacks = chain.args[1]!!
            val session = bridge.session(keys.engine(callbacks))
            val label = labelField.get(key) as String
            val code = codeField.getInt(key)
            val kind = (kindField.get(key) as Enum<*>).name
            val host = bridge.host
            // Engine operations run directly through 0.2.1246 and as session commands after.
            fun engineOp(direct: () -> Pinyin18Result, command: () -> Any) =
                KeyOp.Engine({ bridge.result(synchronized(session!!.engine, direct)) }, command)
            fun flush(): KeyOp = engineOp({ session!!.engine.let { it.snapshot(commit = it.commitAll()) } }) {
                host.flush()
            }
            fun perform(ops: List<KeyOp>, thenNative: Boolean = false) = keys.perform(module, chain, ops, thenNative) {
                XposedUtils.logError(module, "18-key input delivery failed", it)
            }
            val enabled = active != null && service?.let { groupedKeys(it) } != null
            if (enabled && session != null && kind == "CHAR" && KeyboardShortcuts.isAction(label) &&
                (popupField.get(key) as? List<*>)?.contains(label) == true) {
                val editor = session.service.currentInputEditorInfo
                if (!ConfigManager.isKeyboardShortcutsEnabled()) keys.consumed()
                else if (ClipboardShortcutHook.perform(module, session.service, label)) keys.consumed()
                else if (OneHandHook.perform(session.service, label)) keys.consumed()
                else if (KeyboardShortcuts.cancelsPending(label) && synchronized(session.engine) { session.engine.raw.isNotEmpty() }) {
                    perform(listOf(engineOp({ session.engine.clear(); session.engine.snapshot() }) { host.replaceRaw("") }))
                } else perform(listOf(flush(), KeyOp.Action {
                    runCatching {
                        if (session.service.currentInputEditorInfo === editor)
                            session.service.currentInputConnection?.let { KeyboardShortcutActions.perform(it, label) }
                    }.onFailure { XposedUtils.logError(module, "Grouped-key shortcut failed: $label", it) }
                }))
            } else if (session == null) chain.proceed()
            else if (kind == "BACKSPACE" && session.engine.raw.isNotEmpty()) {
                perform(listOf(engineOp({ session.engine.backspace() }) { host.backspace!! }))
            } else if (kind == "SPACE" && session.engine.raw.isNotEmpty()) {
                perform(listOf(engineOp({ session.engine.input(' ') }) { host.key(' '.code) }))
            } else if (kind == "CHAR" || (session.engine.keys.separatorKey && Keyboard18HostLayout.isSeparator(code))) {
                // The 14-key separator is the host's segmentation key but types like a character.
                val grouped = session.engine.keys
                val separator = grouped.separatorKey && Keyboard18HostLayout.isSeparator(code)
                val group = if (separator) null else grouped.group(code)
                val letter = if (separator) Keyboard18HostLayout.SEPARATOR else code.toChar()
                session.onInput()
                // 14-key shows a separator instead of shift; a shift left over from English must not
                // turn its group taps into capitals that cannot be released from this layout.
                if ((group != null && !grouped.separatorKey && keys.uppercase(callbacks)) || letter in 'A'..'Z') {
                    // Native keys release a one-shot shift after the uppercase letter; caps lock stays.
                    perform(listOf(flush(), KeyOp.Commit((group?.first()?.uppercaseChar() ?: letter).toString()),
                        KeyOp.Action { keys.releaseShift(callbacks) }))
                } else if (group != null || letter in 'a'..'z' || session.engine.raw.isNotEmpty()) {
                    perform(listOf(engineOp({ session.engine.input(letter) }) { host.key(letter.code) }))
                } else if (grouped.separatorKey && letter == Keyboard18HostLayout.SEPARATOR) {
                    // With nothing composing, the separator key types an apostrophe.
                    perform(listOf(KeyOp.Commit(letter.toString())))
                } else chain.proceed()
            } else if (code < 0 && kind != "BACKSPACE" && session.engine.raw.isNotEmpty()) {
                perform(listOf(flush()), thenNative = true)
            } else chain.proceed()
        }
        module.deoptimize(keys.handler)
        installMacroGuard(module, abi, bridge.host) { bridge.session(it) != null }

        module.hook(factory).intercept { chain ->
            val invocation = engines.invocation(chain) ?: return@intercept chain.proceed()
            val context = invocation.service
            service = context
            active = null
            val request = Any()
            engineRequest = request
            val grouped = groupedKeys(context)
            if (invocation.type !== bridge.pinyin || grouped == null) return@intercept chain.proceed()
            val config = loaded[grouped]
            if (config == null) {
                // A saved choice can reach the factory before startup preload finishes.
                // Use the native engine for this request and restore the choice when ready.
                prepare(context, grouped) {
                    if (engineRequest === request && groupedKeys(context) === grouped) {
                        KeyboardSelectionHook.refreshEngine(module, context, "PINYIN")
                    }
                }
                chain.proceed()
            } else {
                runCatching {
                    val device = context.createDeviceProtectedStorageContext()
                    val sp = device.getSharedPreferences("keyboard18_frequency", Context.MODE_PRIVATE)
                    val compositions = Keyboard18CompositionStore(
                        device.getSharedPreferences("keyboard18_compositions", Context.MODE_PRIVATE))
                    val engine = Keyboard18Engine(config.dictionary,
                        frequency = { text -> sp.getInt(text, 0) },
                        learn = { text ->
                            if (sp.contains(text) || sp.all.size < 2048) sp.edit()
                                .putInt(text, (sp.getInt(text, 0) + 1).coerceAtMost(10_000)).apply()
                        },
                        compositionCandidates = compositions::candidates,
                        recordComposition = compositions::record)
                    val first = AtomicBoolean(false)
                    report(context, config.settings, "${grouped.title}离线引擎已接入，等待输入")
                    bridge.create(engine, context) {
                        if (first.compareAndSet(false, true)) report(context, config.settings, "已收到${grouped.title}输入（未做运行验收）")
                    }
                }.onSuccess { if (engineRequest === request) active = config }
                    .onFailure {
                        XposedUtils.logError(module, "Grouped-key engine creation failed", it)
                        reportFailure(context, module, "引擎创建失败", it)
                    }
                    .getOrElse { chain.proceed() }
            }
        }
        module.deoptimize(factory)
        module.hook(layoutFactory).intercept { chain ->
            val original = chain.proceed()!!
            val context = layoutContext.get(chain.thisObject) as Context
            val grouped = groupedKeys(context) ?: return@intercept original
            val config = active?.takeIf { it.dictionary.keys === grouped } ?: return@intercept original
            val english = chain.getArg(3) == true
            // English keeps the host's native 26-key QWERTY; only Chinese uses the grouped grid.
            if (english || layoutMode != "PINYIN") original else runCatching {
                layouts.rebuild(original, english = false,
                    semicolon = Keyboard18Store.scheme(config.settings)?.usesSemicolon == true, keys = grouped).also { rebuilt ->
                    if (reportedLayout !== grouped) {
                        reportedLayout = grouped
                        report(context, config.settings, if (rebuilt !== original)
                            "${grouped.title}布局已替换（中文）"
                        else "${grouped.title}未替换：当前不是标准26键布局（分离布局暂不支持）")
                    }
                }
            }.onFailure {
                XposedUtils.logError(module, "Grouped-key layout unavailable; retaining native layout", it)
                report(context, config.settings, "${grouped.title}布局接入失败，已保留原布局")
            }.getOrDefault(original)
        }
        module.deoptimize(layoutFactory)
        // 21788 checks for punctuation before calling the normal key handler.
        // Keep the optional adapter independent of the main keyboard hooks.
        if (TargetCompatibility.detect(loader) == TargetGeneration.V21788) {
            runCatching {
                // Both key handlers take the same R8-narrowed ContinuationImpl (ej0).
                val dispatch = Class.forName("xa4", false, loader).getDeclaredMethod(
                    "E", hostService, keyClass, Map::class.java, keys.handler.parameterTypes.last())
                val punctuation = Class.forName("da5", false, loader).getDeclaredMethod("i0", keyClass)
                require(dispatch.returnType == Any::class.java && punctuation.returnType == Boolean::class.javaPrimitiveType)
                require(listOf(dispatch, punctuation).all { java.lang.reflect.Modifier.isStatic(it.modifiers) })

                val scope = SmartReplyGroupedKeys()
                module.hook(punctuation).intercept { chain ->
                    if (scope.matches(chain.getArg(0))) false else chain.proceed()
                }
                module.deoptimize(dispatch)
                module.hook(dispatch).intercept { chain ->
                    val key = chain.getArg(1)
                    val layout = active?.dictionary?.keys
                    if (key == null || layout == null) return@intercept chain.proceed()
                    scope.dispatch(key, layout, codeField.getInt(key), (kindField.get(key) as Enum<*>).name) {
                        chain.proceed()
                    }
                }
            }.onFailure { XposedUtils.logError(module, "Smart reply grouped-key adapter unavailable", it) }
        }
        // Optional presentation hooks must not prevent the input engine from installing.
        runCatching { Keyboard18HostAppearance(layouts).install(module, loader) }.onFailure {
            HostSymbols.markUnavailable(HostSymbols.KEYBOARD_LETTER_APPEARANCE, it)
            XposedUtils.logError(module, "18-key typography unavailable; retaining native typography", it)
        }
        XposedUtils.log(module, "18-key keyboard hooks installed (opt-in, resolved ABI)")
    }

    private fun groupedKeys(context: Context): GroupedKeys? = keysFor(KeyboardSelectionHook.selected(context))

    private fun preload(context: Context) {
        val app = context.applicationContext ?: context
        preloader { groupedKeys(app)?.let { loadInBackground(app, it) } }
    }

    fun isPrepared(choice: KeyboardChoice): Boolean = keysFor(choice)?.let { loaded.containsKey(it) } == true

    fun prepare(context: Context, choice: KeyboardChoice, onReady: () -> Unit) =
        prepare(context, checkNotNull(keysFor(choice)), onReady)

    private fun prepare(context: Context, keys: GroupedKeys, onReady: () -> Unit) {
        val app = context.applicationContext ?: context
        preloader {
            if (loadInBackground(app, keys) != null) main.post {
                if (!HookLifetime.retired && loaded.containsKey(keys)) onReady()
            }
        }
    }

    private fun keysFor(choice: KeyboardChoice): GroupedKeys? = when (choice) {
        KeyboardChoice.KEYBOARD18 -> Keyboard18Keys
        KeyboardChoice.KEYBOARD14 -> Keyboard14Keys
        else -> null
    }

    private fun loadInBackground(context: Context, keys: GroupedKeys): Loaded? = runCatching {
        load(context, keys)
    }.onFailure { failure ->
        module?.let {
            XposedUtils.logError(it, "Grouped-key dictionary unavailable: ${keys.title}", failure)
            reportFailure(context, it, "设置或词库读取失败", failure, keys)
        }
    }.getOrNull()

    private fun load(context: Context, keys: GroupedKeys): Loaded? {
        loaded[keys]?.let { return it }
        // The picker has already read these settings. The module app may be frozen by the
        // time the user taps a layout, so loading it must not wait for another provider call.
        val settings = KeyboardSelectionHook.groupedSettings()
        if (!Keyboard18Store.visible(settings, keys)) return null
        val scheme = Keyboard18Store.scheme(settings)
        val entries = corpus?.takeIf { it.scheme == scheme }?.entries
            ?: context.packageManager.getResourcesForApplication(checkNotNull(module).moduleApplicationInfo).assets
                .let { Keyboard18Dictionary.entries(Keyboard18Store.dictionaryLines(it), scheme) }
                .also { corpus = Corpus(scheme, it) }
        val dictionary = Keyboard18Dictionary.build(entries, scheme, keys)
        val device = context.createDeviceProtectedStorageContext()
        device.getSharedPreferences("keyboard18_frequency", Context.MODE_PRIVATE).all
        device.getSharedPreferences("keyboard18_compositions", Context.MODE_PRIVATE).all
        return Loaded(settings, dictionary).also { ready ->
            loaded = loaded + (keys to ready)
        }
    }
    private fun report(context: Context, settings: Bundle, message: String) {
        val app = context.applicationContext ?: context
        reports { runCatching { app.contentResolver.call(Keyboard18ContentProvider.CONTENT_URI, "report", null,
            Bundle().apply { putLong(Keyboard18Store.REVISION, settings.getLong(Keyboard18Store.REVISION))
                putString(Keyboard18Store.STATUS, message) }) } }
    }
    private fun reportFailure(context: Context, module: XposedInterface, stage: String, failure: Throwable,
                              requestedKeys: GroupedKeys? = null) {
        val app = context.applicationContext ?: context
        reports {
            runCatching {
                val settings = app.contentResolver.call(Keyboard18ContentProvider.CONTENT_URI, "snapshot", null, null)
                    ?: return@runCatching
                val keys = requestedKeys ?: applicationContext?.let(::groupedKeys) ?: Keyboard18Keys
                if (!Keyboard18Store.visible(settings, keys)) return@runCatching
                val cause = generateSequence(failure) { it.cause }.last()
                val message = "${keys.title}未接入：$stage；${cause.javaClass.simpleName}: ${cause.message.orEmpty()}".take(400)
                app.contentResolver.call(Keyboard18ContentProvider.CONTENT_URI, "report", null, Bundle().apply {
                    putLong(Keyboard18Store.REVISION, settings.getLong(Keyboard18Store.REVISION))
                    putString(Keyboard18Store.STATUS, message)
                })
            }.onFailure { XposedUtils.logWarn(module, "Unable to deliver 18-key failure status: ${it.javaClass.simpleName}") }
        }
    }
}
