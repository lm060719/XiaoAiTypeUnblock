package io.mo.xatype.hooks

import android.content.Context
import android.os.Bundle
import io.github.libxposed.api.XposedInterface
import io.mo.xatype.compat.HostSymbols
import io.mo.xatype.compat.TargetCompatibility
import io.mo.xatype.compat.TargetGeneration
import io.mo.xatype.config.ConfigManager
import io.mo.xatype.util.XposedUtils
import java.lang.reflect.Method

object VoiceModerationHook {

    fun install(module: XposedInterface, classLoader: ClassLoader) {
        installErrorNoticeHook(module, classLoader)
        installErrorMapperHook(module, classLoader)
        installAsrCallbackHook(module, classLoader)
    }

    private fun installErrorNoticeHook(
        module: XposedInterface,
        classLoader: ClassLoader
    ) {
        val resourceLookup = TargetCompatibility.detect(classLoader) == TargetGeneration.V21788
        val executable = HostSymbols.method(HostSymbols.VOICE_MODERATION)
            ?: if (resourceLookup) null else legacyMiclawMethod(classLoader)
        if (executable == null) {
            XposedUtils.logWarn(
                module,
                "[Voice Moderation] Compatible voice notice entry not found"
            )
            return
        }
        val label = "${executable.declaringClass.name}.${executable.name}"

        try {
            module.hook(executable).intercept { chain ->
                if (!ConfigManager.isVoiceModerationEnabled()) {
                    return@intercept chain.proceed()
                }

                val code = chain.getArg(if (resourceLookup) 0 else 2) as? String
                if ("CONTENT_MODERATION" == code) {
                    XposedUtils.logDebug(module) {
                        "[Voice Moderation] Suppressed CONTENT_MODERATION notice"
                    }
                    null
                } else {
                    chain.proceed()
                }
            }

            XposedUtils.log(
                module,
                "[Voice Moderation] Hooked $label"
            )
        } catch (t: Throwable) {
            XposedUtils.logError(module, "Failed to hook $label", t)
        }
    }

    private fun legacyMiclawMethod(classLoader: ClassLoader): Method? {
        val className = TargetCompatibility.voiceModerationClassName(classLoader)
        val clazz = XposedUtils.findClass(className, classLoader) ?: return null
        val preferred = TargetCompatibility.voiceModerationMethodName(classLoader)
        return linkedSetOf(preferred, "f", "g").firstNotNullOfOrNull { methodName ->
            XposedUtils.findMethodExact(
                clazz,
                methodName,
                Context::class.java,
                String::class.java,
                String::class.java
            )
        }
    }

    private fun installErrorMapperHook(
        module: XposedInterface,
        classLoader: ClassLoader
    ) {
        val methodM = HostSymbols.method(HostSymbols.ASR_ERROR_MAPPER)
            ?: XposedUtils.findClass(
                TargetCompatibility.asrManagerClassName(classLoader),
                classLoader
            )?.let {
                when (TargetCompatibility.detect(classLoader)) {
                    TargetGeneration.V21788 -> XposedUtils.findMethodExact(it, "l", Integer.TYPE)
                    TargetGeneration.V21571 -> XposedUtils.findMethodExact(it, "k", Integer.TYPE)
                    TargetGeneration.V21448 -> XposedUtils.findMethodExact(it, "n", Integer.TYPE, String::class.java)
                    else -> XposedUtils.findMethodExact(it, "m", Integer.TYPE, String::class.java)
                }
            }
            ?: return
        val label = "${methodM.declaringClass.name}.${methodM.name}"

        try {
            module.hook(methodM).intercept { chain ->
                if (!ConfigManager.isVoiceModerationEnabled()) {
                    return@intercept chain.proceed()
                }

                val errorCode =
                    (chain.getArg(0) as? Number)?.toInt() ?: 0

                if (errorCode == 30002) {
                    XposedUtils.logDebug(module) {
                        "[Voice Moderation] Intercepted error 30002 " +
                            "in $label()"
                    }
                    chain.proceed(chain.args.toTypedArray().apply { this[0] = -1 })
                } else {
                    chain.proceed()
                }
            }

            XposedUtils.log(
                module,
                "[Voice Moderation] Hooked $label"
            )
        } catch (t: Throwable) {
            XposedUtils.logError(
                module,
                "Failed to hook $label",
                t
            )
        }
    }

    private fun installAsrCallbackHook(
        module: XposedInterface,
        classLoader: ClassLoader
    ) {
        val methodE = HostSymbols.method(HostSymbols.ASR_ERROR_CALLBACK)
            ?: legacyCallbackMethod(classLoader)
            ?: return
        val label = "${methodE.declaringClass.name}.${methodE.name}"

        try {
            val argumentType = methodE.parameterTypes.single()
            // A Bundle carries the code as an int extra; the ASR error object as an int field.
            val bundleArgument = argumentType == Bundle::class.java
            val intField = if (bundleArgument) null else
                argumentType.declaredFields.singleOrNull { it.type == Integer.TYPE }
                    ?.apply { isAccessible = true }
            if (!bundleArgument && intField == null) {
                XposedUtils.logWarn(
                    module,
                    "[Voice Moderation] No int field on $argumentType; cannot read the ASR error code"
                )
                return
            }

            module.hook(methodE).intercept { chain ->
                if (!ConfigManager.isVoiceModerationEnabled()) {
                    return@intercept chain.proceed()
                }

                val argument = chain.getArg(0)
                val code = if (argument is Bundle) argument.getInt("code", -1)
                    else argument?.let { intField?.getInt(it) }
                if (code == 30002) {
                    XposedUtils.logDebug(module) {
                        "[Voice Moderation] Suppressed ASR error " +
                            "30002 callback in $label()"
                    }
                    return@intercept null
                }

                chain.proceed()
            }

            XposedUtils.log(
                module,
                "[Voice Moderation] Hooked $label"
            )
        } catch (t: Throwable) {
            XposedUtils.logError(
                module,
                "Failed to hook $label",
                t
            )
        }
    }

    /** Verified per host generation; used only when the fingerprint is unavailable. */
    private fun legacyCallbackMethod(classLoader: ClassLoader): Method? {
        val generation = TargetCompatibility.detect(classLoader)
        val clazz = XposedUtils.findClass(
            TargetCompatibility.asrCallbackClassName(classLoader),
            classLoader
        ) ?: return null
        return when (generation) {
            TargetGeneration.V21571, TargetGeneration.V21788 -> {
                val errorClass = XposedUtils.findClass(
                    if (generation == TargetGeneration.V21788) "lp" else "oc.c",
                    classLoader
                ) ?: return null
                XposedUtils.findMethodExact(clazz, "c", errorClass)
            }
            else -> XposedUtils.findMethodExact(clazz, "e", Bundle::class.java)
        }
    }
}
