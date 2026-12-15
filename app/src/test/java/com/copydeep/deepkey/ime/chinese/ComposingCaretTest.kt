package com.copydeep.deepkey.ime.chinese

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Editing rules for the insertion point kept inside an unfinished pinyin. */
class ComposingCaretTest {

    @Test
    fun moveStopsAtBothEnds() {
        assertEquals(4, ComposingCaret.move(3, 5, 1))
        assertEquals(2, ComposingCaret.move(3, 5, -1))
        assertEquals(5, ComposingCaret.move(5, 5, 1))
        assertEquals(0, ComposingCaret.move(0, 5, -1))
        assertEquals(0, ComposingCaret.move(4, 0, -1))
    }

    @Test
    fun insertLandsAtTheCaret() {
        assertEquals("nihaoo", ComposingCaret.insert("nihao", 5, 'o'))
        assertEquals("nhiao", ComposingCaret.insert("nhao", 2, 'i'))
        assertEquals("anihao", ComposingCaret.insert("nihao", 0, 'a'))
        // Out-of-range indices append instead of crashing.
        assertEquals("nihaoa", ComposingCaret.insert("nihao", 99, 'a'))
    }

    @Test
    fun deleteBeforeRemovesOnlyThePrecedingLetter() {
        assertEquals("nhao", ComposingCaret.deleteBefore("nihao", 2))
        assertEquals("niao", ComposingCaret.deleteBefore("nihao", 3))
        assertEquals("niha", ComposingCaret.deleteBefore("nihao", 5))
        assertNull(ComposingCaret.deleteBefore("nihao", 0))
        assertEquals("niha", ComposingCaret.deleteBefore("nihao", 99))
    }

    @Test
    fun onlyACaretStrictlyInsideProvesTheEditorCanHostOne() {
        val span = "nihao"
        val start = 10
        val end = start + span.length

        assertTrue(ComposingCaret.isInsideComposing(start + 1, start, end))
        assertTrue(ComposingCaret.isInsideComposing(end - 1, start, end))
        // `setComposingText` parks the caret at the end: not a user position.
        assertFalse(ComposingCaret.isInsideComposing(start, start, end))
        assertFalse(ComposingCaret.isInsideComposing(end, start, end))
        assertFalse(ComposingCaret.isInsideComposing(start - 1, start, end))
        assertFalse(ComposingCaret.isInsideComposing(end + 1, start, end))
        // No span at all, and a single character has no inside position.
        assertFalse(ComposingCaret.isInsideComposing(5, -1, 9))
        assertFalse(ComposingCaret.isInsideComposing(5, 5, 6))
    }
}
