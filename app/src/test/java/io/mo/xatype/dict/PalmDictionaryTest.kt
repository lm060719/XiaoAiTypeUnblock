package io.mo.xatype.dict

import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class PalmDictionaryTest {
    @Test
    fun decodesLearnedWordsAndOmitsDeletedWords() {
        val dict = dictionary()
        // Two stored two-character words. The second is also in the deleted pool.
        dict.putInt(LEARNED_GROUPS + 16, 2)
        dict.putInt(LEARNED_GROUPS + 16 + 4, 2)
        for (index in 2 until 32) dict.putInt(LEARNED_GROUPS + index * 16 + 8, 4)
        listOf(256, 257, 258, 259).forEachIndexed { index, id ->
            dict.putChar(LEARNED_WORDS + index * 2, id.toChar())
        }
        dict.putInt(DELETED_GROUPS + 12 + 4, 1)
        dict.putInt(DELETED_GROUPS + 12 + 8, 1)
        for (index in 2 until 32) dict.putInt(DELETED_GROUPS + index * 12, 2)
        dict.putChar(DELETED_WORDS, 258.toChar())
        dict.putChar(DELETED_WORDS + 2, 259.toChar())

        val table = ByteBuffer.allocate(PalmDictionary.TABLE_SIZE).order(ByteOrder.LITTLE_ENDIAN)
        table.put("ci\u0000ku\u0000qian\u0000yi\u0000".encodeToByteArray())
        "词库迁移".forEachIndexed { index, char ->
            val row = 0x6dd + (256 + index) * 4
            table.putChar(row, char)
            table.putChar(row + 2, (index + 2).toChar())
        }
        assertEquals(listOf(MigrationSourceWord("词库", "ci ku")), PalmDictionary.read(dict.array(), table::array))
    }

    @Test
    fun returnsEmptyWithoutLoadingEngineTable() {
        assertEquals(emptyList<MigrationSourceWord>(), PalmDictionary.read(dictionary().array()) {
            error("No learned words to decode")
        })
    }

    @Test
    fun rejectsGroupOutsideWordPool() {
        val dict = dictionary()
        dict.putInt(LEARNED_GROUPS + 4, Int.MAX_VALUE)
        val error = assertThrows(IllegalStateException::class.java) {
            PalmDictionary.read(dict.array()) { error("Invalid dictionary") }
        }
        assertEquals(PalmDictionary.UNSUPPORTED, error.message)
    }

    private fun dictionary(): ByteBuffer {
        val dict = ByteBuffer.allocate(PalmDictionary.FILE_LIMIT).order(ByteOrder.LITTLE_ENDIAN)
        dict.putInt(0, 0x00540046)
        dict.putInt(4, dict.capacity())
        dict.putInt(8, 4)
        dict.putInt(12, 0xdc)
        dict.putInt(16, PAYLOAD)
        dict.putInt(0x24, 0x00010002)
        dict.position(0xdc)
        dict.putInt(0x01).putInt(LEARNED_WORDS - PAYLOAD).putInt(8)
        dict.putInt(0x02).putInt(LEARNED_GROUPS - PAYLOAD).putInt(32 * 16)
        dict.putInt(0x24).putInt(DELETED_WORDS - PAYLOAD).putInt(4)
        dict.putInt(0x25).putInt(DELETED_GROUPS - PAYLOAD).putInt(32 * 12)
        return dict
    }

    private companion object {
        const val PAYLOAD = 0x1c0
        const val LEARNED_WORDS = PAYLOAD
        const val LEARNED_GROUPS = LEARNED_WORDS + 8
        const val DELETED_WORDS = LEARNED_GROUPS + 32 * 16
        const val DELETED_GROUPS = DELETED_WORDS + 4
    }
}
