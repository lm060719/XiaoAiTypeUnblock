package io.mo.xatype.dict

import android.content.Context
import android.os.Bundle
import android.os.SystemClock
import io.mo.xatype.BuildConfig
import io.mo.xatype.provider.OnlineDictContentProvider
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.util.UUID
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/** One explicit request at a time. Private word lists stay in memory in the module process. */
internal object MigrationMailbox {
    data class Request(
        val id: String,
        val action: DictionaryMigration.Action,
        val digest: String?,
        val words: List<String>,
    )
    data class Status(
        val request: Request,
        val claimed: Boolean = false,
        val progress: DictionaryMigration.Progress? = null,
        val result: DictionaryMigration.Result? = null,
        val error: String? = null,
    )
    private var pending: Status? = null
    private var deadline = 0L

    fun submit(
        context: Context,
        action: DictionaryMigration.Action,
        words: List<String> = emptyList(),
        digest: String? = null,
    ): String {
        val request = Request(UUID.randomUUID().toString(), action, digest, words)
        synchronized(this) {
            val state = status()
            check(state == null || state.result != null || state.error != null) { "小爱词库操作正在进行" }
            pending = Status(request)
            deadline = SystemClock.elapsedRealtime() + QUEUE_TIMEOUT
        }
        context.contentResolver.notifyChange(OnlineDictContentProvider.MIGRATION_URI, null)
        return request.id
    }

    @Synchronized
    fun status(): Status? {
        val state = pending ?: return null
        if (state.result == null && state.error == null && SystemClock.elapsedRealtime() >= deadline) {
            pending = state.copy(request = state.request.copy(words = emptyList()),
                error = if (state.claimed) "小爱未返回结果，请重新读取词库核对"
                else "连接小爱词库超时，请先打开小爱拼音键盘后重试")
        }
        return pending
    }

    @Synchronized
    fun hasPending(): Boolean = status()?.let { !it.claimed && it.error == null } == true

    @Synchronized
    fun claim(hostModuleVersion: Int): Bundle {
        val state = status() ?: return Bundle()
        if (state.claimed || state.error != null) return Bundle()
        if (hostModuleVersion != BuildConfig.VERSION_CODE) {
            pending = state.copy(
                request = state.request.copy(words = emptyList()),
                error = "小爱输入法仍在使用旧版模块。请在 LSPosed 中重新启用本模块，再重启小爱输入法。",
            )
            return Bundle()
        }
        val payload = pack(state.request.words)
        pending = state.copy(claimed = true)
        deadline = SystemClock.elapsedRealtime() + WORK_TIMEOUT
        return Bundle().apply {
            putString("id", state.request.id)
            putString("action", state.request.action.name)
            putString("digest", state.request.digest)
            putByteArray("words", payload)
        }
    }

    @Synchronized
    fun active(id: String?): Boolean {
        val state = status() ?: return false
        return state.request.id == id && state.claimed && state.result == null && state.error == null
    }

    @Synchronized
    fun updateProgress(id: String?, data: Bundle?) {
        val state = status() ?: return
        if (!active(id) || state.request.action != DictionaryMigration.Action.IMPORT || data == null) return
        val stage = DictionaryMigration.Stage.entries.firstOrNull { it.name == data.getString("stage") } ?: return
        val total = data.getInt("total")
        val done = data.getInt("done")
        if (total !in 0..state.request.words.size || done !in 0..total) return
        pending = state.copy(progress = DictionaryMigration.Progress(stage, done, total))
    }

    fun progressPayload(progress: DictionaryMigration.Progress) = Bundle().apply {
        putString("stage", progress.stage.name)
        putInt("done", progress.done)
        putInt("total", progress.total)
    }

    @Synchronized
    fun complete(id: String?, data: Bundle?) {
        val state = status() ?: return
        if (!active(id) || data == null) return
        val error = data.getString("error")
        if (error != null) {
            pending = state.copy(request = state.request.copy(words = emptyList()), error = error)
            return
        }
        val words = unpack(data.getByteArray("words")).toSet()
        pending = state.copy(request = state.request.copy(words = emptyList()), result = DictionaryMigration.Result(
            words, data.getString("message").orEmpty(), data.getInt("before"), data.getInt("planned"),
            data.getInt("added"), data.getInt("missing"), data.getInt("lost"), data.getBoolean("ok"),
        ))
    }

    fun response(result: DictionaryMigration.Result) = Bundle().apply {
        putByteArray("words", pack(result.words.sorted()))
        putString("message", result.message)
        putInt("before", result.before)
        putInt("planned", result.planned)
        putInt("added", result.added)
        putInt("missing", result.missing)
        putInt("lost", result.lost)
        putBoolean("ok", result.ok)
    }

    private fun pack(words: List<String>): ByteArray {
        val bytes = ByteArrayOutputStream()
        DataOutputStream(GZIPOutputStream(bytes)).use { out ->
            out.writeInt(words.size)
            for (word in words) out.writeUTF(word)
        }
        return bytes.toByteArray().also { check(it.size <= 480_000) { "小爱词库过大，无法返回完整词条" } }
    }

    fun unpack(bytes: ByteArray?): List<String> = DataInputStream(GZIPInputStream(
        ByteArrayInputStream(checkNotNull(bytes)),
    )).use { input ->
        val size = input.readInt()
        check(size in 0..40_000) { "小爱词库响应数量无效" }
        val words = List(size) { input.readUTF() }
        check(input.read() == -1) { "小爱词库响应不完整" }
        words
    }

    private const val QUEUE_TIMEOUT = 25_000L
    private const val WORK_TIMEOUT = 240_000L
}
