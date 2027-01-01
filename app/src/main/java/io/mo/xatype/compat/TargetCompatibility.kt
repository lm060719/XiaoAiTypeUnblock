package io.mo.xatype.compat

import android.content.Context
import android.view.View
import android.widget.FrameLayout
import io.mo.xatype.util.XposedUtils
import java.util.WeakHashMap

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

    /** Legacy JSON parser method names, tried in this order when no fingerprint is available. */
    internal val SAFETY_PARSER_METHODS = listOf("h", "e", "f")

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

    /**
     * Class carrying the ASR error payload, for the generations whose callback takes it instead
     * of a Bundle; null means that generation hands over a Bundle.
     */
    fun asrErrorClassName(classLoader: ClassLoader): String? =
        when (detect(classLoader)) {
            TargetGeneration.V21788 -> "lp"
            TargetGeneration.V21571 -> "oc.c"
            else -> null
        }

    /** Callback method name; the two generations above pass the error object, the rest a Bundle. */
    fun asrCallbackMethodName(classLoader: ClassLoader): String =
        when (detect(classLoader)) {
            TargetGeneration.V21788, TargetGeneration.V21571 -> "c"
            else -> "e"
        }

    @Synchronized
    fun detect(classLoader: ClassLoader): TargetGeneration {
        detectedGenerations[classLoader]?.let { return it }

        val methods = runCatching {
            Class.forName("com.mi.ime.MiInputMethodService", false, classLoader).declaredMethods
                .filter { it.parameterCount == 0 }.map { it.name }.toSet()
        }.getOrDefault(emptySet())
        val generation = serviceGeneration(methods) ?: when {
            matchesModernStructure(classLoader, "hb.n0") -> TargetGeneration.V21571
            matchesModernStructure(classLoader, "fb.h0") -> TargetGeneration.V21448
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

    fun voiceModerationMethodName(classLoader: ClassLoader): String = when (detect(classLoader)) {
        TargetGeneration.V21448, TargetGeneration.V21571, TargetGeneration.V21788 -> "e"
        TargetGeneration.V21053, TargetGeneration.V209 -> "g"
        TargetGeneration.LEGACY -> "f"
        // Unknown build: keep the entry point the 1053-era profile uses when it is there.
        TargetGeneration.UNKNOWN -> {
            val helper = XposedUtils.findClass(voiceModerationClassName(classLoader), classLoader)
            val matches = hasMethod(
                helper, "g", Void.TYPE,
                Context::class.java, String::class.java, String::class.java
            )
            if (matches) "g" else "f"
        }
    }

    // These service getter names survive R8 renaming of the classes they return.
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

    /** Version-discriminating method set of the service helper; no palette / renderer shape. */
    private fun matchesModernStructure(classLoader: ClassLoader, helperName: String): Boolean {
        val service = XposedUtils.findClass("com.mi.ime.MiInputMethodService", classLoader) ?: return false
        val helper = XposedUtils.findClass(helperName, classLoader) ?: return false
        if (runCatching { service.getDeclaredField("hyperMaterialHelper").type }.getOrNull() != helper) return false
        return hasMethod(helper, "a", java.lang.Boolean.TYPE, View::class.java) &&
            hasMethod(helper, "f", java.lang.Boolean.TYPE,
                java.lang.Boolean.TYPE, FrameLayout::class.java, Integer.TYPE) &&
            helper.declaredFields.any { it.type == service } &&
            helper.declaredFields.any { it.type == View::class.java }
    }

    private fun matchesV21053Structure(classLoader: ClassLoader): Boolean {
        val service = XposedUtils.findClass("com.mi.ime.MiInputMethodService", classLoader) ?: return false
        val helper = XposedUtils.findClass("ab.i0", classLoader) ?: return false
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
            helper.declaredFields.any { it.name == "i" && it.type == View::class.java }
    }

    private fun matchesV209Structure(classLoader: ClassLoader): Boolean {
        val serviceClass = XposedUtils.findClass("com.mi.ime.MiInputMethodService", classLoader) ?: return false
        val helperField = runCatching {
            serviceClass.getDeclaredField("hyperMaterialHelper")
        }.getOrNull() ?: return false
        if (helperField.type.name != "bb.b0") return false

        val helperClass = XposedUtils.findClass("bb.b0", classLoader) ?: return false

        return hasMethod(helperClass, "b", java.lang.Boolean.TYPE, View::class.java) &&
            hasMethod(helperClass, "g", java.lang.Boolean.TYPE) &&
            helperClass.declaredFields.any {
                it.name == "a" && it.type.name == "com.mi.ime.MiInputMethodService"
            }
    }

    private fun matchesLegacyStructure(classLoader: ClassLoader): Boolean {
        val service = XposedUtils.findClass("com.mi.ime.MiInputMethodService", classLoader) ?: return false
        val helper = runCatching { service.getDeclaredField("hyperMaterialHelper").type }.getOrNull()
            ?: return false
        return helper.declaredFields.count { it.type == View::class.java } == 2 &&
            helper.declaredFields.any { it.type == service } &&
            helper.declaredMethods.any {
                it.returnType == Boolean::class.javaPrimitiveType &&
                    it.parameterTypes.contentEquals(arrayOf(View::class.java))
            }
    }

    private fun hasStringParserMethods(
        className: String,
        classLoader: ClassLoader
    ): Boolean {
        val clazz = XposedUtils.findClass(className, classLoader) ?: return false
        return SAFETY_PARSER_METHODS.count { name ->
            clazz.declaredMethods.any { method ->
                method.name == name &&
                    method.parameterTypes.contentEquals(arrayOf(String::class.java))
            }
        } >= 2
    }

    private fun hasMethod(
        clazz: Class<*>?,
        name: String,
        returnType: Class<*>,
        vararg parameterTypes: Class<*>
    ): Boolean {
        if (clazz == null) return false

        return clazz.declaredMethods.any { method ->
            method.name == name &&
                method.returnType == returnType &&
                method.parameterTypes.contentEquals(parameterTypes)
        }
    }
}
