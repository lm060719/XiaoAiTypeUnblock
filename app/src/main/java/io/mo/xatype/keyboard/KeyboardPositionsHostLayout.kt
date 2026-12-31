package io.mo.xatype.keyboard

import io.mo.xatype.language.KanaFlick
import io.mo.xatype.compat.KeyboardAbi
import io.mo.xatype.compat.abiField
import io.mo.xatype.keyboard18.GroupedKeys
import io.mo.xatype.keyboard18.Keyboard14Keys
import io.mo.xatype.keyboard18.Keyboard18Keys
import java.lang.ref.WeakReference
import java.util.IdentityHashMap

// A screen-wide gap is safe only when the host confirms the keyboard is docked.
internal fun landscapeSplitGap(screenWidthDp: Int, floating: Boolean?): Float? =
    if (floating == false) screenWidthDp * 0.175f else null

private const val DIGIT_HEIGHT_RATIO = 0.6f

/** Transform an already built layout, after the host has resolved editor actions and key sizes. */
internal class KeyboardPositionsHostLayout(loader: ClassLoader, abi: KeyboardAbi) {
    private val keys = KeyboardShortcutHostLayout(loader, abi)
    val layout = keys.layout
    private val row = abi.type("ka.e")
    private val float = Float::class.javaPrimitiveType
    private val bool = Boolean::class.javaPrimitiveType
    private val string = String::class.java
    private val rowConstructor = row.getConstructor(float, List::class.java, List::class.java)
    private val layoutConstructor = layout.getConstructor(string, string, List::class.java, List::class.java,
        Float::class.javaObjectType, Float::class.javaObjectType, bool, Float::class.javaObjectType, bool)
    private val layoutFields = ('a'..'i').map { layout.abiField(abi, it.toString()).apply { isAccessible = true } }
    private val rowKeys = row.abiField(abi, "a").apply { isAccessible = true }
    private val rowHeight = row.abiField(abi, "b").apply { isAccessible = true }
    private val rightKeys = row.abiField(abi, "c").apply { isAccessible = true }
    private data class AppliedLayout(
        val layout: WeakReference<Any>,
        val original: Any,
        val slots: Map<Any, Any>,
    )
    // Match published layouts and keys by identity. A rebuilt key may compare equal to an unmoved key.
    private val applied = mutableListOf<AppliedLayout>()

    internal fun layoutId(value: Any): String? = layoutFields[0].get(value) as? String

    @Synchronized
    fun reorder(incoming: Any, wechat: Boolean = false, splitGap: Float? = null, tablet: Boolean = false,
                numberRow: Boolean = false, minimal: Boolean = false, settings: (KeyboardPositions) -> String?): Any {
        applied.removeAll { it.layout.get() == null }
        // The host can restore a previous layout after leaving a temporary number/symbol panel.
        val original = applied.firstOrNull { it.layout.get() === incoming }?.original ?: incoming
        val slots = IdentityHashMap<Any, Any>()
        val updated = rebuild(original, wechat, splitGap, tablet, numberRow, minimal, settings, slots)
        if (updated == incoming) return incoming
        if (updated !== original) applied += AppliedLayout(WeakReference(updated), original, slots)
        return updated
    }

    fun isMinimal(layout: Any): Boolean {
        val last = (layoutFields[2].get(layout) as List<*>).lastOrNull() ?: return false
        val bottom = rowKeys.get(last) as List<*>
        return bottom.size == 5 && bottom[1]?.let(keys::code) == WechatQwerty.EMOJI &&
            bottom[2]?.let(keys::kind) == "SPACE" && bottom[3]?.let(keys::code) == PositionKeyCode.LANGUAGE
    }

    fun isKana(layout: Any): Boolean {
        val first = (layoutFields[2].get(layout) as List<*>).firstOrNull() ?: return false
        val kana = (rowKeys.get(first) as List<*>).getOrNull(1) ?: return false
        return keys.code(kana) == 'あ'.code
    }

    /** Use the nine-key column geometry, with a fourth kana row instead of a wide space bar.
     * Keep the host layout ID: switching to the T9 engine here would enable numeric decoding. */
    @Synchronized
    @Suppress("UNCHECKED_CAST")
    fun japanese(incoming: Any): Any {
        applied.removeAll { it.layout.get() == null }
        val original = applied.firstOrNull { it.layout.get() === incoming }?.original ?: incoming
        if (layoutId(original) != "qwerty") return original
        val rows = layoutFields[2].get(original) as List<Any>
        if (rows.size != 4 || rows.any { rightKeys.get(it) != null }) return original
        val grid = rows.map { rowKeys.get(it) as List<Any> }
        val all = grid.flatten()
        val letters = all.filter { keys.letter(it) && keys.code(it).toChar().lowercaseChar() in 'a'..'z' }
        if (letters.size != 26) return original
        val template = letters.first()
        val controls = all.associateBy(keys::code)
        val left = listOf(PositionKeyCode.SYMBOLS, PositionKeyCode.NUMBERS, PositionKeyCode.LANGUAGE, null)
        val right = listOf(PositionKeyCode.DELETE, null, PositionKeyCode.SPACE, PositionKeyCode.ENTER)
        val nine = KeyboardPositions.NINE.rows.first()
        val side = checkNotNull(nine.last()).weight
        val centre = checkNotNull(nine[1]).weight
        val widths = listOf(side, centre, centre, centre, side)
        val gap = layoutFields[5].get(original) as? Float ?: 0f
        val fixed = grid.first().mapNotNull(keys::width)
        val span = if (fixed.size == grid.first().size) fixed.sum() + gap * (fixed.size - 5) else null
        val rebuilt = rows.mapIndexed { i, source ->
            val items = (0..4).map { j ->
                val key = when (j) {
                    0 -> controls[left[i]] ?: when (i) {
                        0 -> keys.japaneseKey(template, KanaFlick.SHORTEN, "‹")
                        1 -> keys.japaneseKey(template, KanaFlick.EXTEND, "›")
                        2 -> keys.japaneseKey(template, '〜')
                        else -> keys.japaneseKey(template, KanaFlick.GLOBE, "中文")
                    }
                    4 -> controls[right[i]] ?: if (i == 1) keys.japaneseKey(template, 'ー') else return original
                    else -> {
                        val group = KanaFlick.rows[i * 3 + j - 1]
                        keys.japaneseKey(template, group.first(), if (group == "゛゜") group else group.first().toString())
                    }
                }
                val weight = widths[j] / centre
                val sized = keys.bottomKey(key, weight, span?.let { it * widths[j] / widths.sum() }, null)
                grid[i].firstNotNullOfOrNull(keys::height)?.let { keys.withHeight(sized, it) } ?: sized
            }
            rowConstructor.newInstance(rowHeight.get(source), items, null)
        }
        val args = layoutFields.map { it.get(original) }.toTypedArray()
        args[2] = rebuilt
        val updated = layoutConstructor.newInstance(*args)
        if (updated == incoming) return incoming
        applied += AppliedLayout(WeakReference(updated), original, emptyMap())
        return updated
    }

    @Synchronized
    fun originalSlot(key: Any): Any = applied.firstNotNullOfOrNull { it.slots[key] } ?: key

    @Synchronized
    fun hasNumberRow(value: Any) = applied.any {
        it.layout.get() === value && (layoutFields[2].get(value) as List<*>).size >
            (layoutFields[2].get(it.original) as List<*>).size
    }

    @Synchronized
    fun isSplit(value: Any) = applied.any { it.layout.get() === value } && layoutFields[7].get(value) != null

    @Suppress("UNCHECKED_CAST")
    private fun rebuild(original: Any, wechat: Boolean, splitGap: Float?, tablet: Boolean, numberRow: Boolean,
                        minimal: Boolean, settings: (KeyboardPositions) -> String?, slots: MutableMap<Any, Any>): Any {
        val id = layoutId(original) ?: return original
        if (id != "qwerty" && id != "t9" && id != "stroke" && id != "number") return original
        val rows = layoutFields[2].get(original) as List<Any>
        // Split keyboards have a separate right-hand grid and can duplicate controls.
        if (rows.any { rightKeys.get(it) != null }) return original
        val originalRows = rows.map { rowKeys.get(it) as List<Any> }
        val compact = if (tablet && id == "qwerty") tabletRows(originalRows) else null
        val keyRows = compact ?: originalRows
        val allKeys = keyRows.flatten()
        val profile = when (id) {
            "t9" -> KeyboardPositions.NINE
            "number" -> KeyboardPositions.NUMBER
            "stroke" -> KeyboardPositions.STROKE
            else -> when (allKeys.firstNotNullOfOrNull { GroupedKeys.of(keys.code(it)) }) {
                Keyboard18Keys -> KeyboardPositions.GROUPED18
                Keyboard14Keys -> KeyboardPositions.GROUPED14
                else -> KeyboardPositions.QWERTY
            }
        }
        val raw = settings(profile)
        val saved = profile.saved(raw)
        val moves = profile.movedKeys(saved.order)
        val hidden = saved.hidden
        fun isSpacer(key: Any) = when (keys.kind(key)) {
            "GAP", "PLACEHOLDER" -> true
            else -> false
        }
        val spacer = if (splitGap != null && profile == KeyboardPositions.QWERTY && rows.size == 4 &&
            keyRows.take(3).map { items -> items.filterNot(::isSpacer).map { identity(it, profile) } } ==
                profile.rows.take(3).map { items -> items.map { it?.id } }
        ) allKeys.firstOrNull(::isSpacer) else null
        val bottom = if ((minimal || wechat || spacer != null) && profile == KeyboardPositions.QWERTY && keyRows.isNotEmpty())
            styledBottom(keyRows.last(), layoutFields[5].get(original) as? Float, spacer != null, minimal) else null
        val numberTemplate = if (numberRow && profile == KeyboardPositions.QWERTY && keyRows.isNotEmpty())
            keyRows.first().firstOrNull { !isSpacer(it) }?.takeIf { keys.code(it) != '1'.code } else null
        val addNumberRow = numberTemplate != null
        if (compact == null && moves.isEmpty() && hidden.isEmpty() && bottom == null && !addNumberRow) return original
        val effective = if (bottom == null) keyRows else keyRows.dropLast(1) + listOf(bottom)
        val byId = effective.flatten().groupBy { identity(it, profile) }
        // Some variants omit or duplicate a key. Apply each cycle only if all of its slots exist.
        val applicable = moves.filterKeys { start ->
            var slot = start
            do {
                if (byId[slot]?.size != 1) return@filterKeys false
                slot = moves.getValue(slot)
            } while (slot != start)
            true
        }
        if (compact == null && applicable.isEmpty() && hidden.isEmpty() && bottom == null && !addNumberRow) return original
        val split = spacer != null && bottom != null
        // The host measures fixedHeight on individual keys, including the split grid.
        // Keep the original total height, reserving one more gap for the digit row.
        val spacing = layoutFields[4].get(original) as? Float
        val compactSpacing = if (addNumberRow) spacing?.times(0.5f) else null
        val fixedHeight = numberTemplate?.let {
            val heights = keyRows.map { row -> row.firstNotNullOfOrNull(keys::height) ?: return@let null }
            val saved = (spacing ?: 0f) * (rows.size - 1) - (compactSpacing ?: 0f) * rows.size
            (heights.sum() + saved) / (rows.size + DIGIT_HEIGHT_RATIO)
        }
        fun fit(key: Any): Any {
            if (fixedHeight == null) return key
            return keys.withHeight(key, fixedHeight).also { copy ->
                slots[key]?.let { slots[copy] = it }
            }
        }
        val newRows = rows.mapIndexed { index, originalRow ->
            val items = effective[index]
            val replacements = items.map { slot ->
                val id = identity(slot, profile) ?: return@map slot
                val source = applicable[id] ?: id
                if (source in hidden && byId[source]?.size == 1) {
                    return@map when (val custom = saved.custom[source]) {
                        is CustomKey.Text -> keys.textSlot(slot, profile.preview(source, custom))
                        is CustomKey.Function -> byId[custom.id]?.singleOrNull()?.let { keys.functionInSlot(it, slot) }
                            ?: keys.emptySlot(slot)
                        null -> keys.emptySlot(slot)
                    }
                }
                if (source == id) return@map slot
                keys.keyInSlot(byId.getValue(source).single(), slot).also { slots[it] = slot }
            }
            if (split) {
                val (left, right) = splitRow(index, replacements.filterNot(::isSpacer), spacer, slots)
                rowConstructor.newInstance(rowHeight.get(originalRow), left.map(::fit), right.map(::fit))
            } else if (fixedHeight == null && items === originalRows[index] && items.indices.all { items[it] === replacements[it] }) originalRow
            else rowConstructor.newInstance(rowHeight.get(originalRow), replacements.map(::fit), null)
        }
        val finalRows = if (addNumberRow) {
            val template = numberTemplate
            val height = (rowHeight.get(rows.first()) as Float) * DIGIT_HEIGHT_RATIO
            fun fitDigit(key: Any) = fixedHeight?.let { keys.withHeight(key, it * DIGIT_HEIGHT_RATIO) } ?: key
            val numRow = if (split) {
                val left = "12345".map { keys.digitKey(template, it, fixedWidth = false) } +
                    keys.bottomKey(spacer, .5f, null, null)
                val right = listOf(keys.bottomKey(spacer, .5f, null, null)) +
                    "67890".map { keys.digitKey(template, it, fixedWidth = false) }
                rowConstructor.newInstance(height, left.map(::fitDigit), right.map(::fitDigit))
            } else {
                val digits = "1234567890".map { keys.digitKey(template, it) }
                rowConstructor.newInstance(height, digits.map(::fitDigit), null)
            }
            listOf(numRow) + newRows
        } else newRows
        val args = layoutFields.map { it.get(original) }.toTypedArray()
        args[2] = finalRows
        if (compactSpacing != null) args[4] = compactSpacing
        if (split) {
            args[6] = true // Rebuild when returning to portrait.
            args[7] = splitGap
        }
        return layoutConstructor.newInstance(*args)
    }

    private fun tabletRows(rows: List<List<Any>>): List<List<Any>>? {
        // Identify the host's docked tablet grid by its Tab and symbol-lock keys.
        if (rows.size != 4 || rows[0].firstOrNull()?.let(keys::code) != -18 ||
            rows[1].firstOrNull()?.let(keys::code) != -19) return null
        val profile = KeyboardPositions.QWERTY
        val byId = rows.flatten().groupBy { identity(it, profile) }
        val gap = keys.placeholder(rows[0].first(), .5f)
        return profile.rows.mapIndexed { index, row ->
            val items = row.map { position ->
                val slot = position ?: return null
                val sources = byId[slot.id] ?: return null
                val source = if (slot.id == PositionKeyCode.SHIFT) sources.first() else sources.singleOrNull() ?: return null
                val weight = if (slot.id == PositionKeyCode.SYMBOLS) 1.4f else slot.weight
                keys.bottomKey(source, weight, null, null)
            }
            if (index == 1) listOf(gap) + items + gap else items
        }
    }

    // Each half spans 5.5 units. Drop full-width fixed sizes so the host measures
    // both touch targets and keycaps against the available half-row width.
    private fun splitRow(index: Int, row: List<Any>, spacer: Any, slots: MutableMap<Any, Any>):
        Pair<List<Any>, List<Any>> {
        fun sized(source: Any, weight: Float = 1f): Any =
            keys.bottomKey(source, weight, null, null).also { copy ->
                slots[source]?.let { slots[copy] = it }
            }
        fun letters(start: Int, end: Int) = row.subList(start, end).map { sized(it) }
        return when (index) {
            0 -> (letters(0, 5) + sized(spacer, .5f)) to (listOf(sized(spacer, .5f)) + letters(5, 10))
            1 -> (listOf(sized(spacer, .5f)) + letters(0, 5)) to (letters(4, 9) + sized(spacer, .5f))
            2 -> (listOf(sized(row[0], 1.5f)) + letters(1, 5)) to (letters(4, 8) + sized(row[8], 1.5f))
            else -> listOf(sized(row[0], 2f), sized(row[1]), sized(row[2]), sized(row[3], 1.5f)) to
                listOf(sized(row[3], 1.5f), sized(row[4]), sized(row[5]), sized(row[6], 2f))
        }
    }

    private fun styledBottom(row: List<Any>, spacing: Float?, split: Boolean, minimal: Boolean): List<Any>? {
        val codes = row.map { identity(it, KeyboardPositions.QWERTY) }
        if (codes != KeyboardPositions.QWERTY.rows.last().map { it?.id }) return null
        // Split rows are weighted separately. Keep the actual period key and its native actions.
        if (split) return listOf(row[1], keys.emojiKey(row[2])) + row.drop(2)
        val widths = row.map(keys::width)
        if (widths.any { it != null } && widths.any { it == null }) return null
        // The right end of the wide space bar retains the native language action.
        val weights = if (minimal) listOf(1.15f, 1.15f, 4.05f, 1.15f, 2.5f)
            else listOf(1.5f, 1f, 1f, 3.4f, 1.1f, 2f)
        val sources = if (minimal) listOf(row[1], keys.emojiKey(row[2]), row[3], row[5], row[6])
            else listOf(row[1], keys.emojiKey(row[2]), row[2], row[3], row[5], row[6])
        val available = if (widths.first() == null) null
            else widths.filterNotNull().sum() + (spacing ?: 0f) * (row.size - sources.size)
        return sources.mapIndexed { index, key ->
            val weight = weights[index]
            keys.bottomKey(key, weight, available?.let { it * weight / weights.sum() },
                if (!minimal && index == 2) keys.label(row[4]) else null)
        }
    }

    private fun identity(key: Any, profile: KeyboardPositions): Int? {
        val code = keys.code(key)
        val kind = keys.kind(key)
        if (kind == "GAP" || kind == "PLACEHOLDER") return null
        if (profile == KeyboardPositions.NINE || profile == KeyboardPositions.NUMBER) {
            val letters = if (profile == KeyboardPositions.NINE) KeyboardShortcuts.t9Letters[code.toChar()] else null
            if (letters != null) {
                return code.takeIf { kind == "CHAR" && keys.label(key).equals(letters, ignoreCase = true) }
            }
            val normalized = when (kind) {
                "BACKSPACE" -> PositionKeyCode.DELETE
                "ENTER" -> PositionKeyCode.ENTER
                "SPACE" -> PositionKeyCode.SPACE
                else -> code
            }
            return normalized.takeIf(profile.keys::containsKey)
        }
        if (profile == KeyboardPositions.STROKE) {
            // Stroke keys 1–6 use digit codes and resource-backed labels. A literal digit is a side key.
            if (code in '1'.code..'6'.code && keys.label(key) == code.toChar().toString()) return null
            return code.takeIf(profile.keys::containsKey)
        }
        val id = when (code) {
            in 'A'.code..'Z'.code -> code.toChar().lowercaseChar().code
            '，'.code -> PositionKeyCode.COMMA
            '。'.code -> PositionKeyCode.PERIOD
            '\''.code -> if (profile == KeyboardPositions.GROUPED14) PositionKeyCode.SEPARATOR else code
            else -> code
        }
        return id.takeIf(profile.keys::containsKey)
    }
}
