package io.mo.xatype.keyboard

import io.mo.xatype.keyboard.PersonalDictionary.Entry
import io.mo.xatype.shape.readBytesLimited
import java.io.InputStream
import java.io.OutputStream

object ShortcutText {
    const val MAX_ROWS = 100_000
    internal const val MAX_BYTES = 8 * 1024 * 1024
    private const val HEADER = "# XiaoAiType shortcuts v1"
    private val assignment = Regex("""([a-zA-Z]+)(?:,\d+)?=(.+)""")
    private val separator = Regex("""\s+""")

    data class Preview(val rows: List<Entry>, val added: Int, val duplicates: Int,
                       val invalid: Int, val firstError: Int?)

    fun parse(input: InputStream, existing: List<Entry> = emptyList(), limit: Int = MAX_ROWS): Preview {
        val bytes = input.readBytesLimited(MAX_BYTES)
        val lines = java.io.InputStreamReader(bytes.inputStream(), Charsets.UTF_8.newDecoder()).buffered()
        val seen = LinkedHashSet(existing)
        var duplicates = 0
        var invalid = 0
        var firstError: Int? = null
        var escaped = false
        var number = 0
        lines.useLines { sequence ->
            for (raw in sequence) {
                number++
                val line = raw.removePrefix("\uFEFF").trim()
                if (number == 1 && line == HEADER) escaped = true
                if (line.isEmpty() || line.startsWith('#')) continue
                val row = try {
                    require(line.length <= 1024)
                    parseLine(line, escaped)
                } catch (_: IllegalArgumentException) {
                    invalid++
                    if (firstError == null) firstError = number
                    continue
                }
                if (!seen.add(row)) duplicates++
                require(seen.size <= limit) { "超过 $limit 条上限，请拆分文件或使用扩展码表" }
            }
        }
        require(seen.size > existing.size || duplicates > 0) { "没有有效词条，请检查文本格式" }
        return Preview(seen.toList(), seen.size - existing.size, duplicates, invalid, firstError)
    }

    private fun parseLine(line: String, escaped: Boolean): Entry {
        val parts = if ('\t' in line) line.split('\t') else {
            assignment.matchEntire(line)?.let { return PersonalDictionary.entry(it.groupValues[1], it.groupValues[2]) }
            separator.split(line, limit = 2)
        }
        require(parts.size == 2 || (parts.size == 3 && parts[2].toDoubleOrNull()?.isFinite() == true))
        val first = parts[0].trim()
        if (!escaped && first.any { it.code > 127 }) return PersonalDictionary.entry(parts[1], first)
        val text = if (!escaped) parts[1] else buildString {
            val chars = parts[1].iterator()
            while (chars.hasNext()) {
                val c = chars.nextChar()
                if (c != '\\') append(c) else {
                    require(chars.hasNext())
                    append(when (chars.nextChar()) {
                        'n' -> '\n'
                        'r' -> '\r'
                        't' -> '\t'
                        '\\' -> '\\'
                        else -> throw IllegalArgumentException()
                    })
                }
            }
        }
        return PersonalDictionary.entry(first, text)
    }

    fun write(output: OutputStream, rows: List<Entry>) {
        val writer = output.bufferedWriter()
        writer.appendLine(HEADER)
        var size = HEADER.length + 1
        for (row in rows) {
            val text = row.phrase.replace("\\", "\\\\").replace("\n", "\\n")
                .replace("\r", "\\r").replace("\t", "\\t")
            size += row.shortcut.length + 2 + text.toByteArray().size
            require(size <= MAX_BYTES) { "合并后的码表超过 8 MB" }
            writer.append(row.shortcut).append('\t').appendLine(text)
        }
        writer.flush()
    }
}

/** Stable sort preserves file order within a code. No per-key list for singletons. */
class ExtensionTable(rows: List<Entry>) {
    private val sorted = rows.sortedBy { it.shortcut }

    init {
        for (i in 100 until sorted.size) {
            require(sorted[i].shortcut != sorted[i - 100].shortcut) { "同一快捷码最多支持 100 条短语" }
        }
    }

    fun lookup(raw: String): List<String> {
        val code = PersonalDictionary.normalize(raw) ?: return emptyList()
        var i = sorted.binarySearchBy(code) { it.shortcut }
        if (i < 0) return emptyList()
        while (i > 0 && sorted[i - 1].shortcut == code) i--
        return buildList {
            while (i < sorted.size && sorted[i].shortcut == code) add(sorted[i++].phrase)
        }
    }
}
