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

    // 0.2.1788 observes HandwritingBatch separately from the candidate list. Discover
    // its type from DecodingInfo's (List, boolean, Long?, HandwritingBatch) setter.
    private val batchBinding = runCatching {
        val info = select.parameterTypes.first().imeMethod("getDecodingInfo")
        val setter = info.returnType.declaredMethods.single {
            val p = it.parameterTypes
            p.size == 4 && p[0] == List::class.java && p[1] == Boolean::class.javaPrimitiveType &&
                p[2] == Long::class.javaObjectType && it.returnType == Void.TYPE
        }
        val field = info.returnType.getField("c").also { check(it.type == list.type) }
        val constructor = setter.parameterTypes.last().getConstructor(String::class.java)
        fun bind(ime: InputMethodService, tip: String): Batch =
            Batch(checkNotNull(field.get(info.invoke(ime))), constructor.newInstance(tip))
        // Committing the first word can reset DecodingInfo after we publish the row.
        // Keep its tip through an empty reset, without blocking any other decoder updates.
        module.hook(setter).intercept { chain ->
            val current = session ?: return@intercept chain.proceed()
            val batch = current.batch ?: return@intercept chain.proceed()
            if (chain.getArg(3) != null || (chain.getArg(0) as? List<*>)?.isEmpty() != true)
                return@intercept chain.proceed()
            val keepTip = runCatching {
                field.get(chain.thisObject) === batch.flow &&
                    read.invoke(current.flow) === current.entries &&
                    read.invoke(batch.flow) === batch.value
            }.getOrDefault(false)
            if (keepTip) chain.proceed(chain.args.toTypedArray().apply { this[3] = batch.value })
            else chain.proceed()
        }
        module.deoptimize(setter)
        ::bind
    }.getOrNull()

    private class Batch(val flow: Any, val value: Any)
    private class Session(val flow: Any, val entries: List<Any>, val batch: Batch?)
    @Volatile private var session: Session? = null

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

    fun show(ime: InputMethodService, words: List<String>, tip: String?): Boolean = runCatching {
        clear()
        val batch = tip?.let { batchBinding?.invoke(ime, it) ?: return false }
        if (batch != null && read.invoke(batch.flow) != null) return false
        val flow = list.get(manager.invoke(ime)) ?: return false
        if (read.invoke(flow) !is List<*>) return false
        val entries = words.map { engine.candidate(it, null, 0, it) }
        write.invoke(flow, entries)
        if (read.invoke(flow) !== entries) return false
        session = Session(flow, entries, batch)
        if (batch != null) write.invoke(batch.flow, batch.value)
        true
    }.getOrElse {
        clear()
        false
    }

    fun clear() {
        val current = session ?: return
        session = null
        current.batch?.let { batch ->
            runCatching {
                if (read.invoke(batch.flow) === batch.value) write.invoke(batch.flow, null)
            }
        }
        runCatching {
            if (read.invoke(current.flow) === current.entries)
                write.invoke(current.flow, emptyList<Any>())
        }
    }
}
