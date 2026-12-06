package io.mo.xatype.dict

import android.content.Context
import android.content.pm.PackageManager
import android.util.Log
import java.io.ByteArrayOutputStream
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPInputStream

internal object WeTypeMigrationSource {
    data class Preview(
        val candidates: List<WeTypeDictionary.Word>,
        val sourceCount: Int,
        val commonCount: Int,
        val unsupportedCount: Int,
        val duplicateCount: Int,
    )

    fun read(context: Context): Preview {
        val info = try {
            context.packageManager.getApplicationInfo("com.tencent.wetype", 0)
        } catch (_: PackageManager.NameNotFoundException) {
            error("当前 Android 用户未安装微信输入法")
        }
        val dir = checkNotNull(info.dataDir)
        check(dir.matches(Regex("/data/(?:user/[0-9]+|data)/com\\.tencent\\.wetype"))) { "微信输入法数据目录不受支持" }
        val basePaths = if (dir.startsWith("/data/user/0/")) listOf(dir, "/data/data/com.tencent.wetype") else listOf(dir)
        val source = openRoot(basePaths)
        val base = source.path
        val name = source.index
        check(name.matches(Regex("[0-9]+"))) { "微信输入法当前词库索引不受支持" }
        val database = "$base/$name"
        val words = WeTypeDictionary.read(
            files = { file, limit ->
                check(file.matches(DATABASE_FILE))
                root("cat '$database/$file'", limit, source.options, file)
            },
            names = {
                root("ls -1 '$database'", 65_536, source.options, "词库目录").decodeToString().lineSequence()
                    .filter { it.matches(DATABASE_FILE) }.toList()
            },
        )
        check(root("cat '$base/db_path.conf'", 256, source.options, "db_path.conf").decodeToString().trim() == name) {
            "读取时微信切换了词库，请重试"
        }
        val common = GZIPInputStream(context.assets.open("keyboard18/pinyin.table")).bufferedReader().useLines { rows ->
            val weights = HashMap<String, Int>()
            for (row in rows) {
                val fields = row.split('\t')
                if (fields.size != 3 || fields[0].length !in 2..4) continue
                val weight = fields[2].toIntOrNull() ?: continue
                val text = fields[0]
                weights[text] = maxOf(weights[text] ?: 0, weight)
            }
            weights.entries.sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
                .take(800).mapTo(HashSet()) { it.key }
        }
        return filter(words, common)
    }

    fun filter(words: List<WeTypeDictionary.Word>, common: Set<String>): Preview {
        var commonCount = 0
        var unsupportedCount = 0
        var duplicateCount = 0
        val candidates = LinkedHashMap<String, WeTypeDictionary.Word>()
        for (word in words) {
            when {
                word.text.codePointCount(0, word.text.length) == 1 ||
                    word.text in common || word.text in EVERYDAY -> commonCount++
                !RimeWordExtractor.isImportable(word.text) -> unsupportedCount++
                candidates.putIfAbsent(word.text, word) != null -> duplicateCount++
            }
        }
        return Preview(candidates.values.toList(), words.size, commonCount, unsupportedCount, duplicateCount)
    }

    private data class RootLocation(val path: String, val options: List<String>, val index: String)
    private class RootReadError(message: String, val missing: Boolean) : IllegalStateException(message)

    private fun openRoot(directories: List<String>): RootLocation {
        var firstError: RootReadError? = null
        for (options in listOf(emptyList(), listOf("-M"), listOf("-mm"))) {
            for (dir in directories) {
                val base = "$dir/MicroMsg/wxime/common/userdict/v5"
                try {
                    val index = root("cat '$base/db_path.conf'", 256, options, "db_path.conf").decodeToString().trim()
                    return RootLocation(base, options, index)
                } catch (e: RootReadError) {
                    if (firstError == null) firstError = e
                    if (options.isEmpty() && !e.missing) throw e
                }
            }
        }
        throw checkNotNull(firstError)
    }

    private fun root(command: String, limit: Int, options: List<String>, label: String): ByteArray {
        val process = try {
            ProcessBuilder(listOf("su") + options + listOf("-c", command)).redirectErrorStream(true).start()
        } catch (_: java.io.IOException) {
            error("需要 Root 权限读取微信输入法的本地词库")
        }
        val timeout = watchdog.schedule({ process.destroyForcibly() }, 20, TimeUnit.SECONDS)
        try {
            val out = ByteArrayOutputStream()
            process.inputStream.use { input ->
                val buffer = ByteArray(8192)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    check(count <= limit - out.size()) { "微信词库文件超出读取范围" }
                    out.write(buffer, 0, count)
                }
            }
            if (!process.waitFor(2, TimeUnit.SECONDS) || process.exitValue() != 0) {
                val diagnostic = out.toString("UTF-8")
                val missing = "No such file" in diagnostic
                Log.w("XatypeDictionary", "Root read failed for $label: " + diagnostic.lineSequence().firstOrNull().orEmpty().take(256))
                throw RootReadError(when {
                    missing && label == "db_path.conf" -> "微信输入法还没有可读取的本地 v5 词库"
                    missing -> "微信词库文件发生变化，请重新读取"
                    "Permission denied" in diagnostic -> "请在 Root 管理器中授权本模块读取微信词库"
                    else -> "无法读取微信词库，请检查 Root 授权后重试"
                }, missing)
            }
            return out.toByteArray()
        } finally {
            timeout.cancel(false)
            if (process.isAlive) process.destroyForcibly()
        }
    }

    private val watchdog = ScheduledThreadPoolExecutor(1) { task ->
        Thread(task, "xatype-wetype-root-timeout").apply { isDaemon = true }
    }.apply { removeOnCancelPolicy = true }
    private val DATABASE_FILE = Regex("CURRENT|MANIFEST-[0-9]+|[0-9]+\\.(?:ldb|sst|log)")
    private val EVERYDAY = """
        是的 不是 是吗 对吗 对的 好的 好吗 好吧 好啊 行吗 行吧 可以吗 能吗
        的吗 的吧 的呢 的啊 的呀 了吧 了吗 呢吗 是不是 有没有 行不行 可不可以 能不能
        我不 我是 我能 我就 我也 我会 我想 我还 你也 你是 你不 你要 我不要 我没有
        我知道 不知道 我觉得 我可以 你知道 你觉得 懂了 明白了 知道了 看到了 收到了
        怎么了 怎么样 什么意思 什么事 为什么 怎么办 没事 没问题 没关系 不客气
        不用谢 对不起 不好意思 谢谢谢谢 好好好 嗯嗯 哈哈 哈哈哈 哈哈哈哈 拜拜
        你好 您好 早上好 晚上好 中午好 晚安 早安 再见 谢谢 麻烦了 辛苦了
    """.trim().split(Regex("\\s+")).toSet()
}
