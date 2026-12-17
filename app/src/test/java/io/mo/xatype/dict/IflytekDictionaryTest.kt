package io.mo.xatype.dict

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.CRC32

class IflytekDictionaryTest {
    private val symbols = buffer(24).apply {
        putInt(0x0a6d7973).putInt(16).putInt(3)
        putInt(0).putInt('星'.code).putInt('河'.code)
    }.array()
    private val record = byteArrayOf(1, 13, 10, 4, 1, 0, 2, 0, 16, 6, 24, 2, 32, 0xb9.toByte(), 96)

    @Test
    fun groupsRepeatedSelectionsAndIgnoresUncommittedTail() {
        val reverse = record.copyOf().apply { this[4] = 2; this[6] = 1 }
        assertEquals(listOf(MigrationSourceWord("星河", count = 2), MigrationSourceWord("河星", count = 1)),
            read(reverse + record + record))
        assertEquals(emptyList<MigrationSourceWord>(), read(byteArrayOf()))
    }

    @Test
    fun rejectsBrokenSnapshotsAndUnknownSymbols() {
        assertThrows(IllegalStateException::class.java) { read(record, badCrc = true) }
        assertThrows(IllegalStateException::class.java) { read(record.copyOf(12)) }
        assertThrows(IllegalStateException::class.java) { read(record.copyOf().apply { this[4] = 3 }) }
        assertThrows(IllegalStateException::class.java) { read(record.copyOf().apply { this[3] = 5 }) }
        assertThrows(IllegalStateException::class.java) { read(byteArrayOf(1, 1, -1)) }
        symbols[0] = 0
        assertThrows(IllegalStateException::class.java) { read(record) }
    }

    private fun read(payload: ByteArray, badCrc: Boolean = false): List<MigrationSourceWord> {
        val data = buffer(4096).putLong(payload.size.toLong()).put(payload).put(record)
        val crc = CRC32().apply { update(payload) }
        val checksum = buffer(4).putInt(if (badCrc) 0 else crc.value.toInt())
        return IflytekDictionary.read(data.array(), checksum.array(), symbols)
    }

    private fun buffer(size: Int) = ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN)
}
