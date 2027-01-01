package io.mo.xatype.util

import android.app.Application
import android.util.Log
import io.github.libxposed.api.XposedInterface
import io.mo.xatype.BuildConfig
import java.io.File
import java.lang.reflect.Method

object XposedUtils {
    private const val TAG = "XiaoAiTypeUnblock"

    fun currentApplication(): Application? = runCatching {
        Class.forName("android.app.ActivityThread").getMethod("currentApplication").invoke(null) as? Application
    }.getOrNull()

    fun log(module: XposedInterface, msg: String) {
        module.log(Log.INFO, TAG, msg)
        Log.i(TAG, msg)
    }

    fun logWarn(module: XposedInterface, msg: String) {
        module.log(Log.WARN, TAG, msg)
        Log.w(TAG, msg)
    }

    fun logError(module: XposedInterface, msg: String, tr: Throwable? = null) {
        if (tr != null) {
            module.log(Log.ERROR, TAG, msg, tr)
            Log.e(TAG, msg, tr)
        } else {
            module.log(Log.ERROR, TAG, msg)
            Log.e(TAG, msg)
        }
    }

    /** Version code plus the module APK's size and mtime; changes on every reinstall. */
    fun moduleStamp(module: XposedInterface): String {
        val apk = runCatching { File(module.moduleApplicationInfo.sourceDir) }.getOrNull()
        return "${BuildConfig.VERSION_CODE}:${apk?.length() ?: 0}:${apk?.lastModified() ?: 0}"
    }

    fun findClass(className: String, classLoader: ClassLoader): Class<*>? {
        return try {
            Class.forName(className, false, classLoader)
        } catch (t: Throwable) {
            null
        }
    }

    fun findMethodExact(clazz: Class<*>, methodName: String, vararg parameterTypes: Class<*>): Method? {
        return try {
            clazz.getDeclaredMethod(methodName, *parameterTypes).apply {
                isAccessible = true
            }
        } catch (t: Throwable) {
            null
        }
    }
}
