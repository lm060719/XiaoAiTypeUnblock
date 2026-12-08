package io.mo.xatype.dict

import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Reads live entries from Baidu's local Pinyin learning table and resolves its character IDs. */
internal object BaiduDictionary {
    const val WORD_FILE_LIMIT = 8 * 1024 * 1024
    const val MAP_FILE_LIMIT = 16 * 1024 * 1024

    private const val ROOT_START = 0xd0
    private const val ROOT_GROUPS = 24
    private const val ROOTS_PER_GROUP = 33
    private const val EXTRA_ROOT_START = 0xdc4
    private const val MIN_RECORD_START = 0x4000
    private const val WORD_RECORD = 0x8000
    private const val LIVE_WORD = 0x4000
    private const val BRANCH_RECORD = 0x0800
    private const val INVALID = "百度记忆词库文件无效，请重新读取"
    private const val UNSUPPORTED = "百度记忆词库格式不受支持"

    fun read(snapshot: ByteArray, mapping: ByteArray): List<MigrationSourceWord> {
        check(snapshot.size in MIN_RECORD_START..WORD_FILE_LIMIT) { INVALID }
        val data = snapshot.littleEndian()
        check(data.getInt(4) == 0x01000000 &&
            snapshot.copyOfRange(0x20, 0x28).decodeToString() == "usr3user") {
            UNSUPPORTED
        }
        val start = data.getInt(0x14)
        val end = data.getInt(8)
        check(start in MIN_RECORD_START..snapshot.size && end in start..snapshot.size &&
            start % 4 == 0 && end % 4 == 0) { INVALID }
        val chars = readCharacterTable(mapping)
        val pending = ArrayDeque<Int>()
        for (index in 0 until ROOT_GROUPS * ROOTS_PER_GROUP) {
            pending.addPointer(data, ROOT_START + index * 4)
        }
        for (index in 0 until ROOT_GROUPS) {
            pending.addPointer(data, EXTRA_ROOT_START + index * 4)
        }
        val seen = HashSet<Int>()
        val words = ArrayList<MigrationSourceWord>()
        while (pending.isNotEmpty()) {
            val offset = pending.removeLast()
            check(offset in start..end - 8) { INVALID }
            if (!seen.add(offset)) continue
            val flags = data.unsignedShort(offset + 4)
            pending.addPointer(data, offset)
            if (flags and WORD_RECORD != 0) {
                if (flags and LIVE_WORD == 0) continue
                val length = flags and 0x1f
                val alternateCodeCount = (flags ushr 5) and 7
                check(length > 0 && offset + 12 + (length + alternateCodeCount) * 2 <= end) { INVALID }
                val text = String(CharArray(length) { index ->
                    val id = data.unsignedShort(offset + 8 + index * 2)
                    check(id in 1 until chars.size) { INVALID }
                    chars[id]
                })
                words.add(MigrationSourceWord(text, count = data.unsignedShort(offset + 6).toLong()))
            } else {
                val slots = data.get(offset).toInt() and 0xff
                check(flags and 0xf800 == BRANCH_RECORD && (slots == 25 || slots == 34) &&
                    offset + slots * 4 + 4 <= end) { UNSUPPORTED }
                // Slot zero occupies the same packed pointer as the link field in word records.
                for (slot in 1 until slots) {
                    pending.addPointer(data, offset + (slot + 1) * 4)
                }
            }
        }
        return words.sortedWith(compareByDescending<MigrationSourceWord> { it.count }.thenBy { it.text })
    }

    private fun readCharacterTable(mapping: ByteArray): CharArray {
        check(mapping.size in 0x80..MAP_FILE_LIMIT) { INVALID }
        val data = mapping.littleEndian()
        check(data.getInt(0) == 0x20357a63 && data.getInt(0x1c) == 5) { UNSUPPORTED }
        val sectionStart = data.getInt(0x40)
        check(sectionStart in 0x80..mapping.size - 0x30) { INVALID }
        val lastId = data.getInt(sectionStart + 0x14)
        val nextTable = data.getInt(sectionStart + 0x2c)
        check(lastId in 95..0xffff && nextTable in (lastId + 1) * 4..mapping.size - sectionStart) { INVALID }
        val charStart = sectionStart + nextTable - (lastId + 1) * 4
        check(charStart >= sectionStart + 0x30 && data.getChar(charStart) == '\u0000' &&
            (1..95).all { data.getChar(charStart + it * 4) == (' ' + it - 1) }) { UNSUPPORTED }
        return CharArray(lastId + 1) { data.getChar(charStart + it * 4) }
    }

    // Pointers store a four-byte record index in their upper 24 bits.
    private fun ArrayDeque<Int>.addPointer(data: ByteBuffer, offset: Int) {
        val index = data.getInt(offset) ushr 8
        if (index != 0) addLast(index * 4)
    }

    private fun ByteArray.littleEndian() = ByteBuffer.wrap(this).order(ByteOrder.LITTLE_ENDIAN)
    private fun ByteBuffer.unsignedShort(offset: Int) = getShort(offset).toInt() and 0xffff
}
