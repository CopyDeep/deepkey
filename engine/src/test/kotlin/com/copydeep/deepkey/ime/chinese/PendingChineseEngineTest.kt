package com.copydeep.deepkey.ime.chinese

import com.copydeep.deepkey.core.model.ChineseSchema
import com.copydeep.deepkey.core.model.ComposingDeleteResult
import com.copydeep.deepkey.core.model.ComposingState

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PendingChineseEngineTest {

    @Test
    fun buffersPinyinWithoutProducingFakeCandidates() {
        val engine = PendingChineseEngine()
        assertEquals(ComposingState("n", emptyList()), engine.input('N'))
        assertEquals(ComposingState("ni", emptyList()), engine.input('i'))
        assertNull(engine.select(0))
        assertEquals(ComposingState("n", emptyList()), engine.backspace())
        assertNull(engine.backspace())
        assertNull(engine.composing)
    }

    @Test
    fun commitReturnsRawBufferAndResets() {
        val engine = PendingChineseEngine()
        "nihao".forEach { engine.input(it) }
        assertEquals("nihao", engine.commit())
        assertNull(engine.composing)
        assertNull(engine.commit())
    }

    @Test
    fun t9CaretSyncInsertDeleteAndBoundariesWorkWithoutRime() {
        val engine = PendingChineseEngine(ChineseSchema.T9)
        "64426".forEach { engine.input(it) }
        val initial = engine.composing
        assertNotNull(initial)
        assertTrue(engine.supportsInComposingCursor)
        assertEquals(5, initial!!.caretIndex)

        assertNotNull(engine.syncComposingCaret(2))
        assertEquals(2, engine.composing?.caretIndex)
        val moved = engine.moveComposingCaret(-1)
        assertEquals(1, moved)
        assertEquals(1, engine.composing?.caretIndex)

        // Insert at caret raw boundary 1 -> between '6' and '4'.
        val inserted = engine.input('9')
        assertEquals("694426", inserted?.rawBuffer)
        assertEquals("694426", inserted?.text)
        assertEquals(2, inserted?.caretIndex)

        // Mid-span delete removes the just-inserted token, not the tail.
        val deleted = engine.backspaceWithResult()
        assertTrue(deleted is ComposingDeleteResult.Updated)
        val updated = (deleted as ComposingDeleteResult.Updated).state
        assertEquals("64426", updated.rawBuffer)
        assertEquals(1, updated.caretIndex)

        assertNotNull(engine.syncComposingCaret(0))
        val blocked = engine.backspaceWithResult()
        assertEquals(ComposingDeleteResult.BlockedAtStart, blocked)
        assertEquals("64426", engine.composing?.rawBuffer)
    }

    @Test
    fun restoreSanitizesNonLettersAndRespectsCap() {
        val engine = PendingChineseEngine()
        val state = engine.restore("Ni123 Hao!")
        assertEquals("nihao", state?.text)
        assertTrue(state?.candidates?.isEmpty() == true)

        val capped = engine.restore("a".repeat(100))
        assertEquals(64, capped?.text?.length)
    }
}
