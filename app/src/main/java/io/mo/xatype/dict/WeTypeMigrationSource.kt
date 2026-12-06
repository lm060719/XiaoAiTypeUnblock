package io.mo.xatype.dict

import android.content.Context

internal object WeTypeMigrationSource {
    fun read(context: Context): MigrationSourcePreview {
        val root = MigrationSourceFiles(context, "com.tencent.wetype", "微信输入法")
        val (base, options, name) = root.locate { dir, flags ->
            val path = "$dir/MicroMsg/wxime/common/userdict/v5"
            val index = root.read("cat '$path/db_path.conf'", 256, flags, "微信输入法还没有可读取的本地 v5 词库")
                .decodeToString().trim()
            Triple(path, flags, index)
        }
        check(name.matches(Regex("[0-9]+"))) { "微信输入法当前词库索引不受支持" }
        val database = "$base/$name"
        val words = WeTypeDictionary.read(
            files = { file, limit ->
                check(file.matches(DATABASE_FILE))
                root.read("cat '$database/$file'", limit, options, CHANGED)
            },
            names = {
                root.read("ls -1 '$database'", 65_536, options, CHANGED).decodeToString().lineSequence()
                    .filter { it.matches(DATABASE_FILE) }.toList()
            },
        )
        check(root.read("cat '$base/db_path.conf'", 256, options, CHANGED).decodeToString().trim() == name) {
            "读取时微信切换了词库，请重试"
        }
        return MigrationSourcePreview.prepare(context, words.map { MigrationSourceWord(it.text, it.pinyin, it.count) })
    }

    private const val CHANGED = "微信词库文件发生变化，请重新读取"
    private val DATABASE_FILE = Regex("CURRENT|MANIFEST-[0-9]+|[0-9]+\\.(?:ldb|sst|log)")
}
