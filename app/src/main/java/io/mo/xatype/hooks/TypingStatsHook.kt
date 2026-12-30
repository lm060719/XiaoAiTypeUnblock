package io.mo.xatype.hooks

import android.content.Context
import android.inputmethodservice.InputMethodService
import android.os.Bundle
import android.text.InputType
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import io.github.libxposed.api.XposedInterface
import io.mo.xatype.config.ImeRuntimeCache
import io.mo.xatype.config.PendingTypingCounts
import io.mo.xatype.util.HookLifetime
import io.mo.xatype.provider.LogContentProvider
import io.mo.xatype.provider.TypingStats
import io.mo.xatype.util.XposedUtils
import java.lang.ref.WeakReference
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import java.time.LocalDate
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

internal object TypingCount {
    fun allowed(type: Int): Boolean {
        val variation = type and InputType.TYPE_MASK_VARIATION
        return when (type and InputType.TYPE_MASK_CLASS) {
            InputType.TYPE_CLASS_TEXT -> variation != InputType.TYPE_TEXT_VARIATION_PASSWORD &&
                variation != InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD &&
                variation != InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD
            InputType.TYPE_CLASS_NUMBER -> variation != InputType.TYPE_NUMBER_VARIATION_PASSWORD
            else -> type != InputType.TYPE_NULL
        }
    }

    fun characters(text: CharSequence): Int {
        var count = 0
        var i = 0
        while (i < text.length) {
            val cp = Character.codePointAt(text, i)
            if (!Character.isWhitespace(cp) && !Character.isSpaceChar(cp) &&
                !Character.isISOControl(cp) && Character.getType(cp) != Character.FORMAT.toInt()) count++
            i += Character.charCount(cp)
        }
        return count
    }
}

internal object TypingStatsHook {
    private val hooked = mutableSetOf<Method>()
    private val committing = ThreadLocal<Boolean>()
    @Volatile private var active = WeakReference<InputConnection>(null)
    private val worker = Executors.newSingleThreadScheduledExecutor()
    private val uploads = HookLifetime.worker("xatype-count-upload")
    private var counts: PendingTypingCounts? = null
    private var uploading = false
    private val retry = java.util.concurrent.atomic.AtomicBoolean(true)
    private val pending = mutableMapOf<String, Long>()

    fun install(module: XposedInterface, loader: ClassLoader) {
        HookLifetime.onWorkerCleanup {
            worker.shutdown()
            check(worker.awaitTermination(4, TimeUnit.SECONDS))
        }
        val service = loader.loadClass("com.mi.ime.MiInputMethodService")
        for (name in listOf("onStartInput", "onStartInputView")) {
            val start = service.getMethod(name, EditorInfo::class.java, Boolean::class.javaPrimitiveType)
            module.hook(start).setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE).intercept { chain ->
                active.clear()
                val result = chain.proceed()
                val ime = chain.thisObject as InputMethodService
                if (retry.compareAndSet(true, false)) {
                    val app = ime.applicationContext
                    worker.execute { persist(module, app) }
                }
                val info = chain.args[0] as? EditorInfo
                if (info != null && TypingCount.allowed(info.inputType) &&
                    info.imeOptions and EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING == 0) {
                    ime.currentInputConnection?.let { connection ->
                        observe(module, connection, ime.applicationContext)
                        active = WeakReference(connection)
                    }
                }
                result
            }
        }
    }

    @Synchronized
    private fun observe(module: XposedInterface, connection: InputConnection, context: Context) {
        for (method in connection.javaClass.methods) {
            if (method.name != "commitText" || method in hooked || Modifier.isAbstract(method.modifiers) ||
                method.parameterTypes.firstOrNull() != CharSequence::class.java) continue
            module.hook(method).setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE).intercept { chain ->
                // The two-argument overload can delegate to the three-argument overload.
                if (active.get() !== chain.thisObject || committing.get() == true) return@intercept chain.proceed()
                committing.set(true)
                try {
                    val result = chain.proceed()
                    if (result == true) {
                        val count = TypingCount.characters(chain.args[0] as? CharSequence ?: "")
                        if (count > 0) enqueue(module, context, LocalDate.now().toString(), count)
                    }
                    result
                } finally {
                    committing.remove()
                }
            }
            hooked += method
        }
    }

    // Never pass editor text to the worker or across the provider boundary.
    private fun enqueue(module: XposedInterface, context: Context, day: String, count: Int) {
        synchronized(pending) {
            val previous = pending[day]
            pending[day] = (previous ?: 0L) + count
            if (previous != null) return
        }
        worker.schedule({
            val amount = synchronized(pending) { pending.remove(day)!! }
            persist(module, context, day, amount)
        }, 1, TimeUnit.SECONDS)
    }

    private fun persist(module: XposedInterface, context: Context, day: String? = null, amount: Long = 0) {
        runCatching {
            val local = counts ?: PendingTypingCounts(ImeRuntimeCache.forIme(context).root).also { counts = it }
            if (day != null) local.add(day, amount)
            if (uploading || HookLifetime.retired) return
            val batch = local.first() ?: return
            uploading = true
            uploads {
                val sent = runCatching {
                    checkNotNull(context.contentResolver.call(LogContentProvider.CONTENT_URI, TypingStats.SYNC,
                        batch.day, Bundle().apply {
                            putString("id", batch.id)
                            putLong("count", batch.count)
                        }))
                }.isSuccess
                if (!HookLifetime.retired) worker.execute {
                    uploading = false
                    if (sent) {
                        runCatching { local.acknowledge(batch) }.onFailure { retry.set(true) }
                        persist(module, context)
                    } else retry.set(true)
                }
            }
        }.onFailure {
            retry.set(true)
            XposedUtils.logError(module, "Typing statistics unavailable", it)
        }
    }
}
