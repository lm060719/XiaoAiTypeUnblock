package io.mo.xatype.hooks

import android.inputmethodservice.InputMethodService
import android.text.Editable
import android.text.InputFilter
import android.text.TextWatcher
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.widget.Toast
import io.github.libxposed.api.XposedInterface
import io.mo.xatype.compat.HostCoroutines
import io.mo.xatype.compat.imeMethod
import io.mo.xatype.keyboard.KeyboardShortcutHostActions
import io.mo.xatype.util.XposedUtils

/** The keyboard keeps its own decoder and candidates. Only its editing target changes. */
internal class ClipboardSearchInput(
    private val service: InputMethodService,
    view: View,
    private val dismiss: () -> Unit,
    changed: (String) -> Unit
) {
    private val editor = checkNotNull(service.currentInputEditorInfo)
    private val original = checkNotNull(service.currentInputConnection)
    private val callbacks = service.javaClass.imeMethod("getKeyHandlerCallbacks").invoke(service)!!
    private var closing = false

    private val local = ClipboardQueryConnection(view) { query ->
        view.post { if (current === this && !closing) changed(query) }
    }

    fun start() {
        check(ready && current == null && !actions.hasPending(callbacks))
        current = this
        if (service.currentInputConnection !== local || appGetter?.let { it.invoke(service) !== local } == true) {
            abort()
            error("Native keyboard connection unavailable")
        }
    }

    fun finish(module: XposedInterface, result: String?, media: (() -> Unit)? = null) {
        if (current !== this || closing) return
        closing = true
        fun complete(outcome: Result<*>) {
            if (current !== this) return
            outcome.exceptionOrNull()?.let { XposedUtils.logError(module, "Clipboard composition reset failed", it) }
            abort()
            if (result == null && media == null) return
            if (service.currentInputEditorInfo !== editor || service.currentInputConnection !== original ||
                !runCatching {
                    if (media == null) original.commitText(result, 1) else {
                        media()
                        true
                    }
                }.getOrDefault(false)) {
                Toast.makeText(service, "请重新选中输入框", Toast.LENGTH_SHORT).show()
            }
        }
        runCatching {
            val runtime = coroutines
            if (!actions.hasPending(callbacks)) complete(Result.success(Unit))
            else if (runtime == null) {
                actions.cancelInput(callbacks)
                complete(Result.success(Unit))
            } else {
                val scope = service.javaClass.imeMethod("getServiceScope").invoke(service)!!
                actions.cancelInput(runtime, runtime.scopeContext(scope), callbacks, ::complete)
            }
        }.onFailure { complete(Result.failure<Unit>(it)) }
    }

    fun abort() {
        if (current !== this) return
        current = null
        dismiss()
    }

    companion object {
        @Volatile private var current: ClipboardSearchInput? = null
        private lateinit var actions: KeyboardShortcutHostActions
        private var coroutines: HostCoroutines? = null
        private var appGetter: java.lang.reflect.Method? = null
        private var ready = false

        fun install(module: XposedInterface, loader: ClassLoader) {
            val type = loader.loadClass("com.mi.ime.MiInputMethodService")
            actions = KeyboardShortcutHostActions(loader)
            if (actions.suspending) coroutines = HostCoroutines(loader)
            appGetter = runCatching { type.imeMethod("getAppInputConnection") }.getOrNull()
            // 21788 uses both getters, including a separate reader for surrounding text.
            val getters = listOfNotNull(type.getMethod("getCurrentInputConnection"), appGetter,
                type.declaredMethods.firstOrNull { it.name == "createInputConnection" &&
                    it.returnType == InputConnection::class.java })
            for (getter in getters) {
                module.hook(getter).intercept { chain ->
                    val input = current
                    if (input != null && input.service === chain.thisObject) input.local else chain.proceed()
                }
            }
            val bool = Boolean::class.javaPrimitiveType!!
            for (method in listOf(type.getMethod("onStartInput", EditorInfo::class.java, bool),
                type.getMethod("onFinishInputView", bool), type.getMethod("onFinishInput"))) {
                module.hook(method).intercept { chain ->
                    current?.takeIf { it.service === chain.thisObject }?.abort()
                    chain.proceed()
                }
            }
            ready = true
        }
    }
}

/** Local editable buffer. It never holds a reference to the application's input connection. */
internal class ClipboardQueryConnection(view: View, changed: (String) -> Unit) : BaseInputConnection(view, true) {
    init {
        val buffer = checkNotNull(editable)
        buffer.filters = arrayOf(InputFilter.LengthFilter(64), InputFilter { source, start, end, _, _, _ ->
            val text = source.subSequence(start, end)
            if ('\n' in text || '\r' in text) text.toString().replace("\n", "").replace("\r", "") else null
        })
        buffer.setSpan(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable) {
                val query = s.toString()
                changed(query)
            }
        }, 0, 0, android.text.Spanned.SPAN_INCLUSIVE_INCLUSIVE)
    }

    // BaseInputConnection otherwise forwards key events to the window's focused editor.
    override fun sendKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN) {
            if (event.keyCode == KeyEvent.KEYCODE_DEL) deleteSurroundingTextInCodePoints(1, 0)
            else if (event.isPrintingKey || event.keyCode == KeyEvent.KEYCODE_SPACE) {
                val code = event.unicodeChar
                if (code > 0) commitText(String(Character.toChars(code)), 1)
            }
        }
        return true
    }

    override fun performEditorAction(actionCode: Int) = true
}
