package io.mo.xatype.dict

import android.content.Context
import java.nio.ByteBuffer

internal object DoubaoMigrationSource {
    private const val LABEL = "豆包输入法"
    private const val CHANGED = "读取时豆包词库发生变化，请收起豆包键盘后重试"

    fun read(context: Context): MigrationSourcePreview {
        val root = MigrationSourceFiles(context, "com.bytedance.android.doubaoime", LABEL)
        val words = root.locate { dir, options ->
            val base = "$dir/files/.dict/user"
            val command = "cat '$base/usr.dat'"
            val snapshot = root.read(command, DoubaoDictionary.FILE_LIMIT, options, "豆包输入法还没有可读取的本地记忆词库")
            val learned = DoubaoDictionary.read(snapshot)
            if (learned.isEmpty()) return@locate learned
            val database = "$base/engine_storage.leveldb"
            val deleted = DoubaoDeletedWords.read(
                candidates = learned.mapTo(HashSet()) { it.text },
                files = { file, limit ->
                    check(file.matches(MigrationLevelDb.FILE_NAME))
                    root.read("cat '$database/$file'", limit, options, CHANGED)
                },
                names = {
                    root.read("ls -1 '$database'", 65_536, options, CHANGED).decodeToString().lineSequence()
                        .filter { it.matches(MigrationLevelDb.FILE_NAME) }.toList()
                },
            )
            check(snapshot.contentEquals(root.read(command, DoubaoDictionary.FILE_LIMIT, options, CHANGED))) { CHANGED }
            learned.filterNot { it.text in deleted }
        }
        return MigrationSourcePreview.prepare(context, words)
    }
}

internal object DoubaoDeletedWords {
    // Engine storage module 1002 holds hidden candidates. Its active generation is big-endian.
    private val GENERATION_KEY = "\u0000/module/\u0003\u00ea/active_generation".toByteArray(Charsets.ISO_8859_1)
    private data class Entry(val sequence: Long, val present: Boolean)

    fun read(
        candidates: Set<String>,
        files: (String, Int) -> ByteArray,
        names: () -> List<String>,
    ): Set<String> {
        var generation: Int? = null
        var generationSequence = -1L
        val records = HashMap<Pair<Int, String>, Entry>()
        MigrationLevelDb("豆包词库").read(files, names) { key, sequence, value ->
            if (key.contentEquals(GENERATION_KEY)) {
                if (sequence > generationSequence) {
                    check(value == null || value.size == 4) { "豆包隐藏词条索引无效" }
                    generation = value?.let { ByteBuffer.wrap(it).int }
                    generationSequence = sequence
                }
            } else if (key.size > 8 && key[0] == 0x10.toByte() && key[1] == 3.toByte() &&
                key[2] == 0xea.toByte() && key[7] == '/'.code.toByte()) {
                val word = key.decodeToString(8)
                if (word in candidates) {
                    val id = ByteBuffer.wrap(key, 3, 4).int to word
                    if (sequence > (records[id]?.sequence ?: -1L)) records[id] = Entry(sequence, value != null)
                }
            }
        }
        return records.entries.filter { (key, entry) -> key.first == generation && entry.present }
            .mapTo(HashSet()) { it.key.second }
    }
}
