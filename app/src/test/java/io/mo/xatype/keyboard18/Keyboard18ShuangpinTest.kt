package io.mo.xatype.keyboard18

import io.mo.xatype.keyboard.ShuangpinScheme
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.GZIPOutputStream
import org.junit.Assert.*
import org.junit.Test

class Keyboard18ShuangpinTest {
    private fun dictionary(scheme: ShuangpinScheme?, keys: GroupedKeys = Keyboard18Keys) = ByteArrayOutputStream().apply {
        GZIPOutputStream(this).bufferedWriter().use { it.write(
            "你好\tni hao\t100000\n为什么\twei shen me\t200000\n中国\tzhong guo\t100000\n" +
                "中\tzhong\t10000\n国\tguo\t10000\n应\tying\t10000\n爱\tai\t10000\n嗯\ten\t10000\n" +
                "去\tqu\t10000\n却\tque\t10000\n") }
    }.toByteArray().inputStream().use { Keyboard18Dictionary.read(it, scheme, keys) }
    private fun grouped(code: String, keys: GroupedKeys = Keyboard18Keys) = code.map { letter ->
        keys.code(if (letter == ';') keys.semicolonGroup else keys.groups.first { letter in it }).toChar()
    }.joinToString("")

    @Test fun `encoder matches independently generated upstream vectors for every corpus syllable`() {
        val source = checkNotNull(javaClass.getResourceAsStream("/shuangpin-reference.tsv"))
        val differences = mutableListOf<String>()
        source.bufferedReader().useLines { lines -> lines.forEach { line ->
            val (id, syllable, expected) = line.split('\t')
            val scheme = ShuangpinScheme.valueOf(id)
            val canonical = scheme.encodeSyllable(syllable)
            val codes = expected.split(',').filter { it != "-" }
            val actual = listOfNotNull(canonical, scheme.alternateSyllableCode(syllable)).toSet()
            val complete = codes.filter { it.length == 2 || it == canonical }.toSet()
            if ((codes.isNotEmpty() && canonical !in codes) || actual != complete)
                differences.add("$id / $syllable -> $actual, expected $complete")
        } }
        assertTrue(differences.joinToString("\n"), differences.isEmpty())
    }

    @Test fun `complete shuangpin keeps grouped alternatives but excludes longer predictions`() {
        val rows = "只要\tzhi yao\t100000\n只\tzhi\t10000\n只要你\tzhi yao ni\t50000\n着眼\tzhuo yan\t30000\n"
        val bytes = ByteArrayOutputStream().apply {
            GZIPOutputStream(this).bufferedWriter().use { it.write(rows) }
        }.toByteArray()
        for (scheme in ShuangpinScheme.entries) {
            val engine = Keyboard18Engine(Keyboard18Dictionary.read(bytes.inputStream(), scheme))
            val code = scheme.encodeSyllable("zhi") + scheme.encodeSyllable("yao")
            engine.inputText(grouped(code))
            val readings = engine.pinyinVariants()
            assertEquals(scheme.name, listOf("zhi yao", "zhi"), readings.take(2))
            assertFalse("zhi yao ni" in readings)
            assertTrue(engine.candidates.any { it.text == "只要你" })
            if (scheme == ShuangpinScheme.ZIRANMA) assertTrue("zhuo yan" in readings)
        }
    }

    @Test fun `seven schemes decode why with exact codes and ambiguous 18-key taps`() {
        val codes = mapOf(ShuangpinScheme.XIAOHE to "wwufme", ShuangpinScheme.ZIRANMA to "wzufme",
            ShuangpinScheme.WEIRUAN to "wzufme", ShuangpinScheme.SOUGOU to "wzufme",
            ShuangpinScheme.ZHINENG_ABC to "wqvfme", ShuangpinScheme.PINYIN_JIAJIA to "wwirme",
            ShuangpinScheme.ZIGUANG to "wkiwme")
        for ((scheme, code) in codes) for (input in listOf(code, grouped(code))) {
            val engine = Keyboard18Engine(dictionary(scheme))
            engine.inputText(input)
            assertEquals("$scheme", "为什么", engine.candidates.first().text)
            assertEquals("wei shen me", engine.candidates.first().spelling)
            assertEquals("为什么", engine.input(' ').commit)
            assertTrue(engine.raw.isEmpty())
        }
    }

    @Test fun `zero initials follow scheme conventions and exact letters constrain grouped alternatives`() {
        for (scheme in ShuangpinScheme.entries) {
            val engine = Keyboard18Engine(dictionary(scheme))
            val code = if (scheme in setOf(ShuangpinScheme.XIAOHE, ShuangpinScheme.ZIRANMA)) "ai" else when (scheme) {
                ShuangpinScheme.PINYIN_JIAJIA -> "os"
                ShuangpinScheme.ZIGUANG -> "op"
                else -> "ol"
            }
            engine.inputText(code)
            assertTrue("$scheme / $code", engine.candidates.any { it.text == "爱" })
        }
        val engine = Keyboard18Engine(dictionary(ShuangpinScheme.XIAOHE))
        engine.inputText("wsm")
        assertFalse(engine.candidates.any { it.text == "为什么" })
    }

    @Test fun `unmatched pairs keep their letters and let the following syllables decode`() {
        val learned = mutableListOf<String>()
        val engine = Keyboard18Engine(dictionary(ShuangpinScheme.XIAOHE), learn = { learned.add(it) })
        val qw = grouped("qw")
        engine.inputText(qw)
        assertEquals("qw", engine.display)
        assertEquals("qw", engine.input(' ').commit)
        engine.inputText(qw + grouped("nihc"))
        assertEquals("qw ni hao", engine.display)
        assertEquals("qw你好", engine.input(' ').commit)
        assertTrue(learned.isEmpty())
        engine.inputText(qw + qw + grouped("nihc"))
        assertEquals("qwqw你好", engine.commitAll())
    }

    @Test fun `two syllable shuangpin prefers the complete word over a learned prefix`() {
        val engine = Keyboard18Engine(dictionary(ShuangpinScheme.XIAOHE))
        repeat(3) {
            engine.inputText("ni")
            engine.select(engine.candidates.indexOfFirst { it.text == "你" })
            engine.clear()
        }
        engine.inputText("nihc")
        assertEquals("你好", engine.candidates.first().text)
    }

    @Test fun `partial selection keeps the suffix and supports deletion restore and delimiters`() {
        val engine = Keyboard18Engine(dictionary(ShuangpinScheme.XIAOHE))
        engine.inputText("vsgo")
        val prefix = engine.candidates.indexOfFirst { it.text == "中" && it.consumed == 2 }
        assertTrue(prefix >= 0)
        assertEquals("中", engine.select(prefix))
        assertEquals("go", engine.raw)
        assertEquals("国", engine.commitAll())
        engine.restore(grouped("nihc"))
        engine.backspace()
        assertEquals(3, engine.raw.length)
        engine.input(grouped("c").single())
        assertEquals("你好", engine.commitAll())
        engine.inputText("ni'hc")
        assertEquals("你好", engine.commitAll())
        engine.inputText("n'ihc")
        assertFalse(engine.candidates.any { it.text == "你好" })
    }

    @Test fun `semicolon finals can be tapped on L or selected exactly without changing full pinyin punctuation`() {
        for (scheme in listOf(ShuangpinScheme.WEIRUAN, ShuangpinScheme.SOUGOU, ShuangpinScheme.ZIGUANG)) {
            val engine = Keyboard18Engine(dictionary(scheme))
            engine.inputText(grouped("y;"))
            assertTrue(engine.candidates.any { it.text == "应" })
            engine.clear()
            assertTrue(engine.restore("y;").consumed)
            assertEquals("应", engine.commitAll())
            engine.inputText("yl")
            assertFalse(engine.candidates.any { it.text == "应" })
        }
        val full = Keyboard18Engine(dictionary(null))
        assertFalse(full.restore("y;").consumed)
        full.inputText("nihao")
        assertEquals("你好;", full.input(';').commit)
    }

    @Test fun `all seven modes decode common phrases using the shipped dictionary`() {
        val asset = listOf(File("src/main/assets/keyboard18/pinyin.table"),
            File("app/src/main/assets/keyboard18/pinyin.table")).first { it.isFile }
        for (scheme in ShuangpinScheme.entries) {
            val corpus = asset.inputStream().use { Keyboard18Dictionary.read(it, scheme) }
            assertTrue(corpus.entries.size > 64_000)
            val engine = Keyboard18Engine(corpus)
            val expected = when (scheme) {
                ShuangpinScheme.ZIRANMA, ShuangpinScheme.WEIRUAN, ShuangpinScheme.SOUGOU -> "掐"
                ShuangpinScheme.ZHINENG_ABC -> "前"
                else -> "请问"
            }
            engine.inputText(grouped("qw"))
            assertEquals(scheme.name, expected, engine.input(' ').commit)
            val hello = scheme.encodeSyllable("ni") + scheme.encodeSyllable("hao")
            engine.inputText(grouped("qw" + hello))
            assertEquals(scheme.name, expected + "你好", engine.input(' ').commit)
            for ((text, pinyin) in listOf("你好" to "ni hao", "为什么" to "wei shen me", "中国" to "zhong guo")) {
                val code = pinyin.split(' ').joinToString("") { checkNotNull(scheme.encodeSyllable(it)) }
                engine.inputText(grouped(code))
                assertTrue("$scheme / $text", engine.candidates.any { it.text == text })
                assertEquals(text, engine.select(engine.candidates.indexOfFirst { it.text == text }))
                assertTrue(engine.raw.isEmpty())
            }
        }
    }

    @Test fun `both layouts decode complete pinyin aliases and retain the original reading`() {
        val asset = listOf(File("src/main/assets/keyboard18/pinyin.table"),
            File("app/src/main/assets/keyboard18/pinyin.table")).first { it.isFile }
        val rows = asset.inputStream().use { Keyboard18Dictionary.entries(it) }
        val examples = listOf(Triple("去", "qu", "qv"), Triple("据", "ju", "jv"),
            Triple("许", "xu", "xv"), Triple("雨", "yu", "yv"), Triple("卷", "juan", "jvan"),
            Triple("群", "qun", "qvn"), Triple("却", "que", "qve"), Triple("略", "lue", "lve"),
            Triple("虐", "nue", "nve"), Triple("区域", "qu yu", "qvyv"))
        for (keys in GroupedKeys.all) {
            val engine = Keyboard18Engine(Keyboard18Dictionary.build(rows, null, keys))
            for ((word, reading, alias) in examples) {
                for (code in listOf(reading.replace(" ", ""), alias)) for (input in listOf(code, grouped(code, keys))) {
                    engine.restore(input)
                    val candidate = engine.candidates.singleOrNull { it.text == word && it.consumed == input.length && !it.suggestion }
                    assertEquals("${keys.title} / $code / $word", reading, candidate?.spelling)
                }
            }
            engine.restore(grouped("qv", keys))
            assertEquals("去", engine.candidates.first().text)
            val original = engine.raw
            engine.choosePinyin(engine.pinyinVariants().indexOf("qu"))
            assertEquals("qv", engine.raw)
            assertEquals(original, engine.backspace().raw)
            assertEquals("去", engine.commitAll())
        }
    }

    @Test fun `both layouts decode double pinyin aliases according to each scheme`() {
        for (scheme in ShuangpinScheme.entries) {
            val alternate = if (scheme in listOf(ShuangpinScheme.WEIRUAN, ShuangpinScheme.SOUGOU)) "qy" else "qv"
            for (keys in GroupedKeys.all) {
                val engine = Keyboard18Engine(dictionary(scheme, keys))
                for (code in listOf("qu", alternate)) for (input in listOf(code, grouped(code, keys))) {
                    engine.restore(input)
                    assertTrue("${keys.title} / $scheme / $code", engine.candidates.any {
                        it.text == "去" && it.consumed == input.length && !it.suggestion
                    })
                }
                engine.restore("qv")
                if (scheme == ShuangpinScheme.WEIRUAN) assertEquals("却", engine.candidates.first().text)
                if (alternate == "qy") assertFalse(engine.candidates.any { it.text == "去" && !it.suggestion })
            }
        }
    }
}
