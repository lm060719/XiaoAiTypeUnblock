package io.mo.xatype.dict

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.CRC32

internal object IflytekDictionary {
    const val FILE_LIMIT = 8 * 1024 * 1024
    const val MAP_LIMIT = 512 * 1024
    private const val INVALID = "讯飞记忆词库文件无效，请重新读取"
    private const val UNSUPPORTED = "讯飞记忆词库格式不受支持"

    fun read(snapshot: ByteArray, crc: ByteArray, mapping: ByteArray): List<MigrationSourceWord> {
        check(snapshot.size in 8..FILE_LIMIT && crc.size >= 4) { INVALID }
        val data = snapshot.littleEndian()
        val size = data.long
        check(size in 0..data.remaining().toLong()) { INVALID }
        // The memory-mapped log is page-aligned. Only the committed payload is checksummed.
        data.limit(8 + size.toInt())
        val checksum = CRC32().apply { update(snapshot, 8, size.toInt()) }
        check(checksum.value.toInt() == crc.littleEndian().int) { "讯飞词库校验失败，请重新读取" }
        val symbols = characterTable(mapping)
        val counts = linkedMapOf<String, Long>()
        while (data.hasRemaining()) {
            check(data.get().toInt() == 1) { UNSUPPORTED }
            val length = data.varInt()
            check(length in 1..data.remaining()) { INVALID }
            val end = data.position() + length
            data.limit(end)
            // Field 1 contains little-endian symbol indices, followed by learning metadata.
            check(data.varInt() == 10) { UNSUPPORTED }
            val bytes = data.varInt()
            check(bytes in 2..data.remaining() && bytes % 2 == 0) { INVALID }
            val word = buildString {
                repeat(bytes / 2) {
                    val index = data.short.toInt() and 0xffff
                    check(index in 1 until symbols.size) { INVALID }
                    appendCodePoint(symbols[index])
                }
            }
            counts[word] = (counts[word] ?: 0L) + 1
            data.position(end)
            data.limit(8 + size.toInt())
        }
        return counts.map { MigrationSourceWord(it.key, count = it.value) }.sortedByDescending { it.count }
    }

    private fun characterTable(mapping: ByteArray): IntArray {
        check(mapping.size in 12..MAP_LIMIT) { INVALID }
        val data = mapping.littleEndian()
        check(data.int == 0x0a6d7973) { UNSUPPORTED } // sym\n
        val length = data.int
        val count = data.int
        check(count in 2..65536 && length == 4 + count * 4 && length <= mapping.size - 8) { INVALID }
        return IntArray(count) {
            data.int.also { check(Character.isValidCodePoint(it)) { INVALID } }
        }
    }

    private fun ByteBuffer.varInt(): Int {
        var value = 0
        for (shift in 0..21 step 7) {
            check(hasRemaining()) { INVALID }
            val byte = get().toInt() and 0xff
            value = value or ((byte and 127) shl shift)
            if (byte < 128) return value
        }
        error(INVALID)
    }

    private fun ByteArray.littleEndian() = ByteBuffer.wrap(this).order(ByteOrder.LITTLE_ENDIAN)
}
