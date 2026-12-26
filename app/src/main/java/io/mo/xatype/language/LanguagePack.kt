package io.mo.xatype.language

import io.mo.xatype.keyboard.KeyboardChoice
import io.mo.xatype.shape.CompositionEngine
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

internal data class LanguagePack(
    val label: String, val choice: KeyboardChoice,
    val size: Long, val digest: String,
    val sources: Map<String, String>,
    val mirrors: List<String>,
    val compile: (File, File, (Int) -> Unit) -> Unit,
    val version: Int = 1,
    val validate: (File) -> Unit = {},
    val load: (File) -> () -> CompositionEngine
) {
    val tag = requireNotNull(choice.languageTag)
    fun file(directory: File) = File(directory, "$tag-${digest.take(12)}.xalang")

    fun verify(file: File) = file.length() == size && hash(file) == digest

    fun install(directory: File, source: InputStream) {
        directory.mkdirs()
        val temp = File.createTempFile(tag, ".tmp", directory)
        try {
            copy(source, temp, size)
            publish(temp, directory)
        } finally {
            temp.delete()
        }
    }

    private fun publish(temp: File, directory: File) {
        require(verify(temp)) { "语言包版本不匹配或文件损坏" }
        if (version > 1) validate(temp)
        Files.move(temp.toPath(), file(directory).toPath(), StandardCopyOption.ATOMIC_MOVE,
            StandardCopyOption.REPLACE_EXISTING)
    }

    /** Retain verified chunks for retries. No downloaded code, paths or URLs are interpreted. */
    fun download(directory: File, online: Boolean = true, progress: (String) -> Unit) {
        val staging = File(directory, "$tag-download")
        staging.mkdirs()
        sources.entries.forEachIndexed { index, (name, expected) ->
            progress("下载中  ${index + 1}/${sources.size}")
            val target = File(staging, name)
            if (target.isFile && hash(target) == expected) return@forEachIndexed
            check(online) { "词典文件缺失或损坏 $name" }
            var failure: Exception? = null
            for ((attempt, base) in (mirrors + mirrors.take(2)).withIndex()) {
                if (attempt >= mirrors.size) Thread.sleep(1500L)
                try {
                    val connection = URL(base.replace("{name}", name)).openConnection() as HttpURLConnection
                    try {
                        if (connection.url.host == "api.github.com") {
                            connection.setRequestProperty("Accept", "application/vnd.github.raw+json")
                        }
                        connection.setRequestProperty("User-Agent", "XiaoAiTypeUnblock-Languages")
                        connection.connectTimeout = 15000
                        connection.readTimeout = 30000
                        check(connection.responseCode == 200) { "HTTP ${connection.responseCode}" }
                        connection.inputStream.use { copy(it, target, 40_000_000) }
                        check(hash(target) == expected) { "词典校验失败" }
                        return@forEachIndexed
                    } finally {
                        connection.disconnect()
                    }
                } catch (e: Exception) {
                    failure = e
                    target.delete()
                }
            }
            error("第 ${index + 1} 个文件下载失败，点击重试（${failure?.message}）")
        }
        progress("正在构建词典")
        val temp = File(staging, "pack.tmp")
        try {
            compile(staging, temp) { progress("正在构建词典  ${it + 1}/${sources.size - 1}") }
            publish(temp, directory)
        } finally {
            temp.delete()
        }
        clearDownload(directory)
    }

    fun clearDownload(directory: File) {
        val staging = File(directory, "$tag-download")
        for (name in sources.keys + "pack.tmp") File(staging, name).delete()
        staging.delete()
    }

    private fun copy(input: InputStream, target: File, limit: Long) {
        target.outputStream().buffered().use { out ->
            val buffer = ByteArray(65536)
            var total = 0L
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                total += n
                require(total <= limit) { "文件过大" }
                out.write(buffer, 0, n)
            }
        }
    }

    private fun hash(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { stream ->
            val buffer = ByteArray(65536)
            while (true) {
                val n = stream.read(buffer)
                if (n < 0) break
                digest.update(buffer, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}
