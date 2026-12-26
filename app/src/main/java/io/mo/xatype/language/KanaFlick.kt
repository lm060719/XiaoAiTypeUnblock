package io.mo.xatype.language

import kotlin.math.abs

internal object KanaFlick {
    const val GLOBE = '\uE760'
    const val SHORTEN = '\uE761'
    const val EXTEND = '\uE762'
    // Centre, left, up, right, down.
    val rows = listOf("あいうえお", "かきくけこ", "さしすせそ",
        "たちつてと", "なにぬねの", "はひふへほ",
        "まみむめも", "や（ゆ）よ", "らりるれろ",
        "゛゜", "わをんー〜", "、。？！…")

    val groups = rows.filter { it.length == 5 }.associateBy { it.first().code }

    fun slot(code: Int): Int = rows.indexOfFirst { it.first().code == code }

    fun direction(x: Float, y: Float, threshold: Float): Int = when {
        maxOf(abs(x), abs(y)) < threshold -> 0
        abs(x) > abs(y) -> if (x < 0) 1 else 3
        else -> if (y < 0) 2 else 4
    }

    private val cycles = listOf("あぁ", "いぃ", "うぅゔ", "えぇ", "おぉ", "やゃ", "ゆゅ", "よょ", "わゎ",
        "かが", "きぎ", "くぐ", "けげ", "こご", "さざ", "しじ", "すず", "せぜ", "そぞ",
        "ただ", "ちぢ", "つっづ", "てで", "とど", "はばぱ", "ひびぴ", "ふぶぷ", "へべぺ", "ほぼぽ")

    fun cycle(c: Char): Char {
        val values = cycles.firstOrNull { c in it } ?: return c
        return values[(values.indexOf(c) + 1) % values.length]
    }
}
