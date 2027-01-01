package com.copydeep.deepkey.packs.zhqwerty

import com.copydeep.deepkey.core.model.CandidateSelection
import com.copydeep.deepkey.core.model.ChineseEngine
import com.copydeep.deepkey.core.model.ChineseSchema
import com.copydeep.deepkey.core.model.ComposingState
import com.copydeep.deepkey.core.model.PinyinTapHint
import com.copydeep.deepkey.core.spi.EditorGateway
import com.copydeep.deepkey.core.spi.MainScheduler
import com.copydeep.deepkey.core.spi.PackKeyEvent
import com.copydeep.deepkey.ime.ChineseInputController
import com.copydeep.deepkey.ime.InputSession
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ZhQwertyInputDriverTest {

    private class FakeChineseEngine : ChineseEngine {
        override val schema: ChineseSchema = ChineseSchema.QWERTY
        override val supportsInComposingCursor: Boolean = true
        private val buffer = StringBuilder()
        private var caret: Int = 0
        var lastTapHint: PinyinTapHint? = null

        override val composing: ComposingState?
            get() = if (buffer.isEmpty()) {
                null
            } else {
                ComposingState(
                    text = buffer.toString(),
                    rawBuffer = buffer.toString(),
                    candidates = listOf("你好", "拟好"),
                    caretIndex = caret,
                )
            }

        override fun literalText(): String? = buffer.toString().takeIf { it.isNotEmpty() }

        override fun input(letter: Char): ComposingState? = input(letter, tapHint = null)

        override fun input(letter: Char, tapHint: PinyinTapHint?): ComposingState? {
            buffer.insert(caret.coerceIn(0, buffer.length), letter)
            caret++
            lastTapHint = tapHint
            return composing
        }

        override fun backspace(): ComposingState? = backspace(deferQuery = false)

        override fun backspace(deferQuery: Boolean): ComposingState? {
            if (caret <= 0) return composing
            buffer.deleteCharAt(caret - 1)
            caret--
            return composing
        }

        override fun backspaceWithResult(deferQuery: Boolean): com.copydeep.deepkey.core.model.ComposingDeleteResult {
            if (buffer.isEmpty()) return com.copydeep.deepkey.core.model.ComposingDeleteResult.NotComposing
            if (caret <= 0) return com.copydeep.deepkey.core.model.ComposingDeleteResult.BlockedAtStart
            buffer.deleteCharAt(caret - 1)
            caret--
            val next = composing
            return if (next == null) {
                com.copydeep.deepkey.core.model.ComposingDeleteResult.Cleared
            } else {
                com.copydeep.deepkey.core.model.ComposingDeleteResult.Updated(next)
            }
        }

        override fun moveComposingCaret(direction: Int): Int? {
            if (buffer.isEmpty() || direction == 0) return null
            val next = caret + if (direction < 0) -1 else 1
            if (next !in 0..buffer.length) return null
            caret = next
            return caret
        }

        override fun restore(buffer: String, lockedPinyin: String?): ComposingState? {
            this.buffer.clear()
            this.buffer.append(buffer)
            caret = this.buffer.length
            return composing
        }

        override fun select(index: Int): CandidateSelection? {
            val state = composing ?: return null
            val chosen = state.candidates.getOrNull(index) ?: return null
            buffer.clear()
            caret = 0
            return CandidateSelection(committed = chosen, state = null)
        }

        override fun commit(): String? {
            val chosen = composing?.candidates?.firstOrNull() ?: return null
            buffer.clear()
            caret = 0
            return chosen
        }

        override fun reset() {
            buffer.clear()
            caret = 0
        }
    }

    private class FakeEditor : EditorGateway {
        val committed = mutableListOf<String>()
        var markedText: String? = null
        var markedCaret: Int = 0
        var finishedCount = 0

        override fun textBeforeCursor(maxChars: Int): CharSequence = committed.joinToString("")
        override fun commit(text: String) {
            markedText = null
            markedCaret = 0
            committed += text
        }
        override fun batchEdit(block: () -> Unit) = block()
        override fun setComposingText(text: String) {
            markedText = text
            markedCaret = text.length
        }
        override fun setComposingTextWithCaret(text: String, caretIndex: Int): Boolean {
            markedText = text
            markedCaret = caretIndex.coerceIn(0, text.length)
            return true
        }
        override fun setSelectionInComposing(
            caretIndex: Int,
            expectedText: String,
            previousCaretIndex: Int,
        ): Boolean {
            if (markedText != expectedText) return false
            markedCaret = caretIndex.coerceIn(0, expectedText.length)
            return true
        }
        override fun replaceWithComposing(text: String, existingText: String) {
            markedText = text
            markedCaret = text.length
        }
        override fun clearComposing() {
            markedText = null
            markedCaret = 0
        }
        override fun finishComposing() {
            markedText?.let { committed += it }
            markedText = null
            markedCaret = 0
            finishedCount++
        }
        override fun space() { committed += " " }
    }

    private class ImmediateScheduler : MainScheduler {
        override fun post(runnable: Runnable) = runnable.run()
        override fun postDelayed(runnable: Runnable, delayMs: Long) = Unit
        override fun removeCallbacks(runnable: Runnable) = Unit
    }

    private class FakeHost : ZhQwertyInputDriver.Host {
        val engine = FakeChineseEngine()
        val editor = FakeEditor()
        val session = InputSession(predictor = null, chinese = engine)
        var composingSpanEndedCount = 0
        override val chineseInput = ChineseInputController(
            editor = editor,
            onClearCandidates = {},
            sessionProvider = { session },
            scheduler = ImmediateScheduler(),
            settleMs = 50L,
            isChineseMode = { true },
            canCompose = { true },
            onComposingSpanEnded = { composingSpanEndedCount++ },
        )
        var returns = 0
        var hostDeletes = 0
        var hostCursorMoves = 0
        var kaomojiOpened = 0
        val recordedKaomoji = mutableListOf<String>()

        override fun canCompose(): Boolean = true
        override fun isLearningAllowed(): Boolean = true
        override fun commit(text: String) = editor.commit(text)
        override fun delete(isRepeat: Boolean): Boolean { hostDeletes++; return true }
        override fun space() = editor.space()
        override fun performReturn() { returns++ }
        override fun moveCursor(direction: Int): Boolean { hostCursorMoves++; return true }
        override fun onBeforeCandidateSelect() = Unit
        override fun exitKaomoji() = Unit
        override fun openKaomojiStrip(): Boolean { kaomojiOpened++; return true }
        override fun recordKaomoji(text: String) { recordedKaomoji += text }
        override fun refreshSuggestions(refreshAutoCaps: Boolean) = Unit
    }

    @Test
    fun composingReturnCommitsTypedLettersAndAccentDistinguishesLettersVsPunctuation() {
        val host = FakeHost()
        val driver = ZhQwertyInputDriver(host)

        // Composing + Return acts as 确认: commits literal pinyin without performReturn().
        driver.onEvent(PackKeyEvent.CharTap("n", PinyinTapHint(primaryChar = 'n', secondaryChar = 'b', edgeBias = 0.4f)))
        assertEquals('b', host.engine.lastTapHint?.secondaryChar)
        driver.onEvent(PackKeyEvent.CharTap("i"))
        assertTrue(driver.isComposing)
        driver.onEvent(PackKeyEvent.Return)
        assertFalse(driver.isComposing)
        assertEquals(listOf("ni"), host.editor.committed)
        assertEquals(0, host.returns)

        // Tone-marked accent keeps literal pinyin; punctuation accent commits top candidate first.
        host.editor.committed.clear()
        driver.onEvent(PackKeyEvent.CharTap("n"))
        driver.onEvent(PackKeyEvent.AccentSelected("ā"))
        assertEquals(listOf("n", "ā"), host.editor.committed)

        host.editor.committed.clear()
        driver.onEvent(PackKeyEvent.CharTap("n"))
        driver.onEvent(PackKeyEvent.AccentSelected("…"))
        assertEquals(listOf("你好", "…"), host.editor.committed)

        // Chinese numeral accents (一/壹/零) belong to HAN script, NOT Latin,
        // so they must commit the pending Chinese candidate rather than raw pinyin.
        for (numeral in listOf("一", "壹", "零")) {
            host.editor.committed.clear()
            driver.onEvent(PackKeyEvent.CharTap("n"))
            driver.onEvent(PackKeyEvent.CharTap("i"))
            driver.onEvent(PackKeyEvent.AccentSelected(numeral))
            assertEquals("numeral $numeral must commit pending candidate", listOf("你好", numeral), host.editor.committed)
        }
    }

    @Test
    fun kaomojiAndPredictionEventsCommitAndLearnProperly() {
        val host = FakeHost()
        val driver = ZhQwertyInputDriver(host)

        driver.onEvent(PackKeyEvent.CharTap("n"))
        assertTrue(driver.onEvent(PackKeyEvent.KaomojiOpen))
        assertEquals(1, host.kaomojiOpened)
        assertEquals(listOf("你好"), host.editor.committed)

        assertTrue(driver.onEvent(PackKeyEvent.KaomojiSelected("^_^")))
        assertEquals(listOf("^_^"), host.recordedKaomoji)
        assertTrue(driver.onEvent(PackKeyEvent.PredictionSelected("世界")))
        assertEquals(listOf("你好", "^_^", "世界"), host.editor.committed)
    }

    @Test
    fun failedCandidateSelectPreservesComposingSpanUntilSelectionSucceeds() {
        val host = FakeHost()
        val driver = ZhQwertyInputDriver(host)

        driver.onEvent(PackKeyEvent.CharTap("n"))
        assertTrue(driver.isComposing)
        assertEquals(0, host.composingSpanEndedCount)

        // Out-of-bounds candidate index fails without resetting ComposingSpanTracker.
        assertFalse(driver.onEvent(PackKeyEvent.CandidateSelected(index = 99)))
        assertTrue(driver.isComposing)
        assertEquals(0, host.composingSpanEndedCount)

        // Valid candidate selection commits and ends composing span once.
        assertTrue(driver.onEvent(PackKeyEvent.CandidateSelected(index = 0)))
        assertFalse(driver.isComposing)
        assertEquals(1, host.composingSpanEndedCount)
        assertEquals(listOf("你好"), host.editor.committed)
    }

    @Test
    fun inComposingTrackpadClampsWithinPinyinAndStartDeleteDoesNotDeleteExternalText() {
        val host = FakeHost()
        val driver = ZhQwertyInputDriver(host)

        driver.onEvent(PackKeyEvent.CharTap("n"))
        driver.onEvent(PackKeyEvent.CharTap("i"))
        assertEquals("ni", host.editor.markedText)
        assertEquals(2, host.editor.markedCaret)

        // Right at end clamps without ending composing or calling host.moveCursor.
        assertFalse(driver.onEvent(PackKeyEvent.MoveCursor(1)))
        assertTrue(driver.isComposing)
        assertEquals(0, host.hostCursorMoves)

        // Left 2 steps reaches caret 0, then clamps.
        assertTrue(driver.onEvent(PackKeyEvent.MoveCursor(-1)))
        assertTrue(driver.onEvent(PackKeyEvent.MoveCursor(-1)))
        assertFalse(driver.onEvent(PackKeyEvent.MoveCursor(-1)))
        assertEquals(0, host.editor.markedCaret)
        assertTrue(driver.isComposing)
        assertEquals(0, host.hostCursorMoves)
        assertTrue(driver.onEvent(PackKeyEvent.TrackpadEnded))

        // Delete at caret 0 returns false (stops repeat) without invoking host.delete().
        assertFalse(driver.onEvent(PackKeyEvent.Delete(isRepeat = false)))
        assertEquals(0, host.hostDeletes)
        assertEquals("ni", host.editor.markedText)
    }
}
