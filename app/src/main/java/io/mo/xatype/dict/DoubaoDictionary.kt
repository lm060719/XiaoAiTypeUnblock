package io.mo.xatype.dict

import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Reads the indexed typing dictionary used by Doubao IME 1.5.9. */
internal object DoubaoDictionary {
    const val FILE_LIMIT = 1024 * 1024
    private val PINYIN = Regex("[A-Za-z0-9 ']+")
    private const val INVALID = "豆包记忆词库文件无效，请重新读取"

    fun read(snapshot: ByteArray): List<MigrationSourceWord> {
        check(snapshot.size in 64..FILE_LIMIT) { INVALID }
        val data = ByteBuffer.wrap(snapshot).order(ByteOrder.LITTLE_ENDIAN)
        check(data.getInt(0) == 12001 && data.getInt(4) == 20230630 && data.getInt(8) == 64) {
            "豆包记忆词库格式不受支持"
        }
        val indexStart = data.getInt(24)
        val indexSize = data.getInt(28)
        val entries = data.getInt(36)
        val recordStart = data.getInt(40)
        val recordSize = data.getInt(48)
        check(data.getInt(12) == snapshot.size && indexStart in 64..snapshot.size &&
            indexSize in 0..snapshot.size - indexStart && recordStart == indexStart + indexSize &&
            entries in 0..indexSize / Int.SIZE_BYTES && recordSize in 0..snapshot.size - recordStart) { INVALID }
        val recordEnd = recordStart + recordSize
        val offsets = HashSet<Int>()
        return List(entries) { index ->
            val offset = data.getInt(indexStart + index * Int.SIZE_BYTES)
            check(offset in 0..recordSize - 24 && offsets.add(offset)) { INVALID }
            readRecord(data, recordStart + offset, recordEnd)
        }.sortedWith(compareByDescending<MigrationSourceWord> { it.count }.thenBy { it.text })
    }

    private fun readRecord(data: ByteBuffer, start: Int, end: Int): MigrationSourceWord {
        val count = data.getInt(start).toUInt().toLong()
        val keySize = data.unsignedShort(start + 16)
        val valueSizeOffset = start + 18 + keySize
        check(keySize % 2 == 0 && valueSizeOffset <= end - 6) { INVALID }
        val valueSize = data.unsignedShort(valueSizeOffset)
        val valueStart = valueSizeOffset + 2
        val valueEnd = valueStart + valueSize
        check(valueSize >= 6 && valueEnd <= end) { INVALID }
        val pinyinSize = data.unsignedShort(valueStart)
        val pinyinStart = valueStart + 2
        val textSizeOffset = pinyinStart + pinyinSize
        check(textSizeOffset <= valueEnd - 4) { INVALID }
        val textSize = data.unsignedShort(textSizeOffset)
        val textStart = textSizeOffset + 2
        check(textSize * 2 == valueEnd - textStart) { INVALID }
        // Text and keystrokes use different rotations and masks. Syllable IDs are separate.
        val text = String(CharArray(textSize) { index ->
            val encoded = data.unsignedShort(textStart + index * 2)
            (((encoded shl 7 or (encoded ushr 9)) and 0xffff) xor 0x65c9).toChar()
        })
        val pinyin = String(CharArray(pinyinSize) { index ->
            val encoded = data[pinyinStart + index].toInt() and 0xff
            (((encoded shl 3 or (encoded ushr 5)) and 0xff) xor 0xa5).toChar()
        }).takeIf(PINYIN::matches).orEmpty()
        return MigrationSourceWord(text, pinyin, count)
    }

    private fun ByteBuffer.unsignedShort(offset: Int) = getShort(offset).toInt() and 0xffff
}
