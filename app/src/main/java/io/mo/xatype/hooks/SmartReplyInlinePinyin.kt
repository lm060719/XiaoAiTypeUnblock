package io.mo.xatype.hooks

import android.inputmethodservice.InputMethodService
import android.os.Looper
import io.github.libxposed.api.XposedInterface
import io.mo.xatype.compat.imeMethod
import io.mo.xatype.config.ConfigManager
import io.mo.xatype.keyboard.HostEngine
import io.mo.xatype.keyboard.InlinePinyinLogic
import io.mo.xatype.util.XposedUtils
import java.lang.reflect.Proxy

/** 21788. The AI editor is a Compose TextField, independent of currentInputConnection. */
internal class SmartReplyInlinePinyin(loader: ClassLoader, private val engine: HostEngine) {
    private fun type(name: String) = Class.forName(name, false, hostLoader)
    private val hostLoader = loader
    private val ime = type("com.mi.ime.MiInputMethodService")
    private val host = ime.imeMethod("getSmartReplyInputHost")
    private val panel = ime.imeMethod("getSmartReplyInput")
    private val flow = panel.returnType.getDeclaredField("a").apply { isAccessible = true }
    private val read = flow.type.getMethod("getValue")
    private val mode = type("vr").getMethod("e")
    private val value = type("uh5")
    private val text = value.getDeclaredField("a").apply { isAccessible = true }
    private val selection = value.getDeclaredField("b").apply { isAccessible = true }
    private val composition = value.getDeclaredField("c").apply { isAccessible = true }
    private val makeValue = value.getConstructor(String::class.java, Long::class.javaPrimitiveType, composition.type)
    private val stateType = type("q24")
    private val state = stateType.getConstructor(Any::class.java, type("u55"))
        .newInstance(null, type("o52").getField("W").get(null))
    private val get = stateType.getMethod("getValue")
    private val set = stateType.getMethod("setValue", Any::class.java)
    private class Preview(val base: Any, val letters: String)
    private var current: Preview? = null
    private val rendering = ThreadLocal<Any>()

    // Never pass the preview back through onValueChange, including selection-only edits.
    private val unit = type("iw5").getField("a").get(null)
    private val ignorePreviewEdit = Proxy.newProxyInstance(loader, arrayOf(type("du1"))) { proxy, method, args ->
        when (method.name) {
            "equals" -> proxy === args?.firstOrNull()
            "hashCode" -> System.identityHashCode(proxy)
            "toString" -> "InlinePinyinPreview"
            else -> unit
        }
    }

    fun clear() {
        if (current != null) {
            set.invoke(state, null as Any?)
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
        set.invoke(state, preview)
        current = preview
    }

    fun install(module: XposedInterface, service: () -> InputMethodService?) {
        val update = type("w65").getDeclaredMethod("q1", ime, host.returnType, type("vr"), engine.resultType, type("dj0"))
        val container = type("z94").declaredMethods.single { it.name == "e" && it.parameterTypes.firstOrNull() == value }
        val field = type("da5").declaredMethods.single {
            it.name == "l" && it.parameterCount == 21 && it.parameterTypes.first() == value
        }
        val reset = panel.returnType.getDeclaredMethod("b")
        val decoding = ime.imeMethod("getDecodingInfo").returnType.getDeclaredMethod("h", String::class.java)
        module.hook(container).intercept { chain ->
            rendering.set(chain.getArg(0))
            try { chain.proceed() } finally { rendering.remove() }
        }
        module.deoptimize(container)
        module.hook(field).intercept { chain ->
            val base = chain.getArg(0) ?: return@intercept chain.proceed()
            if (rendering.get() !== base) return@intercept chain.proceed()
            // Observe inside the AI composable's restart group, even when there is no preview yet.
            val preview = get.invoke(state) as? Preview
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
