package io.mo.xatype.dict

import java.io.File
import java.security.MessageDigest

internal interface EditableUserWordEngine : UserWordEngine {
    fun learnWord(word: String)
    fun deleteWord(word: String)
}

/** Reads, migrates and edits the host user dictionary. */
internal class DictionaryMigration(private val engine: EditableUserWordEngine, private val workDir: File) {
    enum class Action { READ, IMPORT, ADD, DELETE }
    enum class Stage { CHECKING, IMPORTING, RESTORING, SAVING, VERIFYING }
    data class Progress(val stage: Stage, val done: Int = 0, val total: Int = 0)

    data class Result(
        val words: Set<String>,
        val message: String,
        val before: Int,
        val planned: Int = 0,
        val added: Int = 0,
        val missing: Int = 0,
        val lost: Int = 0,
        val ok: Boolean = false,
    )

    fun read(): Result {
        val words = current()
        return Result(words, "已读取小爱当前记忆词库", words.size, ok = true)
    }

    fun edit(action: Action, word: String, active: () -> Boolean): Result {
        check(action == Action.ADD || action == Action.DELETE)
        val before = current()
        val adding = action == Action.ADD
        if (adding) {
            check(isValidNewWord(word)) { "请输入 1–16 个汉字，或 1–32 个英文字母" }
            if (word in before) return Result(before, "该词条已在小爱词库中", before.size, ok = true)
            if (remainingCapacity(before.size) == 0) return Result(before, "小爱词库已达到模块容量上限", before.size)
        } else if (word !in before) {
            return Result(before, "该词条已从小爱词库移除", before.size, ok = true)
        }
        if (!active()) return Result(before, "小爱词库操作已结束，请重新读取", before.size)
        val saved = runCatching {
            if (adding) engine.learnWord(word) else engine.deleteWord(word)
            engine.save()
        }.isSuccess
        val after = current()
        val expected = if (adding) before else before - word
        val lost = expected.count { it !in after }
        val changed = (word in after) == adding
        val message = when {
            lost > 0 -> "校验发现其他词条缺失，请重新读取词库核对"
            !saved -> "小爱词库操作未确认保存，下方显示实际读回结果"
            !changed -> if (adding) "小爱未收录该词条" else "小爱未能删除该词条"
            adding -> "已新增词条「$word」"
            else -> "已删除词条「$word」"
        }
        return Result(after, message, before.size, lost = lost, ok = saved && changed && lost == 0)
    }

    fun import(
        expectedDigest: String,
        requested: List<String>,
        progress: (Progress) -> Unit = {},
        active: () -> Boolean,
    ): Result {
        progress(Progress(Stage.CHECKING))
        val before = current()
        check(requested.size <= TOTAL_LIMIT &&
            requested.distinct().size == requested.size && requested.all(::isValidNewWord)) {
            "迁移候选校验失败，请重新预览"
        }
        if (digest(before) != expectedDigest) {
            return Result(before, "小爱词库在预览后发生变化。已刷新，请重新确认导入", before.size)
        }
        val planned = requested.filterNot { it in before }
        if (planned.isEmpty()) return Result(before, "这些词条已在小爱词库中", before.size, ok = true)
        val room = remainingCapacity(before.size)
        if (planned.size > room) {
            return Result(before, "小爱现有 ${before.size} 条，迁移上限 $TOTAL_LIMIT 条，剩余 $room 条，本次申请 ${planned.size} 条。", before.size)
        }
        check(workDir.isDirectory || workDir.mkdirs()) { "无法准备导入文件" }
        val file = File.createTempFile("migration-", ".txt", workDir)
        val attempted = linkedSetOf<String>()
        var stopped: String? = null
        var verified = 0
        var currentWords = before

        fun tryBatch(batch: List<String>, isRetry: Boolean = false) {
            if (stopped != null) return
            val pending = batch.filterNot { it in currentWords }
            if (pending.isEmpty()) return
            if (!active()) {
                stopped = "导入请求已结束"
                return
            }
            attempted += pending
            // Even a failed call can commit some words. Retry only what is absent.
            runCatching { write(file, pending) }
            currentWords = current()
            if (!currentWords.containsAll(before)) {
                val lost = before.filterNot { it in currentWords }
                progress(Progress(Stage.RESTORING, total = planned.size))
                runCatching { engine.delete(attempted.filter { it in currentWords }) }
                lost.filter(::isValidNewWord).chunked(BATCH_SIZE).forEach { part ->
                    runCatching { write(file, part) }
                }
                verified = 0
                stopped = "检测到原词被挤出，已停止导入并尝试恢复"
                return
            }
            val count = attempted.count { it in currentWords }
            if (count != verified) {
                verified = count
                progress(Progress(Stage.IMPORTING, verified, planned.size))
            }
            val missing = pending.filterNot { it in currentWords }
            if (missing.isEmpty()) return
            if (missing.size == 1) {
                if (!isRetry || pending.size > 1) tryBatch(missing, isRetry = true)
                return
            }
            val middle = missing.size / 2
            tryBatch(missing.take(middle), isRetry = true)
            tryBatch(missing.drop(middle), isRetry = true)
        }

        try {
            progress(Progress(Stage.IMPORTING, total = planned.size))
            for (part in planned.chunked(BATCH_SIZE)) {
                tryBatch(part)
                if (stopped != null) break
                if (part.last() != planned.last()) Thread.sleep(75)
            }
            progress(Progress(Stage.SAVING, verified, planned.size))
            val saved = runCatching { engine.save() }.isSuccess
            progress(Progress(Stage.VERIFYING, verified, planned.size))
            val after = current()
            val added = planned.count { it in after }
            val missing = planned.size - added
            val lost = before.count { it !in after }
            val ok = saved && stopped == null && missing == 0 && lost == 0
            val message = when {
                lost > 0 -> "校验发现原有词条有缺失，已停止迁移"
                !saved -> "小爱未能确认保存，请重新读取词库"
                ok -> "导入完成，新增词条和原有词条均已通过校验"
                else -> stopped ?: "导入结束，重试后仍有 $missing 个词未写入"
            }
            return Result(after, message, before.size, planned.size, added, missing, lost, ok)
        } finally {
            file.delete()
        }
    }

    private fun current(): Set<String> {
        val words = checkNotNull(engine.words()) { "小爱词库尚未就绪，请打开小爱拼音键盘" }
        return words.filterTo(LinkedHashSet(words.size + words.size / 3 + 1)) { it.isNotBlank() }
    }

    private fun write(file: File, batch: Collection<String>): Boolean {
        val (bulk, individual) = batch.partition(RimeWordExtractor::isImportable)
        individual.forEach(engine::learnWord)
        if (bulk.isEmpty()) return true
        file.bufferedWriter().use { out ->
            for (word in bulk) {
                out.write(word)
                out.write(" ")
                out.write(OnlineDictStore.WORD_TYPE.toString())
                out.newLine()
            }
        }
        return engine.importFile(file.path) == 0
    }

    companion object {
        private const val BATCH_SIZE = 100
        // The 0.2.1571 host dictionary declares 16,384 entries. Leave space for ongoing learning.
        private const val TOTAL_LIMIT = 14_000

        fun remainingCapacity(currentSize: Int): Int = (TOTAL_LIMIT - currentSize).coerceAtLeast(0)

        fun isValidNewWord(word: String): Boolean {
            if (word.length in 1..32 && word.all { it in 'A'..'Z' || it in 'a'..'z' }) return true
            return word.length in 1..16 && word.all { it in '一'..'鿿' || it in '㐀'..'䶿' || it == '〇' }
        }

        fun digest(words: Set<String>): String {
            val digest = MessageDigest.getInstance("SHA-256")
            for (word in words.sorted()) {
                val bytes = word.toByteArray()
                for (shift in 24 downTo 0 step 8) digest.update((bytes.size ushr shift).toByte())
                digest.update(bytes)
            }
            return digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
        }
    }
}
