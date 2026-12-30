package io.mo.xatype.config

import android.content.Context
import io.mo.xatype.keyboard.ExtensionTable
import io.mo.xatype.keyboard.ShortcutText
import io.mo.xatype.provider.ShapeContentProvider
import io.mo.xatype.shape.readBytesLimited
import io.mo.xatype.util.HookLifetime
import java.io.File

/** The revision and table are published in one atomic replacement. */
internal class ExtensionCache(root: File) {
    private val file = File(root, "extension-v1.tsv")

    private fun parse(bytes: ByteArray): ExtensionTable {
        val preview = ShortcutText.parse(bytes.inputStream())
        require(preview.invalid == 0)
        return ExtensionTable(preview.rows)
    }

    fun restore(): Pair<String, ExtensionTable>? = runCatching {
        if (!file.isFile || file.length() !in 2L..(ShortcutText.MAX_BYTES + 128L)) return null
        val bytes = file.readBytes()
        val end = bytes.indexOf(10)
        require(end in 1..100)
        bytes.decodeToString(0, end) to parse(bytes.copyOfRange(end + 1, bytes.size))
    }.getOrNull()

    fun replace(revision: String, data: ByteArray): ExtensionTable {
        require(revision.matches(Regex("[0-9]+-[0-9]+")))
        val table = parse(data)
        ImeRuntimeCache.write(file, "$revision\n".toByteArray() + data)
        return table
    }

    fun clear() { check(file.delete() || !file.exists()) }
}

internal object ExtensionRuntime {
    const val REVISION = "xatype.extension.revision"
    private val worker = HookLifetime.worker("xatype-extension")
    @Volatile private var current: Pair<String, ExtensionTable>? = null
    private var requested: String? = null
    val table get() = current?.second

    fun restore(cache: ImeRuntimeCache) = worker {
        current = ExtensionCache(cache.root).restore()
    }

    @Synchronized
    fun sync(app: Context, revision: String) {
        if (requested == revision) return
        requested = revision
        worker {
            if (current?.first == revision) return@worker
            runCatching {
                val cache = ExtensionCache(ImeRuntimeCache.forIme(app).root)
                if (revision.isEmpty()) {
                    current = null
                    cache.clear()
                } else {
                    val bytes = checkNotNull(app.contentResolver.openInputStream(ShapeContentProvider.EXTENSION_URI))
                        .use { it.readBytesLimited(ShortcutText.MAX_BYTES) }
                    if (HookLifetime.retired) return@worker
                    current = revision to cache.replace(revision, bytes)
                }
            }.onFailure {
                synchronized(this) { if (requested == revision) requested = null }
                android.util.Log.w("XiaoAiTypeUnblock", "Could not refresh extension table", it)
            }
        }
    }
}
