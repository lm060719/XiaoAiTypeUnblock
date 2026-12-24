package io.mo.xatype.ui

import io.mo.xatype.config.AppearancePresetStore.ForkSource
import java.io.OutputStream
import java.util.UUID

internal class ThemeUpload(
    private val title: String,
    private val description: String,
    private val tags: String,
    private val theme: ByteArray,
    private val previews: List<ByteArray>,
    private val source: ForkSource? = null,
    reuseConfirmed: Boolean = false
) {
    private val boundary = "Xatype-" + UUID.randomUUID()
    val contentType = "multipart/form-data; boundary=$boundary"

    init {
        if (source != null) {
            require(reuseConfirmed) { "请确认已获得原主题的改编和发布授权" }
            require(source.id.isNotBlank() && source.version > 0) { "分支来源无效" }
        }
        require(theme.size in 1..ThemeStoreClient.MAX_PACKAGE) { "主题包不能为空或超过 3 MB" }
        require(previews.size in 1..4 && previews.all { it.size in 1..5 * 1024 * 1024 }) { "请选择 1–4 张不超过 5 MB 的预览图" }
        val labels = tags.split(Regex("[,，\\s]+")).filter(String::isNotEmpty)
        require(labels.size <= 8 && labels.all { it.length <= 20 }) { "最多 8 个标签，每个不超过 20 字" }
    }

    fun write(output: OutputStream) {
        fun line(text: String) = output.write("$text\r\n".toByteArray())
        fun part(name: String, bytes: ByteArray, file: String? = null) {
            line("--$boundary")
            val filename = file?.let { "; filename=\"$it\"" }.orEmpty()
            line("Content-Disposition: form-data; name=\"$name\"$filename")
            if (file != null) line("Content-Type: application/octet-stream")
            line("")
            output.write(bytes)
            line("")
        }
        part("title", title.toByteArray())
        part("description", description.toByteArray())
        part("tags", tags.toByteArray())
        source?.let {
            part("sourceId", it.id.toByteArray())
            part("sourceVersion", it.version.toString().toByteArray())
            part("reuseConfirmed", "true".toByteArray())
        }
        val zip = theme.size >= 2 && theme[0] == 80.toByte() && theme[1] == 75.toByte()
        part("package", theme, if (zip) "theme.zip" else "theme.json")
        previews.forEachIndexed { index, bytes -> part("previews", bytes, "preview-$index") }
        line("--$boundary--")
    }
}
