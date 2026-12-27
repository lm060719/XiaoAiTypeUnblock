package io.mo.xatype.config

import android.content.Context
import android.graphics.BitmapFactory
import io.mo.xatype.keyboard.KeycapImages
import io.mo.xatype.keyboard.KeycapStyles
import io.mo.xatype.provider.LogContentProvider
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import io.mo.xatype.config.ImeRuntimeCache.Companion.write

internal data class ImeThemes(
    val light: Map<String, Any>,
    val dark: Map<String, Any>,
    val manualDark: Boolean? = null,
    val appModes: Map<String, Boolean> = emptyMap()
) {
    fun selected(systemDark: Boolean, packageName: String?) =
        get(appModes[packageName] ?: manualDark ?: systemDark)

    // An explicit override can change the native palette even with the same skin.
    fun paletteState(systemDark: Boolean, packageName: String?) =
        appModes[packageName] to selected(systemDark, packageName)

    operator fun get(night: Boolean) = if (night) dark else light

    fun assets(): Set<String> = buildSet {
        for (profile in setOf(light, dark)) {
            if (profile[ConfigManager.KEY_STYLE_ENABLED] != true) continue
            val styles = KeycapStyles.parse(profile.getValue(ConfigManager.KEY_KEYCAP_STYLES) as String)
            styles.imageIds().forEach { add("$it.png") }
            if (profile[ConfigManager.KEY_BG_TYPE] == 2)
                add("bg-${profile.getValue(ConfigManager.KEY_BG_IMAGE_VERSION)}.png")
        }
    }

    companion object {
        // Never serialize the full provider response (personal phrases, shortcuts, etc.).
        private val keys = ConfigSchema.profileDefaults.keys + setOf(ConfigManager.KEY_STYLE_ENABLED,
            ConfigManager.KEY_SCRIM_ENABLED, AppearanceProfiles.ACTIVE_DARK)

        fun profile(values: Map<String, Any?>): Map<String, Any> = keys.associateWith { key ->
            val value = requireNotNull(values[key])
            if (key == ConfigManager.KEY_BG_IMAGE_VERSION) (value as Number).toLong()
            else if (key == AppearanceProfiles.ACTIVE_DARK) value as Boolean
            else requireNotNull(ConfigSchema[key]?.normalize(value))
        }

        fun decode(json: String): ImeThemes {
            val root = JSONObject(json)
            fun read(name: String) = profile(keys.associateWith { root.getJSONObject(name).get(it) })
            return ImeThemes(read("light"), read("dark"), root.opt("manualDark") as? Boolean,
                AppearanceProfiles.appModes(root.optJSONObject("apps")?.toString()))
        }
    }

    fun encode(): String = JSONObject().put("light", JSONObject(light)).put("dark", JSONObject(dark))
        .put("manualDark", manualDark).put("apps", JSONObject(appModes)).toString()
}

/** Immutable images are committed before the manifest. A failed copy leaves the old theme usable. */
internal class ImeThemeCache(private val directory: File) {
    private val manifest = File(directory, "themes.json")

    fun restore(): ImeThemes? = runCatching {
        if (!manifest.isFile || manifest.length() > 2 * 1024 * 1024) return null
        ImeThemes.decode(manifest.readText()).also { themes ->
            check(themes.assets().all { File(directory, it).length() > 0 })
        }
    }.getOrNull()

    fun save(themes: ImeThemes, load: (String) -> ByteArray, validate: (ByteArray) -> Unit,
             current: () -> Boolean = { true }) {
        check(directory.isDirectory || directory.mkdirs())
        val names = themes.assets()
        for (name in names) {
            if (!current()) return
            val dest = File(directory, name)
            val background = name.startsWith("bg-")
            if (dest.isFile && dest.length() in 1L..(9L * 1024 * 1024)) {
                val bytes = dest.readBytes()
                if ((background || matches(name, bytes)) && runCatching { validate(bytes) }.isSuccess) continue
            }
            val bytes = load(name)
            check(background || matches(name, bytes)) { "Keycap digest mismatch" }
            validate(bytes)
            write(dest, bytes)
        }
        val json = themes.encode()
        if (!current()) return
        if (!manifest.isFile || manifest.length() > 2 * 1024 * 1024 || manifest.readText() != json)
            write(manifest, json.toByteArray())
        directory.listFiles()?.forEach { file ->
            if (file.name !in names && file.name.endsWith(".png")) file.delete()
        }
    }

    private fun matches(name: String, bytes: ByteArray): Boolean {
        return ImeRuntimeCache.digest(bytes) == name.removeSuffix(".png")
    }

    companion object {
        private fun directory(context: Context) = ImeRuntimeCache.forIme(context).themeDirectory

        fun forIme(context: Context) = ImeThemeCache(directory(context))

        private fun source(context: Context, name: String): InputStream? {
            val uri = if (name.startsWith("bg-"))
                LogContentProvider.CONTENT_URI.buildUpon().appendPath(LogContentProvider.BG_IMAGE_FILENAME).build()
            else LogContentProvider.keycapUri(name.removeSuffix(".png"))
            return context.contentResolver.openInputStream(uri)
        }

        private fun open(context: Context, name: String): InputStream? =
            runCatching { File(directory(context), name).inputStream() }.getOrNull() ?: source(context, name)

        fun openKeycap(context: Context, id: String): InputStream? {
            require(KeycapStyles.isImageId(id))
            return open(context, "$id.png")
        }

        fun openBackground(context: Context, version: Long) = open(context, "bg-$version.png")

        fun sync(context: Context, themes: ImeThemes, current: () -> Boolean) {
            forIme(context).save(themes, { name ->
                checkNotNull(source(context, name)).use(KeycapImages::readAsset)
            }, { bytes ->
                val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
                check(options.outWidth > 0 && options.outHeight > 0)
            }, current)
        }
    }
}
