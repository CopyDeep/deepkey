package com.copydeep.deepkey.packs.enqwerty

import android.text.InputType
import com.copydeep.deepkey.core.model.ChineseSchema
import com.copydeep.deepkey.core.spi.PackKeyEvent
import com.copydeep.deepkey.ime.EditorFieldProfile
import com.copydeep.deepkey.ime.InputSession
import com.copydeep.deepkey.ime.chinese.PendingChineseEngine
import com.copydeep.deepkey.ime.prediction.Capitalization
import com.copydeep.deepkey.ime.prediction.EnglishPredictor
import com.copydeep.deepkey.ime.prediction.Lexicon
import com.copydeep.deepkey.ime.prediction.Suggestion
import com.copydeep.deepkey.ime.prediction.UserHistory
import com.copydeep.deepkey.ime.prediction.WordEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EnInputDriverTest {

    private class FakeLexicon(private val words: List<WordEntry>) : Lexicon {
        override fun lookupExact(word: String): WordEntry? =
            words.firstOrNull { it.word.equals(word, ignoreCase = true) }

        override fun completions(prefix: String, limit: Int): List<WordEntry> =
            words.filter { it.word.startsWith(prefix, ignoreCase = true) && !it.word.equals(prefix, ignoreCase = true) }
                .take(limit)

        override fun nextWords(word: String, limit: Int): List<WordEntry> = emptyList()
    }

    private class FakeHistory : UserHistory {
        val recordedWords = mutableListOf<String>()
        override fun wordCount(word: String): Int = 0
        override fun bigramCount(previousWord: String, word: String): Int = 0
        override fun record(previousWord: String?, word: String) {
            recordedWords += word
        }
    }

    private class FakeHost(
        val history: FakeHistory = FakeHistory(),
        var learningAllowed: Boolean = true,
        var beforeText: String = "",
    ) : EnInputDriver.Host {
        val session = InputSession(
            predictor = EnglishPredictor(
                FakeLexicon(listOf(WordEntry("hello", 500), WordEntry("world", 400))),
                history,
            ),
            chinese = PendingChineseEngine(ChineseSchema.QWERTY),
        ).apply {
            updateEditorPolicy(EditorFieldProfile.from(InputType.TYPE_CLASS_TEXT))
        }
        val committed = mutableListOf<String>()
        val suggestionsCommitted = mutableListOf<Suggestion>()
        var deletes = 0
        var spaces = 0
        var returns = 0
        var refreshes = 0
        var nonAutoCapsRefreshes = 0
        val cursorMoves = mutableListOf<Int>()
        var beforeCalls = 0
        var deleteResult = true
        var moveResult = true

        override val beforeContextChars: Int = 64
        override fun session(): InputSession = session
        override fun isLearningAllowed(): Boolean = learningAllowed
        override fun textBeforeCursor(maxChars: Int): CharSequence = beforeText
        override fun commit(text: String) { committed += text }
        override fun commitSuggestion(suggestion: Suggestion) { suggestionsCommitted += suggestion }
        override fun delete(isRepeat: Boolean): Boolean { deletes++; return deleteResult }
        override fun space() { spaces++ }
        override fun performReturn() { returns++ }
        override fun moveCursor(direction: Int): Boolean { cursorMoves += direction; return moveResult }
        override fun onBeforeNonChineseInput() { beforeCalls++ }
        override fun refreshSuggestions(refreshAutoCaps: Boolean) {
            if (refreshAutoCaps) refreshes++ else nonAutoCapsRefreshes++
        }
    }

    @Test
    fun charSpaceReturnDeleteAndCursorEventsDelegateCleanly() {
        val host = FakeHost(beforeText = "hello")
        val driver = EnInputDriver(host)
        assertFalse(driver.isComposing)

        assertTrue(driver.onEvent(PackKeyEvent.CharTap("a")))
        assertTrue(driver.onEvent(PackKeyEvent.AccentSelected("é")))
        assertTrue(driver.onEvent(PackKeyEvent.Space))
        assertTrue(driver.onEvent(PackKeyEvent.Return))
        assertTrue(driver.onEvent(PackKeyEvent.Delete(isRepeat = false)))
        assertTrue(driver.onEvent(PackKeyEvent.MoveCursor(-1)))

        assertEquals(listOf("a", "é"), host.committed)
        assertEquals(listOf("hello"), host.history.recordedWords)
        assertEquals(1, host.spaces)
        assertEquals(1, host.returns)
        assertEquals(1, host.deletes)
        assertEquals(listOf(-1), host.cursorMoves)
        assertEquals(6, host.refreshes)
        assertEquals(6, host.beforeCalls)
    }

    @Test
    fun spaceAndCandidateSelectionRespectLearningPolicy() {
        val host = FakeHost(learningAllowed = false, beforeText = "secret")
        val driver = EnInputDriver(host)

        driver.onEvent(PackKeyEvent.Space)
        assertTrue(host.history.recordedWords.isEmpty())

        host.session.updateContext("hel", Capitalization.OFF)
        // Slot 0 is literal "hel"; slot 1 is top completion "hello".
        val helloIndex = host.session.suggestions.indexOfFirst { it.commitText == "hello" }
        assertTrue(helloIndex >= 0)
        val beforeCallsStart = host.beforeCalls
        assertTrue(driver.onEvent(PackKeyEvent.SuggestionSelected(index = helloIndex)))
        assertEquals(beforeCallsStart + 1, host.beforeCalls)
        assertEquals(1, host.suggestionsCommitted.size)
        assertEquals("hello", host.suggestionsCommitted[0].commitText)
        assertTrue("learningAllowed=false must block recording selected suggestion", host.history.recordedWords.isEmpty())

        // Re-enabling learning allows subsequent suggestion selections to record normally.
        host.learningAllowed = true
        host.session.updateContext("wor", Capitalization.OFF)
        val worldIndex = host.session.suggestions.indexOfFirst { it.commitText == "world" }
        assertTrue(worldIndex >= 0)
        assertTrue(driver.onEvent(PackKeyEvent.SuggestionSelected(index = worldIndex)))
        assertEquals(listOf("world"), host.history.recordedWords)
    }
}
