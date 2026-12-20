package com.copydeep.deepkey.ime

import com.copydeep.deepkey.core.model.CandidateSelection
import com.copydeep.deepkey.core.model.ChineseEngine
import com.copydeep.deepkey.core.model.ChineseSchema
import com.copydeep.deepkey.core.model.ComposingState
import com.copydeep.deepkey.ime.chinese.PendingChineseEngine
import com.copydeep.deepkey.ime.prediction.Capitalization
import com.copydeep.deepkey.ime.prediction.EnglishPredictor
import com.copydeep.deepkey.ime.prediction.Lexicon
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
}
