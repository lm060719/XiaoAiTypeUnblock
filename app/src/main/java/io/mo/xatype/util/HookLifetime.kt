package io.mo.xatype.util

import android.os.Handler
import android.os.Looper
import io.github.libxposed.api.XposedInterface
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicBoolean

/** Resources that outlive a hook invocation and need explicit teardown on module update. */
internal object HookLifetime {
    @Volatile var retired = false
        private set
    private val workerCleanup = LinkedHashSet<() -> Unit>()

    @Synchronized
    fun onWorkerCleanup(cleanup: () -> Unit) {
        check(!retired)
        workerCleanup.add(cleanup)
    }

    fun worker(name: String): ((() -> Unit) -> Unit) {
        val executor by lazy(LazyThreadSafetyMode.NONE) {
            Executors.newSingleThreadExecutor { Thread(it, name).apply { isDaemon = true } }.also { worker ->
                onWorkerCleanup {
                    worker.shutdown()
                    check(worker.awaitTermination(4, TimeUnit.SECONDS)) { "$name is still running" }
                }
            }
        }
        return { job ->
            synchronized(this) {
                if (!retired) executor.execute { if (!retired) job() }
            }
        }
    }

    /**
     * Tears the module down so a hot reload starts from a clean state. Worker
     * threads stop on the main thread: their cleanup waits for the thread to
     * exit, and a hook call may still be holding the worker.
     */
    fun retire(module: XposedInterface): Boolean {
        val cleanup = synchronized(this) {
            if (retired) return false
            retired = true
            workerCleanup.toList().asReversed()
        }
        val ran = onMain { cleanup.forEach { it() } }
        if (!ran) {
            XposedUtils.logWarn(module, "Hot reload deferred: cleanup did not run in time")
            return false
        }
        return true
    }

    private fun onMain(action: () -> Unit): Boolean {
        val main = Looper.getMainLooper()
        if (Looper.myLooper() == main) {
            return runCatching { action() }.isSuccess
        }
        val claimed = AtomicBoolean(false)
        val task = FutureTask(Callable { if (claimed.compareAndSet(false, true)) action() else null })
        if (!Handler(main).post(task)) return false
        return try {
            task.get(4, TimeUnit.SECONDS)
            true
        } catch (_: TimeoutException) {
            false
        } catch (_: Throwable) {
            false
        }
    }
}
