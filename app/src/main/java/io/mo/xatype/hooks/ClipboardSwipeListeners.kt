package io.mo.xatype.hooks

import io.mo.xatype.compat.PhraseSymbols
import io.mo.xatype.compat.LoadedApkSource
import io.mo.xatype.util.XposedUtils
import java.util.WeakHashMap

/**
 * Swipe listeners that com.miui.phrase creates inside its clipboard and phrase
 * view holders. They are anonymous classes that javac numbers by position
 * (`ViewHolder$1` in 5.6.9 to 5.7.4), so they are found by the callbacks they
 * declare rather than by that number.
 */
internal object ClipboardSwipeListeners {
    private val HOLDERS = listOf(
        "com.miui.inputmethod.InputMethodClipboardAdapter\$ViewHolder",
        "com.miui.inputmethod.InputMethodPhraseAdapter\$ViewHolder"
    )

    val CALLBACKS = setOf("onOpened", "onSlide", "viewSlideRelease")

    // Styling asks again on every popup; probe each phrase class loader once.
    private val found = WeakHashMap<ClassLoader, List<Class<*>>>()

    fun find(classLoader: ClassLoader): List<Class<*>> = synchronized(found) {
        found[classLoader]?.let { return@synchronized it }
        // Phrase can be loaded by multiple plugin loaders. Resolve the scanned
        // owners again in this loader and never cache an early, incomplete scan.
        val scanned = PhraseSymbols.methods(PhraseSymbols.SWIPE_LISTENERS).map { it.declaringClass.name }
        val names = scanned.ifEmpty { LoadedApkSource.nestedClasses(classLoader, HOLDERS) }
        HOLDERS.mapNotNull { holder ->
            names.filter { it.startsWith("$holder\$") }.mapNotNull { XposedUtils.findClass(it, classLoader) }
                .singleOrNull { type -> type.declaredMethods.map { it.name }.containsAll(CALLBACKS) }
        }.also { if (it.size == HOLDERS.size) found[classLoader] = it }
    }
}
