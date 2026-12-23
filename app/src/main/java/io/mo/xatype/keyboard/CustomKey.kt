package io.mo.xatype.keyboard

import java.net.URLDecoder
import java.net.URLEncoder

internal sealed interface CustomKey {
    fun encode(): String

    data class Text(val value: String) : CustomKey {
        val caption: String
            get() = if (value.codePointCount(0, value.length) <= 3) value
                else value.substring(0, value.offsetByCodePoints(0, 2)) + "…"

        override fun encode() = "t" + URLEncoder.encode(value, "UTF-8")
    }

    data class Function(val id: Int) : CustomKey {
        override fun encode() = "f$id"
    }

    companion object {
        const val MAX_LENGTH = 128
        private const val BASE = -61000
        private const val RANGE = 32

        fun code(profile: KeyboardPositions, index: Int) =
            BASE - (if (profile == KeyboardPositions.NUMBER) RANGE else 0) - index

        fun isCustom(code: Int) = code in (BASE - RANGE * 2 + 1)..BASE

        fun textFor(code: Int, settings: (KeyboardPositions) -> String?): Text? {
            if (!isCustom(code)) return null
            val index = BASE - code
            val profile = if (index < RANGE) KeyboardPositions.NINE else KeyboardPositions.NUMBER
            val id = profile.defaultOrder.getOrNull(index % RANGE) ?: return null
            return profile.saved(settings(profile)).custom[id] as? Text
        }

        fun decode(raw: String, profile: KeyboardPositions): CustomKey? = when (raw.firstOrNull()) {
            't' -> runCatching { URLDecoder.decode(raw.drop(1), "UTF-8") }.getOrNull()
                ?.takeIf { it.isNotBlank() && it.length <= MAX_LENGTH && it.none(Char::isISOControl) }
                ?.let(::Text)
            'f' -> raw.drop(1).toIntOrNull()?.takeIf { id -> profile.functions.any { it.id == id } }
                ?.let(::Function)
            else -> null
        }
    }
}
