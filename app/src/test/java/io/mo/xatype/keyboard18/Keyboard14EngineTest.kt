package io.mo.xatype.keyboard18

import io.mo.xatype.keyboard.ShuangpinScheme
import java.io.File
import org.junit.Assert.*
import org.junit.Test

/** 14-key reuses the 18-key decoder with QWERTY letters paired two to a key. */
class Keyboard14EngineTest {
    private fun taps(pinyin: String) = pinyin.map { letter ->
        if (letter == '\'') letter else Keyboard14Keys.code(Keyboard14Keys.groups.first { letter in it }).toChar()
    }.joinToString("")
    private fun engine() = Keyboard18Engine(dictionary)

    @Test fun `smart reply keeps nihao in one composition`() = SmartReplyGroupedKeysTest.checkNihao(engine())

    @Test fun `layout pairs every letter exactly once in five five four rows`() {
        assertEquals(listOf(5, 5, 4), Keyboard14Keys.rows.map { it.size })
        assertEquals(('a'..'z').toList(), Keyboard14Keys.groups.joinToString("").toList().sorted())
        assertEquals(14, Keyboard14Keys.hints.size)
        // Private codes never collide with the 18-key range.
        Keyboard14Keys.groups.forEach { group ->
            assertNull(Keyboard18Keys.group(Keyboard14Keys.code(group)))
            assertSame(Keyboard14Keys, GroupedKeys.of(Keyboard14Keys.code(group)))
        }
        Keyboard18Keys.groups.forEach { assertSame(Keyboard18Keys, GroupedKeys.of(Keyboard18Keys.code(it))) }
    }

    @Test fun `why is offered for grouped initials`() {
        val engine = engine()
        engine.inputText(taps("wsm"))
        assertEquals("为什么", engine.candidates.first().text)
        assertEquals("为什么", engine.input(' ').commit)
        assertTrue(engine.raw.isEmpty())
    }

    @Test fun `common full pinyin words reach the first candidates`() {
        // Pairing makes some readings collide (nihao / buhao share BN UI GH AS OP); the word stays near the top.
        for ((pinyin, word) in listOf("nihao" to "你好", "women" to "我们", "shenme" to "什么", "zhongguo" to "中国")) {
            val engine = engine()
            engine.inputText(taps(pinyin))
            assertTrue("$pinyin: ${engine.candidates.take(3).map { it.text }}", engine.candidates.take(3).any { it.text == word })
        }
    }

    @Test fun `separator splits ambiguous syllables`() {
        val engine = engine()
        engine.inputText(taps("xi'an"))
        assertEquals("西安", engine.candidates.first().text)
        assertEquals("xi an", engine.candidates.first().spelling)
    }

    @Test fun `exact letters from long press constrain the group`() {
        val engine = engine()
        // "ta" typed with an exact t: the TY group must not offer "ya" readings.
        engine.inputText("t" + taps("a"))
        assertTrue(engine.candidates.filter { it.consumed == engine.raw.length }.all { it.spelling.startsWith("t") })
        engine.backspace(); engine.backspace()
        assertTrue(engine.raw.isEmpty())
    }

    @Test fun `learned compositions are stored apart from 18 key taps`() {
        val taps18 = Keyboard18Keys.code("u").toChar().toString()
        val taps14 = Keyboard14Keys.code("ui").toChar().toString()
        assertNotEquals(Keyboard18Engine.compositionKey(null, taps18, Keyboard18Keys),
            Keyboard18Engine.compositionKey(null, taps14, Keyboard14Keys))
        // The 18-key key format is unchanged, so existing learning survives the upgrade.
        assertEquals(Keyboard18Engine.compositionKey(null, taps18), Keyboard18Engine.compositionKey(null, taps18, Keyboard18Keys))
        assertTrue(Keyboard18Engine.compositionKey(null, taps14, Keyboard14Keys).startsWith("K14:QUANPIN:"))
    }

    @Test fun `double pinyin decodes through paired keys`() {
        val scheme = ShuangpinScheme.XIAOHE
        val dictionary = File(asset).inputStream().use { Keyboard18Dictionary.read(it, scheme, Keyboard14Keys) }
        val engine = Keyboard18Engine(dictionary)
        // 小鹤: ni hao -> ni hc
        engine.inputText(taps("nihc"))
        assertTrue(engine.candidates.take(3).any { it.text == "你好" })
    }

    @Test fun `native reading locks the original double pinyin syllables`() {
        val dict = File(asset).inputStream().use {
            Keyboard18Dictionary.read(it, ShuangpinScheme.XIAOHE, Keyboard14Keys)
        }
        val engine = Keyboard18Engine(dict, nativeCandidates = { queries ->
            if ("ni'hao" in queries) listOf(
                NativePinyinCandidate("倪好", "ni'hao", "ni'hao", 0, 5000, userSource = true, rank = 0)
            ) else emptyList()
        })
        val original = taps("nihc")
        engine.inputText(original)
        assertTrue(engine.choosePinyin(engine.pinyinVariants().indexOf("ni'hao")).consumed)
        assertEquals("nihc", engine.raw)
        assertTrue(engine.candidates.any { it.text == "倪好" && it.code == "ni hc" })
        assertEquals(original, engine.backspace().raw)
    }

    @Test fun `14-key M CV CV queries mcc and promotes native user name to first candidate`() {
        var queried = emptyList<String>()
        var selected: Pair<String, Int>? = null
        val engine = Keyboard18Engine(
            dictionary,
            nativeCandidates = { queries ->
                queried = queries
                if ("mcc" in queries) listOf(
                    NativePinyinCandidate("马成翀", "m'c'c", "mcc", 0, 5000, userSource = true, rank = 0),
                    NativePinyinCandidate("马", "m", "mcc", 1, 10000, userSource = false, rank = 1)
                ) else emptyList()
            },
            onNativeSelect = { query, index -> selected = query to index }
        )
        engine.inputText(taps("mcc"))
        assertTrue("mcc must be queried directly: $queried", "mcc" in queried)
        assertFalse("v cannot start a pinyin syllable: $queried", queried.any { 'v' in it })
        assertEquals("马成翀", engine.candidates.first().text)
        assertEquals("m'c'c", engine.display)
        assertFalse("m'c'c" in engine.pinyinVariants())
        assertEquals("马成翀", engine.select(0))
        assertTrue(engine.raw.isEmpty())
        assertEquals("mcc" to 0, selected)
    }

    @Test fun `14-key M CV CV still promotes native system-source candidate over stitched abbreviations`() {
        val engine = Keyboard18Engine(
            dictionary,
            nativeCandidates = { queries ->
                if ("mcc" in queries) listOf(
                    NativePinyinCandidate("马成翀", "m'c'c", "mcc", 0, 500, userSource = false, rank = 0)
                ) else emptyList()
            }
        )
        engine.inputText(taps("mcc"))
        assertEquals("马成翀", engine.candidates.first().text)
        assertEquals("m'c'c", engine.display)
    }

    @Test fun `18-key M XC XC queries mcc and promotes native user name to first candidate`() {
        val dict18 = File(asset).inputStream().use { Keyboard18Dictionary.read(it, null, Keyboard18Keys) }
        var queried = emptyList<String>()
        val engine = Keyboard18Engine(
            dict18,
            nativeCandidates = { queries ->
                queried = queries
                buildList {
                    if ("mxx" in queries) add(NativePinyinCandidate("没消息", "m'x'x", "mxx", 0, 200, userSource = false, rank = 0))
                    if ("mcc" in queries) add(NativePinyinCandidate("马成翀", "m'c'c", "mcc", 0, 5000, userSource = true, rank = 0))
                }
            }
        )
        val taps18 = listOf("m", "xc", "xc").joinToString("") { Keyboard18Keys.code(it).toChar().toString() }
        engine.inputText(taps18)
        assertTrue("18-key must query mcc: $queried", "mcc" in queried)
        assertEquals("马成翀", engine.candidates.first().text)
    }

    companion object {
        private val asset = listOf("src/main/assets/keyboard18/pinyin.table", "app/src/main/assets/keyboard18/pinyin.table")
            .first { File(it).isFile }
        private val dictionary by lazy { File(asset).inputStream().use { Keyboard18Dictionary.read(it, null, Keyboard14Keys) } }
    }
}
