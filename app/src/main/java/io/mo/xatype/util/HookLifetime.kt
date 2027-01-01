package io.mo.xatype.util

/**
 * 热重载时让旧实例的 Hook 全部退场（之后只走 chain.proceed），
 * 新实例从干净状态重新装载。
 */
internal object HookLifetime {
    @Volatile var retired = false
        private set

    /** @return true 表示可以热重载。 */
    fun retire(): Boolean {
        if (retired) return false
        retired = true
        return true
    }
}
