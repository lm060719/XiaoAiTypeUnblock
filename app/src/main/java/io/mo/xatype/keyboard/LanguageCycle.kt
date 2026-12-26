package io.mo.xatype.keyboard

/** Extra engines share the host PINYIN slot. English always has its own engine. */
internal data class LanguageCycle(val options: List<Option>, val current: Int) {
    data class Option(val label: String, val mode: String, val choice: KeyboardChoice)
    fun indexAt(offset: Float, height: Int, selected: Int, tolerance: Int): Int {
        // The finger starts below the menu. Don't jump to the last language on a slight drift.
        if (offset >= height || height <= 0) return selected
        val cell = height.toFloat() / options.size
        val margin = minOf(tolerance.toFloat(), cell / 5)
        if (offset >= selected * cell - margin && offset < (selected + 1) * cell + margin) return selected
        return (offset / cell).toInt().coerceIn(0, options.lastIndex)
    }

    // Null leaves the native Chinese/English icon intact.
    val keyLabel: String?
        get() = when (val choice = options[current].choice) {
            KeyboardChoice.JAPANESE -> "日"
            else -> choice.languageTag?.substringBefore('-')?.uppercase()
        }

    val next get() = options[if (current == 0) 1 else 0]

    companion object {
        val chineseModes = setOf("PINYIN", "T9", "SHUANGPIN", "HANDWRITING", "STROKE")

        fun create(mode: String, selected: KeyboardChoice, previousMode: String,
                   previousChoice: KeyboardChoice, packs: Map<KeyboardChoice, String>): LanguageCycle? {
            if (packs.isEmpty() || mode != "ENGLISH" && mode !in chineseModes) return null
            val extra = mode == "PINYIN" && selected.languageTag != null
            val chinese = if (selected.languageTag == null) selected else previousChoice
            val chineseMode = if (extra || mode == "ENGLISH") previousMode else mode
            val options = buildList {
                add(Option("中文", chineseMode, chinese))
                add(Option("英文", "ENGLISH", chinese))
                packs.forEach { (choice, label) -> add(Option(label, "PINYIN", choice)) }
            }
            val index = when {
                mode == "ENGLISH" -> 1
                extra -> options.indexOfFirst { it.choice == selected }
                else -> 0
            }
            return if (index < 0) null else LanguageCycle(options, index)
        }
    }
}
