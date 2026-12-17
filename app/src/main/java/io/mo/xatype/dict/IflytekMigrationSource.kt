package io.mo.xatype.dict

import android.content.Context

internal object IflytekMigrationSource {
    fun read(context: Context): MigrationSourcePreview {
        val label = "讯飞输入法小米版"
        val root = MigrationSourceFiles(context, "com.iflytek.inputmethod.miui", label)
        val words = root.locate { dir, options ->
            val path = "$dir/files/user_dict.dic.mb"
            val snapshot = root.read("cat '$path'", IflytekDictionary.FILE_LIMIT, options,
                "${label}还没有可读取的本地记忆词库")
            val crc = root.read("cat '$path.crc'", 65536, options, "${label}缺少词库校验文件")
            val mapping = root.read("cat '$dir/files/a91d12b6dc'", IflytekDictionary.MAP_LIMIT, options,
                "${label}缺少本地字码表")
            IflytekDictionary.read(snapshot, crc, mapping)
        }
        return MigrationSourcePreview.prepare(context, words)
    }
}
