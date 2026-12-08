package io.mo.xatype.dict

import android.content.Context
import java.util.zip.GZIPInputStream

internal data class MigrationSourceWord(val text: String, val pinyin: String = "", val count: Long? = null)

internal data class MigrationSourcePreview(
    val candidates: List<MigrationSourceWord>,
    val sourceCount: Int,
    val commonCount: Int,
    val unsupportedCount: Int,
    val duplicateCount: Int,
) {
    companion object {
        private var cachedCommon: Set<String>? = null

        fun prepare(context: Context, words: List<MigrationSourceWord>): MigrationSourcePreview {
            val common = if (words.isEmpty()) emptySet() else commonWords(context)
            return filter(words, common)
        }

        @Synchronized
        private fun commonWords(context: Context): Set<String> {
            cachedCommon?.let { return it }
            return context.assets.open("keyboard18/pinyin.table").use { asset ->
                GZIPInputStream(asset).bufferedReader().useLines { rows ->
                    val weights = HashMap<String, Int>()
                    for (row in rows) {
                        val wordEnd = row.indexOf('\t')
                        if (wordEnd !in 2..4) continue
                        val weightStart = row.indexOf('\t', wordEnd + 1) + 1
                        if (weightStart == 0 || row.indexOf('\t', weightStart) >= 0) continue
                        val weight = row.substring(weightStart).toIntOrNull() ?: continue
                        val text = row.substring(0, wordEnd)
                        weights[text] = maxOf(weights[text] ?: 0, weight)
                    }
                    weights.entries.sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
                        .take(800).mapTo(HashSet()) { it.key }
                }
            }.also { cachedCommon = it }
        }

        fun filter(words: List<MigrationSourceWord>, common: Set<String>): MigrationSourcePreview {
            var commonCount = 0
            var unsupportedCount = 0
            var duplicateCount = 0
            val candidates = LinkedHashMap<String, MigrationSourceWord>()
            for (word in words) {
                when {
                    word.text.codePointCount(0, word.text.length) == 1 ||
                        word.text in common || word.text in EVERYDAY -> commonCount++
                    !RimeWordExtractor.isImportable(word.text) -> unsupportedCount++
                    candidates.putIfAbsent(word.text, word) != null -> duplicateCount++
                }
            }
            return MigrationSourcePreview(candidates.values.toList(), words.size, commonCount, unsupportedCount, duplicateCount)
        }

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
}
