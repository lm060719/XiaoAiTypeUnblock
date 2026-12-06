package io.mo.xatype.dict

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class SogouDictionaryTest {
    @Test fun readsIndexedWordsInSerialOrderAndSkipsUnindexedData() {
        val first = record("键盘迁移", 5)
        val old = record("旧词样本", 99)
        val last = record("记忆词库", 30)
        val data = snapshot(first + old + last, intArrayOf(first.size + old.size, 0))

        assertEquals(listOf("记忆词库", "键盘迁移"), SogouDictionary.read(data))
        assertEquals(emptyList<String>(), SogouDictionary.read(snapshot(byteArrayOf(), intArrayOf())))
    }

    @Test fun rejectsUnknownFormatAndOutOfBoundsIndexesOrRecords() {
        val a = record("甲乙", 3)
        val b = record("丙丁", 4)
        val data = snapshot(a + b, intArrayOf(a.size, 0))
        val truncated = data.copyOf(data.size - 8)
        val wrongVersion = data.clone().also { it[8] = 0 }
        val duplicateOffset = snapshot(a + b, intArrayOf(0, 0))
        val invalidOffset = snapshot(a + b, intArrayOf(a.size + b.size))
        val overlappingRecord = snapshot(a + b, intArrayOf(0, a.size - 1))
        val invalidCodeSize = snapshot(a.clone().also { it[it.lastIndex] = 1 }, intArrayOf(0))
        for (invalid in listOf(truncated, wrongVersion, duplicateOffset, invalidOffset, overlappingRecord, invalidCodeSize)) {
            assertThrows(IllegalStateException::class.java) { SogouDictionary.read(invalid) }
        }
    }

    private fun record(text: String, serial: Int): ByteArray {
        val word = text.toByteArray(Charsets.UTF_16LE)
        val spellingSize = 4
        return buffer(11 + spellingSize + 2 + 4 + word.size).apply {
            putInt(2, serial)
            putShort(6, 1)
            put(8, 2)
            putShort(9, spellingSize.toShort())
            position(11 + spellingSize)
            putShort((4 + word.size).toShort())
            putShort(word.size.toShort())
            put(word)
            putShort(0)
        }.array()
    }

    private fun snapshot(records: ByteArray, offsets: IntArray): ByteArray {
        val indexStart = 140
        val indexCapacity = 32
        val wordStart = indexStart + indexCapacity
        val wordCapacity = records.size + 32
        return buffer(wordStart + wordCapacity).apply {
            put("SGPU".toByteArray(Charsets.US_ASCII))
            putInt(4, 40)
            putInt(8, 20160521)
            putInt(16, capacity())
            putInt(56, indexStart)
            putInt(60, indexCapacity)
            putInt(64, offsets.size)
            putInt(68, wordStart)
            putInt(72, wordCapacity)
            putInt(76, records.size)
            position(indexStart)
            offsets.forEach { putInt(it) }
            position(wordStart)
            put(records)
        }.array()
    }

    private fun buffer(size: Int) = ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN)
}
