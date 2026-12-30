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
    fun prefs(context: Context) = context.getSharedPreferences("languages", Context.MODE_PRIVATE)
    fun current(context: Context, pack: LanguagePack) = LanguageUpdate.resolve(pack,
        prefs(context).getString(pack.tag + ".release", null))

    fun installed(context: Context, pack: LanguagePack) = pack.file(directory(context)).length() == pack.size
    fun enabled(context: Context, pack: LanguagePack) = installed(context, pack) &&
        context.getSharedPreferences("languages", Context.MODE_PRIVATE).getBoolean(pack.tag, true)

    fun setEnabled(context: Context, pack: LanguagePack, state: Boolean) {
        context.getSharedPreferences("languages", Context.MODE_PRIVATE).edit { putBoolean(pack.tag, state) }
    }

    fun snapshot(context: Context, bundle: Bundle) {
        val prefs = prefs(context)
        for (base in LanguageCatalog.all) {
            val pack = current(context, base)
            bundle.putBoolean(pack.tag, enabled(context, pack))
            bundle.putString(pack.tag + ".release", LanguageUpdate.record(pack))
        }
        bundle.putString("ja.layout", prefs.getString("ja.layout", "romaji"))
        bundle.putString("ja.words", prefs.getString("ja.words", ""))
        bundle.putBoolean("ja.learn", prefs.getBoolean("ja.learn", false))
        bundle.putBoolean("ja.predict", prefs.getBoolean("ja.predict", true))
        bundle.putInt("ja.clear", prefs.getInt("ja.clear", 0))
    }

    fun open(context: Context, tag: String): ParcelFileDescriptor {
        val pack = current(context, LanguageCatalog.all.single { it.tag == tag })
        check(enabled(context, pack))
        return ParcelFileDescriptor.open(pack.file(directory(context)), ParcelFileDescriptor.MODE_READ_ONLY)
    }
}

/** Host process. Settings never wait for Binder or the dictionary copy on the input thread. */
internal object LanguageRuntime {
    private val worker = HookLifetime.worker("xatype-languages")
    private val learningWriter = HookLifetime.worker("xatype-ja-learning")
    private val engines = java.util.concurrent.ConcurrentHashMap<KeyboardChoice, () -> CompositionEngine>()
    private val requested = mutableMapOf<String, String>()
    @Volatile var options = Bundle()
        private set
    @Volatile private var personal = emptyMap<String, List<String>>()
    @Volatile private var learned: JapaneseWords? = null
    private var epoch = -1

    fun japanese(allowLearning: Boolean): JapaneseEngine? {
        val engine = create(KeyboardChoice.JAPANESE) as? JapaneseEngine ?: return null
        engine.personal = personal
        engine.predictions = options.getBoolean("ja.predict", true)
        if (allowLearning && options.getBoolean("ja.learn")) engine.learning = learned
        return engine
    }
    fun available(): Map<KeyboardChoice, String> = if (engines.isEmpty()) emptyMap() else
        LanguageCatalog.all.filter { engines.containsKey(it.choice) }.associate { it.choice to it.label }

    @Synchronized
    fun pending(id: String?) = LanguageCatalog.all.any {
        it.choice.id == id && !requested[it.tag].isNullOrEmpty() && !engines.containsKey(it.choice)
    }
    fun create(choice: KeyboardChoice) = engines[choice]?.invoke()

    private fun removeOldPacks(dir: File, tag: String, keep: File?) {
        val pattern = Regex("${Regex.escape(tag)}-[a-f0-9]{12}[.]xalang")
        dir.listFiles()?.filter { it != keep && it.name.matches(pattern) }?.forEach { it.delete() }
    }

    @Synchronized
    fun sync(context: Context, settings: Bundle, cached: Boolean) {
        val app = context.applicationContext ?: context
        if (!cached || requested.isEmpty()) {
            options = settings
            personal = runCatching { JapaneseWords.parse(settings.getString("ja.words").orEmpty()) }.getOrDefault(emptyMap())
            val generation = settings.getInt("ja.clear")
            if (generation != epoch) {
                epoch = generation
                val file = File(ImeRuntimeCache.forIme(app).keyboards, "ja-learning.json")
                val json = ImeRuntimeCache.readJson(file)
                val data = json?.takeIf { it.optInt("epoch") == generation }?.optJSONObject("counts")
                if (data == null && file.exists()) file.delete()
                val counts = linkedMapOf<String, Int>()
                data?.keys()?.forEach { counts[it] = data.optInt(it) }
                learned = JapaneseWords(counts) { snapshot ->
                    learningWriter {
                        runCatching {
                            synchronized(this) {
                                if (epoch == generation) ImeRuntimeCache.saveJson(file, org.json.JSONObject()
                                    .put("epoch", generation).put("counts", org.json.JSONObject(snapshot)))
                            }
                        }.onFailure { android.util.Log.w("XiaoAiTypeUnblock", "Could not save local Japanese preferences") }
                    }
                }
            }
        }
        for (base in LanguageCatalog.all) {
            val pack = LanguageUpdate.resolve(base, settings.getString(base.tag + ".release"))
            val enabled = settings.getBoolean(pack.tag)
            if (cached && (!enabled || requested.containsKey(pack.tag))) continue
            val dir = ImeRuntimeCache.forIme(app).keyboards
            val file = pack.file(dir)
            val token = if (enabled) pack.digest else ""
            if (!cached && requested.put(pack.tag, token) == token) continue
            // Only restore atomically published private files. Recheck the digest off the UI thread.
            if (enabled && file.length() == pack.size && !engines.containsKey(pack.choice)) {
                runCatching { engines[pack.choice] = pack.load(file) }
            }
            if (cached) continue
            if (!enabled) engines.remove(pack.choice)
            worker {
                if (!enabled) {
                    removeOldPacks(dir, pack.tag, null)
                    return@worker
                }
                runCatching {
                    if (!pack.verify(file)) {
                        val uri = ShapeContentProvider.CONTENT_URI.buildUpon().appendPath("language")
                            .appendPath(pack.tag).build()
                        checkNotNull(app.contentResolver.openInputStream(uri)).use { pack.install(dir, it) }
                    }
                    val factory = pack.load(file)
                    removeOldPacks(dir, pack.tag, file)
                    synchronized(this) {
                        if (!HookLifetime.retired && requested[pack.tag] == token) engines[pack.choice] = factory
                    }
                }.onFailure {
                    synchronized(this) {
                        if (requested[pack.tag] == token) {
                            engines.remove(pack.choice)
                            requested.remove(pack.tag)
                        }
                    }
                    android.util.Log.w("XiaoAiTypeUnblock", "Language unavailable: ${pack.tag}", it)
                }
            }
        }
    }
}
