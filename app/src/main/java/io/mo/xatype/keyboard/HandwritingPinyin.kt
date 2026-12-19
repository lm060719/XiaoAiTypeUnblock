package io.mo.xatype.keyboard

import android.icu.text.Transliterator
import android.os.Build
import java.util.zip.GZIPInputStream
import java.util.zip.ZipFile

internal class HandwritingPinyin(private val modulePath: () -> String) {
    private val romanize: (String) -> String? by lazy {
        if (Build.VERSION.SDK_INT >= 29) {
            val converter = Transliterator.getInstance("Han-Latin")
            converter::transliterate
        } else {
            val entries = ZipFile(modulePath()).use { apk ->
                GZIPInputStream(apk.getInputStream(apk.getEntry("assets/keyboard18/pinyin.table")))
                    .bufferedReader().useLines(::singleCharacters)
            }
            val lookup: (String) -> String? = { entries[it.codePointAt(0)] }
            lookup
        }
    }

    // ICU transliterators are mutable. Keep the word for context, but draw only its first syllable.
    @Synchronized
    fun firstSyllable(word: String): String? {
        if (!startsWithHan(word)) return null
        // Some ICU versions default to zhǎng even for 长江.
        return when (word.take(2)) {
            "长江", "长城", "长安", "长春", "长沙", "长度", "长短", "长远", "长期", "长途" -> "cháng"
            "长大", "长辈", "长官", "长高" -> "zhǎng"
            "重庆", "重复", "重新", "重来", "重叠" -> "chóng"
            "行业", "行家", "行长", "行情" -> "háng"
            else -> romanize(word)?.let(::syllable)
        }
    }

    companion object {
        fun startsWithHan(word: String) = word.isNotEmpty() &&
            Character.UnicodeScript.of(word.codePointAt(0)) == Character.UnicodeScript.HAN

        fun syllable(value: String): String? = value.takeWhile {
            Character.UnicodeScript.of(it.code) == Character.UnicodeScript.LATIN ||
                it.category == CharCategory.NON_SPACING_MARK
        }.takeIf { it.isNotEmpty() }?.replace('v', 'ü')

        // Android 8/9 lack the public ICU transliterator. The bundled table is frequency ordered.
        fun singleCharacters(lines: Sequence<String>): Map<Int, String> {
            val result = HashMap<Int, String>()
            for (row in lines) {
                val end = row.indexOf('\t')
                if (end <= 0 || end != Character.charCount(row.codePointAt(0))) continue
                result.putIfAbsent(row.codePointAt(0), row.substringAfter('\t').substringBefore('\t'))
            }
            return result
        }
    }
}
