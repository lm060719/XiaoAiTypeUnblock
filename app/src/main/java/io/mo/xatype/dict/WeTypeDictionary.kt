package io.mo.xatype.dict

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.CodingErrorAction

/** Reads the Android WeType v5 LevelDB without opening or repairing the source database. */
internal object WeTypeDictionary {
    data class Word(val text: String, val pinyin: String, val count: Long?, val sequence: Long)
    private data class Record(val sequence: Long, val value: ByteArray?)

    fun read(files: (String, Int) -> ByteArray, names: () -> List<String>): List<Word> {
        val records = HashMap<Pair<String, String>, Record>()
        val textDecoder = Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
        fun update(key: ByteArray, sequence: Long, value: ByteArray?) {
            if (!key.startsWith(PREFIX)) return
            val separator = key.indexOf(1)
            check(separator > PREFIX.size && separator < key.lastIndex) { "微信词条编码无效" }
            val pinyin = String(key, PREFIX.size, separator - PREFIX.size, Charsets.US_ASCII)
                .replace(',', ' ').replace('’', ' ').replace('\'', ' ').lowercase()
            check(pinyin.matches(PINYIN)) { "微信词条拼音编码无效" }
            val word = textDecoder.decode(ByteBuffer.wrap(key, separator + 1, key.lastIndex - separator)).toString()
            val pair = word to pinyin
            if ((records[pair]?.sequence ?: -1L) < sequence) records[pair] = Record(sequence, value)
            check(records.size <= 150_000) { "微信用户词数量超出读取范围" }
        }
        MigrationLevelDb("微信词库").read(files, names, ::update)
        return records.mapNotNull { (key, record) ->
            val value = record.value ?: return@mapNotNull null
            // In the tested Android release this is the first counter, whose exact semantics are unknown.
            val count = if (value.size == 65 && value[0] == 1.toByte()) {
                ByteBuffer.wrap(value, 1, 4).order(ByteOrder.LITTLE_ENDIAN).int.toUInt().toLong()
            } else null
            Word(key.first, key.second, count, record.sequence)
        }.sortedWith(compareByDescending<Word> { it.count ?: -1L }.thenByDescending { it.sequence }
            .thenBy { it.text }.thenBy { it.pinyin })
    }

    private fun ByteArray.startsWith(prefix: ByteArray) =
        size >= prefix.size && prefix.indices.all { this[it] == prefix[it] }

    private val PREFIX = "!u_d_v_p!".toByteArray()
    private val PINYIN = Regex("[a-z]+(?: [a-z]+)*")
}
