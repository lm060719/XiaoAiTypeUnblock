package io.mo.xatype.dict

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.CharacterCodingException

/** Reads the indexed SGPU learned-word table used by Sogou's standard and Xiaomi editions. */
internal object SogouDictionary {
    const val FILE_LIMIT = 16 * 1024 * 1024
    private const val MAGIC = 0x55504753 // SGPU in little-endian order
    private const val FORMAT_VERSION = 20160521
    private const val MIN_HEADER_SIZE = 140
    private const val MAX_ENTRIES = 150_000
    private const val RECORD_HEADER_SIZE = 11
    private const val CORRUPT = "搜狗词库的索引或词条数据不完整，请重新读取"

    fun read(bytes: ByteArray): List<String> {
        val data = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        check(bytes.size in MIN_HEADER_SIZE..FILE_LIMIT && data.getInt(0) == MAGIC &&
            data.getInt(4) == 40 && data.getInt(8) == FORMAT_VERSION) { "搜狗词库格式不受支持" }

        // Offsets are relative to the start of the word data. Zero is a valid active offset.
        val indexOffset = data.getInt(56)
        val indexCapacity = data.getInt(60)
        val entryCount = data.getInt(64)
        val wordsOffset = data.getInt(68)
        val wordsCapacity = data.getInt(72)
        val wordsSize = data.getInt(76)
        check(data.getInt(16) == bytes.size && indexOffset in MIN_HEADER_SIZE..wordsOffset &&
            wordsOffset in MIN_HEADER_SIZE..bytes.size && indexCapacity in 0..(wordsOffset - indexOffset) &&
            entryCount in 0..minOf(indexCapacity / Int.SIZE_BYTES, MAX_ENTRIES) &&
            wordsCapacity in 0..(bytes.size - wordsOffset) && wordsSize in 0..wordsCapacity) { CORRUPT }

        val wordsEnd = wordsOffset + wordsSize
        val offsets = IntArray(entryCount) { data.getInt(indexOffset + it * Int.SIZE_BYTES) }.apply { sort() }
        val entries = ArrayList<Pair<Long, String>>(entryCount)
        val textDecoder = Charsets.UTF_16LE.newDecoder()
        for ((index, offset) in offsets.withIndex()) {
            check(offset in 0 until wordsSize) { CORRUPT }
            val start = wordsOffset + offset
            val nextOffset = offsets.getOrElse(index + 1) { wordsSize }
            check(nextOffset in (offset + 1)..wordsSize) { CORRUPT }
            val end = minOf(wordsEnd, wordsOffset + nextOffset)
            check(end - start >= RECORD_HEADER_SIZE + 2) { CORRUPT }

            // Each record stores a spelling key followed by a length-delimited word and its code.
            val spellingSize = data.unsignedShort(start + 9)
            val payload = start + RECORD_HEADER_SIZE + spellingSize
            check(spellingSize % 2 == 0 && payload <= end - 2) { CORRUPT }
            val payloadSize = data.unsignedShort(payload)
            val payloadEnd = payload + 2 + payloadSize
            check(payloadSize >= 4 && payloadEnd <= end) { CORRUPT }
            val textSize = data.unsignedShort(payload + 2)
            val textOffset = payload + 4
            val codeOffset = textOffset + textSize
            check(textSize > 0 && textSize % 2 == 0 && codeOffset <= payloadEnd - 2) { CORRUPT }
            val codeSize = data.unsignedShort(codeOffset)
            check(codeSize % 2 == 0 && codeOffset + 2 + codeSize == payloadEnd) { CORRUPT }
            val text = try {
                textDecoder.decode(ByteBuffer.wrap(bytes, textOffset, textSize)).toString()
            } catch (_: CharacterCodingException) {
                error(CORRUPT)
            }
            val serial = data.getInt(start + 2).toLong() and 0xffff_ffffL
            entries.add(serial to text)
        }
        entries.sortByDescending { it.first }
        return entries.map { it.second }
    }

    private fun ByteBuffer.unsignedShort(offset: Int): Int = getShort(offset).toInt() and 0xffff
}
