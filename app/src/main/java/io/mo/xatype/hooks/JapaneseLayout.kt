package io.mo.xatype.hooks

import io.mo.xatype.language.LanguageRuntime

/** Only the layout is switched. The host owns the keyboard window and all its surfaces. */
internal object JapaneseLayout {
    @Volatile var kana = false
    @Volatile var visible = false
    @Volatile private var temporary: Boolean? = null
    @Volatile private var setting: String? = null

    fun flick(): Boolean {
        val selected = LanguageRuntime.options.getString("ja.layout")
        if (selected != setting) {
            temporary = null
            setting = selected
        }
        return temporary ?: (selected == "flick")
    }

    fun choose(flick: Boolean) {
        setting = LanguageRuntime.options.getString("ja.layout")
        temporary = flick
    }
}
