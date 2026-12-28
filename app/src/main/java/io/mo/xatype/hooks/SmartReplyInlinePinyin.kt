package io.mo.xatype.hooks

import android.inputmethodservice.InputMethodService
import android.os.Looper
import io.github.libxposed.api.XposedInterface
import io.mo.xatype.compat.imeMethod
import io.mo.xatype.compat.HostSymbols
import io.mo.xatype.compat.KeyboardAbi
import io.mo.xatype.keyboard.HostComposeState
import io.mo.xatype.config.ConfigManager
import io.mo.xatype.keyboard.HostEngine
import io.mo.xatype.keyboard.InlinePinyinLogic
import io.mo.xatype.util.XposedUtils
import java.lang.reflect.Proxy

/** 21788. The AI editor is a Compose TextField, independent of currentInputConnection. */
internal class SmartReplyInlinePinyin(loader: ClassLoader, private val engine: HostEngine) {
    private val abi = KeyboardAbi.require(loader, HostSymbols.KEYBOARD_SWIPE)
    private val editor = KeyboardAbi.binding(loader, HostSymbols.INLINE_EDITOR)
    private val ime = abi.type("com.mi.ime.MiInputMethodService")
    private val host = ime.imeMethod("getSmartReplyInputHost")
    private val panel = ime.imeMethod("getSmartReplyInput")
    private val flow = editor.field(panel.returnType, "flow")
    private val read = flow.type.getMethod("getValue")
    private val mode = editor.namedMethods("engine.Handle", "mode").single()
    private val value = editor.type("binding.text")
    private val text = editor.field(value, "text")
    private val selection = editor.field(value, "selection")
    private val composition = editor.field(value, "composition")
    private val makeValue = value.getConstructor(String::class.java, Long::class.javaPrimitiveType, composition.type)
    private val states = HostComposeState(abi)
    private val state = states.create(null)
    private class Preview(val base: Any, val letters: String)
    private var current: Preview? = null
    private val rendering = ThreadLocal<Any>()

    // Never pass the preview back through onValueChange, including selection-only edits.
    private val unit = abi.field(abi.type("nc.m"), "a").get(null)
    private val ignorePreviewEdit = Proxy.newProxyInstance(loader, arrayOf(abi.type("bd.b"))) { proxy, method, args ->
        when (method.name) {
            "equals" -> proxy === args?.firstOrNull()
            "hashCode" -> System.identityHashCode(proxy)
            "toString" -> "InlinePinyinPreview"
            else -> unit
        }
    }

    fun clear() {
        if (current != null) {
            states.write(state, null)
            current = null
        }
    }

    private fun refresh(service: InputMethodService, sender: Any?, session: Any?, result: Any?) {
        // On 21788 fm2.a() is false even while typing in AI Expression. Match the
        // service's AI host here and the exact editor value in the render hook.
        val expected = host.invoke(service) ?: return
        if (sender !== expected) return
        if (session == null || result == null ||
            !ConfigManager.isInlinePinyinEnabled()) return clear()
        val letters = InlinePinyinLogic.candidate(expected, sender, (mode.invoke(session) as Enum<*>).name,
            engine.composingOf(result))
        if (letters.isNullOrEmpty()) return clear()
        val base = read.invoke(flow.get(panel.invoke(service))) ?: return clear()
        if (composition.get(base) != null) return clear()
        val preview = Preview(base, letters)
        states.write(state, preview)
        current = preview
    }

    fun install(module: XposedInterface, service: () -> InputMethodService?) {
        val update = editor.namedMethods("binding.update", "update").single()
        val container = editor.namedMethods("binding.container", "container").single()
        val field = editor.namedMethods("z9.u7", "editor").single()
        val reset = editor.namedMethods("binding.reset", "reset").single()
        val decoding = editor.namedMethods("binding.decode", "decode").single()
        require(update.parameterTypes.take(4) == listOf(ime, host.returnType, mode.declaringClass, engine.resultType))
        require(container.parameterTypes.first() == value && field.parameterTypes.first() == value)
        require(field.parameterTypes[1].isInstance(ignorePreviewEdit) && field.parameterTypes[18] == Integer.TYPE)
        require(reset.declaringClass == panel.returnType && decoding.declaringClass == ime.imeMethod("getDecodingInfo").returnType)
        module.hook(container).intercept { chain ->
            rendering.set(chain.getArg(0))
            try { chain.proceed() } finally { rendering.remove() }
        }
        module.deoptimize(container)
        module.hook(field).intercept { chain ->
            val base = chain.getArg(0) ?: return@intercept chain.proceed()
            if (rendering.get() !== base) return@intercept chain.proceed()
            // Observe inside the AI composable's restart group, even when there is no preview yet.
            val preview = states.read(state) as? Preview
            val args = chain.args.toTypedArray()
            if (preview != null && preview.base === base && preview === current) {
                InlinePinyinLogic.preview(text.get(base).toString(), selection.getLong(base), preview.letters)?.let {
                    args[0] = makeValue.newInstance(it.first, it.second, null)
                    args[1] = ignorePreviewEdit
                }
            }
            // Recompute both flags on removal too, even if the underlying text never changed.
            args[18] = (args[18] as Int) and 0x7e.inv()
            chain.proceed(args)
        }
        module.hook(reset).intercept { chain ->
            if (service()?.let { panel.invoke(it) } === chain.thisObject) clear()
            chain.proceed()
        }
        module.hook(decoding).intercept { chain ->
            if (chain.getArg(0) == "" && Looper.myLooper() == Looper.getMainLooper()) clear()
            chain.proceed()
        }
        module.hook(update).intercept { chain ->
            val owner = service()
            val result = chain.proceed()
            if (owner != null && owner === chain.getArg(0) && owner === service() &&
                Looper.myLooper() == Looper.getMainLooper()) {
                runCatching { refresh(owner, chain.getArg(1), chain.getArg(2), chain.getArg(3)) }
                    .onFailure { XposedUtils.logError(module, "AI inline pinyin refresh skipped", it) }
            }
            result
        }
    }
}
