package com.copydeep.deepkey.ime.chinese

import com.copydeep.deepkey.core.model.ComposingSegment
import com.copydeep.deepkey.core.model.PinyinTapHint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class QwertyComposingBufferTest {

    @Test
    fun midSpanInsertAndDeleteKeepTapHintsAlignedAndExitPrefixQueryMode() {
        val buf = QwertyComposingBuffer()
        for (ch in "zhngguo") {
            assertTrue(buf.insert(ch, PinyinTapHint(primaryChar = ch, edgeBias = 0.2f)))
        }
        assertEquals("zhngguo", buf.displayText())
        assertEquals(7, buf.caretIndex)
        assertFalse(buf.prefixQueryMode)

        // Move cursor to `zh|ngguo` (caret = 2) -> enters prefix query mode ("zh").
        assertTrue(buf.syncCaretFromEditor(2))
        assertTrue(buf.prefixQueryMode)
        assertEquals("zh", buf.activeQuerySlice()?.query)
        assertTrue(buf.activeQuerySlice()?.isPrefixSlice == true)

        // Typing 'o' at `zh|ngguo` -> `zho|ngguo` exits prefix query mode so Rime gets full "zhongguo".
        val oHint = PinyinTapHint(primaryChar = 'o', secondaryChar = 'i', edgeBias = 0.65f)
        assertTrue(buf.insert('o', oHint))
        assertEquals("zhongguo", buf.displayText())
        assertEquals(3, buf.caretIndex)
        assertFalse(buf.prefixQueryMode)
        val fullSlice = buf.activeQuerySlice()
        assertNotNull(fullSlice)
        assertEquals("zhongguo", fullSlice!!.query)
        assertFalse(fullSlice.isPrefixSlice)
        assertEquals(oHint, fullSlice.tapHints[2])

        // Deleting at caret = 3 removes 'o' and stays in full-string query mode.
        val del = buf.backspace()
        assertTrue(del is QwertyComposingBuffer.BackspaceOutcome.DeletedChar)
        assertEquals("zhngguo", buf.displayText())
        assertEquals(2, buf.caretIndex)
        assertFalse(buf.prefixQueryMode)
        assertEquals("zhngguo", buf.activeQuerySlice()?.query)
    }

    @Test
    fun caretAtStartClampsDeleteAndUsesFullStringQuery() {
        val buf = QwertyComposingBuffer()
        for (ch in "nihao") buf.insert(ch)

        assertTrue(buf.syncCaretFromEditor(0))
        assertEquals(0, buf.caretIndex)
        assertFalse("caret at start must query full pinyin", buf.prefixQueryMode)
        assertEquals("nihao", buf.activeQuerySlice()?.query)

        // Backspace at caret 0 is blocked without modifying buffer.
        assertEquals(QwertyComposingBuffer.BackspaceOutcome.BlockedAtStart, buf.backspace())
        assertEquals("nihao", buf.displayText())
        assertEquals(0, buf.caretIndex)

        // Inserting at caret 0 prepends cleanly.
        assertTrue(buf.insert('a'))
        assertEquals("anihao", buf.displayText())
        assertEquals(1, buf.caretIndex)
    }

    @Test
    fun partialSelectionsStayInComposingSupportMultiStepLifoUndoAndRestoreTapHints() {
        val buf = QwertyComposingBuffer()
        val hintI = PinyinTapHint(primaryChar = 'i', secondaryChar = 'u', edgeBias = 0.55f)
        for ((idx, ch) in "nihaoma".withIndex()) {
            buf.insert(ch, if (idx == 1) hintI else PinyinTapHint(ch))
        }

        // Select "你" (consumes 2: "ni") -> `你haoma|`.
        val sel1 = buf.applyCandidateSelection("你", consumedRawLength = 2)
        assertTrue(sel1 is QwertyComposingBuffer.SelectionOutcome.Remaining)
        assertEquals("你haoma", buf.displayText())
        assertEquals(6, buf.caretIndex)
        assertTrue(buf.hasUndoHistory)
        assertEquals("haoma", buf.activeQuerySlice()?.query)

        // Select "好" (consumes 3: "hao") -> `你好ma|`.
        val sel2 = buf.applyCandidateSelection("好", consumedRawLength = 3)
        assertTrue(sel2 is QwertyComposingBuffer.SelectionOutcome.Remaining)
        assertEquals("你好ma", buf.displayText())
        assertEquals(4, buf.caretIndex)
        assertEquals("ma", buf.activeQuerySlice()?.query)

        // Backspace #1 undoes "好" -> `你haoma|` (caret stays at end).
        val undo1 = buf.backspace()
        assertTrue(undo1 is QwertyComposingBuffer.BackspaceOutcome.UndidSelection)
        assertEquals("你haoma", buf.displayText())
        assertEquals(6, buf.caretIndex)
        assertEquals("haoma", buf.activeQuerySlice()?.query)

        // Backspace #2 undoes "你" -> `nihaoma|` (caret stays at end, tapHint restored).
        val undo2 = buf.backspace()
        assertTrue(undo2 is QwertyComposingBuffer.BackspaceOutcome.UndidSelection)
        assertEquals("nihaoma", buf.displayText())
        assertEquals(7, buf.caretIndex)
        assertFalse(buf.hasUndoHistory)
        assertEquals(hintI, buf.activeQuerySlice()!!.tapHints[1])

        // Backspace #3 performs real deletion of 'a'.
        val del = buf.backspace()
        assertTrue(del is QwertyComposingBuffer.BackspaceOutcome.DeletedChar)
        assertEquals("nihaom", buf.displayText())
        assertEquals(6, buf.caretIndex)
    }

    @Test
    fun trackpadGestureIsAtomicAndZeroNetMovePreservesUndoMemory() {
        val buf = QwertyComposingBuffer()
        for (ch in "nihao") buf.insert(ch)
        buf.applyCandidateSelection("你", consumedRawLength = 2) // `你hao|`, caret = 4
        assertTrue(buf.hasUndoHistory)

        // Step right at end clamps (returns null).
        assertNull(buf.moveCaretTrackpad(1))

        // Drag left 2 steps (`你h|ao`, caret = 2), then drag right 2 steps back to `你hao|` (caret = 4).
        assertEquals(3, buf.moveCaretTrackpad(-1))
        assertEquals(2, buf.moveCaretTrackpad(-1))
        assertTrue("undo memory must NOT be cleared mid-drag", buf.hasUndoHistory)
        assertEquals(3, buf.moveCaretTrackpad(1))
        assertEquals(4, buf.moveCaretTrackpad(1))

        // Release at original anchor -> NoNetMove; undo memory stays intact!
        assertEquals(QwertyComposingBuffer.TrackpadFinishOutcome.NoNetMove, buf.finishTrackpadMove())
        assertTrue(buf.hasUndoHistory)
        assertFalse(buf.prefixQueryMode)

        // Now drag left 2 steps (`你h|ao`, caret = 2) and release -> ONE logical move clears undo and enters prefix mode.
        assertEquals(3, buf.moveCaretTrackpad(-1))
        assertEquals(2, buf.moveCaretTrackpad(-1))
        val finished = buf.finishTrackpadMove()
        assertEquals(QwertyComposingBuffer.TrackpadFinishOutcome.Moved(queryChanged = true), finished)
        assertFalse(buf.hasUndoHistory)
        assertTrue(buf.prefixQueryMode)
        assertEquals("h", buf.activeQuerySlice()?.query)

        // Drag all the way to start (caret = 0) and verify left clamp.
        assertEquals(1, buf.moveCaretTrackpad(-1))
        assertEquals(0, buf.moveCaretTrackpad(-1))
        assertNull(buf.moveCaretTrackpad(-1))
    }

    @Test
    fun deletingLastRemainingPinyinAutoCommitsConfirmedHanziAndDeletingHanziKeepsPinyin() {
        val buf = QwertyComposingBuffer()
        for (ch in "nih") buf.insert(ch)
        buf.applyCandidateSelection("你", consumedRawLength = 2) // `你h|`, caret = 2

        // Move to `你|h` (clears undo), then delete confirmed Hanzi "你" -> `|h` stays composing.
        assertTrue(buf.syncCaretFromEditor(1))
        assertFalse(buf.hasUndoHistory)
        val delHanzi = buf.backspace()
        assertTrue(delHanzi is QwertyComposingBuffer.BackspaceOutcome.DeletedChar)
        assertEquals("h", buf.displayText())
        assertEquals(0, buf.caretIndex)

        // Now test auto-commit when the final remaining pinyin char is removed:
        // `你h|` -> move left then right (or type/delete) so undo is cleared, then delete 'h' -> AutoCommitted("你").
        val buf2 = QwertyComposingBuffer()
        for (ch in "nih") buf2.insert(ch)
        buf2.applyCandidateSelection("你", consumedRawLength = 2) // `你h|`
        assertTrue(buf2.syncCaretFromEditor(1))
        assertTrue(buf2.syncCaretFromEditor(2))
        assertFalse(buf2.hasUndoHistory)
        assertEquals(QwertyComposingBuffer.BackspaceOutcome.AutoCommitted("你"), buf2.backspace())
        assertTrue(buf2.isEmpty)
    }

    @Test
    fun insertingPinyinBeforeConfirmedHanziSupportsMultiSegmentSelectionAndUndo() {
        val buf = QwertyComposingBuffer()
        for (ch in "nihao") buf.insert(ch)
        buf.applyCandidateSelection("你", consumedRawLength = 2) // `你hao|`

        // Move cursor before "你" (`|你hao`) and type "wo" -> `wo|你hao`.
        assertTrue(buf.syncCaretFromEditor(0))
        assertTrue(buf.insert('w'))
        assertTrue(buf.insert('o'))
        assertEquals("wo你hao", buf.displayText())
        assertEquals(2, buf.caretIndex)
        assertEquals("wo", buf.activeQuerySlice()?.query)

        // Select "我" for "wo" -> `我你hao|`, active segment switches to "hao".
        val selWo = buf.applyCandidateSelection("我", consumedRawLength = 2)
        assertTrue(selWo is QwertyComposingBuffer.SelectionOutcome.Remaining)
        assertEquals("我你hao", buf.displayText())
        assertEquals(5, buf.caretIndex)
        assertEquals("hao", buf.activeQuerySlice()?.query)

        // Undo "我" -> `wo你hao|` with caret at end and active segment back to restored "wo".
        val undoWo = buf.backspace()
        assertTrue(undoWo is QwertyComposingBuffer.BackspaceOutcome.UndidSelection)
        assertEquals("wo你hao", buf.displayText())
        assertEquals(6, buf.caretIndex)
        assertEquals("wo", buf.activeQuerySlice()?.query)

        // Re-select "我" then "好" -> finishes with "我你好".
        buf.applyCandidateSelection("我", consumedRawLength = 2)
        val finalSel = buf.applyCandidateSelection("好", consumedRawLength = 3)
        assertEquals(QwertyComposingBuffer.SelectionOutcome.Finished("我你好"), finalSel)
        assertTrue(buf.isEmpty)
    }

    @Test
    fun restoreRebuildsMixedConfirmedAndPinyinSegmentsWithCaret() {
        val buf = QwertyComposingBuffer()
        assertTrue(buf.restore("你hao", caret = 2))
        assertEquals("你hao", buf.displayText())
        assertEquals(2, buf.caretIndex)
        assertTrue(buf.prefixQueryMode)
        assertEquals("h", buf.activeQuerySlice()?.query)

        // Pure confirmed text with no pinyin refuses restore cleanly.
        assertFalse(buf.restore("你好"))
        assertTrue(buf.isEmpty)
    }

    @Test
    fun consecutiveTrackpadMovesWithinPrefixQueryModeReportQueryChanged() {
        val buf = QwertyComposingBuffer()
        for (ch in "nimenhaoya") buf.insert(ch)

        // Move #1: drag to `n|imenhaoya` (caret = 1) -> enters prefixQueryMode ("n").
        repeat(9) { assertNotNull(buf.moveCaretTrackpad(-1)) }
        assertEquals(QwertyComposingBuffer.TrackpadFinishOutcome.Moved(queryChanged = true), buf.finishTrackpadMove())
        assertTrue(buf.prefixQueryMode)
        assertEquals("n", buf.activeQuerySlice()?.query)

        // Move #2: already in prefixQueryMode, nudge right to `ni|menhaoya` (caret = 2) ->
        // MUST report queryChanged = true ("n" -> "ni")!
        assertEquals(2, buf.moveCaretTrackpad(1))
        assertEquals(QwertyComposingBuffer.TrackpadFinishOutcome.Moved(queryChanged = true), buf.finishTrackpadMove())
        assertTrue(buf.prefixQueryMode)
        assertEquals("ni", buf.activeQuerySlice()?.query)

        // Move #3: drag right to `nimen|haoya` (caret = 5) -> queryChanged = true ("ni" -> "nimen").
        repeat(3) { assertNotNull(buf.moveCaretTrackpad(1)) }
        assertEquals(QwertyComposingBuffer.TrackpadFinishOutcome.Moved(queryChanged = true), buf.finishTrackpadMove())
        assertEquals("nimen", buf.activeQuerySlice()?.query)
    }

    @Test
    fun finishTrackpadMoveWithVerifiedCaretPreservesUndoOnRejectedSetSelectionAndHandlesClamp() {
        val buf = QwertyComposingBuffer()
        for (ch in "nihao") buf.insert(ch)
        buf.applyCandidateSelection("你", consumedRawLength = 2)
        assertEquals("你hao", buf.displayText())
        assertEquals(4, buf.caretIndex)

        // Optimistically drag to 0, then verify returns anchor=4 (host rejected setSelection).
        repeat(4) { assertNotNull(buf.moveCaretTrackpad(-1)) }
        assertEquals(0, buf.caretIndex)
        assertEquals(
            QwertyComposingBuffer.TrackpadFinishOutcome.NoNetMove,
            buf.finishTrackpadMove(verifiedCaret = 4),
        )
        assertEquals(4, buf.caretIndex)
        // Undo stack was preserved!
        val undo = buf.backspace()
        assertTrue(undo is QwertyComposingBuffer.BackspaceOutcome.UndidSelection)
        assertEquals("nihao", buf.displayText())

        // Drag to 4, then verify reports clamped caret=2 (`ni|hao`).
        assertEquals(4, buf.moveCaretTrackpad(-1))
        assertEquals(
            QwertyComposingBuffer.TrackpadFinishOutcome.Moved(queryChanged = true),
            buf.finishTrackpadMove(verifiedCaret = 2),
        )
        assertEquals(2, buf.caretIndex)
        assertTrue(buf.prefixQueryMode)
        assertEquals("ni", buf.activeQuerySlice()?.query)
    }

    @Test
    fun snapshotAndRestoreSegmentsPreserveMixedEnglishAndCustomPhraseBoundariesAndCasing() {
        val purePinyin = QwertyComposingBuffer()
        for (ch in "nihao") purePinyin.insert(ch)
        assertTrue("pure pinyin must return empty segment snapshot", purePinyin.snapshotSegments().isEmpty())

        // Mixed English: `我的iPhonehao` (committed "我的iPhone" + unresolved pinyin "hao").
        val mixed = QwertyComposingBuffer()
        for (ch in "wodeiphonehao") mixed.insert(ch)
        mixed.applyCandidateSelection("我的", consumedRawLength = 4)
        mixed.applyCandidateSelection("iPhone", consumedRawLength = 6)
        assertEquals("我的iPhonehao", mixed.displayText())
        val savedMixed = mixed.snapshotSegments()
        assertEquals(
            listOf(
                ComposingSegment("我的iPhone", committed = true),
                ComposingSegment("hao", committed = false),
            ),
            savedMixed,
        )

        val restoredMixed = QwertyComposingBuffer()
        assertTrue(restoredMixed.restoreSegments(savedMixed, caret = 9)) // `我的iPhoneh|ao`
        assertEquals("我的iPhonehao", restoredMixed.displayText())
        assertEquals(9, restoredMixed.caretIndex)
        assertTrue(restoredMixed.prefixQueryMode)
        assertEquals("h", restoredMixed.activeQuerySlice()?.query)

        // Syncing caret to end queries only "hao", leaving "我的iPhone" committed and untouched.
        assertTrue(restoredMixed.syncCaretFromEditor(11))
        assertEquals("hao", restoredMixed.activeQuerySlice()?.query)
        assertEquals(
            QwertyComposingBuffer.SelectionOutcome.Finished("我的iPhone好"),
            restoredMixed.applyCandidateSelection("好", consumedRawLength = 3),
        )

        // Custom phrase containing ASCII email letters: `我alice@example.comhao`.
        val phraseBuf = QwertyComposingBuffer()
        for (ch in "woyxhao") phraseBuf.insert(ch)
        phraseBuf.applyCandidateSelection("我", consumedRawLength = 2)
        phraseBuf.applyCandidateSelection("alice@example.com", consumedRawLength = 2)
        val savedPhrase = phraseBuf.snapshotSegments()

        val restoredPhrase = QwertyComposingBuffer()
        assertTrue(restoredPhrase.restoreSegments(savedPhrase))
        assertEquals("我alice@example.comhao", restoredPhrase.displayText())
        assertEquals("hao", restoredPhrase.activeQuerySlice()?.query)
        assertEquals(
            QwertyComposingBuffer.SelectionOutcome.Finished("我alice@example.com好"),
            restoredPhrase.applyCandidateSelection("好", consumedRawLength = 3),
        )
    }

    @Test
    fun snapshotAndRestorePreserveMultiLevelUndoAndTapHints() {
        val buf = QwertyComposingBuffer()
        val biasedN = PinyinTapHint('n', secondaryChar = 'b', edgeBias = 0.72f)
        val biasedM = PinyinTapHint('m', secondaryChar = 'n', edgeBias = 0.65f)
        val biasedH = PinyinTapHint('h', secondaryChar = 'g', edgeBias = 0.80f)
        buf.insert('n', biasedN)
        buf.insert('i')
        buf.insert('m', biasedM)
        buf.insert('e')
        buf.insert('n')
        buf.insert('h', biasedH)
        buf.insert('a')
        buf.insert('o')

        buf.applyCandidateSelection("你", consumedRawLength = 2)
        buf.applyCandidateSelection("们", consumedRawLength = 3)
        assertEquals("你们hao", buf.displayText())
        assertTrue(buf.hasUndoHistory)

        val savedSegments = buf.snapshotSegments()
        val savedUndo = buf.snapshotUndoStack()
        assertEquals(2, savedUndo.size)

        val restored = QwertyComposingBuffer()
        assertTrue(restored.restoreSegments(savedSegments, savedUndoStack = savedUndo))
        assertEquals("你们hao", restored.displayText())
        assertTrue(restored.hasUndoHistory)
        assertEquals(biasedH, restored.activeQuerySlice()?.tapHints?.first())

        // 1st Delete undoes "们" -> "你menhao" with original 'm' hint restored.
        val undo1 = restored.backspace()
        assertTrue(undo1 is QwertyComposingBuffer.BackspaceOutcome.UndidSelection)
        assertEquals("你menhao", restored.displayText())
        assertEquals(biasedM, restored.activeQuerySlice()?.tapHints?.first())

        // 2nd Delete undoes "你" -> "nimenhao" with original 'n' hint restored.
        val undo2 = restored.backspace()
        assertTrue(undo2 is QwertyComposingBuffer.BackspaceOutcome.UndidSelection)
        assertEquals("nimenhao", restored.displayText())
        assertEquals(biasedN, restored.activeQuerySlice()?.tapHints?.first())
        assertFalse(restored.hasUndoHistory)

        // 3rd Delete falls back to normal character deletion.
        val del = restored.backspace()
        assertTrue(del is QwertyComposingBuffer.BackspaceOutcome.DeletedChar)
        assertEquals("nimenha", restored.displayText())

        // Corrupted/mismatched undo entries are safely ignored during restore.
        val withBadUndo = QwertyComposingBuffer()
        assertTrue(
            withBadUndo.restoreSegments(
                savedSegments,
                savedUndoStack = listOf(
                    com.copydeep.deepkey.core.model.ComposingUndoEntry("错", "cuo", startOffset = 0),
                    com.copydeep.deepkey.core.model.ComposingUndoEntry("你", "ni", startOffset = 99),
                ),
            ),
        )
        assertFalse(withBadUndo.hasUndoHistory)
    }
}
