package io.mo.xatype.hooks

import io.github.libxposed.api.XposedInterface
import io.mo.xatype.config.ConfigManager

internal object DeleteSpeedHook {
    // The main keyboard and the auxiliary backspace each have a repeat coroutine.
    private data class Target(
        val keyboard: String, val auxiliary: String, val resume: String,
        val owner: String, val delay: String, val continuation: String
    )

    private val targets = listOf(
        Target("aq2", "lu", "p", "gj4", "n", "dj0"),
        Target("ha.q8", "ha.t", "q", "le.y", "j", "qd.c"),
        Target("fa.p8", "fa.r", "r", "xd.w", "j", "cd.c"),
        Target("fa.j8", "fa.r", "s", "xd.w", "j", "cd.c"),
        Target("ja.a8", "ja.r", "q", "be.y", "k", "gd.c"),
        Target("z9.q5", "z9.p", "r", "md.x", "k", "rc.c"),
        Target("aa.r7", "aa.x", "p", "nd.x", "k", "sc.c")
    )

    fun install(module: XposedInterface, loader: ClassLoader) {
        for (target in targets) {
            val (delay, callers) = runCatching {
                val method = loader.loadClass(target.owner).getDeclaredMethod(
                    target.delay, Long::class.javaPrimitiveType, loader.loadClass(target.continuation))
                val loops = listOf(target.keyboard, target.auxiliary).map {
                    loader.loadClass(it).getDeclaredMethod(target.resume, Any::class.java)
                }
                method to loops
            }.getOrNull() ?: continue
            val keyboard = callers[0].declaringClass
            val auxiliary = callers[1].declaringClass
            module.hook(delay).intercept { chain ->
                // delay() is shared with unrelated coroutines, including the long-press timer.
                val loop = chain.args[1]?.javaClass
                if (loop !== keyboard && loop !== auxiliary) return@intercept chain.proceed()
                val original = chain.args[0] as Long
                val adjusted = hostInterval(original, ConfigManager.getDeleteSpeed())
                if (adjusted == original) chain.proceed()
                else chain.proceed(arrayOf(adjusted, chain.args[1]))
            }
            callers.forEach { module.deoptimize(it) }
            return
        }
    }

    fun hostInterval(ms: Long, speed: Int) = when (ms) {
        80L, 50L, 30L -> interval(ms, speed)
        else -> ms
    }

    fun interval(ms: Long, speed: Int = ConfigManager.getDeleteSpeed()) = when (speed) {
        0 -> ms * 2
        2 -> (ms * 2 + 1) / 3 // 1.5x speed, rounded to the nearest millisecond
        else -> ms
    }
}
