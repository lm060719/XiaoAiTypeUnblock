package io.mo.xatype.language

import java.io.File
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import org.junit.Assert.*

class JapanesePackTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun compileAndExerciseRealDictionary() {
        val directory = File("../work/ja")
        val spec = LanguageCatalog.japanese
        val online = System.getenv("XATYPE_DOWNLOAD_JA") == "1"
        assumeTrue(online || spec.sources.keys.all { File(directory, it).exists() })
        directory.mkdirs()
        val output = if (online) File(directory, "online") else temp.newFolder()
        if (!online) {
            val chunks = File(output, "ja-JP-download").apply { mkdirs() }
            spec.sources.keys.forEach { name -> File(directory, name).copyTo(File(chunks, name)) }
        }
        spec.download(output, online) { println(it) }
        val pack = spec.file(output).copyTo(File(directory, "ja-JP.xalang"), overwrite = true)
        assertTrue(spec.verify(pack))
        val dictionary = JapaneseDictionary.open(pack).Decoder()
        val engine = spec.load(pack)()
        for ((text, expected) in mapOf("nihongo" to "日本語", "toukyou" to "東京", "gakkou" to "学校",
            "kyouhatenkigaiidesune" to "今日は天気がいいですね", "watashihanihonjindesu" to "私は日本人です")) {
            assertEquals(expected, engine.inputText("$text ").commit)
        }
        assertTrue(dictionary.convert("はし").containsAll(listOf("橋", "箸")))
        assertEquals("日本語", dictionary.convert("にほんご").first())
        assertEquals("日本", dictionary.convert("にほん").first())
        assertEquals("日本語", dictionary.convert("にほんご").first())
        dictionary.reset()
        assertTrue(dictionary.convert("").isEmpty())
        File(directory, "samples.txt").printWriter().use { out ->
            for (reading in listOf("にほんご", "とうきょう", "きょうはてんきがいいですね", "わたしはにほんじんです", "がっこう", "こんにちは", "はし", "すし", "ありがとう")) {
                out.println(reading + " " + dictionary.convert(reading).take(5))
            }
        }
    }
}
