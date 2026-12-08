package io.mo.xatype.dict

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class BaiduDictionaryTest {
    @Test
    fun readsLiveWordsFromIndexedBranchesAndChains() {
        val file = dictionary()
        file.putInt(0xd0, pointer(0x4000))
        file.putInt(0xdc4, pointer(0x4070))
        file.putInt(0x4000, 25)
        file.putShort(0x4004, 0x0800)
        file.putInt(0x4008, pointer(0x4100))
        file.putInt(0x4070, pointer(0x4140) or 34)
        file.putShort(0x4074, 0x0800)
        word(file, 0x4100, 6, intArrayOf(96, 97, 98, 99), pointer(0x4120))
        word(file, 0x4120, 90, intArrayOf(96, 97), live = false)
        word(file, 0x4140, 2, intArrayOf(100, 101))
        word(file, 0x4160, 99, intArrayOf(100, 101))

        assertEquals(listOf(MigrationSourceWord("星河测试", count = 6),
            MigrationSourceWord("猫耳", count = 2)), BaiduDictionary.read(file.array(), mapping()))
    }

    @Test
    fun readsEmptyDictionaryAndRejectsOutOfRangePointersAndCharacterIds() {
        val file = dictionary()
        val mapping = mapping()
        assertEquals(emptyList<MigrationSourceWord>(), BaiduDictionary.read(file.array(), mapping))
        file.putInt(0xd0, pointer(0x4200))
        assertThrows(IllegalStateException::class.java) { BaiduDictionary.read(file.array(), mapping) }

        file.putInt(0xd0, pointer(0x4100))
        word(file, 0x4100, 1, intArrayOf(96, 102))
        assertThrows(IllegalStateException::class.java) { BaiduDictionary.read(file.array(), mapping) }

        mapping[0] = 0
        assertThrows(IllegalStateException::class.java) { BaiduDictionary.read(dictionary().array(), mapping) }
    }

    private fun dictionary() = ByteBuffer.allocate(0x8000).order(ByteOrder.LITTLE_ENDIAN).apply {
        putInt(4, 0x01000000)
        putInt(8, 0x4180)
        putInt(0x14, 0x4000)
        position(0x20)
        put("usr3user".encodeToByteArray())
    }

    private fun mapping(): ByteArray {
        val section = 0xd0
        val table = 0xdd8
        val characters = (' '..'~').joinToString("") + "星河测试猫耳"
        val end = table + 4 * (characters.length + 1)
        return ByteBuffer.allocate(end).order(ByteOrder.LITTLE_ENDIAN).apply {
            putInt(0, 0x20357a63)
            putInt(0x1c, 5)
            putInt(0x40, section)
            putInt(section + 0x14, characters.length)
            putInt(section + 0x2c, end - section)
            characters.forEachIndexed { index, char -> putChar(table + (index + 1) * 4, char) }
        }.array()
    }

    private fun word(file: ByteBuffer, offset: Int, count: Int, ids: IntArray,
        next: Int = 0, live: Boolean = true) {
        file.putInt(offset, next or ids.size)
        file.putShort(offset + 4, ((if (live) 0xc000 else 0x8000) or ids.size).toShort())
        file.putShort(offset + 6, count.toShort())
        ids.forEachIndexed { index, id -> file.putShort(offset + 8 + index * 2, id.toShort()) }
    }

    private fun pointer(offset: Int) = (offset / 4) shl 8
}
