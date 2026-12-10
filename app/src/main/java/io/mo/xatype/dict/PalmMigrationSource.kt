package io.mo.xatype.dict

import android.content.Context
import java.io.DataInputStream
import java.security.MessageDigest
import java.util.zip.ZipFile

internal object PalmMigrationSource {
    private const val LABEL = "手心输入法"
    private const val CHANGED = "读取时手心词库发生变化，请收起手心键盘后重试"
    private const val ENGINE = "lib/arm64-v8a/libFTInputEngine.so"
    // Dictionary ID tables in the 4.4.5 ARM64 engine. Verify them before decoding.
    private const val TABLE_OFFSET = 0x14d39b
    private const val TABLE_SHA256 = "11120b0e3069209269ce1d5b1a7a964724cd02f3f7af4f88a66f608b77597e89"

    fun read(context: Context): MigrationSourcePreview {
        val root = MigrationSourceFiles(context, "com.xinshuru.inputmethod", LABEL)
        val words = root.locate { dir, options ->
            val command = "cat '$dir/dict/pyuser.pidic'"
            val snapshot = root.read(command, PalmDictionary.FILE_LIMIT, options,
                "手心输入法还没有可读取的本地记忆词库，请先使用手心拼音键盘输入")
            check(snapshot.contentEquals(root.read(command, PalmDictionary.FILE_LIMIT, options, CHANGED))) { CHANGED }
            PalmDictionary.read(snapshot) {
                val info = root.applicationInfo
                val apks = listOf(info.sourceDir) + info.splitSourceDirs.orEmpty()
                apks.firstNotNullOfOrNull(::readEngineTable) ?: error(PalmDictionary.UNSUPPORTED)
            }
        }
        return MigrationSourcePreview.prepare(context, words)
    }

    private fun readEngineTable(path: String): ByteArray? = ZipFile(path).use { apk ->
        val entry = apk.getEntry(ENGINE) ?: return@use null
        check(entry.size >= TABLE_OFFSET + PalmDictionary.TABLE_SIZE) { PalmDictionary.UNSUPPORTED }
        val table = DataInputStream(apk.getInputStream(entry)).use { input ->
            check(input.skipBytes(TABLE_OFFSET) == TABLE_OFFSET) { PalmDictionary.UNSUPPORTED }
            ByteArray(PalmDictionary.TABLE_SIZE).also(input::readFully)
        }
        val digest = MessageDigest.getInstance("SHA-256").digest(table)
            .joinToString("") { "%02x".format(it.toInt() and 255) }
        check(digest == TABLE_SHA256) { PalmDictionary.UNSUPPORTED }
        table
    }
}
