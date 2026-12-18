package io.mo.xatype.dict

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.nio.charset.CharacterCodingException

internal object DictionaryText {
    private const val MAX_BYTES = 4 * 1024 * 1024

    fun encode(words: Set<String>): ByteArray {
        require(words.isNotEmpty()) { "小爱词库为空，未保存" }
        require(words.none { '\n' in it || '\r' in it }) { "词条含换行，无法保存为文本" }
        return words.sorted().joinToString("\n", postfix = "\n").toByteArray().also {
            require(it.size <= MAX_BYTES) { "词库超过 4 MB" }
        }
    }

    fun read(input: InputStream): MigrationSourcePreview {
        val bytes = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            require(bytes.size() + count <= MAX_BYTES) { "请选择 4 MB 以内的词库" }
            bytes.write(buffer, 0, count)
        }
        val text = try {
            bytes.toByteArray().decodeToString(throwOnInvalidSequence = true)
        } catch (_: CharacterCodingException) {
            error("请使用 UTF-8 文本词库")
        }
        val words = linkedSetOf<String>()
        var total = 0
        var unsupported = 0
        for (line in text.removePrefix("\uFEFF").lineSequence()) {
            val word = line.trim()
            if (word.isEmpty()) continue
            total++
            if (DictionaryMigration.isValidNewWord(word)) {
                words.add(word)
                require(words.size <= 40_000) { "词库超过 40000 个有效词条" }
            } else unsupported++
        }
        require(total > 0) { "词库文件为空" }
        return MigrationSourcePreview(words.map { MigrationSourceWord(it) }, total, 0, unsupported,
            total - unsupported - words.size)
    }
}
