package io.mo.xatype.language

import java.io.DataOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.channels.FileChannel

/** Immutable mapped index. Offsets are absolute, zero terminates a collision chain. */
internal class JapaneseDictionary private constructor(private val bytes: ByteBuffer) {
    private data class Word(val text: String, val left: Int, val right: Int, val cost: Int)
    private data class Path(val text: String, val right: Int, val score: Int)

    private fun transition(right: Int, left: Int) =
        bytes.getShort(4 + 2 * (right * SIZE + left)).toInt()

    private fun words(key: ByteArray): List<Word> = buildList {
        var pos = bytes.getInt(TABLE + 4 * bucket(key))
        // Records only link backwards, even if the cache was damaged after installation.
        var upper = bytes.limit()
        while (pos != 0) {
            require(pos in DATA until upper)
            upper = pos
            if (bytes.get(pos + 10).toInt() == key.size &&
                key.indices.all { bytes.get(pos + 12 + it) == key[it] }) {
                val text = ByteArray(bytes.get(pos + 11).toInt())
                bytes.duplicate().apply { position(pos + 12 + key.size); get(text) }
                add(Word(String(text, Charsets.UTF_8), bytes.getShort(pos + 4).toInt(),
                    bytes.getShort(pos + 6).toInt(), bytes.getShort(pos + 8).toInt()))
            }
            pos = bytes.getInt(pos)
        }
    }

    /** Each session keeps only its own prefix beams. A new syllable needs at most 33 lookups. */
    inner class Decoder {
        private var previous = ""
        private val beams = mutableListOf(listOf(Path("", 0, 0)))
        private val results = mutableListOf(emptyList<String>())

        fun reset() {
            previous = ""
            beams.subList(1, beams.size).clear()
            results.subList(1, results.size).clear()
        }

        fun convert(kana: String): List<String> {
            val shared = previous.commonPrefixWith(kana).length
            beams.subList(shared + 1, beams.size).clear()
            results.subList(shared + 1, results.size).clear()
            previous = kana.take(shared)
            for (end in shared + 1..kana.length) {
                val paths = mutableListOf<Path>()
                for (start in maxOf(0, end - 33) until end) {
                    val beam = beams[start]
                    val spelling = kana.substring(start, end)
                    for (word in words(spelling.toByteArray()).sortedBy { it.cost }.take(64)) {
                        val best = beam.minBy { it.score + transition(it.right, word.left) }
                        paths.add(Path(best.text + word.text, word.right,
                            best.score + transition(best.right, word.left) + word.cost))
                    }
                    if (end == start + 1) {
                        val best = beam.first()
                        paths.add(Path(best.text + spelling, 0, best.score + 14500))
                    }
                }
                beams.add(paths.sortedBy { it.score }.distinctBy { it.text to it.right }.take(12))
                results.add(paths.sortedBy { it.score + transition(it.right, 0) }
                    .map { it.text }.distinct().take(40))
                previous = kana.take(end)
            }
            return results.last()
        }
    }

    companion object {
        private const val SIZE = 2672
        private const val MAGIC = 0x584A4101
        private const val TABLE = 4 + SIZE * SIZE * 2
        private const val BUCKETS = 1 shl 20
        private const val DATA = TABLE + BUCKETS * 4

        private fun bucket(key: ByteArray, length: Int = key.size): Int {
            var hash = 1
            for (i in 0 until length) hash = 31 * hash + key[i]
            return (hash xor (hash ushr 16)) and (BUCKETS - 1)
        }

        /** Verify every chain and transition index before publishing a new dictionary revision. */
        fun validate(file: File) {
            val heads = IntArray(BUCKETS)
            val buffer = ByteArray(127)
            java.io.DataInputStream(file.inputStream().buffered(131072)).use { input ->
                require(input.readInt() == MAGIC)
                input.skipFully(TABLE - 4)
                val table = IntArray(BUCKETS) { input.readInt() }
                var pos = DATA
                val length = file.length()
                require(length > pos)
                while (pos < length) {
                    val previous = input.readInt()
                    repeat(2) { require(input.readUnsignedShort() < SIZE) }
                    require(input.readShort() >= 0)
                    val key = input.readUnsignedByte()
                    val text = input.readUnsignedByte()
                    require(key in 1..127 && text in 1..127)
                    input.readFully(buffer, 0, key)
                    val slot = bucket(buffer, key)
                    require(previous == heads[slot])
                    heads[slot] = pos
                    input.readFully(buffer, 0, text)
                    pos += 12 + key + text
                }
                require(table.contentEquals(heads))
            }
        }

        private fun java.io.DataInputStream.skipFully(size: Int) {
            var left = size
            while (left > 0) {
                val skipped = skipBytes(left)
                require(skipped > 0)
                left -= skipped
            }
        }

        // Only open files verified against the release digest before atomic installation.
        fun open(file: File): JapaneseDictionary = file.inputStream().channel.use { channel ->
            val data = channel.map(FileChannel.MapMode.READ_ONLY, 0, channel.size())
            require(data.limit() > DATA && data.getInt(0) == MAGIC)
            JapaneseDictionary(data)
        }

        /** Build a reproducible pack without retaining a million JVM objects in the installer. */
        fun compile(directory: File, destination: File, progress: (Int) -> Unit) {
            val heads = IntArray(BUCKETS)
            DataOutputStream(destination.outputStream().buffered(128 * 1024)).use { out ->
                out.writeInt(MAGIC)
                File(directory, "connection_single_column.txt").bufferedReader().use { input ->
                    require(input.readLine().toInt() == SIZE)
                    repeat(SIZE * SIZE) { out.writeShort(input.readLine().toInt()) }
                    require(input.readLine() == null)
                }
                out.write(ByteArray(BUCKETS * 4))
                repeat(10) { index ->
                    progress(index)
                    File(directory, "dictionary0$index.txt").forEachLine { row ->
                        val parts = row.split('\t')
                        val key = parts[0].toByteArray()
                        val value = parts[4].toByteArray()
                        val slot = bucket(key)
                        val offset = out.size()
                        out.writeInt(heads[slot])
                        heads[slot] = offset
                        for (i in 1..3) out.writeShort(parts[i].toInt())
                        out.writeByte(key.size)
                        out.writeByte(value.size)
                        out.write(key)
                        out.write(value)
                    }
                }
            }
            RandomAccessFile(destination, "rw").use { file ->
                file.seek(TABLE.toLong())
                val buffer = ByteBuffer.allocate(BUCKETS * 4)
                buffer.asIntBuffer().put(heads)
                file.write(buffer.array())
                file.fd.sync()
            }
        }
    }
}
