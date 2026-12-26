package io.mo.xatype.language

internal object Romaji {
    private val kana = buildMap {
        fun row(prefix: String, values: String) {
            "aiueo".zip(values).forEach { (vowel, value) -> put(prefix + vowel, value.toString()) }
        }
        row("", "あいうえお")
        row("k", "かきくけこ")
        row("s", "さしすせそ")
        row("t", "たちつてと")
        row("n", "なにぬねの")
        row("h", "はひふへほ")
        row("m", "まみむめも")
        row("r", "らりるれろ")
        row("g", "がぎぐげご")
        row("z", "ざじずぜぞ")
        row("d", "だぢづでど")
        row("b", "ばびぶべぼ")
        row("p", "ぱぴぷぺぽ")
        for (prefix in listOf("x", "l")) {
            row(prefix, "ぁぃぅぇぉ")
            put(prefix + "ya", "ゃ")
            put(prefix + "yu", "ゅ")
            put(prefix + "yo", "ょ")
            put(prefix + "wa", "ゎ")
            put(prefix + "tu", "っ")
            put(prefix + "tsu", "っ")
        }
        for (prefix in "kstnhmrgzdbpfv") {
            val base = when (prefix) {
                'f' -> "ふ"
                'v' -> "ゔ"
                else -> getValue(prefix + "i")
            }
            for ((vowel, small) in "aiueo".zip("ゃぃゅぇょ")) {
                put(prefix + "y" + vowel, base + small)
            }
        }
        for ((prefix, base) in mapOf("sh" to "し", "ch" to "ち", "j" to "じ", "jy" to "じ")) {
            for ((vowel, small) in "aueo".zip("ゃゅぇょ")) put(prefix + vowel, base + small)
            put(prefix + "i", base)
        }
        for ((prefix, base) in mapOf("f" to "ふ", "v" to "ゔ", "ts" to "つ", "w" to "う")) {
            for ((vowel, small) in "aieo".zip("ぁぃぇぉ")) put(prefix + vowel, base + small)
            put(prefix + "u", base)
        }
        putAll(mapOf("ya" to "や", "yu" to "ゆ", "yo" to "よ", "ye" to "いぇ",
            "wa" to "わ", "wo" to "を", "di" to "ぢ", "thi" to "てぃ", "dhi" to "でぃ",
            "twu" to "とぅ", "dwu" to "どぅ", "-" to "ー"))
    }

    fun convert(raw: String, finalize: Boolean = false): String = buildString {
        var i = 0
        while (i < raw.length) {
            val c = raw[i]
            val next = raw.getOrNull(i + 1)
            if (c == 'n') {
                if (next == '\'' || (next == 'n' && raw.getOrNull(i + 2)?.let { it in vowelsAndY } != true)) {
                    append('ん')
                    i += 2
                    continue
                }
                if ((next == null && finalize) || (next != null && next !in vowelsAndY)) {
                    append('ん')
                    i++
                    continue
                }
            } else if ((c == next && c in "bcdfghjklmpqrstvwxyz") || raw.startsWith("tch", i)) {
                append('っ')
                i++
                continue
            }
            val match = (minOf(raw.length - i, 4) downTo 1).firstOrNull { raw.substring(i, i + it) in kana }
            if (match == null) append(raw[i++]) else {
                append(kana.getValue(raw.substring(i, i + match)))
                i += match
            }
        }
    }

    private val vowelsAndY = setOf('a', 'i', 'u', 'e', 'o', 'y')

    fun katakana(text: String) = buildString {
        for (c in text) append(if (c in 'ぁ'..'ゖ') c + 0x60 else c)
    }
}
