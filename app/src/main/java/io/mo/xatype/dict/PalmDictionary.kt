package io.mo.xatype.dict

import java.nio.ByteBuffer
import java.nio.ByteOrder

internal object PalmDictionary {
    const val FILE_LIMIT = 4 * 1024 * 1024
    const val UNSUPPORTED = "当前手心输入法的词库格式暂不支持"

    // The engine contains NUL-separated syllables, then
    // (UTF-16 character, syllable ID) pairs indexed by the dictionary's character IDs.
    private const val SYLLABLE_BYTES = 0x6dd
    private const val HAN_COUNT = 0x7d1a
    const val TABLE_SIZE = SYLLABLE_BYTES + HAN_COUNT * 4

    private const val PIDIC_MAGIC = 0x00540046
    private const val PIDIC_FORMAT = 0x00010002
    private const val SECTION_HEADER_SIZE = 12
    private const val GROUP_COUNT = 32

    private enum class Pool(
        val wordsId: Int,
        val groupsId: Int,
        val stride: Int,
        val countOffset: Int,
        val startOffset: Int,
    ) {
        LEARNED(0x01, 0x02, 16, 0, 8),
        DELETED(0x24, 0x25, 12, 8, 0),
    }

    private data class Section(val start: Int, val size: Int)
    private data class WordGroup(val length: Int, val start: Int, val count: Int)

    fun read(bytes: ByteArray, engineTable: () -> ByteArray): List<MigrationSourceWord> {
        val dict = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        check(bytes.size == FILE_LIMIT && dict.getInt(0) == PIDIC_MAGIC && dict.getInt(4) == bytes.size &&
            dict.getInt(0x24) == PIDIC_FORMAT) { UNSUPPORTED }
        val sections = sections(dict)
        val learned = groups(dict, sections, Pool.LEARNED)
        val deleted = groups(dict, sections, Pool.DELETED)
        if (learned.all { it.count == 0 }) return emptyList()

        val table = engineTable()
        check(table.size == TABLE_SIZE) { UNSUPPORTED }
        val han = ByteBuffer.wrap(table).order(ByteOrder.LITTLE_ENDIAN)
        val syllables = table.decodeToString(0, SYLLABLE_BYTES).trimEnd('\u0000').split('\u0000')
        val deletedTexts = decode(dict, deleted, han, syllables).mapTo(HashSet()) { it.text }
        return decode(dict, learned, han, syllables).filterNot { it.text in deletedTexts }.toList()
    }

    private fun sections(dict: ByteBuffer): Map<Int, Section> {
        val count = dict.getInt(8)
        val directory = dict.getInt(12)
        val payload = dict.getInt(16)
        check(count in 1..32 && payload in 0x34..dict.limit() &&
            directory in 0x28..(payload - count * SECTION_HEADER_SIZE)) { UNSUPPORTED }
        val sections = HashMap<Int, Section>()
        for (index in 0 until count) {
            val position = directory + index * SECTION_HEADER_SIZE
            val type = dict.getInt(position)
            val offset = dict.getInt(position + 4)
            val size = dict.getInt(position + 8)
            check(offset in 0..(dict.limit() - payload) && size in 0..(dict.limit() - payload - offset) &&
                sections.put(type, Section(payload + offset, size)) == null) { UNSUPPORTED }
        }
        return sections
    }

    private fun groups(dict: ByteBuffer, sections: Map<Int, Section>, format: Pool): List<WordGroup> {
        val groups = checkNotNull(sections[format.groupsId]) { UNSUPPORTED }
        val words = checkNotNull(sections[format.wordsId]) { UNSUPPORTED }
        check(groups.size >= GROUP_COUNT * format.stride) { UNSUPPORTED }
        var nextOffset = 0
        return List(GROUP_COUNT) { index ->
            val offset = groups.start + index * format.stride
            val count = dict.getInt(offset + format.countOffset)
            val capacity = dict.getInt(offset + 4)
            val start = dict.getInt(offset + format.startOffset)
            val length = index + 1
            check(start == nextOffset && count in 0..capacity &&
                capacity <= (words.size / 2 - start) / length) { UNSUPPORTED }
            nextOffset = start + capacity * length
            WordGroup(length, words.start + start * 2, count)
        }
    }

    private fun decode(
        dict: ByteBuffer,
        groups: List<WordGroup>,
        han: ByteBuffer,
        syllables: List<String>,
    ): Sequence<MigrationSourceWord> = sequence {
        for (group in groups) {
            for (index in 0 until group.count) {
                val start = group.start + index * group.length * 2
                val chars = CharArray(group.length)
                val pinyin = ArrayList<String>(group.length)
                for (letter in chars.indices) {
                    val id = dict.getChar(start + letter * 2).code
                    if (id !in 1 until HAN_COUNT) break
                    val row = SYLLABLE_BYTES + id * 4
                    chars[letter] = han.getChar(row)
                    syllables.getOrNull(han.getChar(row + 2).code - 2)?.let(pinyin::add)
                }
                if ('\u0000' in chars) continue
                yield(MigrationSourceWord(chars.concatToString(), if (pinyin.size == chars.size) pinyin.joinToString(" ") else ""))
            }
        }
    }
}
