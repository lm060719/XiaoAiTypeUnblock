package io.mo.xatype.util

import android.app.Application
import android.util.Log
import io.github.libxposed.api.XposedInterface
import io.mo.xatype.BuildConfig
import io.mo.xatype.config.ConfigManager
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

    /** Only with the verbose-log switch on; [msg] is not built otherwise, so hot paths stay cheap. */
    inline fun logDebug(module: XposedInterface, msg: () -> String) {
        if (ConfigManager.isVerboseLogEnabled()) logDebug(module, msg())
    }

    @PublishedApi internal fun logDebug(module: XposedInterface, msg: String) {
        module.log(Log.DEBUG, TAG, msg)
        Log.d(TAG, msg)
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

    fun getObjectField(obj: Any, fieldName: String): Any? {
        var currentClass: Class<*>? = obj.javaClass
        while (currentClass != null && currentClass != Any::class.java) {
            try {
                val field = currentClass.getDeclaredField(fieldName)
                field.isAccessible = true
                return field.get(obj)
            } catch (_: NoSuchFieldException) {
                currentClass = currentClass.superclass
            } catch (t: Throwable) {
                return null
            }
        }
        return null
    }
}
