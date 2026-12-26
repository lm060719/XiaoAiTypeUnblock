package io.mo.xatype.language

import org.junit.Assert.*
import org.junit.Test

class JapaneseExtensionsTest {
    @Test fun romajiSelectionReportsPredictionUntilNextCompositionOrClear() {
        val engine = JapaneseEngine { emptyList() }
        engine.inputText("anata")
        assertFalse(engine.isPredicting)
        assertEquals("あなた", engine.select(0))
        assertTrue(engine.isPredicting)
        assertEquals("の", engine.snapshot().candidates.first().text)
        assertEquals("の", engine.select(0))
        assertTrue(engine.isPredicting)
        engine.input('a')
        assertFalse(engine.isPredicting)
        engine.select(0)
        engine.clear()
        assertFalse(engine.isPredicting)

        engine.predictions = false
        engine.inputText("anata ")
        assertFalse(engine.isPredicting)
        assertTrue(engine.candidates.isEmpty())
    }

    @Test fun allFlickDirectionsAndThreshold() {
        val offsets = listOf(9f to 9f, -10f to 0f, 2f to -15f, 20f to -16f, 0f to 12f)
        assertEquals("かきくけこ", offsets.map { (x, y) ->
            KanaFlick.rows[1][KanaFlick.direction(x, y, 10f)]
        }.joinToString(""))
        assertEquals(12, KanaFlick.rows.size)
        assertTrue(KanaFlick.rows.filterNot { it == "゛゜" }.all { it.length == 5 })
        assertEquals('ば', KanaFlick.cycle('は'))
        assertEquals('ぱ', KanaFlick.cycle('ば'))
        assertEquals('は', KanaFlick.cycle('ぱ'))
        assertEquals('っ', KanaFlick.cycle('つ'))
        assertEquals('ょ', KanaFlick.cycle('よ'))
    }

    @Test fun directKanaAndSegmentedConfirmation() {
        val engine = JapaneseEngine { if (it == "がっこう") listOf("学校") else emptyList() }
        engine.input('か')
        engine.modifyKana()
        engine.input('つ')
        engine.modifyKana()
        engine.inputText("こうです")
        assertEquals("がっこうです", engine.code)
        engine.moveBoundary(-2)
        assertEquals("です", engine.remaining)
        assertEquals("学校", engine.input(' ').commit)
        assertEquals("です", engine.code)
        assertEquals("です", engine.select(0))
        assertEquals("", engine.code)
    }

    @Test fun boundariesCanBeExtendedOrCancelledWithoutLosingOriginalKeys() {
        val engine = JapaneseEngine { emptyList() }
        engine.inputText("nihongo")
        engine.moveBoundary(-50)
        assertEquals("に", engine.segment)
        engine.moveBoundary(1)
        assertEquals("にほ", engine.segment)
        engine.backspace()
        assertEquals("にほんご", engine.segment)
        assertEquals("にほんg", engine.backspace().code)
        engine.moveBoundary(-1)
        assertEquals("", engine.remaining)
    }

    @Test fun personalDictionaryPriorityAndValidation() {
        val engine = JapaneseEngine { listOf("箸") }
        engine.personal = JapaneseWords.parse("はし 橋\nはし 端\nきー Key A")
        engine.inputText("hashi")
        assertEquals("橋", engine.candidates[0].text)
        assertEquals("端", engine.candidates[1].text)
        assertEquals("Key A", engine.personal["きー"]!!.single())
        for (invalid in listOf("bad test", "はし", "はし " + "a".repeat(49))) {
            assertTrue(runCatching { JapaneseWords.parse(invalid) }.isFailure)
        }
    }

    @Test fun learnedOrderContextAndSessionIsolation() {
        val engine = JapaneseEngine { listOf("橋", "箸") }
        val words = JapaneseWords()
        engine.learning = words
        repeat(2) {
            engine.inputText("hashi")
            engine.select(engine.candidates.indexOfFirst { it.text == "箸" })
            engine.inputText("wo")
            engine.select(engine.candidates.indexOfFirst { it.text == "を" })
        }
        engine.inputText("hashi")
        assertEquals("箸", engine.select(0))
        assertEquals("を", engine.suggestions.first())
        engine.predictions = false
        assertTrue(engine.suggestions.isEmpty())
        engine.clear()
        engine.learning = null
        engine.inputText("hashi")
        assertEquals("橋", engine.select(0))
        assertEquals(listOf("箸"), words.preferred("はし"))
    }

    @Test fun nativeEngineRechecksLearningWhenEditorChanges() {
        val engine = JapaneseEngine { listOf("橋", "箸") }
        val learned = JapaneseWords()
        var allowed = false
        engine.learning = learned
        engine.allowLearning = { allowed }
        repeat(2) {
            engine.inputText("hashi")
            engine.select(engine.candidates.indexOfFirst { it.text == "箸" })
        }
        assertTrue(learned.preferred("はし").isEmpty())
        allowed = true
        repeat(2) {
            engine.inputText("hashi")
            engine.select(engine.candidates.indexOfFirst { it.text == "箸" })
        }
        assertEquals(listOf("箸"), learned.preferred("はし"))
        allowed = false
        engine.inputText("hashi")
        assertEquals("橋", engine.candidates.first().text)
    }

    @Test fun learningIsBoundedAndSkipsInvalidReadings() {
        var saved = emptyMap<String, Int>()
        val words = JapaneseWords { saved = it }
        words.learn("abc", "text", "")
        assertTrue(saved.isEmpty())
        repeat(750) { words.learn("あ", "語$it", "") }
        assertEquals(600, saved.size)
    }

    @Test fun newestCompatibleReleaseIsChosenRegardlessOfOrder() {
        val files = org.json.JSONArray()
        for (name in listOf("ja-JP-v4.xalang", "ko-KR-v9.xalang", "ja-JP-v2.xalang", "ja-JP-v5.apk")) {
            files.put(org.json.JSONObject().put("name", name).put("size", 72000000)
                .put("digest", "sha256:" + "b".repeat(64)))
        }
        files.put(org.json.JSONObject().put("name", "ja-JP-v8.xalang"))
        val next = LanguageUpdate.latest(LanguageCatalog.japanese, org.json.JSONObject().put("assets", files))
        assertEquals(4, next.version)
    }

    @Test fun releaseMetadataCannotDowngradeOrSelectArbitraryPaths() {
        val base = LanguageCatalog.japanese
        val hash = "a".repeat(64)
        val update = LanguageUpdate.resolve(base, "2:78000000:$hash")
        assertEquals(2, update.version)
        assertEquals(update, LanguageUpdate.resolve(base, LanguageUpdate.record(update)))
        for (record in listOf("1:78000000:$hash", "3:1:$hash", "3:999999999:$hash",
            "3:78000000:../../bad", "2:78000000:$hash")) {
            assertSame(update, LanguageUpdate.resolve(update, record))
        }
    }
}
