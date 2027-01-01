package com.copydeep.deepkey.ime

import com.copydeep.deepkey.core.model.CandidateSelection
import com.copydeep.deepkey.core.model.ChineseEngine
import com.copydeep.deepkey.core.model.ChineseSchema
import com.copydeep.deepkey.core.model.ComposingState
import com.copydeep.deepkey.core.model.CustomPhrase
import com.copydeep.deepkey.ime.chinese.PendingChineseEngine
import com.copydeep.deepkey.ime.phrase.CustomPhraseIndex
import com.copydeep.deepkey.ime.prediction.AssetLexicon
import com.copydeep.deepkey.ime.prediction.Capitalization
import com.copydeep.deepkey.ime.prediction.EnglishHistoryEntry
import com.copydeep.deepkey.ime.prediction.EnglishPredictor
import com.copydeep.deepkey.ime.prediction.Lexicon
import com.copydeep.deepkey.ime.prediction.SuggestionKind
import com.copydeep.deepkey.ime.prediction.UserHistory
import com.copydeep.deepkey.ime.prediction.WordEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class InputSessionTest {

    @Test
    fun chineseColdStartBuffersBeforeEnglishPredictorIsReady() {
        val session = InputSession(
            predictor = null,
            chinese = PendingChineseEngine(ChineseSchema.T9),
        )
        assertFalse(session.hasEnglishPredictor)
        assertEquals(ChineseSchema.T9, session.chineseSchema)

        // English context updates are safe no-ops before predictor injection.
        session.updateContext("hel", Capitalization.OFF)
        assertTrue(session.suggestions.isEmpty())

        // T9 input buffers immediately via PendingChineseEngine.
        val s1 = session.inputChinese('6')
        val s2 = session.inputChinese('4')
        assertNotNull(s1)
        assertNotNull(s2)
        assertEquals("64", session.chineseComposing?.rawBuffer)
        assertTrue(session.chineseComposing?.pinyinOptions?.contains("ni") == true)

        // Swapping in a real Chinese engine passes the fail-closed default learning flag (false).
        var observedLearning: Boolean? = null
        val spyEngine = object : ChineseEngine {
            override val composing: ComposingState? = null
            override fun setLearningEnabled(enabled: Boolean) {
                observedLearning = enabled
            }
            override fun input(letter: Char): ComposingState? = null
            override fun backspace(): ComposingState? = null
            override fun select(index: Int): CandidateSelection? = null
            override fun commit(): String? = null
            override fun restore(buffer: String, lockedPinyin: String?): ComposingState? = null
            override fun reset() = Unit
        }
        session.replaceChineseEngine(spyEngine)
        assertEquals(false, observedLearning)

        // Hot-injecting the English predictor enables English predictions cleanly.
        val emptyLexicon = object : Lexicon {
            override fun completions(prefix: String, limit: Int): List<WordEntry> = emptyList()
            override fun nextWords(word: String, limit: Int): List<WordEntry> = emptyList()
        }
        val predictor = EnglishPredictor(emptyLexicon)
        session.setPredictor(predictor)
        assertTrue(session.hasEnglishPredictor)

        // Switching to an ineligible (password) field and close() clear stale suggestions.
        val wordLexicon = object : Lexicon {
            override fun completions(prefix: String, limit: Int): List<WordEntry> =
                listOf(WordEntry("hello", 100L))
            override fun nextWords(word: String, limit: Int): List<WordEntry> = emptyList()
        }
        session.setPredictor(EnglishPredictor(wordLexicon))
        session.updateEditorPolicy(EditorFieldProfile.from(android.text.InputType.TYPE_CLASS_TEXT))
        session.updateContext("hel", Capitalization.OFF)
        assertTrue(session.suggestions.isNotEmpty())

        session.updateEditorPolicy(
            EditorFieldProfile.from(
                android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD,
            ),
        )
        assertTrue(session.suggestions.isEmpty())

        session.updateEditorPolicy(EditorFieldProfile.from(android.text.InputType.TYPE_CLASS_TEXT))
        session.updateContext("hel", Capitalization.OFF)
        assertTrue(session.suggestions.isNotEmpty())
        session.close()
        assertFalse(session.hasEnglishPredictor)
        assertTrue(session.suggestions.isEmpty())
    }

    @Test
    fun emailAndUriFieldsStayStrictlyStaticWithCustomPhrasesAndNeverReadOrWriteHistory() {
        var readCount = 0
        val recordedWords = ArrayList<String>()
        val spyHistory = object : UserHistory {
            override fun wordCount(word: String): Int {
                readCount++
                return if (word == "deepkey") 50 else 0
            }

            override fun completions(
                lowerPrefix: String,
                limit: Int,
                minCount: Int,
            ): List<EnglishHistoryEntry> {
                readCount++
                return if ("deepkey".startsWith(lowerPrefix)) {
                    listOf(EnglishHistoryEntry("deepkey", count = 50, score = 50.0, display = "DeepKey"))
                } else {
                    emptyList()
                }
            }

            override fun isLearnedWord(lowerWord: String, minCount: Int): Boolean {
                readCount++
                return lowerWord == "deepkey"
            }

            override fun record(word: String) {
                recordedWords.add(word)
            }
        }
        val lexicon = AssetLexicon.fromEntries(
            listOf(
                WordEntry("deep", 5_000L, "deep"),
                WordEntry("deeper", 2_000L, "deeper"),
                WordEntry("hello", 10_000L, "hello"),
            ),
        )
        val predictor = EnglishPredictor(lexicon = lexicon, history = spyHistory)
        val session = InputSession(
            predictor = predictor,
            chinese = PendingChineseEngine(ChineseSchema.QWERTY),
        )
        session.setCustomPhrases(
            CustomPhraseIndex.from(listOf(CustomPhrase("yx", "alice@example.com"))),
        )

        // Normal text field recalls learned OOV word `DeepKey` and records new words.
        session.updateEditorPolicy(EditorFieldProfile.from(android.text.InputType.TYPE_CLASS_TEXT))
        session.updateContext("deep", Capitalization.OFF)
        assertTrue(
            "normal text field should recall learned OOV DeepKey",
            session.suggestions.any { it.commitText == "DeepKey" },
        )
        assertTrue(readCount > 0)
        session.recordWordBefore("hello")
        assertEquals(listOf("hello"), recordedWords)

        // Email and URI fields show static QuickType + custom phrases, but NEVER read or write history.
        val staticFieldTypes = listOf(
            android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS,
            android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS,
            android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_URI,
        )
        for (inputType in staticFieldTypes) {
            readCount = 0
            recordedWords.clear()
            session.updateEditorPolicy(EditorFieldProfile.from(inputType))

            // Static completions work with zero history reads and no OOV recall.
            session.updateContext("deep", Capitalization.OFF)
            assertEquals("zero history reads on static field", 0, readCount)
            assertTrue(session.suggestions.any { it.commitText == "deeper" })
            assertTrue(session.suggestions.none { it.commitText == "DeepKey" })

            // Custom phrase surfaces in center slot verbatim with no trailing space.
            session.updateContext("yx", Capitalization.OFF)
            assertEquals("zero history reads on custom phrase lookup", 0, readCount)
            assertEquals(SuggestionKind.CUSTOM_PHRASE, session.suggestions[1].kind)
            assertEquals("alice@example.com", session.suggestions[1].commitText)
            assertFalse(session.suggestions[1].appendSpace)

            // Neither commits nor trailing words are recorded into English history.
            session.recordCommitted("secretuser")
            session.recordWordBefore("secretuser")
            assertTrue("static field must never write English history", recordedWords.isEmpty())
        }
    }
}
