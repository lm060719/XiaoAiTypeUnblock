package io.mo.xatype.dict

import android.content.Context

internal object BaiduMigrationSource {
    fun read(context: Context): MigrationSourcePreview {
        val root = MigrationSourceFiles(context, "com.baidu.input", "百度输入法")
        val words = root.locate { dir, options ->
            val command = "cat '$dir/files/usr3user.bin'"
            val snapshot = root.read(command, BaiduDictionary.WORD_FILE_LIMIT, options,
                "百度输入法还没有可读取的本地记忆词库")
            val mapping = root.read("cat '$dir/files/cz5.bin'", BaiduDictionary.MAP_FILE_LIMIT, options,
                "百度输入法缺少本地拼音字码表")
            val changed = "读取时百度词库发生变化，请重试"
            check(snapshot.contentEquals(root.read(command, BaiduDictionary.WORD_FILE_LIMIT, options, changed))) {
                changed
            }
            BaiduDictionary.read(snapshot, mapping)
        }
        return MigrationSourcePreview.prepare(context, words)
    }
}
