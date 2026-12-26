package io.mo.xatype.language

import android.content.Context
import android.os.Bundle
import androidx.core.content.edit
import android.os.ParcelFileDescriptor
import io.mo.xatype.config.ImeRuntimeCache
import io.mo.xatype.keyboard.KeyboardChoice
import io.mo.xatype.provider.ShapeContentProvider
import io.mo.xatype.shape.CompositionEngine
import io.mo.xatype.util.HookLifetime
import java.io.File

internal object LanguageStore {
    fun directory(context: Context) = File(context.noBackupFilesDir, "languages")
    fun installed(context: Context, pack: LanguagePack) = pack.file(directory(context)).length() == pack.size
    fun enabled(context: Context, pack: LanguagePack) = installed(context, pack) &&
        context.getSharedPreferences("languages", Context.MODE_PRIVATE).getBoolean(pack.tag, true)

    fun setEnabled(context: Context, pack: LanguagePack, state: Boolean) {
        context.getSharedPreferences("languages", Context.MODE_PRIVATE).edit { putBoolean(pack.tag, state) }
    }

    fun snapshot(context: Context, bundle: Bundle) {
        for (pack in LanguageCatalog.all) bundle.putBoolean(pack.tag, enabled(context, pack))
    }

    fun open(context: Context, tag: String): ParcelFileDescriptor {
        val pack = LanguageCatalog.all.single { it.tag == tag }
        check(enabled(context, pack))
        return ParcelFileDescriptor.open(pack.file(directory(context)), ParcelFileDescriptor.MODE_READ_ONLY)
    }
}

/** Host process. Settings never wait for Binder or the dictionary copy on the input thread. */
internal object LanguageRuntime {
    private val worker = HookLifetime.worker("xatype-languages")
    private val engines = java.util.concurrent.ConcurrentHashMap<KeyboardChoice, () -> CompositionEngine>()
    private val requested = mutableMapOf<String, Boolean>()
    fun available(): Map<KeyboardChoice, String> = if (engines.isEmpty()) emptyMap() else
        LanguageCatalog.all.filter { engines.containsKey(it.choice) }.associate { it.choice to it.label }

    @Synchronized
    fun pending(id: String?) = LanguageCatalog.all.any {
        it.choice.id == id && requested[it.tag] == true && !engines.containsKey(it.choice)
    }
    fun create(choice: KeyboardChoice) = engines[choice]?.invoke()

    @Synchronized
    fun sync(context: Context, settings: Bundle, cached: Boolean) {
        val app = context.applicationContext ?: context
        for (pack in LanguageCatalog.all) {
            val enabled = settings.getBoolean(pack.tag)
            if (cached && (!enabled || requested.containsKey(pack.tag))) continue
            val dir = ImeRuntimeCache.forIme(app).keyboards
            val file = pack.file(dir)
            if (!cached && requested.put(pack.tag, enabled) == enabled) continue
            // Only restore atomically published private files. Recheck the digest off the UI thread.
            if (enabled && file.length() == pack.size && !engines.containsKey(pack.choice)) {
                runCatching { engines[pack.choice] = pack.load(file) }
            }
            if (cached) continue
            if (!enabled) engines.remove(pack.choice)
            worker {
                if (!enabled) {
                    file.delete()
                    return@worker
                }
                runCatching {
                    if (!pack.verify(file)) {
                        val uri = ShapeContentProvider.CONTENT_URI.buildUpon().appendPath("language")
                            .appendPath(pack.tag).build()
                        checkNotNull(app.contentResolver.openInputStream(uri)).use { pack.install(dir, it) }
                    }
                    val factory = pack.load(file)
                    synchronized(this) {
                        if (!HookLifetime.retired && requested[pack.tag] == true) engines[pack.choice] = factory
                    }
                }.onFailure {
                    synchronized(this) {
                        engines.remove(pack.choice)
                        requested.remove(pack.tag)
                    }
                    android.util.Log.w("XiaoAiTypeUnblock", "Language unavailable: ${pack.tag}", it)
                }
            }
        }
    }
}
