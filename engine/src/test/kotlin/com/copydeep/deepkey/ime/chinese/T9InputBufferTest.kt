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
