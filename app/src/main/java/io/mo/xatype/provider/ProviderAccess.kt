package io.mo.xatype.provider

import android.content.Context
import android.os.Binder
import android.os.Process

/** Caller check for the exported settings provider: the module itself plus the hooked input method. */
object ProviderAccess {
    const val IME = "com.xiaomi.type"

    fun isAllowed(context: Context, uid: Int): Boolean {
        if (uid == Process.myUid()) return true
        return context.packageManager.getPackagesForUid(uid)?.contains(IME) == true
    }

    fun require(context: Context?) {
        val ctx = checkNotNull(context)
        if (!isAllowed(ctx, Binder.getCallingUid())) {
            throw SecurityException("Caller is not allowed to use this provider")
        }
    }
}
