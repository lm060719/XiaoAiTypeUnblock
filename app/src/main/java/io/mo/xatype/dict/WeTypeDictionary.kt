package io.mo.xatype.dict

import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction

/** Reads the Android WeType v5 LevelDB without opening or repairing the source database. */
internal object WeTypeDictionary {
    data class Word(val text: String, val pinyin: String, val count: Long?, val sequence: Long)
    private data class Record(val sequence: Long, val value: ByteArray?)
    private data class Manifest(val tables: Set<Long>, val log: Long, val previousLog: Long)

    fun read(files: (String, Int) -> ByteArray, names: () -> List<String>): List<Word> {
        val current = files("CURRENT", 256).decodeToString().trim()
        check(current.matches(Regex("MANIFEST-[0-9]+"))) { "微信词库索引无效" }
        val manifestBytes = files(current, FILE_LIMIT)
        val manifest = manifest(manifestBytes)
        val listed = names()
        val tables = listed.filter { it.endsWith(".ldb") || it.endsWith(".sst") }
            .groupBy { it.substringBefore('.').toLong() }
        val logs = activeLogs(listed, manifest)
        val records = HashMap<Pair<String, String>, Record>()
        fun update(key: ByteArray, sequence: Long, value: ByteArray?) {
            if (!key.startsWith(PREFIX)) return
            val separator = key.indexOf(1)
            check(separator > PREFIX.size && separator < key.lastIndex) { "微信词条编码无效" }
            val pinyin = String(key, PREFIX.size, separator - PREFIX.size, Charsets.US_ASCII)
                .replace(',', ' ').replace('’', ' ').replace('\'', ' ').lowercase()
            check(pinyin.matches(PINYIN)) { "微信词条拼音编码无效" }
            val word = Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(key, separator + 1, key.lastIndex - separator)).toString()
            val pair = word to pinyin
            if ((records[pair]?.sequence ?: -1L) < sequence) records[pair] = Record(sequence, value)
            check(records.size <= 150_000) { "微信用户词数量超出读取范围" }
        }
        check(manifest.tables.size + logs.size <= 128) { "微信词库文件过多" }
        for (number in manifest.tables.sorted()) {
            val file = tables[number]?.singleOrNull() ?: error("微信词库缺少数据文件，请重试")
            table(files(file, FILE_LIMIT), ::update)
        }
        val readLogs = logs.associateWith { files(it, FILE_LIMIT) }
        for (blob in readLogs.values) {
            logRecords(blob) { batch ->
                val data = Binary(batch)
                val sequence = data.little(8)
                val count = data.little(4)
                check(sequence >= 0 && count <= batch.size) { "微信词库日志无效" }
                repeat(count.toInt()) { index ->
                    val type = data.byte()
                    val key = data.prefixed()
                    val value = when (type) {
                        0 -> null
                        1 -> data.prefixed()
                        else -> error("微信词库日志格式不受支持")
                    }
                    update(key, sequence + index, value)
                }
                check(data.available == 0) { "微信词库日志长度无效" }
            }
        }
        check(files("CURRENT", 256).decodeToString().trim() == current &&
            files(current, FILE_LIMIT).contentEquals(manifestBytes) &&
            activeLogs(names(), manifest) == logs &&
            readLogs.all { (name, bytes) -> files(name, FILE_LIMIT).contentEquals(bytes) }) {
            "读取时微信词库发生变化，请关闭微信输入法界面后重试"
        }
        return records.mapNotNull { (key, record) ->
            val value = record.value ?: return@mapNotNull null
            // In the tested Android release this is the first counter, whose exact semantics are unknown.
            val count = if (value.size == 65 && value[0] == 1.toByte()) Binary(value, 1).little(4) else null
            Word(key.first, key.second, count, record.sequence)
        }.sortedWith(compareByDescending<Word> { it.count ?: -1L }.thenByDescending { it.sequence }
            .thenBy { it.text }.thenBy { it.pinyin })
    }

    private fun activeLogs(names: List<String>, manifest: Manifest) = names.filter {
        if (!it.endsWith(".log")) return@filter false
        val number = it.substringBefore('.').toLong()
        number >= manifest.log || number == manifest.previousLog
    }.sorted()

    private fun manifest(bytes: ByteArray): Manifest {
        val tables = mutableSetOf<Long>()
        var log = 0L
        var previous = 0L
        logRecords(bytes) { entry ->
            val data = Binary(entry)
            while (data.available > 0) {
                when (data.varint().toInt()) {
                    1 -> data.prefixed()
                    2 -> log = data.varint()
                    3, 4 -> data.varint()
                    5 -> { data.varint(); data.prefixed() }
                    6 -> { data.varint(); tables.remove(data.varint()) }
                    7 -> {
                        data.varint()
                        tables.add(data.varint())
                        data.varint()
                        data.prefixed()
                        data.prefixed()
                    }
                    9 -> previous = data.varint()
                    else -> error("微信词库清单版本不受支持")
                }
            }
        }
        return Manifest(tables, log, previous)
    }

    private fun table(bytes: ByteArray, output: (ByteArray, Long, ByteArray?) -> Unit) {
        check(bytes.size >= 48) { "微信词库数据文件不完整" }
        val footer = Binary(bytes, bytes.size - 48, bytes.size - 8)
        footer.varint()
        footer.varint()
        val index = block(bytes, footer)
        check(Binary(bytes, bytes.size - 8).little(8) == 0xDB4775248B80FB57uL.toLong()) {
            "微信词库数据格式不受支持"
        }
        entries(index) { _, handle ->
            entries(block(bytes, Binary(handle))) { key, value ->
                check(key.size >= 8) { "微信词库键长度无效" }
                val stamp = Binary(key, key.size - 8).little(8)
                val type = (stamp and 255).toInt()
                check(type in 0..1) { "微信词库记录类型无效" }
                output(key.copyOf(key.size - 8), stamp ushr 8, if (type == 1) value else null)
            }
        }
    }

    private fun block(file: ByteArray, handle: Binary): ByteArray {
        val offset = handle.varint().toIntExact()
        val length = handle.varint().toIntExact()
        check(file.size - offset >= 5 && length <= file.size - offset - 5) { "微信词库数据块越界" }
        val type = file[offset + length].toInt()
        checkCrc(file, offset, length + 1, Binary(file, offset + length + 1).little(4))
        val compressed = file.copyOfRange(offset, offset + length)
        return when (type) {
            0 -> compressed
            1 -> snappy(compressed)
            else -> error("微信词库压缩格式不受支持")
        }
    }

    private fun entries(block: ByteArray, row: (ByteArray, ByteArray) -> Unit) {
        check(block.size >= 4) { "微信词库数据块不完整" }
        val restarts = Binary(block, block.size - 4).little(4)
        check(restarts <= (block.size - 4) / 4) { "微信词库数据块索引无效" }
        val data = Binary(block, end = block.size - 4 - restarts.toInt() * 4)
        var key = byteArrayOf()
        while (data.available > 0) {
            val shared = data.varint().toIntExact()
            val extra = data.varint().toIntExact()
            val length = data.varint().toIntExact()
            check(shared <= key.size && extra <= 65_536 - shared) { "微信词库键长度无效" }
            key = key.copyOf(shared) + data.take(extra)
            row(key, data.take(length))
        }
    }

    private fun snappy(compressed: ByteArray): ByteArray {
        val data = Binary(compressed)
        val size = data.varint().toIntExact()
        check(size <= FILE_LIMIT) { "微信词库压缩块过大" }
        val result = ByteArray(size)
        var pos = 0
        while (data.available > 0) {
            val tag = data.byte()
            val kind = tag and 3
            if (kind == 0) {
                val coded = tag ushr 2
                val length = if (coded < 60) coded + 1 else (data.little(coded - 59) + 1).toIntExact()
                check(length <= size - pos) { "微信词库压缩块长度异常" }
                data.copyTo(result, pos, length)
                pos += length
            } else {
                val length = if (kind == 1) ((tag ushr 2) and 7) + 4 else (tag ushr 2) + 1
                val offset = if (kind == 1) ((tag and 0xe0) shl 3) or data.byte()
                    else data.little(if (kind == 2) 2 else 4).toIntExact()
                check(offset in 1..pos && length <= size - pos) { "微信词库压缩块引用异常" }
                repeat(length) { result[pos] = result[pos - offset]; pos++ }
            }
        }
        check(pos == size) { "微信词库压缩块不完整" }
        return result
    }

    private fun logRecords(bytes: ByteArray, record: (ByteArray) -> Unit) {
        var pos = 0
        var pending: java.io.ByteArrayOutputStream? = null
        while (pos < bytes.size) {
            val blockLeft = 32_768 - pos % 32_768
            if (blockLeft < 7 || bytes.size - pos < 7) {
                val end = minOf(bytes.size, pos + blockLeft)
                check((pos until end).all { bytes[it] == 0.toByte() }) { "微信词库日志不完整" }
                pos = end
                continue
            }
            val header = Binary(bytes, pos)
            val crc = header.little(4)
            val length = header.little(2).toInt()
            val type = header.byte()
            if (type == 0 && length == 0) {
                pos += minOf(blockLeft, bytes.size - pos)
                continue
            }
            check(length <= minOf(blockLeft, bytes.size - pos) - 7) { "微信词库日志不完整" }
            checkCrc(bytes, pos + 6, length + 1, crc)
            val payload = header.take(length)
            when (type) {
                1 -> { check(pending == null); record(payload) }
                2 -> {
                    check(pending == null)
                    pending = java.io.ByteArrayOutputStream().apply { write(payload) }
                }
                3, 4 -> {
                    val partial = checkNotNull(pending) { "微信词库日志片段缺失" }
                    partial.write(payload)
                    if (type == 4) {
                        record(partial.toByteArray())
                        pending = null
                    }
                }
                else -> error("微信词库日志类型不受支持")
            }
            pos += 7 + length
        }
        check(pending == null) { "微信词库日志有未写完的记录，请重试" }
    }

    private fun checkCrc(bytes: ByteArray, offset: Int, length: Int, expected: Long) {
        var crc = -1
        for (i in offset until offset + length) {
            crc = CRC_TABLE[(crc xor bytes[i].toInt()) and 255] xor (crc ushr 8)
        }
        val masked = Integer.rotateRight(crc.inv(), 15) + 0xa282ead8u.toInt()
        check(masked.toUInt().toLong() == expected) { "微信词库文件校验失败，请重试" }
    }

    private class Binary(private val bytes: ByteArray, private var pos: Int = 0, private val end: Int = bytes.size) {
        val available: Int get() = end - pos
        fun byte(): Int {
            check(available >= 1) { "微信词库数据被截断" }
            return bytes[pos++].toInt() and 255
        }
        fun little(size: Int): Long {
            var result = 0L
            repeat(size) { result = result or (byte().toLong() shl (it * 8)) }
            return result
        }
        fun varint(): Long {
            var result = 0L
            for (shift in 0..63 step 7) {
                val next = byte()
                check(shift < 63 || next == 0) { "微信词库整数超出范围" }
                result = result or ((next and 127).toLong() shl shift)
                if (next < 128) return result
            }
            error("微信词库整数无效")
        }
        fun take(size: Int): ByteArray {
            check(size in 0..available) { "微信词库数据被截断" }
            val result = bytes.copyOfRange(pos, pos + size)
            pos += size
            return result
        }
        fun copyTo(target: ByteArray, offset: Int, size: Int) {
            check(size in 0..available) { "微信词库数据被截断" }
            bytes.copyInto(target, offset, pos, pos + size)
            pos += size
        }
        fun prefixed() = take(varint().toIntExact())
    }

    private fun Long.toIntExact(): Int {
        check(this in 0..Int.MAX_VALUE.toLong()) { "微信词库长度超出范围" }
        return toInt()
    }

    private fun ByteArray.startsWith(prefix: ByteArray) =
        size >= prefix.size && prefix.indices.all { this[it] == prefix[it] }

    private val PREFIX = "!u_d_v_p!".toByteArray()
    private val PINYIN = Regex("[a-z]+(?: [a-z]+)*")
    private const val FILE_LIMIT = 16 * 1024 * 1024
    private val CRC_TABLE = IntArray(256) { index ->
        var value = index
        repeat(8) { value = (value ushr 1) xor if (value and 1 != 0) 0x82f63b78u.toInt() else 0 }
        value
    }
}
