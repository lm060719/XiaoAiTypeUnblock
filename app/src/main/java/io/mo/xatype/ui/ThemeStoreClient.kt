package io.mo.xatype.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import io.mo.xatype.config.AppearanceSchemeFile
import org.json.JSONObject
import java.io.File
import android.util.AtomicFile
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.UUID

internal class ThemeStoreClient(context: Context) {
    companion object {
        const val HOST = "xatype.taiofsw.online"
        const val SITE = "https://$HOST"
        private const val DATA_TTL = 120_000L
        private const val IMAGE_TTL = 30 * 60_000L
        private val pages = StoreCache<ListKey, Page>(32, DATA_TTL)
        private val details = StoreCache<String, Theme>(24, DATA_TTL)
        private val discussions = StoreCache<String, JSONObject>(12, 60_000L)
        private val images = StoreCache<String, ByteArray>(6 * 1024 * 1024, IMAGE_TTL, { it.size })
        private val bitmaps = StoreCache<Pair<String, Boolean>, Bitmap>(
            12 * 1024 * 1024, IMAGE_TTL, { it.allocationByteCount }
        )

        private fun invalidateData() {
            pages.clear()
            details.clear()
            discussions.clear()
        }

        private val refreshLock = Any()
        private val sessionLock = Any()
        const val MAX_PACKAGE = 3 * 1024 * 1024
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

    data class Related(val id: String, val title: String, val nickname: String, val version: Int) {
        constructor(data: JSONObject) : this(data.getString("id"), data.getString("title"),
            data.optString("nickname"), data.optInt("version"))
    }

    data class Theme(
        val id: String, val title: String, val author: String, val description: String,
        val previews: List<String>, val downloads: Int, val likes: Int, val liked: Boolean, val comments: Int,
        val tags: String, val status: String, val reason: String,
        val version: Int, val sha256: String, val isFork: Boolean, val source: Related?, val forks: List<Related>
    )
    data class Page(val themes: List<Theme>, val nextCursor: String?)

    private data class ListKey(val query: String, val cursor: String?, val sort: String)

    fun cachedList(query: String, cursor: String?, sort: String) = pages.peek(ListKey(query, cursor, sort))

    fun refreshList(query: String, sort: String) {
        pages.removeMatching { it.query == query && it.sort == sort }
    }

    fun list(query: String, cursor: String?, sort: String): Page =
        pages.get(ListKey(query, cursor, sort)) { fetchList(query, cursor, sort) }

    private fun fetchList(query: String, cursor: String?, sort: String): Page {
        val order = if (sort == "featured") "hot" else sort
        val path = "/api/v1/themes?limit=12&sort=$order&featured=${if (sort == "featured") 1 else 0}&mine=${if (sort == "mine") 1 else 0}&q=${Uri.encode(query)}" +
            (cursor?.let { "&cursor=${Uri.encode(it)}" } ?: "")
        val data = json(path)
        val items = data.getJSONArray("items")
        return Page(List(items.length()) { Parser.parseTheme(items.getJSONObject(it)) },
            data.optString("nextCursor").takeUnless { data.isNull("nextCursor") || it.isBlank() })
    }

    fun cachedDetail(id: String) = details.peek(id)

    fun detail(id: String): Theme {
        require(themeId.matches(id)) { "主题链接无效" }
        return details.get(id) { Parser.parseTheme(json("/api/v1/themes/$id")) }
    }

    internal object Parser {
        fun parseTheme(data: JSONObject): Theme {
            val author = data.getJSONObject("author")
            val forks = data.optJSONArray("forks")
            val previews = data.optJSONArray("previewUrls")
            return Theme(data.getString("id"), data.getString("title"),
                author.optString("nickname").ifBlank { author.optString("username") },
                data.optString("description"),
                List(previews?.length() ?: 0) { previews!!.getString(it) },
                data.optInt("downloadCount"), data.optInt("likeCount"), data.optBoolean("liked"),
                data.optInt("commentCount"), data.optJSONArray("tags")?.let { tags ->
                    (0 until tags.length()).joinToString("   ") { "#" + tags.getString(it) }
                }.orEmpty(), data.optString("status"), if (data.isNull("rejectReason")) "" else data.getString("rejectReason"),
                data.optInt("version"), data.optString("packageSha256"), data.optBoolean("isFork"),
                data.optJSONObject("source")?.let(::Related),
                List(forks?.length() ?: 0) { Related(forks!!.getJSONObject(it)) })
        }
    }

    fun cachedPreview(path: String, thumbnail: Boolean) = bitmaps.peek(path to thumbnail)

    fun preview(path: String, thumbnail: Boolean = false): Bitmap =
        bitmaps.get(path to thumbnail) { decodePreview(path, thumbnail) }

    private fun decodePreview(path: String, thumbnail: Boolean): Bitmap {
        require(path.startsWith("/api/v1/previews/"))
        val bytes = images.get(path) { request(path, 512 * 1024) }
        val options = BitmapFactory.Options()
        if (thumbnail) {
            options.inSampleSize = 1
            options.inJustDecodeBounds = true
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
            options.inJustDecodeBounds = false
            val edge = maxOf(options.outWidth, options.outHeight)
            while (edge / options.inSampleSize > 640) options.inSampleSize *= 2
        }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options) ?: error("预览图无效")
    }

    fun download(id: String, expectedHash: String? = null): AppearanceSchemeFile.Document {
        require(themeId.matches(id)) { "主题链接无效" }
        val ticket = json("/api/v1/themes/$id/download-ticket", "POST")
        check(expectedHash == null || expectedHash.equals(ticket.getString("sha256"), true)) {
            invalidateData()
            "原主题已更新，请重新创建分支"
        }
        val size = ticket.getInt("sizeBytes")
        require(size in 1..MAX_PACKAGE) { "主题包大小无效" }
        val url = ticket.getString("downloadUrl")
        require(Regex("/api/v1/downloads/[a-f0-9]{48}").matches(url)) { "下载地址无效" }
        val bytes = request(url, size)
        require(bytes.size == size) { "主题包下载不完整" }
        val hash = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        require(hash.equals(ticket.getString("sha256"), ignoreCase = true)) { "主题包校验失败" }
        return AppearanceSchemeFile.read(app, bytes.inputStream()).also { invalidateData() }
    }

    private val sessionFile = File(app.noBackupFilesDir, "store-session.json")
    private val session: JSONObject?
        get() = synchronized(sessionLock) {
            runCatching { JSONObject(String(AtomicFile(sessionFile).readFully(), Charsets.UTF_8)) }.getOrNull()
        }
    val user get() = session?.optJSONObject("user")

    private fun save(tokens: JSONObject) {
        tokens.put("expiresAt", System.currentTimeMillis() + tokens.getLong("expiresIn") * 1000)
        val file = AtomicFile(sessionFile)
        val out = file.startWrite()
        try {
            out.write(tokens.toString().toByteArray())
            file.finishWrite(out)
        } catch (e: Exception) {
            file.failWrite(out)
            throw e
        }
    }

    fun authenticate(username: String, password: String, register: Boolean) {
        val route = if (register) "register" else "login"
        val tokens = post("/api/v1/auth/$route", JSONObject().put("username", username).put("password", password))
        synchronized(sessionLock) { save(tokens); invalidateData() }
    }

    fun logout() {
        val previous = synchronized(sessionLock) {
            session.also { AtomicFile(sessionFile).delete(); invalidateData() }
        } ?: return
        post("/api/v1/auth/logout", JSONObject().put("refreshToken", previous.getString("refreshToken")))
    }

    private fun accessToken(): String? {
        val current = session ?: return null
        if (current.getLong("expiresAt") > System.currentTimeMillis() + 30000) return current.getString("accessToken")
        synchronized(refreshLock) {
            val latest = session ?: return null
            if (latest.getLong("expiresAt") > System.currentTimeMillis() + 30000) return latest.getString("accessToken")
            val refresh = latest.getString("refreshToken")
            val tokens = try {
                post("/api/v1/auth/refresh", JSONObject().put("refreshToken", refresh))
            } catch (e: StoreError) {
                synchronized(sessionLock) {
                    if (e.status in listOf(401, 403) && session?.optString("refreshToken") == refresh) {
                        AtomicFile(sessionFile).delete()
                        invalidateData()
                    }
                }
                throw e
            }
            synchronized(sessionLock) {
                check(session?.optString("refreshToken") == refresh) { "登录状态已改变" }
                save(tokens.put("user", latest.getJSONObject("user")))
            }
            return tokens.getString("accessToken")
        }
    }

    fun like(id: String) = json("/api/v1/themes/$id/like", "POST").also { invalidateData() }

    private fun commentsPath(id: String, cursor: String?) =
        "/api/v1/themes/$id/comments?limit=15&cursor=" + Uri.encode(cursor ?: "0")

    fun cachedComments(id: String, cursor: String?) = discussions.peek(commentsPath(id, cursor))

    fun comments(id: String, cursor: String?): JSONObject {
        val path = commentsPath(id, cursor)
        return discussions.get(path) { json(path) }
    }

    fun comment(id: String, content: String, parent: String?) =
        post("/api/v1/themes/$id/comments", JSONObject().put("content", content).put("parentId", parent)).also { invalidateData() }

    fun deleteComment(id: String) = json("/api/v1/comments/$id", "DELETE").also { invalidateData() }

    fun submit(upload: ThemeUpload): JSONObject {
        val bytes = request("/api/v1/themes", 1024 * 1024, "POST", upload.contentType) { upload.write(it) }
        return response(bytes).also { invalidateData() }
    }

    private fun post(path: String, body: JSONObject) =
        response(request(path, 1024 * 1024, "POST", "application/json") { it.write(body.toString().toByteArray()) })

    private fun json(path: String, method: String = "GET") =
        response(request(path, 1024 * 1024, method))

    private fun response(bytes: ByteArray): JSONObject {
        val response = JSONObject(String(bytes, Charsets.UTF_8))
        check(response.optBoolean("ok")) { response.optJSONObject("error")?.optString("message") ?: "请求失败" }
        return response.getJSONObject("data")
    }

    private class StoreError(val status: Int, message: String) : Exception(message)

    private fun request(
        path: String, maxBytes: Int, method: String = "GET", type: String? = null,
        write: ((java.io.OutputStream) -> Unit)? = null
    ): ByteArray {
        require(path.startsWith("/api/v1/"))
        val connection = URL(SITE + path).openConnection() as HttpURLConnection
        try {
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 15000
            connection.readTimeout = 30000
            connection.requestMethod = method
            connection.setRequestProperty("X-Client-Id", clientId)
            if (!path.startsWith("/api/v1/auth/") && !path.startsWith("/api/v1/previews/")) {
                accessToken()?.let { connection.setRequestProperty("Authorization", "Bearer $it") }
            }
            if (write != null) {
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", type)
                connection.setChunkedStreamingMode(8192)
                connection.outputStream.use(write)
            }
            val status = connection.responseCode
            if (status !in 200..299) {
                val message = runCatching {
                    connection.errorStream?.bufferedReader()?.use { JSONObject(it.readText()) }
                        ?.optJSONObject("error")?.let { error ->
                            when (error.optString("code")) {
                                "SOURCE_CHANGED", "SOURCE_UNAVAILABLE" -> invalidateData()
                            }
                            storeErrorMessage(error)
                        }
                }.getOrNull()
                val fallback = if (status == 413 && method == "POST" && path == "/api/v1/themes") {
                    "投稿内容过大，请压缩主题包或减少预览图。主题包最大 3 MB，每张预览图最大 5 MB，总计不超过 25 MB。"
                } else {
                    "请求失败 ($status)"
                }
                throw StoreError(status, message?.takeIf { it.isNotBlank() } ?: fallback)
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

internal fun storeErrorMessage(error: JSONObject): String = when (error.optString("code")) {
    "SOURCE_CHANGED" -> "原主题已更新，请重新下载后创建分支"
    "SOURCE_UNAVAILABLE" -> "原主题不存在或已下架，无法投稿分支"
    "UNCHANGED_PACKAGE" -> "请先修改外观并覆盖保存分支副本"
    else -> error.optString("message")
}
