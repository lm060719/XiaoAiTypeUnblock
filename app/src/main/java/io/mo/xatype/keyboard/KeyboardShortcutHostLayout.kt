package io.mo.xatype.keyboard

import io.mo.xatype.compat.HostSymbols
import io.mo.xatype.compat.KeyboardAbi
import io.mo.xatype.compat.abiField
import io.mo.xatype.keyboard18.GroupedKeys
import io.mo.xatype.keyboard18.Keyboard14Keys
import io.mo.xatype.keyboard18.Keyboard18Keys

/** Inspect native/grouped letters and create a release action without mutating visible keys. */
class KeyboardShortcutHostLayout(loader: ClassLoader, private val abi: KeyboardAbi = KeyboardAbi.require(loader, HostSymbols.KEYBOARD_LAYOUT),
                                 /** The user's key-to-action mapping per keyboard; defaults when unconfigured. */
                                 private val mapping: (ShortcutKeyboard) -> Map<String, String> = { it.defaults }) {
    val key = abi.type("ka.c")
    val layout = abi.type("ka.g")
    private val kind = abi.type("ka.f")
    // 0.2.1246 appended absorbsAdjacentGap (s); copied along with the other fields.
    private val fields = (('a'..'r').map { key.abiField(abi, it.toString()) } + listOfNotNull(abi.fieldOrNull(key, "s")))
        .onEach { it.isAccessible = true }
    private val constructor = key.getConstructor(Int::class.javaPrimitiveType, String::class.java,
        Float::class.javaPrimitiveType, java.lang.Float::class.java, java.lang.Float::class.java,
        kind, String::class.java, String::class.java, List::class.java, Integer::class.java,
        Integer::class.java, Boolean::class.javaPrimitiveType, java.lang.Boolean::class.java,
        Boolean::class.javaPrimitiveType, Boolean::class.javaPrimitiveType, Integer::class.java,
        Boolean::class.javaPrimitiveType, Integer::class.java,
        *fields.drop(18).map { it.type }.toTypedArray())
    fun label(instance: Any) = fields[1].get(instance) as String
    internal fun code(instance: Any) = GroupedKeys.engineCode(fields[0].getInt(instance), label(instance))
    internal fun kind(instance: Any) = (fields[5].get(instance) as Enum<*>).name

    internal fun placeholder(template: Any, weight: Float): Any {
        val args = fields.map { it.get(template) }.toTypedArray()
        args[0] = -999
        args[1] = ""
        args[2] = weight
        args[3] = null
        args[5] = checkNotNull(kind.enumConstants).single { (it as Enum<*>).name == "PLACEHOLDER" }
        return constructor.newInstance(*args)
    }

    // PLACEHOLDER at the start of a row is reserved for the host's sidebar.
    internal fun emptySlot(slot: Any): Any {
        val gap = checkNotNull(kind.enumConstants).single { (it as Enum<*>).name == "GAP" }
        val args = arrayOf<Any?>(-998, "", fields[2].get(slot), width(slot), height(slot), gap,
            null, null, null, null, null, false, null, false, false, null, false, null)
        return constructor.newInstance(*(if (fields.size == 19) args + false else args))
    }

    internal fun japaneseKey(template: Any, character: Char, label: String = character.toString()): Any {
        val args = fields.map { it.get(template) }.toTypedArray()
        args[0] = character.code
        args[1] = label
        args[5] = checkNotNull(kind.enumConstants).single { (it as Enum<*>).name == "CHAR" }
        for (index in listOf(6, 7, 8, 9, 10, 15, 17)) args[index] = null
        args[11] = false
        args[12] = false
        args[13] = false
        args[14] = false
        args[16] = false
        return constructor.newInstance(*args)
    }

    internal fun textSlot(slot: Any, preview: PositionKey): Any {
        val char = checkNotNull(kind.enumConstants).single { (it as Enum<*>).name == "CHAR" }
        val args = arrayOf<Any?>(preview.id, preview.label, fields[2].get(slot), width(slot), height(slot), char,
            null, null, null, null, null, false, null, false, true, null, false, null)
        return constructor.newInstance(*(if (fields.size == 19) args + false else args))
    }

    internal fun functionInSlot(source: Any, slot: Any): Any {
        val args = fields.map { it.get(source) }.toTypedArray()
        for (index in 2..4) args[index] = fields[index].get(slot)
        fields.getOrNull(18)?.let { args[18] = it.get(slot) }
        return constructor.newInstance(*args)
    }

    internal fun languageKey(source: Any, caption: String): Any {
        val args = fields.map { it.get(source) }.toTypedArray()
        args[0] = LanguageCycle.DISPLAY_CODE
        args[1] = caption
        return constructor.newInstance(*args)
    }

    internal fun emojiKey(template: Any): Any {
        val args = fields.map { it.get(template) }.toTypedArray()
        args[0] = WechatQwerty.EMOJI
        args[1] = "☺︎"
        args[6] = null
        args[7] = null
        args[8] = null
        return constructor.newInstance(*args)
    }

    internal fun digitKey(template: Any, digit: Char, fixedWidth: Boolean = true): Any {
        val args = fields.map { it.get(template) }.toTypedArray()
        args[0] = digit.code
        args[1] = digit.toString()
        args[2] = 1f
        if (!fixedWidth) args[3] = null
        args[4] = null
        args[5] = checkNotNull(kind.enumConstants).single { (it as Enum<*>).name == "CHAR" }
        args[6] = null
        args[7] = null
        args[8] = listOf(digit.toString())
        args[9] = null
        args[10] = null
        args[11] = false
        args[14] = true // isDirectCommit: a tap must bypass the letter template's composition engine.
        args[15] = null
        args[17] = null
        return constructor.newInstance(*args)
    }

    internal fun height(source: Any) = fields[4].get(source) as? Float

    internal fun withHeight(source: Any, height: Float): Any {
        val args = fields.map { it.get(source) }.toTypedArray()
        args[4] = height
        return constructor.newInstance(*args)
    }

    internal fun width(source: Any) = fields[3].get(source) as? Float

    internal fun bottomKey(source: Any, weight: Float, width: Float?, period: String?): Any {
        val args = fields.map { it.get(source) }.toTypedArray()
        args[2] = weight
        args[3] = width
        if (period != null) {
            args[6] = period
            args[7] = period
            args[8] = (listOf(period) + (args[8] as? List<*>).orEmpty()).distinct()
        }
        return constructor.newInstance(*args)
    }

    /** Move the primary key and its long-press menu. The slot supplies geometry and swipe-up hints. */
    internal fun keyInSlot(source: Any, slot: Any): Any {
        val args = fields.map { it.get(source) }.toTypedArray()
        for (index in 2..4) args[index] = fields[index].get(slot)
        for (index in 6..7) args[index] = fields[index].get(slot)
        // Native repeatable keys send their first action on touch-down, before a swipe can win.
        if (args[11] == true && (args[6] != null || letter(slot))) args[11] = false
        fields.getOrNull(18)?.let { args[18] = it.get(slot) } // absorbsAdjacentGap
        return constructor.newInstance(*args)
    }

    /** A letter or grouped-letter key (26/18/14-key, 虎码/五笔), never a function or separator key. */
    fun letter(instance: Any): Boolean {
        if (CustomKey.isCustom(code(instance))) return false
        if ((fields[5].get(instance) as Enum<*>).name != "CHAR") return false
        val letters = (fields[1].get(instance) as? String)?.filterNot(Char::isWhitespace) ?: return false
        return letters.isNotEmpty() && letters.all { it in 'a'..'z' || it in 'A'..'Z' }
    }
    fun action(instance: Any, layout: KeyboardShortcutLayout): String? {
        if ((fields[5].get(instance) as Enum<*>).name != "CHAR") return null
        val code = code(instance)
        if (layout == KeyboardShortcutLayout.T9) {
            val letters = label(instance).filterNot(Char::isWhitespace).lowercase()
            if (code !in '2'.code..'9'.code || KeyboardShortcuts.t9Letters[code.toChar()] != letters) return null
            return mapping(ShortcutKeyboard.NINE)[letters]
        }
        if (layout == KeyboardShortcutLayout.KEYBOARD18) {
            val letters = label(instance).filterNot(Char::isWhitespace).lowercase()
            val group = Keyboard18Keys.group(code) ?: Keyboard18Keys.groups.firstOrNull {
                it.first() == code.toChar().lowercaseChar() && it == letters
            }
            return mapping(ShortcutKeyboard.KEYBOARD18)[group].takeIf { group == letters }
        }
        if (layout == KeyboardShortcutLayout.KEYBOARD14) {
            // Only the generated private codes: native M shares the label of the 14-key M group.
            val letters = label(instance).filterNot(Char::isWhitespace).lowercase()
            val group = Keyboard14Keys.group(code)
            return mapping(ShortcutKeyboard.KEYBOARD14)[group].takeIf { group == letters }
        }
        if (code !in 'a'.code..'z'.code && code !in 'A'.code..'Z'.code) return null
        val label = fields[1].get(instance) as? String ?: return null
        // Native key labels can stay uppercase while input codes remain lowercase.
        // Require the same single letter without conflating display case and input case.
        if (label.length != 1 || !label[0].equals(code.toChar(), ignoreCase = true)) return null
        return mapping(ShortcutKeyboard.QWERTY)[code.toChar().lowercaseChar().toString()]
    }

    fun actionKey(source: Any, action: String): Any {
        require(KeyboardShortcuts.isAction(action))
        val args = fields.map { it.get(source) }.toTypedArray()
        args[0] = action.first().code
        args[1] = action
        args[8] = listOf(action)
        return constructor.newInstance(*args)
    }
}
