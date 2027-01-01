package io.mo.xatype.compat

import android.content.Context
import android.os.Bundle
import java.lang.reflect.Modifier
import org.luckypray.dexkit.DexKitBridge
import org.luckypray.dexkit.query.matchers.FieldMatcher
import org.luckypray.dexkit.wrap.DexClass
import org.luckypray.dexkit.wrap.DexMethod

/**
 * Fingerprints for the six retained purify hooks: AI safety parsers, voice
 * moderation notice, ASR error mapping/callback, the HyperOS version gate and
 * the cloud blacklist attach. Each one must match exactly one member;
 * ambiguity is treated as a miss rather than a guess.
 *
 * Everything the removed keyboard / appearance features used to scan for was
 * dropped with them, so a scan now covers six keys instead of seventy-four.
 */
internal object HostFingerprints {

    fun resolve(bridge: DexKitBridge, loader: ClassLoader): FingerprintResult {
        val collector = FingerprintCollector()
        val v21788 = TargetCompatibility.detect(loader) == TargetGeneration.V21788
        collector.put(HostSymbols.AI_SAFETY_PARSERS) { listOf(aiSafetyParsers(bridge, loader)) }
        collector.put(HostSymbols.VOICE_MODERATION) { listOf(listOf(voiceModeration(bridge, v21788))) }
        collector.put(HostSymbols.ASR_ERROR_MAPPER) { listOf(listOf(asrErrorMapper(bridge, loader))) }
        collector.put(HostSymbols.ASR_ERROR_CALLBACK) { listOf(listOf(asrErrorCallback(bridge))) }
        collector.put(HostSymbols.OS_VERSION_GATE) { listOf(listOf(osVersionGate(bridge, loader))) }
        collector.put(HostSymbols.CLOUD_BLACKLIST) { listOf(listOf(cloudBlacklistAttach(bridge))) }
        return collector.result()
    }

    /** JSON parsers of AI smart replies; their input carries `safety_blocked`. */
    private fun aiSafetyParsers(bridge: DexKitBridge, loader: ClassLoader): List<String> {
        val parsers = bridge.findClass {
            matcher { usingEqStrings("safety_blocked", "peer_summary") }
        }.map { it.getInstance(loader) }
            .map { type ->
                type.declaredMethods.filter {
                    it.parameterTypes.contentEquals(arrayOf(String::class.java)) &&
                        isHostType(it.returnType)
                }
            }
            .filter { it.size >= 2 }
        return single(parsers, "safety parser class").map { DexMethod(it).toString() }
    }

    /** The 21788 voice state observer skips its notice when the resource lookup returns null. */
    private fun voiceModeration(bridge: DexKitBridge, v21788: Boolean): String = if (v21788) single(
        bridge.findMethod {
            matcher {
                modifiers(Modifier.STATIC)
                paramTypes("java.lang.String")
                returnType("java.lang.Integer")
                usingEqStrings("CONTENT_MODERATION", "ASR_TIMEOUT", "AUDIO_PERMISSION")
                addUsingField(FieldMatcher().name("voice_content_moderation_error_toast"))
            }
        }, "voice error notice resource"
    ).descriptor else single(
        bridge.findMethod {
            matcher {
                paramTypes(Context::class.java, String::class.java, String::class.java)
                returnType("void")
                usingEqStrings("CONTENT_MODERATION", "MiclawErrorHelper")
            }
        }, "Miclaw error helper"
    ).descriptor

    /** Maps a speech-service error code to its enum; 30002 is content moderation. */
    private fun asrErrorMapper(bridge: DexKitBridge, loader: ClassLoader): String = single(
        bridge.findMethod {
            matcher { usingEqStrings("ERR_", "CONTENT_MODERATION") }
        }.filter {
            val old = it.paramTypeNames == listOf("int", "java.lang.String") && Modifier.isStatic(it.modifiers)
            val current = it.paramTypeNames == listOf("int") && "recording error: rawCode=" in it.usingStrings
            (old || current) && it.getMethodInstance(loader).returnType != Void.TYPE
        }, "ASR error mapper"
    ).descriptor

    private fun asrErrorCallback(bridge: DexKitBridge): String = single(
        bridge.findMethod {
            matcher {
                paramCount(1)
                returnType("void")
                usingStrings("[Callback] onError")
            }
        }.filter {
            val parameter = it.paramTypeNames.single()
            parameter == Bundle::class.java.name || bridge.getClassData(parameter)?.methods.orEmpty().any { method ->
                method.name == "toString" && "AsrError(code=" in method.usingStrings
            }
        }, "ASR onError callback"
    ).descriptor

    /** Holder of `ro.mi.os.version.code < 4`, which blocks the keyboard. */
    private fun osVersionGate(bridge: DexKitBridge, loader: ClassLoader): String {
        val holders = bridge.findMethod {
            matcher {
                name = "<clinit>"
                usingEqStrings("android.os.SystemProperties", "ro.mi.os.version.code")
                usingNumbers(4)
            }
        }.map { it.getClassInstance(loader) }.filter { type ->
            val field = type.declaredFields.singleOrNull()
            field != null && Modifier.isStatic(field.modifiers) &&
                field.type == java.lang.Boolean.TYPE
        }
        return DexClass(single(holders, "OS version gate")).toString()
    }

    /** The engine's XFInputCoreDelegate implementation; only the interface keeps its name. */
    private fun cloudBlacklistAttach(bridge: DexKitBridge): String = single(
        bridge.findMethod {
            matcher {
                name = "onPyCloudAttachUpdate"
                paramTypes("int", "java.lang.String", "java.lang.String", "java.lang.String", "java.lang.String")
                returnType("void")
            }
        }.filter { !Modifier.isAbstract(it.modifiers) }, "cloud attach update"
    ).descriptor

    private fun isHostType(type: Class<*>): Boolean =
        !type.isPrimitive && !type.isArray &&
            !type.name.startsWith("java.") && !type.name.startsWith("kotlin.")
}
