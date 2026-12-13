package io.mo.xatype.config

import android.content.Context
import android.os.Bundle
import io.mo.xatype.provider.ShapeContentProvider
import io.mo.xatype.shape.ShapeDictionary
import io.mo.xatype.shape.ShapeDictionaryCodec
import io.mo.xatype.shape.ShapeStore
import io.mo.xatype.shape.readBytesLimited
import io.mo.xatype.util.HookLifetime
import org.json.JSONObject
import java.io.File

/** The picker is small and independent of potentially expensive shape table imports. */
internal class ImeKeyboardCache(private val directory: File) {
    private val picker = File(directory, "picker.json")
    private val table = File(directory, "shape.json")

    fun readPicker(): Pair<Bundle, Bundle>? = ImeRuntimeCache.readJson(picker)?.let {
        runCatching {
            val shape = unpack(it.getJSONObject(SHAPE))
            val grouped = unpack(it.getJSONObject(GROUPED))
            require(shape.containsKey(ShapeStore.SHOW_IN_PICKER) && grouped.containsKey(ShapeStore.SHOW_IN_PICKER))
            shape to grouped
        }.getOrNull()
    }

    fun savePicker(shape: Bundle, grouped: Bundle) {
        ImeRuntimeCache.saveJson(picker, JSONObject().put(SHAPE, pack(shape)).put(GROUPED, pack(grouped)))
    }

    fun readShape(): Pair<Bundle, ShapeDictionary>? {
        val meta = ImeRuntimeCache.readJson(table) ?: return null
        val data = dictionary(meta) ?: return null
        return unpack(meta.getJSONObject(SHAPE)) to ShapeDictionaryCodec.decode(data)
    }

    private fun dictionary(meta: JSONObject): ByteArray? {
        val hash = meta.optString("sha256")
        if (!hash.matches(Regex("[a-f0-9]{64}"))) return null
        val file = File(directory, "$hash.xts")
        if (!file.isFile || file.length() !in 1L..ShapeDictionary.MAX_FILE_BYTES.toLong()) return null
        return file.readBytes().takeIf { ImeRuntimeCache.digest(it) == hash }
    }

    private fun refreshShape(app: Context, revision: Long) {
        val old = ImeRuntimeCache.readJson(table)
        if (old?.optJSONObject(SHAPE)?.optLong(ShapeStore.REVISION, -1) == revision && dictionary(old) != null) return
        val resolver = app.contentResolver
        val uri = ShapeContentProvider.CONTENT_URI
        val settings = checkNotNull(resolver.call(uri, "prepare", null, null))
        if (!settings.getBoolean(ShapeStore.SHOW_IN_PICKER)) return
        val bytes = checkNotNull(resolver.openInputStream(ShapeContentProvider.DICTIONARY_URI))
            .use { it.readBytesLimited(ShapeDictionary.MAX_FILE_BYTES) }
        val dictionary = ShapeDictionaryCodec.decode(bytes)
        check(dictionary.entries.size == settings.getInt(ShapeStore.COUNT) &&
            dictionary.name == settings.getString(ShapeStore.NAME))
        val latest = checkNotNull(resolver.call(uri, "snapshot", null, null))
        check(latest.getLong(ShapeStore.REVISION) == settings.getLong(ShapeStore.REVISION))
        if (HookLifetime.retired) return
        val hash = ImeRuntimeCache.digest(bytes)
        val dest = File(directory, "$hash.xts")
        ImeRuntimeCache.write(dest, bytes)
        ImeRuntimeCache.saveJson(table, JSONObject().put(SHAPE, pack(settings)).put("sha256", hash))
        directory.listFiles()?.filter { it != dest && it.name.endsWith(".xts") }?.forEach { it.delete() }
    }

    companion object {
        const val SHAPE = "xatype.shape"
        const val GROUPED = "xatype.grouped"
        private val worker = HookLifetime.worker("xatype-shape-cache")
        @Volatile private var scheduled: Long? = null

        fun forIme(context: Context) = ImeKeyboardCache(ImeRuntimeCache.forIme(context).keyboards)

        @Synchronized
        fun scheduleShape(context: Context, shape: Bundle) {
            if (!shape.getBoolean(ShapeStore.SHOW_IN_PICKER)) return
            val revision = shape.getLong(ShapeStore.REVISION)
            if (scheduled == revision) return
            scheduled = revision
            val app = context.applicationContext ?: context
            worker {
                runCatching { forIme(app).refreshShape(app, revision) }.onFailure {
                    if (scheduled == revision) scheduled = null
                    android.util.Log.w("XiaoAiTypeUnblock", "Retaining previous shape dictionary", it)
                }
            }
        }

        @Suppress("DEPRECATION")
        private fun pack(bundle: Bundle) = JSONObject().apply {
            for (key in bundle.keySet()) {
                if (key == ShapeStore.STATUS || key == ShapeStore.STATUS_TIME) continue
                val value = bundle.get(key)
                if (value is Boolean || value is String || value is Int || value is Long) put(key, value)
            }
        }

        private fun unpack(json: JSONObject) = Bundle().apply {
            for (key in json.keys()) {
                when (val value = json.get(key)) {
                    is Boolean -> putBoolean(key, value)
                    is String -> putString(key, value)
                    is Number -> if (key == ShapeStore.REVISION) putLong(key, value.toLong())
                        else putInt(key, value.toInt())
                }
            }
        }
    }
}
