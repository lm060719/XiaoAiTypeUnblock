package io.mo.xatype.keyboard

import android.content.Context
import android.os.ParcelFileDescriptor
import android.util.AtomicFile
import java.io.File

object ExtensionStore {
    private fun file(context: Context) = AtomicFile(File(context.noBackupFilesDir, "shortcuts.tsv"))

    @Synchronized fun revision(context: Context): String {
        val source = file(context).baseFile
        return if (source.isFile) "${source.lastModified()}-${source.length()}" else ""
    }

    @Synchronized fun open(context: Context): ParcelFileDescriptor =
        file(context).openRead().use { ParcelFileDescriptor.dup(it.fd) }

    @Synchronized fun read(context: Context): List<PersonalDictionary.Entry> {
        val file = file(context)
        if (!file.baseFile.exists()) return emptyList()
        return file.openRead().use { ShortcutText.parse(it).rows }
    }

    @Synchronized fun save(context: Context, rows: List<PersonalDictionary.Entry>) {
        val file = file(context)
        if (rows.isEmpty()) {
            file.delete()
            check(!file.baseFile.exists()) { "清空失败" }
            return
        }
        ExtensionTable(rows)
        val output = file.startWrite()
        try {
            ShortcutText.write(output, rows)
            file.finishWrite(output)
        } catch (failure: Throwable) {
            file.failWrite(output)
            throw failure
        }
    }
}
