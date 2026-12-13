package com.copydeep.deepkey.ime

import android.text.InputType
import android.view.inputmethod.EditorInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InputControllerTest {

    @Test
    fun dispatchReturnRoutesEachBehaviorExclusively() {
        val performed = mutableListOf<Int>()
        var newlines = 0
        var enterKeys = 0

        InputController.dispatchReturn(
            behavior = ReturnKey.Behavior.PerformAction(EditorInfo.IME_ACTION_SEARCH),
            performAction = { performed += it },
            commitNewline = { newlines++ },
            sendEnterKey = { enterKeys++ },
        )
        assertEquals(listOf(EditorInfo.IME_ACTION_SEARCH), performed)
        assertEquals(0, newlines)
        assertEquals(0, enterKeys)

        InputController.dispatchReturn(
            behavior = ReturnKey.Behavior.CommitNewline,
            performAction = { performed += it },
            commitNewline = { newlines++ },
            sendEnterKey = { enterKeys++ },
        )
        assertEquals(listOf(EditorInfo.IME_ACTION_SEARCH), performed)
        assertEquals(1, newlines)
        assertEquals(0, enterKeys)

        InputController.dispatchReturn(
            behavior = ReturnKey.Behavior.SendEnterKey,
            performAction = { performed += it },
            commitNewline = { newlines++ },
            sendEnterKey = { enterKeys++ },
        )
        assertEquals(listOf(EditorInfo.IME_ACTION_SEARCH), performed)
        assertEquals(1, newlines)
        assertEquals(1, enterKeys)
    }

    @Test
    fun commitChunkingPreservesExactTextAndNeverSplitsEmojiOrSurrogates() {
        val emoji = "\uD83D\uDC68\u200D\uD83D\uDC69\u200D\uD83D\uDC67" // 👨‍👩‍👧 ZWJ family
        val text = buildString {
            append("a".repeat(4095))
            append("😀")
            append("b".repeat(4094))
            append(emoji)
            append("c".repeat(5000))
        }

        val chunks = mutableListOf<String>()
        var start = 0
        while (start < text.length) {
            val end = InputController.nextCommitChunkEnd(text, start, maxChunkSize = 4096)
            assertTrue("chunk must advance past start", end > start)
            assertTrue("chunk must stay within maxChunkSize", end - start <= 4096)
            val chunk = text.substring(start, end)
            assertFalse("chunk must not end on a high surrogate", Character.isHighSurrogate(chunk.last()))
            assertFalse("chunk must not start on a low surrogate", Character.isLowSurrogate(chunk.first()))
            chunks += chunk
            start = end
        }

        assertEquals(text, chunks.joinToString(""))
        assertTrue("expected multiple chunks", chunks.size >= 3)
        assertTrue("ZWJ family emoji stayed intact inside one chunk", chunks.any { it.contains(emoji) })
    }

    @Test
    fun resolveCursorMoveClampsEmptyFieldInBothDirections() {
        assertEquals(
            InputController.CursorMoveAction.ClampAtBoundary,
            InputController.resolveCursorMove(
                direction = -1,
                isRawKeyInput = false,
                before = "",
                selected = "",
                after = "",
                absStart = 0,
                absEnd = 0,
                selectionTrusted = true,
            ),
        )
        assertEquals(
            InputController.CursorMoveAction.ClampAtBoundary,
            InputController.resolveCursorMove(
                direction = 1,
                isRawKeyInput = false,
                before = "",
                selected = "",
                after = "",
                absStart = 0,
                absEnd = 0,
                selectionTrusted = true,
            ),
        )
    }

    @Test
    fun resolveCursorMoveClampsAtStartAndEndBoundaries() {
        // Cursor at start: moving left clamps, moving right advances via setSelection.
        assertEquals(
            InputController.CursorMoveAction.ClampAtBoundary,
            InputController.resolveCursorMove(
                direction = -1,
                isRawKeyInput = false,
                before = "",
                selected = "",
                after = "hello",
                absStart = 0,
                absEnd = 0,
                selectionTrusted = true,
            ),
        )
        assertEquals(
            InputController.CursorMoveAction.SetSelection(1),
            InputController.resolveCursorMove(
                direction = 1,
                isRawKeyInput = false,
                before = "",
                selected = "",
                after = "hello",
                absStart = 0,
                absEnd = 0,
                selectionTrusted = true,
            ),
        )

        // Cursor after last character: moving right clamps, moving left steps back via setSelection.
        assertEquals(
            InputController.CursorMoveAction.ClampAtBoundary,
            InputController.resolveCursorMove(
                direction = 1,
                isRawKeyInput = false,
                before = "hello",
                selected = "",
                after = "",
                absStart = 5,
                absEnd = 5,
                selectionTrusted = true,
            ),
        )
        assertEquals(
            InputController.CursorMoveAction.SetSelection(4),
            InputController.resolveCursorMove(
                direction = -1,
                isRawKeyInput = false,
                before = "hello",
                selected = "",
                after = "",
                absStart = 5,
                absEnd = 5,
                selectionTrusted = true,
            ),
        )
    }

    @Test
    fun resolveCursorMoveStepsAcrossFullEmojiGraphemeClusters() {
        val family = "👨‍👩‍👧‍👦" // 11 UTF-16 code units
        assertEquals(
            InputController.CursorMoveAction.SetSelection(2 + family.length),
            InputController.resolveCursorMove(
                direction = 1,
                isRawKeyInput = false,
                before = "ab",
                selected = "",
                after = "${family}c",
                absStart = 2,
                absEnd = 2,
                selectionTrusted = true,
            ),
        )
        assertEquals(
            InputController.CursorMoveAction.SetSelection(2),
            InputController.resolveCursorMove(
                direction = -1,
                isRawKeyInput = false,
                before = "ab$family",
                selected = "",
                after = "c",
                absStart = 2 + family.length,
                absEnd = 2 + family.length,
                selectionTrusted = true,
            ),
        )
    }

    @Test
    fun resolveCursorMoveCollapsesActiveSelectionIncludingReversedSpan() {
        // Forward selection [2, 6]
        assertEquals(
            InputController.CursorMoveAction.SetSelection(2),
            InputController.resolveCursorMove(
                direction = -1,
                isRawKeyInput = false,
                before = "ab",
                selected = "cdef",
                after = "gh",
                absStart = 2,
                absEnd = 6,
                selectionTrusted = true,
            ),
        )
        assertEquals(
            InputController.CursorMoveAction.SetSelection(6),
            InputController.resolveCursorMove(
                direction = 1,
                isRawKeyInput = false,
                before = "ab",
                selected = "cdef",
                after = "gh",
                absStart = 2,
                absEnd = 6,
                selectionTrusted = true,
            ),
        )
        // Reversed selection (start=6, end=2)
        assertEquals(
            InputController.CursorMoveAction.SetSelection(2),
            InputController.resolveCursorMove(
                direction = -1,
                isRawKeyInput = false,
                before = "ab",
                selected = "cdef",
                after = "",
                absStart = 6,
                absEnd = 2,
                selectionTrusted = true,
            ),
        )
        assertEquals(
            InputController.CursorMoveAction.SetSelection(6),
            InputController.resolveCursorMove(
                direction = 1,
                isRawKeyInput = false,
                before = "",
                selected = "cdef",
                after = "",
                absStart = 6,
                absEnd = 2,
                selectionTrusted = true,
            ),
        )
    }

    @Test
    fun resolveCursorMoveUsesDpadOnlyWhenRawOrOffsetUnavailable() {
        // Raw terminal/TYPE_NULL editor falls back to DPAD.
        assertEquals(
            InputController.CursorMoveAction.SendDpad(1),
            InputController.resolveCursorMove(
                direction = 1,
                isRawKeyInput = true,
                before = "",
                selected = "",
                after = "",
                absStart = -1,
                absEnd = -1,
                selectionTrusted = false,
            ),
        )

        // Unknown offset but confirmed non-empty adjacent text falls back to guarded DPAD.
        assertEquals(
            InputController.CursorMoveAction.SendDpad(-1),
            InputController.resolveCursorMove(
                direction = -1,
                isRawKeyInput = false,
                before = "hello",
                selected = "",
                after = null,
                absStart = -1,
                absEnd = -1,
                selectionTrusted = false,
            ),
        )

        // Stale cached selection (absStart < before.length) refuses unsafe setSelection jump.
        assertEquals(
            InputController.CursorMoveAction.SendDpad(1),
            InputController.resolveCursorMove(
                direction = 1,
                isRawKeyInput = false,
                before = "hello",
                selected = "",
                after = "world",
                absStart = 2,
                absEnd = 2,
                selectionTrusted = false,
            ),
        )

        // Even with unknown offset, empty adjacent text still clamps without sending DPAD.
        assertEquals(
            InputController.CursorMoveAction.ClampAtBoundary,
            InputController.resolveCursorMove(
                direction = 1,
                isRawKeyInput = false,
                before = null,
                selected = null,
                after = "",
                absStart = -1,
                absEnd = -1,
                selectionTrusted = false,
            ),
        )
    }

    @Test
    fun isRawKeyInputTypeMatchesTypeNullAndClasslessCompatHacks() {
        assertTrue(InputController.isRawKeyInputType(InputType.TYPE_NULL))
        // Termux enforce-char-based-input omits TYPE_CLASS_* (0x00080090).
        val termuxCharBased =
            InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        assertTrue(InputController.isRawKeyInputType(termuxCharBased))

        assertFalse(InputController.isRawKeyInputType(InputType.TYPE_CLASS_TEXT))
        assertFalse(
            InputController.isRawKeyInputType(
                InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD,
            ),
        )
        assertFalse(InputController.isRawKeyInputType(InputType.TYPE_CLASS_NUMBER))
        assertFalse(InputController.isRawKeyInputType(InputType.TYPE_CLASS_PHONE))
        assertFalse(InputController.isRawKeyInputType(InputType.TYPE_CLASS_DATETIME))
    }

    @Test
    fun resolveDeleteActionAlwaysDispatchesKeyEventForRawKeyEditors() {
        // Termux uses BaseInputConnection(view, true) and clears its Editable on
        // commitText(), so getTextBeforeCursor() returns "" (non-null) with [0, 0].
        assertEquals(
            InputController.DeleteAction.SendDeleteKey,
            InputController.resolveDeleteAction(
                isRawKeyInput = true,
                selected = "",
                before = "",
                trackedSelStart = 0,
                trackedSelEnd = 0,
                isRepeat = false,
            ),
        )
        assertEquals(
            InputController.DeleteAction.SendDeleteKey,
            InputController.resolveDeleteAction(
                isRawKeyInput = true,
                selected = null,
                before = "",
                trackedSelStart = 0,
                trackedSelEnd = 0,
                isRepeat = true,
            ),
        )
    }

    @Test
    fun resolveDeleteActionHandlesSelectionClusterAndFallbacks() {
        // Active selection clears via commitText("", 1) even if starting at 0.
        assertEquals(
            InputController.DeleteAction.ClearSelection,
            InputController.resolveDeleteAction(
                isRawKeyInput = false,
                selected = "hello",
                before = "",
                trackedSelStart = 0,
                trackedSelEnd = 5,
                isRepeat = false,
            ),
        )

        // Null context before cursor falls back to virtual KEYCODE_DEL.
        assertEquals(
            InputController.DeleteAction.SendDeleteKey,
            InputController.resolveDeleteAction(
                isRawKeyInput = false,
                selected = null,
                before = null,
                trackedSelStart = 0,
                trackedSelEnd = 0,
                isRepeat = false,
            ),
        )

        // Multi-codepoint emoji cluster deletes its full UTF-16 length and code point count.
        val family = "👨‍👩‍👧‍👦"
        assertEquals(
            InputController.DeleteAction.DeleteCluster(
                utf16Length = family.length,
                codePoints = family.codePointCount(0, family.length),
            ),
            InputController.resolveDeleteAction(
                isRawKeyInput = false,
                selected = "",
                before = "hi$family",
                trackedSelStart = 2 + family.length,
                trackedSelEnd = 2 + family.length,
                isRepeat = false,
            ),
        )
    }

    @Test
    fun resolveDeleteActionDistinguishesConfirmedStartFromUnknownEmptyContext() {
        // Confirmed start of a standard text field: safe deleteSurroundingText(1, 0)
        // on initial tap, and immediate stop during repeat.
        assertEquals(
            InputController.DeleteAction.CompatDeleteOnce,
            InputController.resolveDeleteAction(
                isRawKeyInput = false,
                selected = "",
                before = "",
                trackedSelStart = 0,
                trackedSelEnd = 0,
                isRepeat = false,
            ),
        )
        assertEquals(
            InputController.DeleteAction.NoOp,
            InputController.resolveDeleteAction(
                isRawKeyInput = false,
                selected = "",
                before = "",
                trackedSelStart = 0,
                trackedSelEnd = 0,
                isRepeat = true,
            ),
        )

        // Unknown selection (-1, -1) or non-zero selection with empty before-text
        // (custom BaseInputConnection or rich-text block boundary): dispatch KEYCODE_DEL.
        assertEquals(
            InputController.DeleteAction.SendDeleteKey,
            InputController.resolveDeleteAction(
                isRawKeyInput = false,
                selected = null,
                before = "",
                trackedSelStart = -1,
                trackedSelEnd = -1,
                isRepeat = false,
            ),
        )
        assertEquals(
            InputController.DeleteAction.SendDeleteKey,
            InputController.resolveDeleteAction(
                isRawKeyInput = false,
                selected = null,
                before = "",
                trackedSelStart = 12,
                trackedSelEnd = 12,
                isRepeat = true,
            ),
        )
    }
}
