package io.mo.xatype.provider

import android.content.Context
import android.os.Binder
import android.os.Process

/** Caller check for the exported settings provider: the module itself plus the hooked input method. */
object ProviderAccess {
    const val IME = "com.xiaomi.type"

    /** Every process in the module's scope: only the input method reads settings. */
    val SCOPE: Set<String> = setOf(IME)

    fun isAllowed(context: Context, uid: Int, allowed: Set<String>): Boolean {
        if (uid == Process.myUid()) return true
        val packages = context.packageManager.getPackagesForUid(uid) ?: return false
        return packages.any { it in allowed }
    }

    fun require(context: Context?, allowed: Set<String>) {
        val ctx = checkNotNull(context)
        if (!isAllowed(ctx, Binder.getCallingUid(), allowed)) {
            throw SecurityException("Caller is not allowed to use this provider")
        }
    }
}
