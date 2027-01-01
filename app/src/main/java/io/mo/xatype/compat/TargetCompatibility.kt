package io.mo.xatype.compat

import android.content.Context
import android.view.View
import android.widget.FrameLayout
import java.util.WeakHashMap

/** Kotlin internal service methods use the shorter module name from 0.2.1788. */
internal fun Class<*>.imeMethod(name: String): java.lang.reflect.Method = try {
    getMethod("$name\$app_iflytekFullRelease")
} catch (_: NoSuchMethodException) {
    getMethod("$name\$app")
}

enum class TargetGeneration {
    LEGACY,
    V209,
    V21053,
    V21448,
    V21571,
    V21788,
    UNKNOWN
}

object TargetCompatibility {

    private val detectedGenerations = WeakHashMap<ClassLoader, TargetGeneration>()

    fun voiceModerationClassName(classLoader: ClassLoader): String =
        when (detect(classLoader)) {
            TargetGeneration.V21571 -> "v7.h"
            TargetGeneration.V21448 -> "u7.i"
            TargetGeneration.V21053 -> "z7.h"
            else -> "a8.n"
        }

    fun asrManagerClassName(classLoader: ClassLoader): String =
        when (detect(classLoader)) {
            TargetGeneration.V21788 -> "f75"
            TargetGeneration.V21571 -> "o8.h"
            TargetGeneration.V21448 -> "m8.g"
            TargetGeneration.V21053 -> "r8.f"
            else -> "s8.f"
        }

    fun asrCallbackClassName(classLoader: ClassLoader): String =
        when (detect(classLoader)) {
            TargetGeneration.V21788 -> "e75"
            TargetGeneration.V21571 -> "o8.g"
            TargetGeneration.V21448 -> "m8.e"
            TargetGeneration.V21053 -> "r8.d"
            else -> "s8.d"
        }

    @Synchronized
    fun detect(classLoader: ClassLoader): TargetGeneration {
        detectedGenerations[classLoader]?.let { return it }

        val methods = runCatching {
            Class.forName("com.mi.ime.MiInputMethodService", false, classLoader).declaredMethods
                .filter { it.parameterCount == 0 }.map { it.name }.toSet()
        }.getOrDefault(emptySet())
        val generation = serviceGeneration(methods) ?: when {
            matchesModernStructure(classLoader, "hb.n0", "ta.j") -> TargetGeneration.V21571
            matchesModernStructure(classLoader, "fb.h0", "ra.j") -> TargetGeneration.V21448
            matchesV21053Structure(classLoader) -> TargetGeneration.V21053
            matchesV209Structure(classLoader) -> TargetGeneration.V209
            matchesLegacyStructure(classLoader) -> TargetGeneration.LEGACY
            else -> TargetGeneration.UNKNOWN
        }
        detectedGenerations[classLoader] = generation
        return generation
    }

    fun aiSafetyParserClassName(classLoader: ClassLoader): String {
        return when (detect(classLoader)) {
            TargetGeneration.V21788 -> "x35"
            TargetGeneration.V21571 -> "lb.s"
            TargetGeneration.V21448 -> "jb.s"
            TargetGeneration.V21053 -> "eb.s"
            TargetGeneration.V209 -> "fb.t"
            TargetGeneration.LEGACY -> "fb.s"
            TargetGeneration.UNKNOWN -> {
                if (hasStringParserMethods("fb.t", classLoader)) "fb.t" else "fb.s"
            }
        }
    }

    fun voiceModerationMethodName(classLoader: ClassLoader): String {
        return when (detect(classLoader)) {
            TargetGeneration.V21448, TargetGeneration.V21571, TargetGeneration.V21788 -> "e"
            TargetGeneration.V21053 -> "g"
            TargetGeneration.V209 -> "g"
            TargetGeneration.LEGACY -> "f"
            TargetGeneration.UNKNOWN -> {
                val clazz = findClass("a8.n", classLoader)
                when {
                    hasMethod(
                        clazz,
                        "g",
                        Void.TYPE,
                        Context::class.java,
                        String::class.java,
                        String::class.java
                    ) -> "g"

                    else -> "f"
                }
            }
        }
    }

    // These service getters survive R8 renaming of the helper, palette and renderer.
    internal fun serviceGeneration(methods: Set<String>): TargetGeneration? {
        val names = methods.map { it.substringBefore('$') }.toSet()
        val shortGetters = listOf("getServiceScope", "getCandidateManager", "getDecodingInfo", "getSmartReplyInputHost")
        return when {
            shortGetters.count { "$it\$app" in methods } >= 3 ||
                names.containsAll(listOf("getHotwordInjection", "getSpacePress", "getSpaceInputAvailable")) ->
                TargetGeneration.V21788
            names.containsAll(listOf("getFloatingShowCoordinator", "getFloatingShowHandler", "getCursorMonitoringFlags")) ->
                TargetGeneration.V21571
            names.containsAll(listOf("getKeyboardFormMemory", "getGameSceneDetector", "getSmallWindowDetector")) ->
                TargetGeneration.V21448
            // 1246 introduced another layout family. Never select a fixed
            // 1053/974 profile for that family if its dynamic scan fails.
            "getImeWindowGeometryCoordinator" in names -> null
            names.containsAll(listOf("clearImeSelectionWriteMarker", "resolveVoiceResultReplacement")) ->
                TargetGeneration.V21053
            names.containsAll(listOf("getKeyboardNoticeController", "getLoggedHwEngineThisSession", "currentEnterIsSendAction")) ->
                TargetGeneration.V209
            else -> null
        }
    }

    private fun matchesModernStructure(classLoader: ClassLoader, helperName: String, paletteName: String): Boolean {
        val service = findClass("com.mi.ime.MiInputMethodService", classLoader) ?: return false
        val helper = findClass(helperName, classLoader) ?: return false
        val palette = findClass(paletteName, classLoader) ?: return false
        if (runCatching { service.getDeclaredField("hyperMaterialHelper").type }.getOrNull() != helper) return false
        return hasMethod(helper, "a", java.lang.Boolean.TYPE, View::class.java) &&
            hasMethod(helper, "f", java.lang.Boolean.TYPE,
                java.lang.Boolean.TYPE, FrameLayout::class.java, Integer.TYPE) &&
            helper.declaredFields.any { it.type == service } &&
            helper.declaredFields.any { it.type == View::class.java } &&
            palette.declaredFields.count { it.type == java.lang.Long.TYPE } >= 30
    }

    private fun matchesV21053Structure(classLoader: ClassLoader): Boolean {
        val service = findClass("com.mi.ime.MiInputMethodService", classLoader) ?: return false
        val helper = findClass("ab.i0", classLoader) ?: return false
        val palette = findClass("ma.k", classLoader) ?: return false
        val factory = findClass("ma.v", classLoader) ?: return false
        if (runCatching { service.getDeclaredField("hyperMaterialHelper").type }.getOrNull() != helper) {
            return false
        }
        return hasMethod(helper, "b", java.lang.Boolean.TYPE, View::class.java) &&
            hasMethod(helper, "h", java.lang.Boolean.TYPE) &&
            hasMethod(helper, "k", Void.TYPE) &&
            hasMethod(helper, "n", Void.TYPE) &&
            hasMethod(helper, "o", Void.TYPE, java.lang.Boolean.TYPE) &&
            hasMethod(helper, "f", java.lang.Boolean.TYPE,
                java.lang.Boolean.TYPE, FrameLayout::class.java, Integer.TYPE) &&
            helper.declaredFields.any { it.name == "a" && it.type == service } &&
            helper.declaredFields.any { it.name == "i" && it.type == View::class.java } &&
            palette.declaredFields.count { it.type == java.lang.Long.TYPE } == 40 &&
            factory.declaredMethods.any {
                it.name == "z" && it.parameterTypes.size == 1 && it.returnType == palette
            }
    }

    private fun matchesV209Structure(classLoader: ClassLoader): Boolean {
        val serviceClass = findClass("com.mi.ime.MiInputMethodService", classLoader) ?: return false
        val helperField = runCatching {
            serviceClass.getDeclaredField("hyperMaterialHelper")
        }.getOrNull() ?: return false
        if (helperField.type.name != "bb.b0") return false

        val helperClass = findClass("bb.b0", classLoader) ?: return false
        val clipboardClass = findClass("bb.u", classLoader) ?: return false
        val paletteClass = findClass("na.j", classLoader) ?: return false

        val helperMatches =
            hasMethod(helperClass, "b", Boolean::class.javaPrimitiveType, View::class.java) &&
                hasMethod(helperClass, "g", Boolean::class.javaPrimitiveType) &&
                helperClass.declaredFields.any {
                    it.name == "a" && it.type.name == "com.mi.ime.MiInputMethodService"
                }

        val clipboardMatches =
            clipboardClass.declaredFields.any {
                it.type.name == "android.content.ClipboardManager"
            }

        val paletteMatches =
            paletteClass.declaredFields.count {
                it.type == Long::class.javaPrimitiveType
            } >= 30

        return helperMatches && clipboardMatches && paletteMatches
    }

    private fun matchesLegacyStructure(classLoader: ClassLoader): Boolean = runCatching {
        val service = Class.forName("com.mi.ime.MiInputMethodService", false, classLoader)
        val helper = service.getDeclaredField("hyperMaterialHelper").type
        helper.declaredFields.count { it.type == View::class.java } == 2 &&
            helper.declaredFields.any { it.type == service } &&
            helper.declaredMethods.any { it.returnType == Boolean::class.javaPrimitiveType &&
                it.parameterTypes.contentEquals(arrayOf(View::class.java)) }
    }.getOrDefault(false)

    private fun hasStringParserMethods(
        className: String,
        classLoader: ClassLoader
    ): Boolean {
        val clazz = findClass(className, classLoader) ?: return false
        return listOf("h", "e", "f").count { name ->
            clazz.declaredMethods.any { method ->
                method.name == name &&
                    method.parameterTypes.contentEquals(arrayOf(String::class.java))
            }
        } >= 2
    }

    private fun hasMethod(
        clazz: Class<*>?,
        name: String,
        returnType: Class<*>?,
        vararg parameterTypes: Class<*>
    ): Boolean {
        if (clazz == null) return false

        return clazz.declaredMethods.any { method ->
            method.name == name &&
                (returnType == null || method.returnType == returnType) &&
                method.parameterTypes.contentEquals(parameterTypes)
        }
    }

    private fun findClass(
        className: String,
        classLoader: ClassLoader
    ): Class<*>? {
        return try {
            Class.forName(className, false, classLoader)
        } catch (_: Throwable) {
            null
        }
    }
}
