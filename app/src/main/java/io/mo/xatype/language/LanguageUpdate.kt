package io.mo.xatype.language

import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/** Dedicated release tag. Only versioned data files from this project are accepted. */
internal object LanguageUpdate {
    private const val REPO = "lm060719/XiaoAiTypeUnblock"
    private const val TAG = "language-packs"

    fun record(pack: LanguagePack) = "${pack.version}:${pack.size}:${pack.digest}"

    fun resolve(base: LanguagePack, record: String?): LanguagePack {
        val parts = record?.split(':') ?: return base
        if (parts.size != 3) return base
        val version = parts[0].toIntOrNull() ?: return base
        val size = parts[1].toLongOrNull() ?: return base
        if (version <= base.version || size !in 18_473_477L..128_000_000L ||
            !parts[2].matches(Regex("[a-f0-9]{64}"))) return base
        return base.copy(version = version, size = size, digest = parts[2])
    }

    fun check(pack: LanguagePack): LanguagePack {
        val http = connect("https://api.github.com/repos/$REPO/releases/tags/$TAG")
        try {
            if (http.responseCode == 404) return pack
            check(http.responseCode == 200) { "更新检查失败，HTTP ${http.responseCode}" }
            val json = http.inputStream.bufferedReader().use { reader ->
                val buffer = CharArray(512 * 1024)
                var count = 0
                while (count < buffer.size) {
                    val n = reader.read(buffer, count, buffer.size - count)
                    if (n < 0) break
                    count += n
                }
                JSONObject(String(buffer, 0, count))
            }
            return latest(pack, json)
        } finally { http.disconnect() }
    }

    fun latest(pack: LanguagePack, json: JSONObject): LanguagePack {
        val files = json.getJSONArray("assets")
        var latest = pack
        val name = Regex("${Regex.escape(pack.tag)}-v([1-9][0-9]*)[.]xalang")
        for (i in 0 until files.length()) {
            val asset = files.getJSONObject(i)
            val match = name.matchEntire(asset.getString("name")) ?: continue
            val hash = asset.optString("digest")
            if (!hash.startsWith("sha256:")) continue
            latest = resolve(latest, "${match.groupValues[1]}:${asset.getLong("size")}:${hash.substringAfter(':')}")
        }
        return latest
    }

    fun download(pack: LanguagePack, directory: File) {
        val http = connect("https://github.com/$REPO/releases/download/$TAG/${pack.tag}-v${pack.version}.xalang")
        try {
            check(http.responseCode == 200) { "下载失败，HTTP ${http.responseCode}" }
            http.inputStream.use { pack.install(directory, it) }
        } finally { http.disconnect() }
    }

    private fun connect(url: String) = (URL(url).openConnection() as HttpURLConnection).apply {
        connectTimeout = 15000
        readTimeout = 30000
        setRequestProperty("User-Agent", "XiaoAiTypeUnblock-Languages")
    }
}
