package io.mo.xatype.compat

import dalvik.system.DexFile
import java.io.File

/** Locate the defining DEX container before a dynamically loaded package has a Context. */
internal object LoadedApkSource {
    @Suppress("DEPRECATION")
    fun find(loader: ClassLoader, className: String): String? = runCatching {
        val pathList = field(loader, "pathList") ?: return null
        val elements = field(pathList, "dexElements") as? Array<*> ?: return null
        elements.asSequence().filterNotNull().mapNotNull { element ->
            field(element, "dexFile") as? DexFile
        }.firstOrNull { dex ->
            File(dex.name).isFile && dex.entries().asSequence().any { it == className }
        }?.name
    }.getOrNull()

    @Suppress("DEPRECATION")
    fun nestedClasses(loader: ClassLoader, holders: List<String>): List<String> = runCatching {
        val pathList = field(loader, "pathList") ?: return emptyList()
        val elements = field(pathList, "dexElements") as? Array<*> ?: return emptyList()
        elements.filterNotNull().mapNotNull { field(it, "dexFile") as? DexFile }
            .flatMap { dex ->
                dex.entries().asSequence().filter { name -> holders.any { name.startsWith("$it\$") } }.toList()
            }.distinct()
    }.getOrDefault(emptyList())

    private fun field(instance: Any, name: String): Any? {
        var owner: Class<*>? = instance.javaClass
        while (owner != null) {
            try {
                return owner.getDeclaredField(name).apply { isAccessible = true }.get(instance)
            } catch (_: NoSuchFieldException) {
                owner = owner.superclass
            }
        }
        return null
    }
}
