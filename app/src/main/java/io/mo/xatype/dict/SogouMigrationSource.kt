package io.mo.xatype.dict

import android.content.Context
import android.content.pm.PackageManager

internal object SogouMigrationSource {
    enum class Edition(val packageName: String, val label: String) {
        STANDARD("com.sohu.inputmethod.sogou", "搜狗输入法普通版"),
        XIAOMI("com.sohu.inputmethod.sogou.xiaomi", "搜狗输入法小米版"),
    }

    fun installedEditions(context: Context): List<Edition> = Edition.entries.filter { edition ->
        try {
            context.packageManager.getApplicationInfo(edition.packageName, 0)
            true
        } catch (_: PackageManager.NameNotFoundException) {
            false
        }
    }

    fun read(context: Context, edition: Edition): MigrationSourcePreview {
        val root = MigrationSourceFiles(context, edition.packageName, edition.label)
        val words = root.locate { dir, options ->
            val command = "cat '$dir/files/dict/sgim_gd_usr.bin'"
            val snapshot = root.read(command, SogouDictionary.FILE_LIMIT, options, "${edition.label}还没有可读取的本地记忆词库")
            val repeated = root.read(command, SogouDictionary.FILE_LIMIT, options, "读取时搜狗词库发生变化，请重试")
            check(snapshot.contentEquals(repeated)) { "读取时搜狗词库发生变化，请重试" }
            SogouDictionary.read(snapshot)
        }
        return MigrationSourcePreview.prepare(context, words.map { MigrationSourceWord(it) })
    }
}
