package io.mo.xatype.dict

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.HexFormat
import java.util.zip.CRC32C

class DictionaryMigrationTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test fun textBackupMergesSingleLongAndEnglishWordsWithoutDeletingExistingWords() {
        val words = setOf("已有", "字", "小爱记忆词库迁移", "Android", "新词")
        val preview = DictionaryText.read(DictionaryText.encode(words).inputStream())
        val engine = Engine("已有", "保留")
        val result = DictionaryMigration(engine, temporary.root).import(
            DictionaryMigration.digest(engine.data), preview.candidates.map { it.text },
        ) { true }
        assertTrue(result.ok)
        assertEquals(4, result.added)
        assertEquals(words + "保留", result.words)
        assertEquals(1, engine.imports)
    }

    @Test fun textPreviewCountsDuplicatesAndInvalidLines() {
        val preview = DictionaryText.read("\uFEFF 词条\r\n\r\n词条\n123\nHello\n".byteInputStream())
        assertEquals(listOf("词条", "Hello"), preview.candidates.map { it.text })
        assertEquals(4, preview.sourceCount)
        assertEquals(1, preview.unsupportedCount)
        assertEquals(1, preview.duplicateCount)
    }

    @Test fun refusesEmptyBackupAndInvalidFiles() {
        assertThrows(IllegalArgumentException::class.java) { DictionaryText.encode(emptySet()) }
        assertThrows(IllegalArgumentException::class.java) { DictionaryText.read("  ".byteInputStream()) }
        assertThrows(IllegalStateException::class.java) { DictionaryText.read(byteArrayOf(-1).inputStream()) }
        assertThrows(IllegalArgumentException::class.java) {
            DictionaryText.read(ByteArray(4 * 1024 * 1024 + 1).inputStream())
        }
    }

    @Test fun stalePreviewNeverWrites() {
        val engine = Engine("原有词")
        val result = DictionaryMigration(engine, temporary.root).import(
            DictionaryMigration.digest(emptySet()), listOf("新词条"),
        ) { true }
        assertFalse(result.ok)
        assertEquals(setOf("原有词"), result.words)
        assertEquals(0, engine.imports)
    }

    @Test fun manuallyAddsAndDeletesOneWordUsingTheCurrentHostDictionary() {
        val engine = Engine("原有词", "已有术语")
        val migration = DictionaryMigration(engine, temporary.root)
        val added = migration.edit(DictionaryMigration.Action.ADD, "新增测试") { true }
        assertTrue(added.ok)
        assertEquals(setOf("原有词", "已有术语", "新增测试"), added.words)

        val duplicate = migration.edit(DictionaryMigration.Action.ADD, "新增测试") { true }
        assertTrue(duplicate.ok)
        assertEquals(1, engine.saves)
        val deleted = migration.edit(DictionaryMigration.Action.DELETE, "原有词") { true }
        assertTrue(deleted.ok)
        assertEquals(setOf("已有术语", "新增测试"), deleted.words)
        assertEquals(2, engine.saves)
        assertEquals(0, engine.imports)
    }

    @Test fun manualEditRejectsUnsupportedInputAndAnInactiveRequest() {
        val engine = Engine("原有词")
        val migration = DictionaryMigration(engine, temporary.root)
        assertThrows(IllegalStateException::class.java) {
            migration.edit(DictionaryMigration.Action.ADD, "带 空格") { true }
        }
        assertFalse(migration.edit(DictionaryMigration.Action.DELETE, "原有词") { false }.ok)
        assertEquals(setOf("原有词"), engine.data)
        assertEquals(0, engine.saves)
    }

    @Test fun readsBackImportAndLeavesExistingWordsInPlace() {
        val engine = Engine("原有词")
        val result = DictionaryMigration(engine, temporary.root).import(
            DictionaryMigration.digest(engine.data), listOf("原有词", "新增词"),
        ) { true }
        assertTrue(result.ok)
        assertEquals(setOf("原有词", "新增词"), result.words)
        assertEquals(1, result.planned)
        assertEquals(1, result.added)
        assertEquals(0, result.lost)
        assertEquals(1, engine.saves)
        assertTrue(temporary.root.listFiles().orEmpty().isEmpty())
    }

    @Test fun rejectsOneWordWithoutBlockingLaterBatches() {
        val words = List(101) { "测试词" + (0x4e00 + it).toChar() }
        val engine = Engine("原有词").apply {
            onImport = { batch -> check(words.first() !in batch) }
        }
        val result = DictionaryMigration(engine, temporary.root).import(
            DictionaryMigration.digest(engine.data), words,
        ) { true }
        assertFalse(result.ok)
        assertEquals(100, result.added)
        assertEquals(1, result.missing)
        assertEquals(words.drop(1).toSet() + "原有词", result.words)
        assertTrue("重试" in result.message)
        assertTrue(engine.imports < 20)
    }

    @Test fun retriesOnlyMissingWordsAfterPartialFailure() {
        val engine = Engine("原有词")
        val batches = mutableListOf<List<String>>()
        engine.onImport = { batch ->
            batches.add(batch)
            if (batches.size == 1) {
                engine.data.add(batch.first())
                error("partial")
            }
        }
        val words = listOf("新增词", "另一个词")
        val result = DictionaryMigration(engine, temporary.root).import(
            DictionaryMigration.digest(engine.data), words,
        ) { true }
        assertTrue(result.ok)
        assertEquals(listOf(words, words.takeLast(1)), batches)
    }

    @Test fun cancellationStopsBeforeRetry() {
        val engine = Engine("原有词").apply { onImport = { error("failed") } }
        val result = DictionaryMigration(engine, temporary.root).import(
            DictionaryMigration.digest(engine.data), listOf("新增词", "另一个词"),
        ) { engine.imports == 0 }
        assertFalse(result.ok)
        assertEquals(1, engine.imports)
        assertEquals(setOf("原有词"), result.words)
    }

    @Test fun evictionDuringRetryRestoresAndStopsBeforeNextHalf() {
        val engine = Engine("原有词")
        engine.onImport = {
            if (engine.imports == 1) error("failed")
            if (engine.imports == 2) engine.data.remove("原有词")
        }
        val result = DictionaryMigration(engine, temporary.root).import(
            DictionaryMigration.digest(engine.data), listOf("新增词", "另一个词"),
        ) { true }
        assertFalse(result.ok)
        assertEquals(3, engine.imports)
        assertEquals(setOf("原有词"), result.words)
    }

    @Test fun namesPartialWritesAndDetectsMissingOriginalWords() {
        val engine = Engine("原有词").apply { dropOriginal = true }
        val progress = mutableListOf<DictionaryMigration.Progress>()
        val result = DictionaryMigration(engine, temporary.root).import(
            DictionaryMigration.digest(engine.data), listOf("新增词", "另一个词"),
            progress = progress::add,
        ) { true }
        assertFalse(result.ok)
        assertEquals(2, result.planned)
        assertEquals(2, result.missing)
        assertEquals(setOf("原有词"), result.words)
        assertEquals(0, result.lost)
        assertTrue(progress.any { it.stage == DictionaryMigration.Stage.RESTORING })
        assertEquals(0, progress.last().done)
    }

    @Test fun progressReportsVerifiedBatchesBeforeSavingAndFinalVerification() {
        val engine = Engine("原有词")
        val words = List(205) { "测试词" + (0x4e00 + it).toChar() }
        val progress = mutableListOf<DictionaryMigration.Progress>()
        val result = DictionaryMigration(engine, temporary.root).import(
            DictionaryMigration.digest(engine.data),
            words,
            progress = { update ->
                if (update.stage == DictionaryMigration.Stage.IMPORTING) {
                    assertEquals(update.done, words.count { it in engine.data })
                }
                if (update.stage == DictionaryMigration.Stage.SAVING) assertEquals(0, engine.saves)
                if (update.stage == DictionaryMigration.Stage.VERIFYING) assertEquals(1, engine.saves)
                progress += update
            },
        ) { true }

        assertTrue(result.ok)
        assertEquals(DictionaryMigration.Progress(DictionaryMigration.Stage.CHECKING), progress.first())
        val batches = progress.filter { it.stage == DictionaryMigration.Stage.IMPORTING }
        assertEquals(listOf(0, 100, 200, 205), batches.map { it.done })
        assertTrue(batches.all { it.total == 205 })
        assertEquals(DictionaryMigration.Progress(DictionaryMigration.Stage.VERIFYING, 205, 205), progress.last())
    }

    @Test fun migrationAllowsFourteenThousandWordsAndRejectsOverflowBeforeWriting() {
        val existing = Array(13_999) { "词" + (0x4e00 + it).toChar() }
        val engine = Engine(*existing)
        val migration = DictionaryMigration(engine, temporary.root)
        val digest = DictionaryMigration.digest(engine.data)

        assertEquals(2_201, DictionaryMigration.remainingCapacity(11_799))
        val overflow = migration.import(digest, listOf("新增词", "另一个词")) { true }
        assertFalse(overflow.ok)
        assertEquals(0, engine.imports)

        val withinLimit = migration.import(digest, listOf("新增词")) { true }
        assertTrue(withinLimit.ok)
        assertEquals(14_000, withinLimit.words.size)
        assertEquals(0, withinLimit.lost)
        assertEquals(0, DictionaryMigration.remainingCapacity(withinLimit.words.size))
    }

    @Test fun deduplicatesAndFiltersCommonAndUnsupportedWords() {
        fun word(text: String) = MigrationSourceWord(text, "mock", 3)
        val preview = MigrationSourcePreview.filter(
            listOf("的", "的吗", "普通", "词库样本", "词库样本", "超出允许的长度限制").map(::word), setOf("普通"),
        )
        assertEquals(3, preview.commonCount)
        assertEquals(1, preview.unsupportedCount)
        assertEquals(1, preview.duplicateCount)
        assertEquals(listOf("词库样本"), preview.candidates.map { it.text })
    }

    @Test fun readsLiveLevelDbWordsAndRejectsCorruptOrChangingSnapshots() {
        val old = pair("jiu,ci", "旧词样本")
        val active = pair("xin,ci", "新词样本")
        val value = ByteArray(65).apply { this[0] = 1; this[1] = 42 }
        val batch = record(little(12, 8) + little(3, 4) +
            byteArrayOf(1) + prefix(old) + prefix(value) +
            byteArrayOf(1) + prefix(active) + prefix(value) +
            byteArrayOf(0) + prefix(old))
        val files = mapOf(
            "CURRENT" to "MANIFEST-000001\n".toByteArray(),
            "MANIFEST-000001" to record(byteArrayOf(2, 3)),
            "000003.log" to batch,
            "000002.log" to byteArrayOf(99), // A stale WAL must be ignored.
        )
        val words = WeTypeDictionary.read({ name, _ -> files.getValue(name) }, { files.keys.toList() })
        assertEquals(listOf(WeTypeDictionary.Word("新词样本", "xin ci", 42, 13)), words)
        val damaged = batch.clone().apply { this[lastIndex] = 0 }
        assertThrows(IllegalStateException::class.java) {
            WeTypeDictionary.read({ name, _ -> if (name == "000003.log") damaged else files.getValue(name) },
                { files.keys.toList() })
        }
        var currentReads = 0
        assertThrows(IllegalStateException::class.java) {
            WeTypeDictionary.read({ name, _ ->
                if (name == "CURRENT" && ++currentReads == 2) "MANIFEST-000002\n".toByteArray()
                else files.getValue(name)
            }, { files.keys.toList() })
        }
        val changedBatch = record(little(12, 8) + little(3, 4) +
            byteArrayOf(1) + prefix(old) + prefix(value) +
            byteArrayOf(1) + prefix(active) + prefix(value.clone().apply { this[1] = 43 }) +
            byteArrayOf(0) + prefix(old))
        assertEquals(batch.size, changedBatch.size)
        var logReads = 0
        assertThrows(IllegalStateException::class.java) {
            WeTypeDictionary.read({ name, _ ->
                if (name == "000003.log" && ++logReads == 2) changedBatch else files.getValue(name)
            }, { files.keys.toList() })
        }
    }

    @Test fun readsIndexedDoubaoWordsAndRejectsTruncatedRecords() {
        // Two synthetic words entered on Doubao 1.5.9. The index order differs from the word ranking.
        val records = HexFormat.of().parseHex(
            "03000000030000007617186b00000000080086019a002a00620117000b00bb997958b918f898993a98040007ac12f427687b3a" +
                "01000000040000007717186b0000000008009a01d4009a00b90118000c009b1a183999987958b918fb990400058256ce26367d32",
        )
        val snapshot = ByteBuffer.allocate(204 + 8 + records.size).order(ByteOrder.LITTLE_ENDIAN)
        snapshot.putInt(0, 12001).putInt(4, 20230630).putInt(8, 64).putInt(12, snapshot.capacity())
        snapshot.putInt(24, 204).putInt(28, 8).putInt(36, 2).putInt(40, 212).putInt(48, records.size)
        snapshot.position(204)
        snapshot.putInt(51).putInt(0).put(records)
        assertEquals(listOf(
            MigrationSourceWord("星河白塔", "xinghebaita", 3),
            MigrationSourceWord("月亮盒子", "yuelianghezi", 1),
        ), DoubaoDictionary.read(snapshot.array()))
        snapshot.putInt(48, records.size - 1)
        assertThrows(IllegalStateException::class.java) { DoubaoDictionary.read(snapshot.array()) }
    }

    @Test fun excludesOnlyCurrentlyHiddenDoubaoCandidatesFromTheActiveGeneration() {
        val generation = byteArrayOf(0) + "/module/".toByteArray() + byteArrayOf(3, 0xea.toByte()) +
            "/active_generation".toByteArray()
        fun candidate(word: String, id: Byte = 1, module: Int = 0xea) =
            byteArrayOf(0x10, 3, module.toByte(), 0, 0, 0, id, '/'.code.toByte()) + word.toByteArray()
        fun put(key: ByteArray, value: ByteArray = byteArrayOf(1)) = byteArrayOf(1) + prefix(key) + prefix(value)
        val restored = candidate("恢复词条")
        val wal = record(little(1, 8) + little(6, 4) +
            put(generation, byteArrayOf(0, 0, 0, 1)) + put(candidate("隐藏词条")) + put(restored) +
            byteArrayOf(0) + prefix(restored) + put(candidate("旧版词条", id = 2)) +
            put(candidate("置顶词条", module = 0xe9)))
        val files = mapOf(
            "CURRENT" to "MANIFEST-000001\n".toByteArray(),
            "MANIFEST-000001" to record(byteArrayOf(2, 3)),
            "000003.log" to wal,
        )
        assertEquals(setOf("隐藏词条"), DoubaoDeletedWords.read(
            setOf("隐藏词条", "恢复词条", "旧版词条", "置顶词条"),
            { name, _ -> files.getValue(name) }, { files.keys.toList() },
        ))
    }

    private fun pair(spelling: String, word: String) =
        "!u_d_v_p!".toByteArray() + spelling.toByteArray() + byteArrayOf(1) + word.toByteArray()

    private fun little(value: Long, bytes: Int) = ByteArray(bytes) { (value ushr (it * 8)).toByte() }

    private fun prefix(bytes: ByteArray): ByteArray {
        check(bytes.size < 128)
        return byteArrayOf(bytes.size.toByte()) + bytes
    }

    private fun record(payload: ByteArray): ByteArray {
        val typed = byteArrayOf(1) + payload
        val checksum = CRC32C().apply { update(typed) }
        val masked = Integer.rotateRight(checksum.value.toInt(), 15) + 0xa282ead8u.toInt()
        return ByteArrayOutputStream().apply {
            write(little(masked.toUInt().toLong(), 4))
            write(little(payload.size.toLong(), 2))
            write(typed)
        }.toByteArray()
    }

    private class Engine(vararg words: String) : EditableUserWordEngine {
        val data = words.toMutableSet()
        var imports = 0
        var saves = 0
        var onImport: (List<String>) -> Unit = {}
        var dropOriginal = false
        override fun words() = data.toList()
        override fun importFile(path: String): Int {
            val batch = File(path).readLines().map { it.substringBefore(' ') }
            imports++
            onImport(batch)
            data.addAll(batch)
            if (dropOriginal && imports == 1) data.remove("原有词")
            return 0
        }
        override fun delete(words: List<String>) { data.removeAll(words.toSet()) }
        override fun learnWord(word: String) { data.add(word) }
        override fun deleteWord(word: String) { data.remove(word) }
        override fun save() { saves++ }
    }
}
