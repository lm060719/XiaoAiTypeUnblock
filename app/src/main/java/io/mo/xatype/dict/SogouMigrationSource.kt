package io.mo.xatype.dict

import android.content.Context

internal object SogouMigrationSource {
    fun read(context: Context): MigrationSourcePreview {
        val root = MigrationSourceFiles(context, "com.sohu.inputmethod.sogou.xiaomi", "搜狗输入法小米版")
        val words = root.locate { dir, options ->
            val command = "cat '$dir/files/dict/sgim_gd_usr.bin'"
            val snapshot = root.read(command, SogouDictionary.FILE_LIMIT, options, "搜狗输入法小米版还没有可读取的本地记忆词库")
            val repeated = root.read(command, SogouDictionary.FILE_LIMIT, options, "读取时搜狗词库发生变化，请重试")
            check(snapshot.contentEquals(repeated)) { "读取时搜狗词库发生变化，请重试" }
            SogouDictionary.read(snapshot)
        }
        return MigrationSourcePreview.prepare(context, words.map { MigrationSourceWord(it) })
    }
}
