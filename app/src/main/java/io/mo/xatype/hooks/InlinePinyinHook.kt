package io.mo.xatype.hooks

import android.content.Context
import android.inputmethodservice.InputMethodService
import android.os.Handler
import android.os.Looper
import android.text.SpannableString
import android.text.Spanned
import android.text.style.UnderlineSpan
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputMethodManager
import android.view.inputmethod.InputMethodSubtype
import io.github.libxposed.api.XposedInterface
import io.mo.xatype.compat.TargetCompatibility
import io.mo.xatype.compat.TargetGeneration
import io.mo.xatype.compat.HostSymbols
import io.mo.xatype.compat.KeyboardAbi
import io.mo.xatype.compat.abiMethod
import io.mo.xatype.compat.imeMethod
import io.mo.xatype.config.ConfigManager
import io.mo.xatype.keyboard.HostEngine
import io.mo.xatype.keyboard.InlinePinyinLogic
import io.mo.xatype.keyboard.InlinePinyinSession
import io.mo.xatype.util.XposedUtils
import java.lang.ref.WeakReference
import java.lang.reflect.Method

/** Inline composing adapted from xiaoai-inline-pinyin. Only the service owns editor writes. */
object InlinePinyinHook {
    private val main = Handler(Looper.getMainLooper())
    private val lock = Any()
    private val ourCall = ThreadLocal<Boolean>()
    private val installed = mutableSetOf<Method>()
    private var serviceRef: WeakReference<InputMethodService>? = null
    private val service get() = serviceRef?.get()
    @Volatile private var session: InlinePinyinSession<InputConnection>? = null

    private var smartReply: SmartReplyInlinePinyin? = null

    private class Source(loader: ClassLoader) {
        private val abi = KeyboardAbi.require(loader, HostSymbols.KEYBOARD_ENGINE, HostSymbols.KEYBOARD_ACTIONS)
        val engine = HostEngine(abi)
        val getter = abi.type("com.mi.ime.MiInputMethodService").imeMethod("getKeyHandlerCallbacks")
        private val callbacks = abi.type("ab.b1")
        val mode = callbacks.abiMethod(abi, "m")
        val refresh = abi.namedMethods(callbacks, "y").single {
            it.parameterTypes.firstOrNull() == engine.resultType
        }
    }

    fun install(module: XposedInterface, loader: ClassLoader) {
        val source = Source(loader)
        if (TargetCompatibility.detect(loader) == TargetGeneration.V21788) {
            runCatching {
                smartReply = SmartReplyInlinePinyin(loader, source.engine).also { it.install(module) { service } }
            }.onFailure {
                HostSymbols.markUnavailable(HostSymbols.INLINE_EDITOR, it)
                XposedUtils.logError(module, "AI inline pinyin unavailable", it)
            }
        }
        fun lifecycle(name: String, vararg params: Class<*>, action: (InputMethodService, Any?) -> Unit) {
            val method = InputMethodService::class.java.getDeclaredMethod(name, *params)
            module.hook(method).setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE).intercept { chain ->
                val ime = chain.thisObject as InputMethodService
                try {
                    action(ime, chain.args.firstOrNull())
                } catch (failure: Throwable) {
                    synchronized(lock) { session = null; serviceRef = null }
                    XposedUtils.logError(module, "Inline pinyin disabled for this session", failure)
                }
                chain.proceed()
            }
        }
        val bool = Boolean::class.javaPrimitiveType!!
        lifecycle("onStartInput", EditorInfo::class.java, bool) { ime, info ->
            end(ime, clear = false) // focus may already belong to another editor
            ConfigManager.syncFromProvider(ime)
            start(module, source, ime, info as? EditorInfo)
        }
        lifecycle("onStartInputView", EditorInfo::class.java, bool) { ime, info ->
            val current = session
            if (current == null || current.connection !== ime.currentInputConnection ||
                !current.eligible || !InlinePinyinLogic.isEligibleInputType((info as? EditorInfo)?.inputType ?: 0)
            ) {
                end(ime, clear = false)
                start(module, source, ime, info as? EditorInfo)
            }
        }
        lifecycle("onFinishInputView", bool) { ime, _ -> end(ime) }
        lifecycle("onFinishInput") { ime, _ -> end(ime) }
        lifecycle("onCurrentInputMethodSubtypeChanged", InputMethodSubtype::class.java) { ime, subtype ->
            if (service === ime) {
                end(ime)
                start(module, source, ime, ime.currentInputEditorInfo, subtype as? InputMethodSubtype)
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun start(module: XposedInterface, source: Source, ime: InputMethodService,
                      info: EditorInfo?, subtype: InputMethodSubtype? = null) {
        if (!ConfigManager.isInlinePinyinEnabled()) return
        val connection = ime.currentInputConnection ?: return
        val language = subtype ?: (ime.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager)
            ?.currentInputMethodSubtype
        val tag = language?.languageTag.orEmpty().ifEmpty { language?.locale.orEmpty() }
        val eligible = InlinePinyinLogic.eligible(info?.inputType ?: 0, tag)
        val callbacks = source.getter.invoke(ime) ?: return
        hookConnection(module, connection)
        hookRefresh(module, source, callbacks)
        synchronized(lock) {
            serviceRef = WeakReference(ime)
            session = InlinePinyinSession(connection, eligible)
        }
    }

    private fun end(ime: InputMethodService, clear: Boolean = true) {
        if (service !== ime) return
        runCatching { smartReply?.clear() }
        // Never carry cleanup over a focus boundary, even if Android reuses a wrapper.
        if (clear) synchronized(lock) { session?.clear() }?.let(::applyWrite)
        synchronized(lock) {
            session = null
            serviceRef = null
        }
    }

    private fun hookRefresh(module: XposedInterface, source: Source, callbacks: Any) {
        // The ABI names an interface. Hook its concrete implementation for both the
        // synchronous and suspend refresh signatures. Resumptions have no InputResult.
        val method = callbacks.javaClass.getMethod(source.refresh.name, *source.refresh.parameterTypes)
        if (method in installed) return
        module.hook(method).setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE).intercept { chain ->
            val owner = session
            val before = synchronized(lock) { owner?.hostEdits }
            val input = chain.args.firstOrNull()
            val result = chain.proceed()
            try {
                val ime = service
                if (owner != null && ime != null && source.engine.resultType.isInstance(input) &&
                    Looper.myLooper() == Looper.getMainLooper() && ConfigManager.isInlinePinyinEnabled()
                ) {
                    val sender = chain.thisObject
                    val text = InlinePinyinLogic.candidate(
                        source.getter.invoke(ime), sender, (source.mode.invoke(sender) as? Enum<*>)?.name,
                        source.engine.composingOf(input!!)
                    )
                    if (text != null) {
                        val write = synchronized(lock) {
                            if (owner === session && owner.hostEdits == before &&
                                owner.owns(ime.currentInputConnection)
                            ) owner.candidate(text)
                            else null
                        }
                        write?.let(::applyWrite)
                    }
                }
            } catch (failure: Throwable) {
                XposedUtils.logError(module, "Inline pinyin refresh skipped", failure)
            }
            result
        }
        installed.add(method)
        module.deoptimize(method)
    }

    private fun hookConnection(module: XposedInterface, connection: InputConnection) {
        for (name in listOf("finishComposingText", "setComposingText", "commitText")) {
            val method = if (name == "finishComposingText") connection.javaClass.getMethod(name)
            else connection.javaClass.getMethod(name, CharSequence::class.java, Int::class.javaPrimitiveType!!)
            if (method in installed) continue
            module.hook(method).setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE).intercept { chain ->
                if (ourCall.get() != true) {
                    val empty = (chain.args.firstOrNull() as? CharSequence).isNullOrEmpty()
                    val clear = synchronized(lock) {
                        session?.takeIf { it.owns(chain.thisObject) }?.let { owner ->
                            if (empty) owner.clear()
                            else {
                                owner.hostEdit(name == "setComposingText")
                                null
                            }
                        }
                    }
                    if (clear != null) return@intercept InlinePinyinLogic.interceptClear(
                        enqueue = { main.post { applyWrite(clear) } },
                        proceed = { chain.proceed() }
                    )
                }
                chain.proceed()
            }
            installed.add(method)
        }
    }

    private fun applyWrite(write: InlinePinyinSession.Write<InputConnection>) {
        val connection = service?.currentInputConnection ?: return
        if (synchronized(lock) { session?.valid(write, connection) != true }) return
        val text: CharSequence = if (write.text.isEmpty()) "" else SpannableString(write.text).apply {
            setSpan(UnderlineSpan(), 0, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        ourCall.set(true)
        try {
            if (connection.setComposingText(text, 1)) synchronized(lock) { write.owner.applied(write) }
        } catch (_: Throwable) {
            // A disconnected editor must never be retried on its replacement.
        } finally {
            ourCall.remove()
        }
    }
}
