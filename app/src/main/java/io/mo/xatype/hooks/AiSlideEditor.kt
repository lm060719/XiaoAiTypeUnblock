package io.mo.xatype.hooks

import android.inputmethodservice.InputMethodService
import android.view.inputmethod.InputConnectionWrapper
import io.mo.xatype.compat.HostSymbols
import io.mo.xatype.compat.KeyboardAbi
import io.mo.xatype.compat.imeMethod

/** Both AI panels use a fresh connection wrapper whose surrounding text belongs to the app. */
internal class AiSlideEditor(loader: ClassLoader, ime: Class<*>) {
    private val abi = KeyboardAbi.binding(loader, HostSymbols.INLINE_EDITOR)
    private val reply = ime.imeMethod("getSmartReplyInputHost")
    private val translation = ime.imeMethod("getTranslationInputHost")
    private val ui = ime.imeMethod("getUiStateManager")
    private val mode = ui.returnType.declaredMethods.single { method ->
        method.parameterCount == 0 && method.returnType.isEnum &&
            method.returnType.enumConstants?.any { (it as Enum<*>).name == "SMART_REPLY_INPUT" } == true
    }.apply { isAccessible = true }
    private val panel = reply.returnType.methods.single {
        it.parameterCount == 0 && it.returnType == abi.type("binding.reset")
    }
    private val flow = abi.field(panel.returnType, "flow")
    private val read = flow.type.getMethod("getValue")
    private val value = abi.type("binding.text")
    // Use the native onValueChange so translation, notices and empty-state reset stay in sync.
    private val update = abi.type("binding.update").declaredMethods.single {
        it.returnType == Void.TYPE && it.parameterTypes.contentEquals(arrayOf(ime, reply.returnType, value))
    }.apply { isAccessible = true }
    private val text = abi.field(value, "text")
    private val selection = abi.field(value, "selection")
    private val composition = abi.field(value, "composition")
    private val create = value.getConstructor(String::class.java, Long::class.javaPrimitiveType, composition.type)

    private fun active(ime: InputMethodService): Any? {
        val host = when ((mode.invoke(ui.invoke(ime)) as Enum<*>).name) {
            "SMART_REPLY_INPUT" -> reply
            "TRANSLATION" -> translation
            else -> return null
        }
        val connection = ime.currentInputConnection
        if (connection !is InputConnectionWrapper || connection === ime.currentInputConnection) return null
        return host.invoke(ime)
    }

    fun start(ime: InputMethodService, sameEditor: () -> Boolean): SlideDeletion? {
        val host = active(ime) ?: return null
        val state = flow.get(panel.invoke(host)) ?: return null
        var expected = read.invoke(state) ?: return null
        if (composition.get(expected) != null) return null
        val original = text.get(expected)?.toString() ?: return null
        val range = selection.getLong(expected)
        val cursor = range.toInt()
        if (cursor != (range shr 32).toInt() || cursor !in 1..original.length) return null
        return SlideDeletion.inline(original, cursor) { next, position ->
            if (!sameEditor() || active(ime) !== host || read.invoke(state) !== expected) return@inline false
            val packed = (position.toLong() shl 32) or position.toLong()
            val replacement = create.newInstance(next, packed, null)
            update.invoke(null, ime, host, replacement)
            if (read.invoke(state) !== replacement) return@inline false
            expected = replacement
            true
        }
    }
}
