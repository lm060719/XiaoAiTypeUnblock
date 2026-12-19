package io.mo.xatype.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import io.mo.xatype.config.AppearanceSchemeFile
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.UUID

internal class ThemeStoreClient(context: Context) {
    companion object {
        const val HOST = "xatype.taiofsw.online"
        const val SITE = "https://$HOST"
        private const val MAX_PACKAGE = 3 * 1024 * 1024
        private val themeId = Regex("[a-fA-F0-9-]{36}")
        fun installId(uri: Uri?): String? {
            if (uri?.scheme != "xiaoai-theme" || uri.host != "install") return null
            if (uri.getQueryParameter("host") != HOST) return null
            return uri.getQueryParameter("id")?.takeIf(themeId::matches)
        }
    }

    private val app = context.applicationContext
    private val clientId = app.getSharedPreferences("theme_store", Context.MODE_PRIVATE).let {
        it.getString("client_id", null) ?: UUID.randomUUID().toString().also { id ->
            it.edit().putString("client_id", id).commit()
        }
    }

    data class Theme(
        val id: String, val title: String, val author: String, val description: String,
        val previews: List<String>, val downloads: Int, val likes: Int
    )
    data class Page(val themes: List<Theme>, val nextCursor: String?)

    fun list(query: String, cursor: String? = null): Page {
        val path = "/api/v1/themes?limit=20&q=${Uri.encode(query)}" +
            (cursor?.let { "&cursor=${Uri.encode(it)}" } ?: "")
        val data = json(path)
        val items = data.getJSONArray("items")
        return Page(List(items.length()) { parseTheme(items.getJSONObject(it)) },
            data.optString("nextCursor").takeUnless { data.isNull("nextCursor") || it.isBlank() })
    }

    fun detail(id: String): Theme {
        require(themeId.matches(id)) { "主题链接无效" }
        return parseTheme(json("/api/v1/themes/$id"))
    }

    private fun parseTheme(data: JSONObject): Theme {
        val author = data.getJSONObject("author")
        val previews = data.optJSONArray("previewUrls")
        return Theme(data.getString("id"), data.getString("title"),
            author.optString("nickname").ifBlank { author.optString("username") },
            data.optString("description"),
            List(previews?.length() ?: 0) { previews!!.getString(it) },
            data.optInt("downloadCount"), data.optInt("likeCount"))
    }

    fun preview(path: String): Bitmap? {
        require(path.startsWith("/api/v1/previews/"))
        val bytes = request(path, 512 * 1024)
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
    }

    fun download(id: String): AppearanceSchemeFile.Document {
        require(themeId.matches(id)) { "主题链接无效" }
        val ticket = json("/api/v1/themes/$id/download-ticket", "POST")
        val size = ticket.getInt("sizeBytes")
        require(size in 1..MAX_PACKAGE) { "主题包大小无效" }
        val url = ticket.getString("downloadUrl")
        require(Regex("/api/v1/downloads/[a-f0-9]{48}").matches(url)) { "下载地址无效" }
        val bytes = request(url, size)
        require(bytes.size == size) { "主题包下载不完整" }
        val hash = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        require(hash.equals(ticket.getString("sha256"), ignoreCase = true)) { "主题包校验失败" }
        return AppearanceSchemeFile.read(app, bytes.inputStream())
    }

    private fun json(path: String, method: String = "GET"): JSONObject {
        val response = JSONObject(String(request(path, 1024 * 1024, method), Charsets.UTF_8))
        check(response.optBoolean("ok")) { response.optJSONObject("error")?.optString("message") ?: "请求失败" }
        return response.getJSONObject("data")
    }

    private fun request(path: String, maxBytes: Int, method: String = "GET"): ByteArray {
        require(path.startsWith("/api/v1/"))
        val connection = URL(SITE + path).openConnection() as HttpURLConnection
        try {
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 15000
            connection.readTimeout = 30000
            connection.requestMethod = method
            connection.setRequestProperty("X-Client-Id", clientId)
            val status = connection.responseCode
            if (status !in 200..299) {
                val message = runCatching {
                    connection.errorStream?.bufferedReader()?.use { JSONObject(it.readText()) }
                        ?.optJSONObject("error")?.optString("message")
                }.getOrNull()
                error(message ?: "请求失败 ($status)")
            }
            return connection.inputStream.use { input ->
                val output = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    require(output.size() + count <= maxBytes) { "响应数据过大" }
                    output.write(buffer, 0, count)
                }
                output.toByteArray()
            }
        } finally {
            connection.disconnect()
        }
    }
}
