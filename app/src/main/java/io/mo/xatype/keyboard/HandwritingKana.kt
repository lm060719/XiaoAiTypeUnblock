package io.mo.xatype.keyboard

import kotlin.math.hypot

/** Single kana, in writing order. Each pair of digits is x,y on a 10×10 grid.
 * Spaces separate pen lifts. Shared forms give both scripts the same score. */
internal object HandwritingKana {
    private const val SAMPLES = 16
    private val small = "あいうえおつやゆよわかけアイウエオツヤユヨワカケ".zip(
        "ぁぃぅぇぉっゃゅょゎゕゖァィゥェォッャュョヮヵヶ").toMap()
    private val voiced = "うかきくけこさしすせそたちつてとはひふへほウカキクケコサシスセソタチツテトハヒフヘホ".zip(
        "ゔがぎぐげござじずぜぞだぢづでどばびぶべぼヴガギグゲゴザジズゼゾダヂヅデドバビブベボ").toMap()
    private val semiVoiced = "はひふへほハヒフヘホ".zip("ぱぴぷぺぽパピプペポ").toMap()

    private val forms = """
        あ 1372 40343749 62563818161534437385977859
        い 1316283736 638598
        う 3061 13527384866849
        え 3061 137226087556677989
        お 1362 303848281716355474859768 7193
        か 145363665848 40341709 7295
        き 1372 2584 41657755 264879
        き 1372 2584 416577553526273869
        く 700489
        け 12172836 3483 61666859
        こ 127253 16284888
        さ 1472 40657754 25374879
        さ 1472 40657754352526374879
        し 2027386886
        す 1392 606546353655636759
        せ 1493 606655 31374888
        そ 1262149355475889
        た 1362 40341709 5484 576989
        ち 1372 403525547485866849
        つ 147384957759
        て 13824536485989
        と 2145 833516273888
        な 1252 4016 7193 6568473637586789
        に 11172836 4373 465888
        ぬ 12263756 50453627181623427395976858576789
        ね 2039 135207437384966858576789
        の 52462717061432527385976849
        は 11172836 3483 6068473637586789
        ひ 131235385877746396
        ふ 3162 53445567785948 1608 7698
        へヘ 06234398
        ほ 11172836 4281 4483 6268473637586789
        ま 1372 2574 5058472637485789
        み 1252161725449597 736759
        む 1362 30362514163537488886 7193
        め 122638 60453627181623427395976849
        も 5047488896 1364 1666
        や 1572838566 4162 2149
        ゆ 111625437384966847 505839
        よ 5482 5058472637485789
        ら 3061 2316547485866849
        り 212535 717659
        る 126216447385976848373658
        れ 2039 135207437283778998
        ろ 126216447385976849
        わ 2039 135207437384966849
        を 1372 40154556 843627386989
        ん 6008385767789986
        ア 118263 434639
        イ 8006 4449
        ウ 4043 1326 13837659
        エ 1272 4248 0888
        オ 1383 505939 5308
        カ 13837868 403609
        キ 1372 1685 3059
        ク 4015 33836529
        ケ 4015 3393 636639
        コ 128288 1888
        サ 1393 3136 707639
        シ 2142 1435 1883
        ス 12724609 5599
        セ 148365 30374888
        ソ 1235 817649
        タ 4015 33836529 3567
        チ 7113 1584 434639
        ツ 1235 4164 827639
        テ 2272 1484 544639
        ト 3039 3486
        ナ 1383 505639
        ニ 2373 0888
        ヌ 12724609 2489
        ネ 3152 138316 4549 6598
        ノ 715609
        ハ 3418 6398
        ヒ 8425 21273888
        フ 12827639
        ホ 1383 505939 2508 6598
        マ 138356 3579
        ミ 2173 2476 1779
        ム 501888 6589
        メ 814609 2389
        モ 2272 1584 32374888
        ヤ 158365 2149
        ユ 237368 0888
        ヨ 128288 2585 1888
        ラ 2272 14847639
        リ 2126 717639
        ル 323609 515985
        レ 212985
        ロ 1218 128288 1888
        ワ 1216 12827649
        ヲ 12827649 2585
        ン 1244 1883
        ー 1585
    """.trimIndent().lines().flatMap { line ->
        val parts = line.split(' ')
        val strokes = parts.drop(1).map { s -> IntArray(s.length) { s[it].digitToInt() } }
        val letters = parts.first()
        buildList {
            add(letters to normalize(strokes)!!)
            // Leave the upper right corner free for the final dakuten or handakuten.
            val base = strokes.map { s -> IntArray(s.size) { i -> s[i] * 8 + (i % 2) * 12 } }
            for (letter in letters) {
                voiced[letter]?.let {
                    add(it.toString() to normalize(base + intArrayOf(65, 7, 76, 21) + intArrayOf(79, 0, 90, 14))!!)
                }
                semiVoiced[letter]?.let {
                    val circle = intArrayOf(77, 0, 67, 9, 77, 19, 87, 9, 77, 0)
                    add(it.toString() to normalize(base + circle)!!)
                    add(it.toString() to normalize(base + intArrayOf(77, 0, 87, 9, 77, 19, 67, 9, 77, 0))!!)
                }
            }
        }
    }.groupBy { it.second.size }

    // Resample by arc length so writing speed and touch event density don't matter.
    private fun normalize(strokes: List<IntArray>): FloatArray? {
        var left = Int.MAX_VALUE
        var top = Int.MAX_VALUE
        var right = Int.MIN_VALUE
        var bottom = Int.MIN_VALUE
        for (s in strokes) {
            if (s.isEmpty() || s.size % 2 != 0) return null
            for (i in s.indices step 2) {
                left = minOf(left, s[i])
                right = maxOf(right, s[i])
                top = minOf(top, s[i + 1])
                bottom = maxOf(bottom, s[i + 1])
            }
        }
        val scale = maxOf(right - left, bottom - top).toFloat()
        if (scale <= 0) return null
        val out = FloatArray(strokes.size * SAMPLES * 2)
        var pos = 0
        for (s in strokes) {
            val lengths = FloatArray(s.size / 2)
            for (i in 1 until lengths.size) {
                val j = 2 * i
                lengths[i] = lengths[i - 1] + hypot((s[j] - s[j - 2]).toFloat(), (s[j + 1] - s[j - 1]).toFloat())
            }
            var end = 0
            repeat(SAMPLES) { k ->
                val distance = lengths.last() * k / (SAMPLES - 1)
                while (end < lengths.lastIndex && lengths[end] < distance) end++
                val start = maxOf(0, end - 1)
                val t = (distance - lengths[start]) / (lengths[end] - lengths[start]).coerceAtLeast(1f)
                fun sample(axis: Int): Float {
                    val a = s[2 * start + axis]
                    return a + t * (s[2 * end + axis] - a)
                }
                out[pos++] = (sample(0) - (left + right) / 2f) / scale
                out[pos++] = (sample(1) - (top + bottom) / 2f) / scale
            }
        }
        return out
    }

    fun merge(words: List<String>, strokes: List<IntArray>): List<String> {
        if (strokes.size !in 1..6) return words
        val input = normalize(strokes) ?: return words
        val matches = forms[input.size].orEmpty().mapNotNull { (letters, template) ->
            var error = 0f
            for (i in input.indices) {
                val delta = template[i] - input[i]
                error += delta * delta
            }
            if (error / input.size <= 0.0225f) letters to error else null
        }.sortedBy { it.second }.flatMap { it.first.map(Char::toString) }.distinct().take(3)
        if (matches.isEmpty()) return words
        val variants = matches.mapNotNull { small[it.single()]?.toString() }
        return (words.take(1) + matches + variants + words.drop(1)).distinct()
    }
}
