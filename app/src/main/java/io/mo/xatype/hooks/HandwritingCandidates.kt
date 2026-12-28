package io.mo.xatype.hooks

import android.inputmethodservice.InputMethodService
import android.view.ViewTreeObserver
import io.github.libxposed.api.XposedInterface
import io.mo.xatype.compat.KeyboardAbi
import io.mo.xatype.compat.HostSymbols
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
    private val binding = KeyboardAbi.binding(select.declaringClass.classLoader!!, HostSymbols.HANDWRITING)
    private val list = binding.field(manager.returnType, "candidates")
    private val read = list.type.getMethod("getValue")
    private val write = list.type.declaredMethods.single {
        it.returnType == Void.TYPE && it.parameterTypes.contentEquals(arrayOf(Any::class.java))
    }.apply { isAccessible = true }

    // 0.2.1788 observes HandwritingBatch separately from the candidate list. Discover
    // its type from DecodingInfo's (List, boolean, Long?, HandwritingBatch) setter.
    private val batchBinding = if (!binding.hasType("binding.decode")) null else runCatching {
        val info = select.parameterTypes.first().imeMethod("getDecodingInfo")
        val setter = info.returnType.declaredMethods.single {
            val p = it.parameterTypes
            p.size == 4 && p[0] == List::class.java && p[1] == Boolean::class.javaPrimitiveType &&
                p[2] == Long::class.javaObjectType && it.returnType == Void.TYPE
        }
        val field = binding.field(info.returnType, "batch").also { check(it.type == list.type) }
        val constructor = setter.parameterTypes.last().getConstructor(String::class.java)
        fun bind(ime: InputMethodService, tip: String): Batch =
            Batch(checkNotNull(field.get(info.invoke(ime))), constructor.newInstance(tip))
        // Committing the first word can reset DecodingInfo after we publish the row.
        // Decoder suggestions can be nonempty even while our row remains on screen.
        module.hook(setter).intercept { chain ->
            val current = session ?: return@intercept chain.proceed()
            val batch = current.batch ?: return@intercept chain.proceed()
            if (chain.getArg(3) != null) return@intercept chain.proceed()
            val keepTip = runCatching {
                field.get(chain.thisObject) === batch.flow &&
                    current.tip?.owns(read.invoke(current.flow), read.invoke(batch.flow)) == true
            }.getOrDefault(false)
            if (keepTip) chain.proceed(chain.args.toTypedArray().apply { this[3] = batch.value })
            else chain.proceed()
        }
        module.deoptimize(setter)
        ::bind
    }.onFailure { HostSymbols.markUnavailable(HostSymbols.HANDWRITING, it) }.getOrNull()

    private class Batch(val flow: Any, val value: Any)
    private class Session(val flow: Any, val entries: List<Any>, val batch: Batch?) {
        val tip = batch?.let { HandwritingTip(entries, it.value) }
        var stopWatching: (() -> Unit)? = null
    }

    // Inlined decoder writes can bypass the setter hook. Reconcile only while
    // this row is visible, without a timer or invalidating the window ourselves.
    private fun watch(observer: ViewTreeObserver, current: Session) {
        val batch = current.batch ?: return
        val tip = current.tip ?: return
        val listener = ViewTreeObserver.OnPreDrawListener {
            val keep = session === current && runCatching {
                tip.refresh(read.invoke(current.flow), read.invoke(batch.flow)) {
                    write.invoke(batch.flow, it)
                }
            }.getOrDefault(false)
            if (!keep) current.stopWatching?.invoke()
            true
        }
        observer.addOnPreDrawListener(listener)
        current.stopWatching = {
            if (observer.isAlive) observer.removeOnPreDrawListener(listener)
            current.stopWatching = null
        }
    }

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
        val current = Session(flow, entries, batch)
        session = current
        if (batch != null) {
            write.invoke(batch.flow, batch.value)
            ime.window?.window?.decorView?.viewTreeObserver?.let { watch(it, current) }
        }
        true
    }.getOrElse {
        clear()
        false
    }

    fun clear() {
        val current = session ?: return
        session = null
        current.stopWatching?.invoke()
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
