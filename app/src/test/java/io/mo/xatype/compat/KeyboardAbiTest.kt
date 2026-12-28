package io.mo.xatype.compat

import org.junit.Assert.assertEquals
import org.junit.Test
import z8.p

class KeyboardAbiTest {
    @Test fun defaultPackageTypesCanBeRenamed() {
        for (type in listOf("rv1", "a", "renamed.Type", "du1[]")) assertEquals("*", keyboardTypeShape(type))
        for (type in listOf("void", "int", "int[]", "java.lang.String", "android.view.View"))
            assertEquals(type, keyboardTypeShape(type))
        for (variant in KeyboardAbiReference.variants) {
            val anchors = variant.getJSONObject("anchors")
            for (id in anchors.keys()) {
                val shape = anchors.getJSONObject(id).getString("shape")
                for (type in shape.substringAfter(':').split(':', ',').filter { it.isNotEmpty() })
                    assertEquals("$id contains a host-specific type", keyboardTypeShape(type), type)
            }
        }
    }

    @Test fun serviceGenerationUsesCapabilitiesBeforeObfuscatedClasses() {
        val short = setOf("getServiceScope\$app", "getCandidateManager\$app", "getDecodingInfo\$app")
        val floating = setOf("getFloatingShowCoordinator", "getFloatingShowHandler", "getCursorMonitoringFlags")
        val memory = setOf("getKeyboardFormMemory\$app_iflytekFullRelease", "getGameSceneDetector", "getSmallWindowDetector")
        assertEquals(TargetGeneration.V21788, TargetCompatibility.serviceGeneration(short + floating))
        assertEquals(TargetGeneration.V21571, TargetCompatibility.serviceGeneration(floating + memory))
        assertEquals(TargetGeneration.V21448, TargetCompatibility.serviceGeneration(memory))
        assertEquals(null, TargetCompatibility.serviceGeneration(short.take(2).toSet()))
    }

    @Test fun featureGroupsHaveCompleteRulesAndStatusLabels() {
        for (key in KeyboardAbi.featureGroups + HostSymbols.LEGACY_APPEARANCE + PhraseSymbols.SWIPE_LISTENERS)
            check(AdaptationStatus.featureNames(listOf(key)).single() != key)
        for (variant in KeyboardAbiReference.variants) {
            val groups = variant.getJSONObject("groups")
            for (group in groups.keys()) {
                val ids = KeyboardAbiReference.keys(group, variant)
                check(ids.size == ids.distinct().size)
                for (id in ids) {
                    check(variant.getJSONObject("rules").has(id) && variant.getJSONObject("reference").has(id))
                    if (!id.startsWith("c:")) check("c:" + id.substringAfter(':').substringBefore('#') in ids)
                }
            }
        }
    }

    private class OlderService {
        fun `getServiceScope$app_iflytekFullRelease`() = 1
    }

    private class CurrentService {
        fun `getServiceScope$app`() = 2
    }

    @Test fun `service methods support both host module suffixes`() {
        assertEquals("getServiceScope\$app", CurrentService::class.java.imeMethod("getServiceScope").name)
        assertEquals("getServiceScope\$app_iflytekFullRelease",
            OlderService::class.java.imeMethod("getServiceScope").name)
    }

    @Test fun `21788 groups include the declaring type of each operation`() {
        val reference = checkNotNull(javaClass.getResourceAsStream("/xatype/keyboard-abi-21788.json"))
            .bufferedReader().use { org.json.JSONObject(it.readText()) }
        val rules = reference.getJSONObject("rules")
        val signatures = reference.getJSONObject("reference")
        KeyboardAbi.groups.forEach { group ->
            val keys = KeyboardAbiReference.keys(group, reference)
            assertEquals(keys.size, keys.distinct().size)
            keys.forEach { key ->
                check(rules.has(key) && signatures.has(key)) { key }
                if (!key.startsWith("c:")) {
                    val owner = key.substringAfter(':').substringBefore('#')
                    check("c:$owner" in keys) { "$group missing owner for $key" }
                }
            }
        }
    }

    @Test fun `owner lookup distinguishes reference IDs sharing a renamed host class`() {
        val symbols = mapOf(
            "c:surface" to "Lz8/p;",
            "c:settings" to "Lz8/p;",
            "m:surface#render(C)Lz8/r;" to "Lz8/p;->h(C)Lz8/r;",
            "m:settings#render()Lz8/r;" to "Lz8/p;->c()Lz8/r;"
        )
        val constructor = KeyboardAbi::class.java.getDeclaredConstructor(ClassLoader::class.java, Map::class.java)
            .apply { isAccessible = true }
        val abi = constructor.newInstance(javaClass.classLoader, symbols)
        assertEquals(abi.type("surface"), abi.type("settings"))
        assertEquals(listOf(p::class.java.getMethod("h", Char::class.javaPrimitiveType)),
            abi.namedMethods("surface", "render"))
        assertEquals(listOf(p::class.java.getMethod("c")),
            abi.namedMethods("settings", "render"))
        assertEquals(p::class.java.getMethod("h", Char::class.javaPrimitiveType),
            abi.method("surface", "render", Char::class.javaPrimitiveType!!))
    }
}
