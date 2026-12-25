package io.mo.xatype.hooks

import android.inputmethodservice.InputMethodService
import io.github.libxposed.api.XposedInterface
import io.mo.xatype.compat.KeyboardAbi
import io.mo.xatype.compat.imeMethod
import io.mo.xatype.keyboard.HostEngine

/** Publish to the same candidate list that the native row observes, without
 * passing handwriting indices to the pinyin decoder. Never clear a newer list. */
internal class HandwritingCandidates(
    module: XposedInterface, abi: KeyboardAbi, unit: Any, choose: (Int) -> Unit
) {
    private val engine = HostEngine(abi)
    private val select = abi.namedMethods(abi.type("candidate.Select"), "select").single()
    private val manager = select.parameterTypes.first().imeMethod("getCandidateManager")
    private val list = manager.returnType.getField("j")
    private val read = list.type.getMethod("getValue")
    private val write = list.type.declaredMethods.single {
        it.returnType == Void.TYPE && it.parameterTypes.contentEquals(arrayOf(Any::class.java))
    }.apply { isAccessible = true }

    private class Session(val flow: Any, val entries: List<Any>)
    private var session: Session? = null

    init {
        module.hook(select).intercept { chain ->
            val current = session ?: return@intercept chain.proceed()
            val owns = runCatching {
                list.get(manager.invoke(chain.getArg(0))) === current.flow &&
                    read.invoke(current.flow) === current.entries
            }.getOrDefault(false)
            if (!owns) return@intercept chain.proceed()
            choose(chain.getArg(1) as Int)
            unit
        }
        module.deoptimize(select)
    }

    fun show(ime: InputMethodService, words: List<String>): Boolean = runCatching {
        val flow = list.get(manager.invoke(ime)) ?: return false
        if (read.invoke(flow) !is List<*>) return false
        val entries = words.map { engine.candidate(it, null, 0, it) }
        write.invoke(flow, entries)
        if (read.invoke(flow) !== entries) return false
        session = Session(flow, entries)
        true
    }.getOrDefault(false)

    fun clear() {
        val current = session ?: return
        session = null
        runCatching {
            if (read.invoke(current.flow) === current.entries)
                write.invoke(current.flow, emptyList<Any>())
        }
    }
}
