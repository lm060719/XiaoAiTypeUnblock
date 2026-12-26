package io.mo.xatype.language

import io.mo.xatype.compat.KeyboardAbi
import io.mo.xatype.shape.ShapeHostBridge
import io.mo.xatype.shape.ShapeHostKeyAdapter
import org.junit.Assert.*
import org.junit.Test
import org.junit.Rule
import org.junit.rules.TemporaryFolder

class JapaneseEngineTest {
    @get:Rule val temp = TemporaryFolder()
    private val engine = JapaneseEngine { if (it == "にほんご") listOf("日本語", "日本後") else emptyList() }

    @Test fun transliteration() {
        for ((raw, kana) in mapOf("nihongo" to "にほんご", "konnichiha" to "こんにちは",
            "kan'i" to "かんい", "shinjuku" to "しんじゅく", "gakkou" to "がっこう",
            "chotto" to "ちょっと", "matcha" to "まっちゃ", "kitte" to "きって",
            "shisichititsutu" to "ししちちつつ", "kya" to "きゃ", "xtu" to "っ",
            "ryokou" to "りょこう", "ko-hi-" to "こーひー", "n" to "n", "nn" to "ん",
            "nyuuryoku" to "にゅうりょく", "kannji" to "かんじ")) {
            assertEquals(raw, kana, Romaji.convert(raw))
        }
    }

    @Test fun choiceAndDeletion() {
        assertFalse(engine.backspace().consumed)
        assertFalse(engine.input(' ').consumed)
        engine.inputText("nihongo")
        assertEquals(listOf("日本語", "にほんご", "ニホンゴ", "日本後", "nihongo"), engine.candidates.map { it.text })
        assertNull(engine.select(20))
        assertEquals("にほんg", engine.backspace().code)
        assertEquals("にほんご", engine.input('o').code)
        assertEquals("日本語", engine.input(' ').commit)
        assertEquals("", engine.code)
        assertEquals("にほんご", engine.replaceCode("にほんご").code)
        assertEquals("ニホンゴ", engine.select(2))
        assertEquals("かん", engine.inputText("kan ").commit)
        assertEquals("日本語。", engine.inputText("nihongo.").commit)
    }

    @Test fun safeFallbackAndBoundedInput() {
        val broken = JapaneseEngine { error("bad cache") }
        assertEquals("きゃ", broken.inputText("kya ").commit)
        assertFalse(broken.replaceCode("a".repeat(65)).consumed)
        assertEquals("あ".repeat(64), broken.inputText("a".repeat(65)).commit)
        assertEquals("あ", broken.code)
        broken.clear()
        assertTrue(broken.candidates.isEmpty())
    }

    @Test fun hostKeyDeliveryAndSelection() {
        val loader = javaClass.classLoader!!
        val abi = KeyboardAbi.reference(loader)
        val bridge = ShapeHostBridge(loader, abi)
        val keys = ShapeHostKeyAdapter(loader, bridge, abi)
        val proxy = bridge.create(engine) as z8.p
        val commits = StringBuilder()
        val callbacks = object : ab.b1 {
            override fun u() = proxy
            override fun o() = false
            override fun K(text: String) { commits.append(text) }
            override fun y(result: z8.r) {}
        }
        for (c in "nihongo") assertTrue(keys.handle(ka.c(c.code, ka.f.CHAR), callbacks))
        assertEquals("日本語", proxy.s().first().text)
        assertTrue(keys.handle(ka.c(32, ka.f.SPACE), callbacks))
        assertEquals("日本語", commits.toString())
        assertSame(z8.t, proxy.f())
        proxy.o("nihongo")
        assertEquals("ニホンゴ", proxy.n(2, "").first)
        for (c in "か゛つ゛こう") assertTrue(keys.handle(ka.c(c.code, ka.f.CHAR), callbacks))
        assertEquals("がっこう", engine.code)
        assertTrue(keys.handle(ka.c(KanaFlick.SHORTEN.code, ka.f.CHAR), callbacks))
        assertEquals("【がっこ】う", engine.snapshot().display)
        assertTrue(keys.handle(ka.c(KanaFlick.EXTEND.code, ka.f.CHAR), callbacks))
        assertEquals("がっこう", engine.snapshot().display)
        assertTrue(keys.handle(ka.c(32, ka.f.SPACE), callbacks))
        assertTrue(keys.handle(ka.c('。'.code, ka.f.CHAR), callbacks))
        assertEquals("日本語がっこう。", commits.toString())
        proxy.destroy()
    }

    @Test fun interruptedOrInvalidImportCannotReplaceInstalledPack() {
        val directory = temp.newFolder()
        val pack = LanguageCatalog.japanese.copy(size = 3,
            digest = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad")
        pack.install(directory, "abc".byteInputStream())
        for (bad in listOf("", "ab", "abcx", "bad")) {
            assertTrue(runCatching { pack.install(directory, bad.byteInputStream()) }.isFailure)
            assertTrue(pack.verify(pack.file(directory)))
            assertEquals(1, directory.listFiles()!!.size)
        }
    }
}
