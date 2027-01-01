package io.mo.xatype.hooks

import io.github.libxposed.api.XposedInterface
import io.mo.xatype.compat.HostSymbols
import io.mo.xatype.compat.TargetCompatibility
import io.mo.xatype.config.ConfigManager
import io.mo.xatype.util.XposedUtils
import java.lang.reflect.Method
import java.util.regex.Pattern

object AiSafetyHook {

    private val SAFETY_BLOCKED_PATTERN = Pattern.compile(
        "\"safety_blocked\"\\s*:\\s*true",
        Pattern.CASE_INSENSITIVE
    )

    /**
     * Returns [input] with every `safety_blocked` flag forced to false, or [input] itself when
     * there is none. The pattern is case-insensitive, so no pre-filter on the raw string is used:
     * a case-sensitive check would skip payloads such as `"SAFETY_BLOCKED":true`.
     */
    private fun sanitizeJson(input: String?): String? = input?.let {
        SAFETY_BLOCKED_PATTERN.matcher(it).replaceAll("\"safety_blocked\": false")
    }

    fun install(module: XposedInterface, classLoader: ClassLoader) {
        val parsers = HostSymbols.methods(HostSymbols.AI_SAFETY_PARSERS).ifEmpty {
            legacyParsers(classLoader)
        }
        var installedCount = 0

        parsers.forEach { method ->
            val label = "${method.declaringClass.name}.${method.name}"
            try {
                module.hook(method).intercept { chain ->
                    if (!ConfigManager.isAiSafetyEnabled()) {
                        return@intercept chain.proceed()
                    }

                    val originalJson = chain.getArg(0) as? String
                    val sanitized = sanitizeJson(originalJson)

                    if (sanitized != originalJson) {
                        XposedUtils.logDebug(module) { "[AI Safety] Sanitized safety_blocked in $label()" }
                        chain.proceed(arrayOf(sanitized))
                    } else {
                        chain.proceed()
                    }
                }

                installedCount++
                XposedUtils.log(module, "[AI Safety] Hooked $label(String)")
            } catch (t: Throwable) {
                XposedUtils.logError(module, "Failed to hook $label", t)
            }
        }

        if (installedCount == 0) {
            XposedUtils.logWarn(module, "[AI Safety] No compatible String parser methods found")
        }
    }

    private fun legacyParsers(classLoader: ClassLoader): List<Method> {
        val parserClassName = TargetCompatibility.aiSafetyParserClassName(classLoader)
        val parserClass = XposedUtils.findClass(parserClassName, classLoader) ?: return emptyList()
        return listOf("h", "e", "f").mapNotNull { methodName ->
            XposedUtils.findMethodExact(parserClass, methodName, String::class.java)
        }
    }
}
