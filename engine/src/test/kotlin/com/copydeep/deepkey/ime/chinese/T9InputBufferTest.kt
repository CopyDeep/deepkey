package com.copydeep.deepkey.ime.chinese

import com.copydeep.deepkey.core.model.ChineseSchema

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class T9InputBufferTest {

    @Test
    fun syllableTableMapsDigitsAndLetters() {
        assertEquals('2', T9SyllableTable.digitFor('a'))
        assertEquals('2', T9SyllableTable.digitFor('C'))
        assertEquals('9', T9SyllableTable.digitFor('z'))
        assertNull(T9SyllableTable.digitFor('1'))
        assertEquals("abc", T9SyllableTable.lettersFor('2'))
        assertEquals("pqrs", T9SyllableTable.lettersFor('7'))
        assertEquals("wxyz", T9SyllableTable.lettersFor('9'))
        assertEquals("", T9SyllableTable.lettersFor('1'))
        assertEquals(418, T9SyllableTable.SYLLABLES.size)
        assertTrue(T9SyllableTable.isValidSyllable("zhuang"))
        assertTrue(T9SyllableTable.isValidSyllable("nve"))
        assertTrue(T9SyllableTable.isValidSyllable("lue"))
        assertTrue(T9SyllableTable.isValidSyllable("nue"))
        assertFalse(T9SyllableTable.isValidSyllable("vi"))
    }

    @Test
    fun firstSyllableOptionsFollowDescendingLengthThenAlphabetical() {
        assertEquals(
            listOf("mi", "ni", "m", "n", "o"),
            T9SyllableTable.firstSyllableOptions("64426"),
        )
        // Digit 4 (ghi): only g, h can start Mandarin syllables (never i).
        assertEquals(listOf("g", "h"), T9SyllableTable.firstSyllableOptions("4"))
        // Digit 8 (tuv): only t can start Mandarin syllables (never u, v).
        assertEquals(listOf("t"), T9SyllableTable.firstSyllableOptions("8"))
        // 94 includes full 2-char syllables followed by 2-char initial zh, then 1-char initials.
        assertEquals(
            listOf("xi", "yi", "zi", "zh", "w", "x", "y", "z"),
            T9SyllableTable.firstSyllableOptions("94"),
        )
    }

    @Test
    fun firstSyllableOptionsRespectExactFlickedLettersAndDelimiters() {
        assertEquals(
            listOf("cang", "can", "cao", "ca", "c"),
            T9SyllableTable.firstSyllableOptions("c264"),
        )
        assertEquals(
            listOf("mi", "m"),
            T9SyllableTable.firstSyllableOptions("mi426"),
        )
        // Stops at the first delimiter `'`.
        assertEquals(
            listOf("mi", "ni", "m", "n", "o"),
            T9SyllableTable.firstSyllableOptions("64'426"),
        )
    }

    @Test
    fun appendBackspaceAndDelimiterGuards() {
        val buffer = T9InputBuffer()
        assertFalse(buffer.append('\''))
        assertFalse(buffer.append('1'))
        assertFalse(buffer.append('0'))
        assertTrue(buffer.append('6'))
        assertTrue(buffer.append('4'))
        assertTrue(buffer.append('\''))
        assertFalse(buffer.append('\'')) // no consecutive delimiters
        assertTrue(buffer.append('4'))
        assertEquals("64'4", buffer.rawInput)
        assertEquals("64'4", buffer.rimeInput)

        assertTrue(buffer.backspace())
        assertEquals("64'", buffer.rawInput)
        assertTrue(buffer.backspace())
        assertEquals("64", buffer.rawInput)
        assertTrue(buffer.backspace())
        assertTrue(buffer.backspace())
        assertTrue(buffer.isEmpty)
        assertFalse(buffer.backspace())
    }

    @Test
    fun selectPinyinCascadesToRemainingSuffixAndBackspaceUnwindsStepByStep() {
        val buffer = T9InputBuffer()
        "64426".forEach { buffer.append(it) }
        assertEquals("64426", buffer.rimeInput)
        assertEquals(listOf("mi", "ni", "m", "n", "o"), buffer.pinyinOptions)
        assertEquals(-1, buffer.selectedPinyinIndex)

        // Tapping "mi" locks it and immediately updates the pinyin bar to suffix "426".
        assertTrue(buffer.selectPinyin(0))
        assertEquals("mi", buffer.lockedFirstSyllable)
        assertEquals("mi", buffer.lockedPinyinSpec)
        assertEquals("mi'426", buffer.rimeInput)
        assertTrue(buffer.hasSyntheticDelimiter)
        assertEquals(listOf("gan", "gao", "han", "hao", "ga", "ha", "g", "h"), buffer.pinyinOptions)
        assertEquals(-1, buffer.selectedPinyinIndex)

        // Tapping "gao" cascades the second syllable lock.
        val gaoIndex = buffer.pinyinOptions.indexOf("gao")
        assertTrue(gaoIndex >= 0)
        assertTrue(buffer.selectPinyin(gaoIndex))
        assertEquals("mi'gao", buffer.rimeInput)
        assertEquals("mi'gao", buffer.lockedPinyinSpec)
        assertEquals(gaoIndex, buffer.selectedPinyinIndex)

        // Backspace unwinds "gao" -> back to "mi'426" (suffix bar unlocked).
        assertTrue(buffer.backspace())
        assertEquals("mi'426", buffer.rimeInput)
        assertEquals("mi", buffer.lockedPinyinSpec)
        assertEquals(listOf("gan", "gao", "han", "hao", "ga", "ha", "g", "h"), buffer.pinyinOptions)
        assertEquals(-1, buffer.selectedPinyinIndex)

        // Second backspace unwinds "mi" -> back to "64426" (initial bar unlocked).
        assertTrue(buffer.backspace())
        assertEquals("64426", buffer.rimeInput)
        assertNull(buffer.lockedPinyinSpec)
        assertEquals(listOf("mi", "ni", "m", "n", "o"), buffer.pinyinOptions)
        assertEquals(-1, buffer.selectedPinyinIndex)

        // Third backspace deletes raw digit '6'.
        assertTrue(buffer.backspace())
        assertEquals("6442", buffer.rawInput)
    }

    @Test
    fun cyclePinyinLoopsWithoutUnlockingAndBackspaceRestoresUnlocked() {
        val buffer = T9InputBuffer()
        "64426".forEach { buffer.append(it) }

        // First cycle selects index 0 ("mi") -> mi'426 while staying on initial options.
        assertTrue(buffer.cyclePinyin())
        assertEquals("mi", buffer.lockedFirstSyllable)
        assertEquals(0, buffer.selectedPinyinIndex)
        assertEquals("mi'426", buffer.rimeInput)
        assertEquals(listOf("mi", "ni", "m", "n", "o"), buffer.pinyinOptions)

        // Second cycle moves to "ni" -> ni'426.
        assertTrue(buffer.cyclePinyin())
        assertEquals("ni", buffer.lockedFirstSyllable)
        assertEquals(1, buffer.selectedPinyinIndex)
        assertEquals("ni'426", buffer.rimeInput)

        // Cycling past the last option wraps directly back to index 0 ("mi"), never unlocked.
        repeat(buffer.pinyinOptions.size - 2) { assertTrue(buffer.cyclePinyin()) }
        assertEquals("o", buffer.lockedFirstSyllable)
        assertEquals(4, buffer.selectedPinyinIndex)
        assertTrue(buffer.cyclePinyin())
        assertEquals("mi", buffer.lockedFirstSyllable)
        assertEquals(0, buffer.selectedPinyinIndex)
        assertEquals("mi'426", buffer.rimeInput)

        // Backspace clears the cycled selection and restores unlocked without deleting digits.
        assertTrue(buffer.backspace())
        assertNull(buffer.lockedFirstSyllable)
        assertEquals(-1, buffer.selectedPinyinIndex)
        assertEquals("64426", buffer.rawInput)
        assertEquals("64426", buffer.rimeInput)
    }

    @Test
    fun lockSurvivesAppendingSuffixAndClearsWhenBackspacedIntoLockedRange() {
        val buffer = T9InputBuffer()
        "64".forEach { buffer.append(it) }
        assertTrue(buffer.selectPinyin(0)) // "mi"
        assertEquals("mi", buffer.rimeInput)
        assertFalse(buffer.hasSyntheticDelimiter)

        // Appending more digits keeps "mi" locked and inserts `'`.
        "426".forEach { buffer.append(it) }
        assertEquals("64426", buffer.rawInput)
        assertEquals("mi", buffer.lockedFirstSyllable)
        assertEquals("mi'426", buffer.rimeInput)

        // Backspacing suffix deletes '6','2','4' while keeping "mi" locked;
        // the next backspace unwinds the "mi" lock before deleting '4'.
        repeat(3) { buffer.backspace() }
        assertEquals("64", buffer.rawInput)
        assertEquals("mi", buffer.lockedFirstSyllable)
        buffer.backspace()
        assertEquals("64", buffer.rawInput)
        assertNull(buffer.lockedFirstSyllable)
        buffer.backspace()
        assertEquals("6", buffer.rawInput)
        assertNull(buffer.lockedFirstSyllable)
    }

    @Test
    fun lockAvoidsDoubleDelimiterWhenRawAlreadyHasDelimiter() {
        val buffer = T9InputBuffer()
        "64'426".forEach { buffer.append(it) }
        assertTrue(buffer.selectPinyin(0)) // "mi"
        assertEquals("mi'426", buffer.rimeInput)
        assertFalse(buffer.hasSyntheticDelimiter)
    }

    @Test
    fun consumeRimePrefixMapsSyntheticDelimiterOffsetsCleanly() {
        val buffer = T9InputBuffer()
        "64426".forEach { buffer.append(it) }
        buffer.selectPinyin(0) // rimeInput = "mi'426"

        // Selecting "米" consumes "mi" (2 bytes) or "mi'" (3 bytes): both leave "426".
        buffer.consumeRimePrefix(2)
        assertEquals("426", buffer.rawInput)
        assertNull(buffer.lockedFirstSyllable)

        buffer.restore("64426", locked = "mi")
        buffer.consumeRimePrefix(3)
        assertEquals("426", buffer.rawInput)
        assertNull(buffer.lockedFirstSyllable)

        // Consuming only part of a locked syllable drops the lock and restores
        // raw digits for the unconsumed part (e.g. "m" from "mi'426" leaves "4426").
        buffer.restore("64426", locked = "mi")
        buffer.consumeRimePrefix(1)
        assertEquals("4426", buffer.rawInput)
        assertEquals("4426", buffer.rimeInput)
        assertNull(buffer.lockedFirstSyllable)

        // Consuming across synthetic delimiter (e.g. "mi'42" = 5 bytes -> 4 raw chars) leaves "6".
        buffer.restore("64426", locked = "mi")
        buffer.consumeRimePrefix(5)
        assertEquals("6", buffer.rawInput)

        // Consuming the whole query clears the buffer.
        buffer.restore("64426", locked = "mi")
        buffer.consumeRimePrefix(6)
        assertTrue(buffer.isEmpty)
    }

    @Test
    fun formatDisplayTextShowsReadablePinyinAndLockedApostrophe() {
        val buffer = T9InputBuffer()
        "64426".forEach { buffer.append(it) }
        assertEquals("ni hao", buffer.formatDisplayText("ni hao", 5))

        // Partial candidate span appends uncovered raw tail.
        assertEquals("ni 426", buffer.formatDisplayText("ni", 2))

        // Locked pinyin inserts apostrophe matching iOS 18 ("mi' gao").
        buffer.selectPinyin(0) // mi'426 (length 6)
        assertEquals("mi' gao", buffer.formatDisplayText("mi gao", 6))

        // No comment falls back to rimeInput.
        assertEquals("mi'426", buffer.formatDisplayText(null, 0))

        // Explicit trailing delimiter stays visible.
        buffer.clear()
        "64'".forEach { buffer.append(it) }
        assertEquals("ni'", buffer.formatDisplayText("ni", 2))
    }

    @Test
    fun pendingChineseEngineSupportsT9ModeAndRestore() {
        val engine = PendingChineseEngine(ChineseSchema.T9)
        assertEquals(ChineseSchema.T9, engine.schema)

        var state = engine.input('6')
        assertEquals("6", state?.text)
        assertEquals(listOf("m", "n", "o"), state?.pinyinOptions)

        state = engine.input('4')
        assertEquals("64", state?.text)
        assertEquals(listOf("mi", "ni", "m", "n", "o"), state?.pinyinOptions)

        state = engine.selectPinyin(0)
        assertEquals("mi", state?.text)
        assertEquals("mi", state?.lockedPinyin)
        assertEquals("64", state?.rawBuffer)

        engine.input('4')
        engine.input('2')
        state = engine.input('6')
        assertEquals("mi'426", state?.text)
        assertEquals("64426", state?.rawBuffer)
        assertEquals("mi", state?.lockedPinyin)

        // Restore preserves both rawBuffer and lockedPinyin.
        val restored = engine.restore("64426", lockedPinyin = "mi")
        assertEquals("mi'426", restored?.text)
        assertEquals("mi", restored?.lockedPinyin)
        assertEquals("64426", restored?.rawBuffer)

        // Switching schema resets state cleanly.
        assertTrue(engine.setSchema(ChineseSchema.QWERTY))
        assertNull(engine.composing)
        assertEquals(ChineseSchema.QWERTY, engine.schema)
    }

    @Test
    fun restorePreservesCycledPinyinHighlightDistinctFromCommittedLock() {
        val buffer = T9InputBuffer()
        "64426".forEach { buffer.append(it) }
        assertTrue(buffer.cyclePinyin()) // highlights "mi" via 选拼音 without advancing options
        assertEquals("~mi", buffer.lockedPinyinSpec)
        assertEquals(listOf("mi", "ni", "m", "n", "o"), buffer.pinyinOptions)
        assertEquals(0, buffer.selectedPinyinIndex)

        val restored = T9InputBuffer()
        assertTrue(restored.restore(buffer.rawInput, buffer.lockedPinyinSpec))
        assertEquals("mi'426", restored.rimeInput)
        assertEquals(listOf("mi", "ni", "m", "n", "o"), restored.pinyinOptions)
        assertEquals(0, restored.selectedPinyinIndex)
        // Backspace clears the cycled highlight without deleting digits.
        assertTrue(restored.backspace())
        assertEquals("64426", restored.rimeInput)
        assertEquals(-1, restored.selectedPinyinIndex)

        // Cascaded committed lock ("mi") + cycled suffix lock ("~gao") also round-trips losslessly.
        val cascaded = T9InputBuffer()
        "64426".forEach { cascaded.append(it) }
        assertTrue(cascaded.selectPinyin(0)) // commits "mi"
        assertTrue(cascaded.cyclePinyin()) // cycles "gan"
        assertTrue(cascaded.cyclePinyin()) // cycles "gao"
        assertEquals("mi'~gao", cascaded.lockedPinyinSpec)
        val restoredCascaded = T9InputBuffer()
        assertTrue(restoredCascaded.restore(cascaded.rawInput, cascaded.lockedPinyinSpec))
        assertEquals("mi'gao", restoredCascaded.rimeInput)
        assertEquals(cascaded.pinyinOptions, restoredCascaded.pinyinOptions)
        assertEquals(cascaded.selectedPinyinIndex, restoredCascaded.selectedPinyinIndex)
    }

    @Test
    fun displayCaretSyncMapsCommentOffsetsAndClampsAtStart() {
        val buffer = T9InputBuffer()
        "64426".forEach { assertTrue(buffer.append(it)) }
        buffer.formatDisplayText("ni hao", 5)
        assertEquals(6, buffer.caretIndex)

        assertTrue(buffer.syncCaretFromEditor(1))
        assertEquals(1, buffer.caretIndex)
        assertEquals(1, buffer.rawCaretBoundary)
        assertFalse(buffer.syncCaretFromEditor(1))

        assertTrue(buffer.syncCaretFromEditor(2))
        assertEquals(2, buffer.rawCaretBoundary)
        assertTrue(buffer.syncCaretFromEditor(3))
        assertEquals(2, buffer.rawCaretBoundary)

        assertTrue(buffer.syncCaretFromEditor(0))
        assertEquals(T9DeleteOutcome.BLOCKED_AT_START, buffer.deleteAtCaret())
        assertEquals("64426", buffer.rawInput)
        assertEquals(0, buffer.caretIndex)
    }

    @Test
    fun midSpanInsertAndDeleteOperateAtCaretAndRequeryRawString() {
        val buffer = T9InputBuffer()
        "64426".forEach { assertTrue(buffer.append(it)) }
        buffer.formatDisplayText("ni hao", 5)
        assertTrue(buffer.syncCaretFromEditor(2))
        assertEquals(2, buffer.rawCaretBoundary)

        // Insert after "ni" -> raw token inserted at index 2.
        assertTrue(buffer.append('3'))
        assertEquals("643426", buffer.rawInput)
        assertEquals(3, buffer.rawCaretBoundary)
        assertEquals("643426", buffer.formatDisplayText(null, 0))
        assertEquals(3, buffer.caretIndex)
        assertEquals(3, buffer.rawCaretBoundary)

        // Delete at that same caret removes the newly inserted token.
        assertEquals(T9DeleteOutcome.CHANGED, buffer.deleteAtCaret())
        assertEquals("64426", buffer.rawInput)
        assertEquals(2, buffer.rawCaretBoundary)
        assertEquals("64426", buffer.formatDisplayText(null, 0))
        assertEquals(2, buffer.caretIndex)
    }

    @Test
    fun midSpanEditInvalidatesIntersectedLocksButKeepsEarlierOnes() {
        val buffer = T9InputBuffer()
        "64426".forEach { assertTrue(buffer.append(it)) }
        assertTrue(buffer.selectPinyin(0)) // lock "mi" over raw [0, 2)
        assertEquals("mi' gao", buffer.formatDisplayText("mi gao", 6))
        assertTrue(buffer.syncCaretFromEditor(2)) // after locked "mi", before delimiter
        assertEquals(2, buffer.rawCaretBoundary)

        // Insertion right after the lock keeps it intact.
        assertTrue(buffer.append('3'))
        assertEquals("643426", buffer.rawInput)
        assertEquals("mi", buffer.lockedPinyinSpec)
        assertEquals("mi'3426", buffer.rimeInput)
        assertEquals(3, buffer.rawCaretBoundary)

        // Deletion inside the locked syllable drops the lock and re-queries raw.
        val inside = T9InputBuffer()
        "64426".forEach { assertTrue(inside.append(it)) }
        assertTrue(inside.selectPinyin(0))
        assertEquals("mi' gao", inside.formatDisplayText("mi gao", 6))
        assertTrue(inside.syncCaretFromEditor(2))
        assertEquals(T9DeleteOutcome.CHANGED, inside.deleteAtCaret())
        assertEquals("6426", inside.rawInput)
        assertNull(inside.lockedPinyinSpec)
        assertEquals(1, inside.rawCaretBoundary)
    }

    @Test
    fun midSpanDeleteWithExplicitDelimiterMovesCaretWithoutDeletingTail() {
        val buffer = T9InputBuffer()
        "64'426".forEach { assertTrue(buffer.append(it)) }
        buffer.formatDisplayText("ni hao", 6)
        // Caret immediately after the syllable space is after raw token 2 (apostrophe).
        assertTrue(buffer.syncCaretFromEditor(3))
        assertEquals(3, buffer.rawCaretBoundary)
        assertEquals(T9DeleteOutcome.CHANGED, buffer.deleteAtCaret())
        assertEquals("64426", buffer.rawInput)
        assertEquals(2, buffer.rawCaretBoundary)
        // Re-anchoring back to "ni hao" keeps caret before the space (offset 2), not jumping to 3.
        assertEquals("ni hao", buffer.formatDisplayText("ni hao", 5))
        assertEquals(2, buffer.caretIndex)
    }

    @Test
    fun abbrevExpandedDisplayAlignsBySyllableInsteadOfDeletingTail() {
        // 2-digit abbrev: "25" -> "bei jing"
        val bj = T9InputBuffer()
        "25".forEach { assertTrue(bj.append(it)) }
        assertEquals("bei jing", bj.formatDisplayText("bei jing", 2))
        assertTrue(bj.syncCaretFromEditor(3)) // "bei| jing"
        assertEquals(1, bj.rawCaretBoundary)
        assertFalse(bj.isCaretAtTail())
        assertEquals(T9DeleteOutcome.CHANGED, bj.deleteAtCaret())
        assertEquals("5", bj.rawInput)
        assertEquals(0, bj.rawCaretBoundary)

        // Mixed full + abbrev + full: "644426" -> "ni hai gan" (6 raw digits, 8 display letters)
        val nhg = T9InputBuffer()
        "644426".forEach { assertTrue(nhg.append(it)) }
        assertEquals("ni hai gan", nhg.formatDisplayText("ni hai gan", 6))

        // Tapping after "hai" maps to raw boundary 3 (not 5) and deletes '4' (hai).
        assertTrue(nhg.syncCaretFromEditor(6)) // "ni hai| gan"
        assertEquals(3, nhg.rawCaretBoundary)
        assertFalse(nhg.isCaretAtTail())

        // Tapping after 'g' in "gan" maps to raw boundary 4 (not tail 6) and deletes 'g' ('4').
        assertTrue(nhg.syncCaretFromEditor(8)) // "ni hai g|an"
        assertEquals(4, nhg.rawCaretBoundary)
        assertFalse(nhg.isCaretAtTail())
        assertEquals(T9DeleteOutcome.CHANGED, nhg.deleteAtCaret())
        assertEquals("64426", nhg.rawInput)
        assertEquals(3, nhg.rawCaretBoundary)

        // Tapping after 'a' in "gan" maps to raw boundary 5 (not tail 6) and deletes 'a' ('2').
        val nhg2 = T9InputBuffer()
        "644426".forEach { assertTrue(nhg2.append(it)) }
        nhg2.formatDisplayText("ni hai gan", 6)
        assertTrue(nhg2.syncCaretFromEditor(9)) // "ni hai ga|n"
        assertEquals(5, nhg2.rawCaretBoundary)
        assertFalse(nhg2.isCaretAtTail())
        assertEquals(T9DeleteOutcome.CHANGED, nhg2.deleteAtCaret())
        assertEquals("64446", nhg2.rawInput)
        assertEquals(4, nhg2.rawCaretBoundary)

        // Abbrev prefix + uncovered numeric tail: "25426" -> "bei jing 426"
        val partial = T9InputBuffer()
        "25426".forEach { assertTrue(partial.append(it)) }
        assertEquals("bei jing 426", partial.formatDisplayText("bei jing", 2))
        assertTrue(partial.syncCaretFromEditor(8)) // "bei jing| 426"
        assertEquals(2, partial.rawCaretBoundary)
        assertTrue(partial.syncCaretFromEditor(10)) // "bei jing 4|26"
        assertEquals(3, partial.rawCaretBoundary)
        assertEquals(T9DeleteOutcome.CHANGED, partial.deleteAtCaret())
        assertEquals("2526", partial.rawInput)
        assertEquals(2, partial.rawCaretBoundary)
    }

    @Test
    fun fuzzyPinyinLengthMismatchKeepsSubsequentSyllableBoundariesAligned() {
        // Shorter fuzzy: raw "94664426" (zhong+hao, 8 digits) displayed as "zong hao" (7 letters).
        val shorter = T9InputBuffer()
        "94664426".forEach { assertTrue(shorter.append(it)) }
        assertEquals("zong hao", shorter.formatDisplayText("zong hao", 8))
        assertTrue(shorter.syncCaretFromEditor(4)) // "zong| hao" -> exact end of 94664 (5)
        assertEquals(5, shorter.rawCaretBoundary)
        assertTrue(shorter.syncCaretFromEditor(6)) // "zong h|ao" -> deletes '4' (h), not '4' (g)
        assertEquals(6, shorter.rawCaretBoundary)
        assertEquals(T9DeleteOutcome.CHANGED, shorter.deleteAtCaret())
        assertEquals("9466426", shorter.rawInput)
        assertEquals(5, shorter.rawCaretBoundary)

        // Longer fuzzy: raw "9664426" (zong+hao, 7 digits) displayed as "zhong hao" (8 letters).
        val longer = T9InputBuffer()
        "9664426".forEach { assertTrue(longer.append(it)) }
        assertEquals("zhong hao", longer.formatDisplayText("zhong hao", 7))
        assertTrue(longer.syncCaretFromEditor(5)) // "zhong| hao" -> exact end of 9664 (4)
        assertEquals(4, longer.rawCaretBoundary)
        assertTrue(longer.syncCaretFromEditor(7)) // "zhong h|ao" -> deletes '4' (h)
        assertEquals(5, longer.rawCaretBoundary)
        assertEquals(T9DeleteOutcome.CHANGED, longer.deleteAtCaret())
        assertEquals("966426", longer.rawInput)
        assertEquals(4, longer.rawCaretBoundary)
    }

    @Test
    fun midSpanDeleteCleansOrphanedLeadingAndDoubleDelimiters() {
        // "6'" deleting '6' must not leave a stuck lone "'" at caret 0.
        val lone = T9InputBuffer()
        "6'".forEach { assertTrue(lone.append(it)) }
        assertEquals("o'", lone.formatDisplayText("o", 1))
        assertTrue(lone.syncCaretFromEditor(1)) // "o|'"
        assertEquals(1, lone.rawCaretBoundary)
        assertEquals(T9DeleteOutcome.CHANGED, lone.deleteAtCaret())
        assertTrue(lone.isEmpty)
        assertEquals("", lone.rawInput)
        assertEquals(0, lone.rawCaretBoundary)

        // "6'426" deleting '6' strips the orphaned leading delimiter.
        val leading = T9InputBuffer()
        "6'426".forEach { assertTrue(leading.append(it)) }
        assertEquals("o hao", leading.formatDisplayText("o hao", 5))
        assertTrue(leading.syncCaretFromEditor(1)) // "o| hao"
        assertEquals(T9DeleteOutcome.CHANGED, leading.deleteAtCaret())
        assertEquals("426", leading.rawInput)
        assertEquals(0, leading.rawCaretBoundary)

        // "64'4'26" deleting middle '4' collapses "''" into single "'".
        val middle = T9InputBuffer()
        "64'4'26".forEach { assertTrue(middle.append(it)) }
        assertEquals("ni h an", middle.formatDisplayText("ni h an", 7))
        assertTrue(middle.syncCaretFromEditor(4)) // "ni h| an"
        assertEquals(4, middle.rawCaretBoundary)
        assertEquals(T9DeleteOutcome.CHANGED, middle.deleteAtCaret())
        assertEquals("64'26", middle.rawInput)
        assertEquals(3, middle.rawCaretBoundary)
    }

    @Test
    fun selectPinyinAndCyclePinyinFromMidSpanResetCaretToTailForUnwind() {
        val cycled = T9InputBuffer()
        "64426".forEach { assertTrue(cycled.append(it)) }
        cycled.formatDisplayText("ni hao", 5)
        assertTrue(cycled.syncCaretFromEditor(0)) // "|ni hao"
        assertTrue(cycled.cyclePinyin())
        assertTrue(cycled.isCaretAtTail())
        assertEquals(6, cycled.caretIndex)
        // Immediate Delete unwinds the cycled highlight instead of clamping at start.
        assertEquals(T9DeleteOutcome.CHANGED, cycled.deleteAtCaret())
        assertNull(cycled.lockedPinyinSpec)
        assertEquals("64426", cycled.rawInput)

        val locked = T9InputBuffer()
        "64426".forEach { assertTrue(locked.append(it)) }
        locked.formatDisplayText("ni hao", 5)
        assertTrue(locked.syncCaretFromEditor(2)) // "ni| hao"
        assertTrue(locked.selectPinyin(0))
        assertTrue(locked.isCaretAtTail())
        assertEquals(6, locked.caretIndex)
        assertEquals(T9DeleteOutcome.CHANGED, locked.deleteAtCaret())
        assertNull(locked.lockedPinyinSpec)
        assertEquals("64426", locked.rawInput)
    }

    @Test
    fun midSpanSuffixEditPreventsEarlierLockFromUnwindingOnTailDelete() {
        val buffer = T9InputBuffer()
        "64426".forEach { assertTrue(buffer.append(it)) }
        assertTrue(buffer.selectPinyin(0)) // locks "mi" at rawLengthAtLock = 5
        assertEquals("mi' gao", buffer.formatDisplayText("mi gao", 6))

        // Delete '2' inside "gao" -> raw becomes "6446" while keeping "mi" locked.
        assertTrue(buffer.syncCaretFromEditor(6)) // "mi' ga|o"
        assertEquals(T9DeleteOutcome.CHANGED, buffer.deleteAtCaret())
        assertEquals("6446", buffer.rawInput)
        assertEquals("mi", buffer.lockedPinyinSpec)
        assertEquals("mi'46", buffer.formatDisplayText(null, 0))

        // Moving back to tail and pressing Delete must delete '6' before unwinding "mi".
        assertTrue(buffer.syncCaretFromEditor(buffer.rimeInput.length))
        assertTrue(buffer.isCaretAtTail())
        assertEquals(T9DeleteOutcome.CHANGED, buffer.deleteAtCaret())
        assertEquals("644", buffer.rawInput)
        assertEquals("mi", buffer.lockedPinyinSpec)
    }

    @Test
    fun trackpadCaretMoveStepsAcrossDisplayAndClampsBounds() {
        val buffer = T9InputBuffer()
        "64426".forEach { assertTrue(buffer.append(it)) }
        buffer.formatDisplayText("ni hao", 5)
        assertEquals(6, buffer.caretIndex)
        assertNull(buffer.moveCaret(1))
        val steps = ArrayList<Int>()
        while (true) {
            val next = buffer.moveCaret(-1) ?: break
            steps.add(next)
        }
        assertEquals(listOf(5, 4, 3, 2, 1, 0), steps)
        assertNull(buffer.moveCaret(-1))
    }

    @Test
    fun consumeRimePrefixResetsCaretToEndOfRemainingSpan() {
        val buffer = T9InputBuffer()
        "64426".forEach { assertTrue(buffer.append(it)) }
        buffer.formatDisplayText("ni hao", 5)
        assertTrue(buffer.syncCaretFromEditor(1))
        buffer.consumeRimePrefix(2)
        assertEquals("426", buffer.rawInput)
        assertEquals("426", buffer.formatDisplayText(null, 0))
        assertEquals(3, buffer.caretIndex)
        assertEquals(3, buffer.rawCaretBoundary)
    }

    @Test
    fun cyclePinyinAfterFullLengthCommittedLockStepsDownThroughShorterSyllablesWithoutJumping() {
        val buffer = T9InputBuffer()
        "64".forEach { buffer.append(it) }
        val expectedOptions = listOf("mi", "ni", "m", "n", "o")
        assertEquals(expectedOptions, buffer.pinyinOptions)

        // Lock full-length "mi" via pinyin bar, then cycle via 「选拼音」 through
        // "ni" -> "m" -> "n" -> "o" -> "mi" without jumping ahead to suffix '4'.
        assertTrue(buffer.selectPinyin(0))
        assertEquals("mi", buffer.rimeInput)

        assertTrue(buffer.cyclePinyin())
        assertEquals("ni", buffer.rimeInput)
        assertEquals(expectedOptions, buffer.pinyinOptions)
        assertEquals(1, buffer.selectedPinyinIndex)

        assertTrue(buffer.cyclePinyin())
        assertEquals("m'4", buffer.rimeInput)
        assertEquals(expectedOptions, buffer.pinyinOptions)
        assertEquals(2, buffer.selectedPinyinIndex)

        assertTrue(buffer.cyclePinyin())
        assertEquals("n'4", buffer.rimeInput)
        assertEquals(expectedOptions, buffer.pinyinOptions)
        assertEquals(3, buffer.selectedPinyinIndex)

        assertTrue(buffer.cyclePinyin())
        assertEquals("o'4", buffer.rimeInput)
        assertEquals(expectedOptions, buffer.pinyinOptions)
        assertEquals(4, buffer.selectedPinyinIndex)

        assertTrue(buffer.cyclePinyin())
        assertEquals("mi", buffer.rimeInput)
        assertEquals(expectedOptions, buffer.pinyinOptions)
        assertEquals(0, buffer.selectedPinyinIndex)
    }
}
