package com.copydeep.deepkey.ime

import com.copydeep.deepkey.core.spi.ComposingCaretVerification
import com.copydeep.deepkey.core.spi.ComposingReplaceResult
import com.copydeep.deepkey.core.spi.EditorGateway
import com.copydeep.deepkey.core.text.GraphemeText

import android.inputmethodservice.InputMethodService
import android.os.Build
import android.os.SystemClock
import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import com.copydeep.deepkey.ime.prediction.Suggestion
import kotlin.math.max
import kotlin.math.min

class InputController(
    private val connectionProvider: () -> InputConnection?,
) : EditorGateway {

    constructor(service: InputMethodService) : this(
        connectionProvider = { service.currentInputConnection },
    )

    private val ic: InputConnection?
        get() = connectionProvider()

    private var trackedSelectionStart = -1
    private var trackedSelectionEnd = -1
    private var trackedCandidatesStart = -1
    private var trackedCandidatesEnd = -1
    private var expectedCommitSel = -1
    private var expectedCommitArmed = false

    fun onSelectionChanged(
        start: Int,
        end: Int,
        candidatesStart: Int = -1,
        candidatesEnd: Int = -1,
    ) {
        if (start >= 0 && end >= 0) {
            trackedSelectionStart = start
            trackedSelectionEnd = end
            if (candidatesStart >= 0 && candidatesEnd >= candidatesStart) {
                trackedCandidatesStart = candidatesStart
                trackedCandidatesEnd = candidatesEnd
            } else {
                trackedCandidatesStart = -1
                trackedCandidatesEnd = -1
            }
        } else {
            resetSelection()
        }
    }

    fun resetSelection() {
        trackedSelectionStart = -1
        trackedSelectionEnd = -1
        trackedCandidatesStart = -1
        trackedCandidatesEnd = -1
        clearExpectedSelectionEcho()
    }

    /** Arms single-use selection-echo suppression once a post-commit refresh has completed. */
    fun armCommitSelectionEcho() {
        if (expectedCommitSel >= 0) {
            expectedCommitArmed = true
        }
    }

    fun clearExpectedSelectionEcho() {
        expectedCommitSel = -1
        expectedCommitArmed = false
    }

    /**
     * Returns `true` when [selStart]/[selEnd] is the exact non-composing echo
     * of our just-refreshed [commit] (always clears the single-use expectation).
     */
    fun consumeExpectedSelectionEcho(
        selStart: Int,
        selEnd: Int,
        candidatesStart: Int,
        candidatesEnd: Int,
    ): Boolean {
        val matched = expectedCommitArmed &&
            expectedCommitSel >= 0 &&
            candidatesStart < 0 &&
            candidatesEnd < 0 &&
            selStart == expectedCommitSel &&
            selEnd == expectedCommitSel
        clearExpectedSelectionEcho()
        return matched
    }

    override fun textBeforeCursor(maxChars: Int): CharSequence? =
        ic?.getTextBeforeCursor(maxChars, 0)

    override fun textAfterCursor(maxChars: Int): CharSequence? =
        ic?.getTextAfterCursor(maxChars, 0)

    override fun commit(text: String) {
        val connection = ic ?: return
        val prevStart = trackedSelectionStart
        val prevEnd = trackedSelectionEnd
        val prevCandStart = trackedCandidatesStart
        val prevCandEnd = trackedCandidatesEnd
        resetSelection()
        if (text.length <= COMMIT_CHUNK_SIZE) {
            if (prevStart >= 0 && prevStart == prevEnd && text.isNotEmpty()) {
                val baseOffset = if (prevCandStart >= 0 && prevCandEnd >= prevCandStart) {
                    prevCandStart
                } else {
                    prevStart
                }
                expectedCommitSel = baseOffset + text.length
            }
            connection.commitText(text, 1)
            return
        }
        // Long pastes (e.g. up to 65K clipboard items) are chunked inside a
        // batch edit on safe grapheme boundaries to stay well under Android's
        // per-transaction Binder IPC limit.
        connection.beginBatchEdit()
        try {
            var start = 0
            while (start < text.length) {
                val end = nextCommitChunkEnd(text, start, COMMIT_CHUNK_SIZE)
                connection.commitText(text.substring(start, end), 1)
                start = end
            }
        } finally {
            connection.endBatchEdit()
        }
    }

    /** Runs [block] inside a single editor batch edit when an input connection is active. */
    override fun batchEdit(block: () -> Unit) {
        val connection = ic
        if (connection == null) {
            block()
            return
        }
        connection.beginBatchEdit()
        try {
            block()
        } finally {
            connection.endBatchEdit()
        }
    }

    /** Shows or replaces the pinyin buffer as marked text in the editor. */
    override fun setComposingText(text: String) {
        val connection = ic ?: return
        val knownStart = knownComposingStartForRewrite()
        clearExpectedSelectionEcho()
        connection.setComposingText(text, 1)
        if (knownStart >= 0) {
            trackedCandidatesStart = knownStart
            trackedCandidatesEnd = knownStart + text.length
            trackedSelectionStart = knownStart + text.length
            trackedSelectionEnd = knownStart + text.length
        } else {
            resetSelection()
        }
    }

    override fun setComposingTextWithCaret(text: String, caretIndex: Int): Boolean {
        val connection = ic ?: return false
        val clampedCaret = caretIndex.coerceIn(0, text.length)
        if (clampedCaret == text.length) {
            setComposingText(text)
            return true
        }
        val spanStart = knownComposingStartForRewrite()
        clearExpectedSelectionEcho()
        if (spanStart < 0) {
            resetSelection()
            connection.setComposingText(text, 1)
            return false
        }
        val targetAbs = spanStart + clampedCaret
        var selOk = false
        connection.beginBatchEdit()
        try {
            connection.setComposingText(text, 1)
            selOk = connection.setSelection(targetAbs, targetAbs)
        } finally {
            connection.endBatchEdit()
        }
        if (selOk) {
            trackedCandidatesStart = spanStart
            trackedCandidatesEnd = spanStart + text.length
            trackedSelectionStart = targetAbs
            trackedSelectionEnd = targetAbs
        } else {
            resetSelection()
        }
        return selOk
    }

    override fun setSelectionInComposing(
        caretIndex: Int,
        expectedText: String,
        previousCaretIndex: Int,
    ): Boolean {
        val connection = ic ?: return false
        val clampedCaret = caretIndex.coerceIn(0, expectedText.length)
        val clampedPrev = previousCaretIndex.coerceIn(0, expectedText.length)
        val spanStart = resolveComposingSpanStart(connection, expectedText, clampedPrev)
        if (spanStart < 0) return false
        val targetAbs = spanStart + clampedCaret
        if (!connection.setSelection(targetAbs, targetAbs)) return false
        clearExpectedSelectionEcho()
        trackedCandidatesStart = spanStart
        trackedCandidatesEnd = spanStart + expectedText.length
        trackedSelectionStart = targetAbs
        trackedSelectionEnd = targetAbs
        return true
    }

    override fun verifyComposingCaret(
        expectedText: String,
        expectedCaret: Int,
        anchorCaret: Int,
    ): ComposingCaretVerification {
        val connection = ic ?: return ComposingCaretVerification.Unverified
        val len = expectedText.length
        val clampedExpected = expectedCaret.coerceIn(0, len)
        val clampedAnchor = anchorCaret.coerceIn(0, len)
        if (len == 0) return ComposingCaretVerification.Verified(0)

        var before: String? = null
        var after: String? = null
        var surroundingAbsCaret = -1
        var usedSurrounding = false

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val surrounding = connection.getSurroundingText(len, len, 0)
            if (surrounding != null) {
                if (surrounding.selectionStart < 0 ||
                    surrounding.selectionStart != surrounding.selectionEnd
                ) {
                    resetSelection()
                    return ComposingCaretVerification.Unverified
                }
                val sel = surrounding.selectionStart.coerceIn(0, surrounding.text.length)
                before = surrounding.text.subSequence(0, sel).toString()
                after = surrounding.text.subSequence(sel, surrounding.text.length).toString()
                if (surrounding.offset >= 0) {
                    surroundingAbsCaret = surrounding.offset + sel
                }
                usedSurrounding = true
            }
        }
        if (!usedSurrounding) {
            val rawBefore = connection.getTextBeforeCursor(len, 0)
            val rawAfter = connection.getTextAfterCursor(len, 0)
            if (rawBefore == null && rawAfter == null) {
                resetSelection()
                return ComposingCaretVerification.Unverified
            }
            before = rawBefore?.toString()
            after = rawAfter?.toString()
        }

        val resolved = matchVerifiedCaret(
            expectedText = expectedText,
            before = before,
            after = after,
            expectedCaret = clampedExpected,
            anchorCaret = clampedAnchor,
        )
        if (resolved == null) {
            resetSelection()
            return ComposingCaretVerification.Unverified
        }

        if (surroundingAbsCaret >= 0) {
            val spanStart = surroundingAbsCaret - resolved
            if (spanStart >= 0) {
                trackedCandidatesStart = spanStart
                trackedCandidatesEnd = spanStart + len
                trackedSelectionStart = surroundingAbsCaret
                trackedSelectionEnd = surroundingAbsCaret
            }
        } else if (trackedCandidatesStart >= 0 &&
            trackedCandidatesEnd - trackedCandidatesStart == len
        ) {
            val absCaret = trackedCandidatesStart + resolved
            trackedSelectionStart = absCaret
            trackedSelectionEnd = absCaret
        } else if (resolved != clampedExpected) {
            resetSelection()
        }

        return if (resolved == clampedExpected) {
            ComposingCaretVerification.Verified(resolved)
        } else {
            ComposingCaretVerification.Corrected(resolved)
        }
    }

    private fun knownComposingStartForRewrite(): Int = when {
        trackedCandidatesStart >= 0 && trackedCandidatesEnd >= trackedCandidatesStart ->
            trackedCandidatesStart
        trackedSelectionStart >= 0 && trackedSelectionEnd >= 0 ->
            min(trackedSelectionStart, trackedSelectionEnd)
        else -> -1
    }

    private fun resolveComposingSpanStart(
        connection: InputConnection,
        expectedText: String,
        previousCaretIndex: Int,
    ): Int {
        if (trackedCandidatesStart >= 0 &&
            trackedCandidatesEnd - trackedCandidatesStart == expectedText.length
        ) {
            return trackedCandidatesStart
        }
        if (expectedText.isEmpty()) return -1
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val surrounding = connection.getSurroundingText(
                expectedText.length,
                expectedText.length,
                0,
            )
            if (surrounding != null &&
                surrounding.offset >= 0 &&
                surrounding.selectionStart >= 0 &&
                surrounding.selectionStart == surrounding.selectionEnd
            ) {
                val startInText = surrounding.selectionStart - previousCaretIndex
                val endInText = startInText + expectedText.length
                if (startInText >= 0 &&
                    endInText <= surrounding.text.length &&
                    surrounding.text.subSequence(startInText, endInText).toString() == expectedText
                ) {
                    return surrounding.offset + startInText
                }
            }
        }
        if (trackedSelectionStart >= 0 &&
            trackedSelectionStart == trackedSelectionEnd &&
            trackedSelectionStart >= previousCaretIndex
        ) {
            val expectedBefore = expectedText.substring(0, previousCaretIndex)
            val expectedAfter = expectedText.substring(previousCaretIndex)
            val before = if (previousCaretIndex > 0) {
                connection.getTextBeforeCursor(previousCaretIndex, 0)?.toString()
            } else {
                ""
            }
            val after = if (expectedAfter.isNotEmpty()) {
                connection.getTextAfterCursor(expectedAfter.length, 0)?.toString()
            } else {
                ""
            }
            if (before == expectedBefore && after == expectedAfter) {
                return trackedSelectionStart - previousCaretIndex
            }
        }
        return -1
    }

    /**
     * Re-enters composition for [text] after a configuration change. The
     * [existingText] may still be marked as composing, or it may have been
     * committed as literal text by the old input view (including provisional
     * T9 echo text that differs from rebuilt [text]); remove it first so
     * selecting a candidate replaces it instead of appending.
     */
    override fun replaceWithComposing(text: String, existingText: String) {
        tryReplaceWithComposing(text, existingText)
    }

    override fun tryReplaceWithComposing(text: String, existingText: String): Boolean =
        tryReplaceWithComposingWithCaret(
            text = text,
            existingText = existingText,
            caretIndex = text.length,
            existingCaretIndex = existingText.length,
        )

    override fun tryReplaceWithComposingWithCaret(
        text: String,
        existingText: String,
        caretIndex: Int,
        existingCaretIndex: Int,
    ): Boolean = when (
        tryReplaceWithComposingWithCaretResult(
            text = text,
            existingText = existingText,
            caretIndex = caretIndex,
            existingCaretIndex = existingCaretIndex,
        )
    ) {
        ComposingReplaceResult.REPLACED_AT_END,
        ComposingReplaceResult.REPLACED_AT_CARET,
        -> true
        ComposingReplaceResult.FAILED,
        ComposingReplaceResult.CONNECTION_UNAVAILABLE,
        -> false
    }

    override fun tryReplaceWithComposingWithCaretResult(
        text: String,
        existingText: String,
        caretIndex: Int,
        existingCaretIndex: Int,
    ): ComposingReplaceResult {
        if (text.isEmpty()) return ComposingReplaceResult.FAILED
        val connection = ic ?: return ComposingReplaceResult.CONNECTION_UNAVAILABLE
        val clampedExistingCaret = existingCaretIndex.coerceIn(0, existingText.length)
        val clampedNewCaret = caretIndex.coerceIn(0, text.length)
        val prevSelStart = trackedSelectionStart
        val prevSelEnd = trackedSelectionEnd
        resetSelection()
        connection.beginBatchEdit()
        try {
            // End any still-active composing span before deleting: AOSP
            // BaseInputConnection.deleteSurroundingText() skips the composing
            // span and would otherwise delete committed text preceding it.
            connection.finishComposingText()
            val beforeLen = clampedExistingCaret
            val afterLen = existingText.length - clampedExistingCaret
            if (existingText.isNotEmpty()) {
                val expectedBefore = existingText.substring(0, beforeLen)
                val expectedAfter = existingText.substring(beforeLen)
                if (beforeLen > 0) {
                    val before = connection.getTextBeforeCursor(beforeLen, 0)?.toString()
                        ?: return ComposingReplaceResult.CONNECTION_UNAVAILABLE
                    if (before != expectedBefore) return ComposingReplaceResult.FAILED
                }
                if (afterLen > 0) {
                    val after = connection.getTextAfterCursor(afterLen, 0)?.toString()
                        ?: return ComposingReplaceResult.CONNECTION_UNAVAILABLE
                    if (after != expectedAfter) return ComposingReplaceResult.FAILED
                }
                val deleted = connection.deleteSurroundingText(beforeLen, afterLen) ||
                    connection.deleteSurroundingTextInCodePoints(
                        expectedBefore.codePointCount(0, expectedBefore.length),
                        expectedAfter.codePointCount(0, expectedAfter.length),
                    )
                if (!deleted) return ComposingReplaceResult.CONNECTION_UNAVAILABLE
            }
            if (!connection.setComposingText(text, 1)) return ComposingReplaceResult.CONNECTION_UNAVAILABLE
            if (clampedNewCaret < text.length) {
                var spanStart = if (prevSelStart >= 0 && prevSelStart == prevSelEnd && prevSelStart >= beforeLen) {
                    prevSelStart - beforeLen
                } else {
                    -1
                }
                if (spanStart < 0 && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    val surrounding = connection.getSurroundingText(text.length, 0, 0)
                    if (surrounding != null &&
                        surrounding.offset >= 0 &&
                        surrounding.selectionStart >= text.length
                    ) {
                        spanStart = surrounding.offset + surrounding.selectionStart - text.length
                    }
                }
                if (spanStart >= 0) {
                    val targetAbs = spanStart + clampedNewCaret
                    if (connection.setSelection(targetAbs, targetAbs)) {
                        trackedCandidatesStart = spanStart
                        trackedCandidatesEnd = spanStart + text.length
                        trackedSelectionStart = targetAbs
                        trackedSelectionEnd = targetAbs
                        return ComposingReplaceResult.REPLACED_AT_CARET
                    }
                }
            }
            return ComposingReplaceResult.REPLACED_AT_END
        } finally {
            connection.endBatchEdit()
        }
    }

    /** Removes an empty composing span after the buffer has been cleared. */
    override fun clearComposing() {
        val connection = ic ?: return
        resetSelection()
        connection.beginBatchEdit()
        try {
            connection.setComposingText("", 1)
            connection.finishComposingText()
        } finally {
            connection.endBatchEdit()
        }
    }

    override fun finishComposing() {
        trackedCandidatesStart = -1
        trackedCandidatesEnd = -1
        clearExpectedSelectionEcho()
        ic?.finishComposingText()
    }

    /**
     * Applies a QuickType cell. Completions replace the typed prefix; next-word
     * predictions may need a leading space after punctuation.
     */
    fun commitSuggestion(suggestion: Suggestion) {
        val connection = ic ?: return
        resetSelection()
        val text = buildString {
            if (suggestion.leadingSpace) append(' ')
            append(suggestion.commitText)
            if (suggestion.appendSpace) append(' ')
        }
        connection.beginBatchEdit()
        try {
            deleteBeforeCursor(connection, suggestion.replacePrefix)
            connection.commitText(text, 1)
        } finally {
            connection.endBatchEdit()
        }
    }

    private fun deleteBeforeCursor(connection: InputConnection, count: Int) {
        if (count <= 0) return
        if (connection.deleteSurroundingTextInCodePoints(count, 0)) return
        if (connection.deleteSurroundingText(count, 0)) return
        // Last resort for editors that only honour key events.
        repeat(count) {
            sendVirtualKey(connection, KeyEvent.KEYCODE_DEL)
        }
    }

    /**
     * Deletes one grapheme cluster, active selection, or virtual backspace key
     * depending on [editorInfo] and connection state.
     *
     * Returns `true` when key repeat should continue while the Delete key is
     * held, and `false` once the cursor is confirmed at the start of a normal
     * text field.
     */
    fun delete(editorInfo: EditorInfo? = null, isRepeat: Boolean = false): Boolean {
        val connection = ic ?: return false
        val rawKeyInput = isRawKeyInput(editorInfo)
        val selected: CharSequence?
        val before: CharSequence?
        var effectiveSelStart = trackedSelectionStart
        var effectiveSelEnd = trackedSelectionEnd
        if (rawKeyInput) {
            selected = null
            before = null
        } else {
            val extracted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                connection.getSurroundingText(DELETE_CONTEXT, 0, 0)?.let {
                    extractSurroundingForDelete(it.text, it.selectionStart, it.selectionEnd, it.offset)
                }
            } else {
                null
            }
            if (extracted != null) {
                selected = extracted.selected
                before = extracted.before
                if (extracted.absStart >= 0 && extracted.absEnd >= 0) {
                    effectiveSelStart = extracted.absStart
                    effectiveSelEnd = extracted.absEnd
                }
            } else {
                selected = connection.getSelectedText(0)
                before = if (!selected.isNullOrEmpty()) {
                    null
                } else {
                    connection.getTextBeforeCursor(DELETE_CONTEXT, 0)
                }
            }
        }
        val action = resolveDeleteAction(
            isRawKeyInput = rawKeyInput,
            selected = selected,
            before = before,
            trackedSelStart = effectiveSelStart,
            trackedSelEnd = effectiveSelEnd,
            isRepeat = isRepeat,
        )
        return when (action) {
            DeleteAction.SendDeleteKey -> {
                resetSelection()
                sendVirtualKey(connection, KeyEvent.KEYCODE_DEL)
                true
            }
            DeleteAction.ClearSelection -> {
                clearExpectedSelectionEcho()
                trackedCandidatesStart = -1
                trackedCandidatesEnd = -1
                connection.commitText("", 1)
                if (effectiveSelStart >= 0 && effectiveSelEnd >= 0 && effectiveSelStart != effectiveSelEnd) {
                    val collapsed = min(effectiveSelStart, effectiveSelEnd)
                    trackedSelectionStart = collapsed
                    trackedSelectionEnd = collapsed
                } else {
                    resetSelection()
                }
                true
            }
            is DeleteAction.DeleteCluster -> {
                clearExpectedSelectionEcho()
                trackedCandidatesStart = -1
                trackedCandidatesEnd = -1
                val deleted = connection.deleteSurroundingText(action.utf16Length, 0) ||
                    connection.deleteSurroundingTextInCodePoints(action.codePoints, 0)
                if (deleted) {
                    if (effectiveSelStart >= 0 && effectiveSelStart == effectiveSelEnd) {
                        trackedSelectionStart = (effectiveSelStart - action.utf16Length).coerceAtLeast(0)
                        trackedSelectionEnd = trackedSelectionStart
                    }
                } else {
                    resetSelection()
                    sendVirtualKey(connection, KeyEvent.KEYCODE_DEL)
                }
                true
            }
            DeleteAction.CompatDeleteOnce -> {
                clearExpectedSelectionEcho()
                // Safe AOSP LatinIME compatibility ping for custom editors/wrappers
                // that observe deleteSurroundingText(1, 0) at index 0, without
                // leaking a raw KEYCODE_DEL event or starting key repeat.
                connection.deleteSurroundingText(1, 0)
                false
            }
            DeleteAction.NoOp -> false
        }
    }

    override fun space() {
        commit(" ")
    }

    fun performReturn(editorInfo: EditorInfo?) {
        val connection = ic ?: return
        dispatchReturn(
            behavior = ReturnKey.resolve(editorInfo).behavior,
            performAction = { actionId -> connection.performEditorAction(actionId) },
            commitNewline = {
                resetSelection()
                connection.commitText("\n", 1)
            },
            sendEnterKey = {
                resetSelection()
                sendVirtualKey(connection, KeyEvent.KEYCODE_ENTER)
            },
        )
    }

    /**
     * Moves the editor cursor by one grapheme cluster in [direction] (`< 0`
     * left, `> 0` right).
     *
     * Prefers [InputConnection.setSelection] and clamps at text boundaries so
     * synthetic `KEYCODE_DPAD_LEFT/RIGHT` events cannot escape the editor and
     * shift Android view focus onto neighboring controls when the field is
     * empty or the cursor is already at the start/end. Falls back to
     * touch-mode-preserving DPAD key events only for raw-key editors
     * (`TYPE_NULL`) or connections that reject `setSelection`.
     */
    fun moveCursor(direction: Int, editorInfo: EditorInfo? = null): Boolean {
        if (direction == 0) return false
        val connection = ic ?: return false
        if (isRawKeyInput(editorInfo)) {
            resetSelection()
            sendDpadKey(connection, direction)
            return true
        }

        val action = resolveCursorMoveForConnection(connection, direction)
        return when (action) {
            CursorMoveAction.ClampAtBoundary -> false
            is CursorMoveAction.SetSelection -> {
                if (connection.setSelection(action.index, action.index)) {
                    clearExpectedSelectionEcho()
                    trackedCandidatesStart = -1
                    trackedCandidatesEnd = -1
                    trackedSelectionStart = action.index
                    trackedSelectionEnd = action.index
                    true
                } else {
                    // Boundary was already confirmed non-empty; fall back to
                    // touch-mode-safe DPAD for editors that ignore setSelection.
                    resetSelection()
                    sendDpadKey(connection, direction)
                    true
                }
            }
            is CursorMoveAction.SendDpad -> {
                resetSelection()
                sendDpadKey(connection, action.direction)
                true
            }
        }
    }

    internal fun resolveCursorMoveForConnection(
        connection: InputConnection,
        direction: Int,
    ): CursorMoveAction {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val surrounding = connection.getSurroundingText(CURSOR_CONTEXT, CURSOR_CONTEXT, 0)
            if (surrounding != null &&
                surrounding.selectionStart >= 0 &&
                surrounding.selectionEnd >= 0
            ) {
                val text = surrounding.text
                val relStart = min(surrounding.selectionStart, surrounding.selectionEnd)
                    .coerceIn(0, text.length)
                val relEnd = max(surrounding.selectionStart, surrounding.selectionEnd)
                    .coerceIn(0, text.length)
                val before = text.subSequence(0, relStart)
                val selected = text.subSequence(relStart, relEnd)
                val after = text.subSequence(relEnd, text.length)
                val hasOffset = surrounding.offset >= 0
                val absStart = if (hasOffset) surrounding.offset + relStart else trackedSelectionStart
                val absEnd = if (hasOffset) surrounding.offset + relEnd else trackedSelectionEnd
                return resolveCursorMove(
                    direction = direction,
                    isRawKeyInput = false,
                    before = before,
                    selected = selected,
                    after = after,
                    absStart = absStart,
                    absEnd = absEnd,
                    selectionTrusted = hasOffset,
                )
            }
        }

        val selected = connection.getSelectedText(0)
        val before = if (direction < 0 || trackedSelectionStart >= 0) {
            connection.getTextBeforeCursor(CURSOR_CONTEXT, 0)
        } else {
            null
        }
        val after = if (direction > 0) connection.getTextAfterCursor(CURSOR_CONTEXT, 0) else null
        return resolveCursorMove(
            direction = direction,
            isRawKeyInput = false,
            before = before,
            selected = selected,
            after = after,
            absStart = trackedSelectionStart,
            absEnd = trackedSelectionEnd,
            selectionTrusted = false,
        )
    }

    private fun sendDpadKey(connection: InputConnection, direction: Int) {
        val keyCode = if (direction > 0) KeyEvent.KEYCODE_DPAD_RIGHT else KeyEvent.KEYCODE_DPAD_LEFT
        sendVirtualKey(connection, keyCode)
    }

    /**
     * Dispatches a standard soft-keyboard down/up key pair matching
     * [InputMethodService.sendDownUpKeyEvents]: valid uptime timestamps,
     * [KeyCharacterMap.VIRTUAL_KEYBOARD], and
     * `FLAG_SOFT_KEYBOARD | FLAG_KEEP_TOUCH_MODE`.
     */
    private fun sendVirtualKey(connection: InputConnection, keyCode: Int) {
        val now = SystemClock.uptimeMillis()
        val flags = KeyEvent.FLAG_SOFT_KEYBOARD or KeyEvent.FLAG_KEEP_TOUCH_MODE
        connection.sendKeyEvent(
            KeyEvent(
                now,
                now,
                KeyEvent.ACTION_DOWN,
                keyCode,
                0,
                0,
                KeyCharacterMap.VIRTUAL_KEYBOARD,
                0,
                flags,
            ),
        )
        connection.sendKeyEvent(
            KeyEvent(
                now,
                now,
                KeyEvent.ACTION_UP,
                keyCode,
                0,
                0,
                KeyCharacterMap.VIRTUAL_KEYBOARD,
                0,
                flags,
            ),
        )
    }

    internal sealed interface DeleteAction {
        /** Dispatch a virtual `KEYCODE_DEL` down/up event pair and allow repeat. */
        data object SendDeleteKey : DeleteAction

        /** Replace the active selection via `commitText("", 1)` and allow repeat. */
        data object ClearSelection : DeleteAction

        /** Delete one grapheme cluster before the cursor and allow repeat. */
        data class DeleteCluster(val utf16Length: Int, val codePoints: Int) : DeleteAction

        /**
         * One-shot `deleteSurroundingText(1, 0)` compatibility ping at confirmed
         * `[0, 0]` on initial tap, matching AOSP LatinIME without leaking a raw
         * key event or starting key repeat.
         */
        data object CompatDeleteOnce : DeleteAction

        /** Confirmed start of document during repeat: stop immediately. */
        data object NoOp : DeleteAction
    }

    internal sealed interface CursorMoveAction {
        data object ClampAtBoundary : CursorMoveAction
        data class SetSelection(val index: Int) : CursorMoveAction
        data class SendDpad(val direction: Int) : CursorMoveAction
    }

    internal data class DeleteContext(
        val selected: CharSequence?,
        val before: CharSequence?,
        val absStart: Int = -1,
        val absEnd: Int = -1,
    )

    companion object {
        /** Enough context for any emoji grapheme cluster. */
        const val DELETE_CONTEXT = 64

        /** Surrounding text window inspected on each cursor trackpad step. */
        const val CURSOR_CONTEXT = 64

        /** Safe per-IPC chunk size for large clipboard pastes (~8 KB UTF-16). */
        const val COMMIT_CHUNK_SIZE = 4096

        /** Local window around each chunk edge for grapheme-safe splitting. */
        private const val CHUNK_CLUSTER_WINDOW = 64

        /**
         * True when [editorInfo] represents a raw-key / non-rich input field
         * (bare `TYPE_NULL` terminals/games or classless password compat hacks
         * such as Termux `0x00080090`), excluding malformed classless text
         * fields carrying text-exclusive flags (e.g. `0x20000`).
         */
        internal fun isRawKeyInput(editorInfo: EditorInfo?): Boolean =
            editorInfo != null && isRawKeyInputType(editorInfo.inputType)

        internal fun isRawKeyInputType(inputType: Int): Boolean =
            EditorFieldProfile.from(inputType).isRawKeyInput

        /**
         * Resolves how to execute one backspace press/repeat following Android's
         * `InputConnection` contract and AOSP LatinIME's `InputLogic`:
         * - Raw-key (`TYPE_NULL` class) connections always dispatch `KEYCODE_DEL`
         *   directly without probing `getTextBeforeCursor()`, because terminals
         *   such as Termux use `BaseInputConnection(view, true)` whose cleared
         *   `Editable` returns `""` instead of `null`.
         * - Standard text connections delete active selections or full grapheme
         *   clusters; when `before` is unavailable or cursor position is not
         *   confirmed at `(0, 0)`, they fall back to `KEYCODE_DEL`.
         * - At confirmed `(0, 0)` in a standard text field, an initial tap issues
         *   a safe, non-failing `deleteSurroundingText(1, 0)` compatibility ping
         *   (without starting repeat), and repeat ticks stop immediately.
         */
        internal fun resolveDeleteAction(
            isRawKeyInput: Boolean,
            selected: CharSequence?,
            before: CharSequence?,
            trackedSelStart: Int,
            trackedSelEnd: Int,
            isRepeat: Boolean,
        ): DeleteAction {
            if (isRawKeyInput) return DeleteAction.SendDeleteKey
            if (!selected.isNullOrEmpty()) return DeleteAction.ClearSelection
            if (before == null) return DeleteAction.SendDeleteKey
            if (before.isNotEmpty()) {
                // Delete the whole grapheme cluster: skin-tone, ZWJ and flag
                // emoji span several code points and splitting one corrupts it.
                val clusterLength = GraphemeText.lastClusterLength(before)
                if (clusterLength > 0) {
                    val start = (before.length - clusterLength).coerceAtLeast(0)
                    val codePoints = Character.codePointCount(before, start, before.length)
                    return DeleteAction.DeleteCluster(
                        utf16Length = clusterLength,
                        codePoints = codePoints,
                    )
                }
            }
            val confirmedAtStart = trackedSelStart == 0 && trackedSelEnd == 0
            if (!confirmedAtStart) return DeleteAction.SendDeleteKey
            return if (isRepeat) DeleteAction.NoOp else DeleteAction.CompatDeleteOnce
        }

        /**
         * Resolves how to execute one cursor trackpad step without letting
         * unhandled DPAD key events escape the editor and steal view focus.
         */
        internal fun resolveCursorMove(
            direction: Int,
            isRawKeyInput: Boolean,
            before: CharSequence?,
            selected: CharSequence?,
            after: CharSequence?,
            absStart: Int,
            absEnd: Int,
            selectionTrusted: Boolean,
        ): CursorMoveAction {
            if (direction == 0) return CursorMoveAction.ClampAtBoundary
            if (isRawKeyInput) return CursorMoveAction.SendDpad(direction)

            val hasAbs = absStart >= 0 && absEnd >= 0
            val minSel = if (hasAbs) min(absStart, absEnd) else -1
            val maxSel = if (hasAbs) max(absStart, absEnd) else -1
            val hasSelectedText = !selected.isNullOrEmpty()
            val hasTrustedSelectionSpan = selectionTrusted && hasAbs && minSel != maxSel

            if (hasSelectedText || hasTrustedSelectionSpan) {
                return if (hasAbs && minSel != maxSel) {
                    CursorMoveAction.SetSelection(if (direction < 0) minSel else maxSel)
                } else {
                    CursorMoveAction.SendDpad(direction)
                }
            }

            if (direction < 0) {
                if (before != null && before.isEmpty()) return CursorMoveAction.ClampAtBoundary
                if (before == null) {
                    return if (selectionTrusted && hasAbs && minSel == 0) {
                        CursorMoveAction.ClampAtBoundary
                    } else {
                        CursorMoveAction.SendDpad(direction)
                    }
                }
                val step = GraphemeText.lastClusterLength(before)
                val consistent = hasAbs && minSel == maxSel &&
                    (selectionTrusted || minSel >= before.length)
                return if (consistent) {
                    CursorMoveAction.SetSelection((minSel - step).coerceAtLeast(0))
                } else {
                    CursorMoveAction.SendDpad(direction)
                }
            } else {
                if (after != null && after.isEmpty()) return CursorMoveAction.ClampAtBoundary
                if (after == null) return CursorMoveAction.SendDpad(direction)
                val step = GraphemeText.firstClusterLength(after)
                val consistent = hasAbs && minSel == maxSel &&
                    (selectionTrusted || (before != null && minSel >= before.length))
                return if (consistent) {
                    CursorMoveAction.SetSelection(maxSel + step)
                } else {
                    CursorMoveAction.SendDpad(direction)
                }
            }
        }

        /** Dispatches a resolved [ReturnKey.Behavior] to the concrete IME callbacks. */
        fun dispatchReturn(
            behavior: ReturnKey.Behavior,
            performAction: (Int) -> Unit,
            commitNewline: () -> Unit,
            sendEnterKey: () -> Unit,
        ) {
            when (behavior) {
                is ReturnKey.Behavior.PerformAction -> performAction(behavior.actionId)
                ReturnKey.Behavior.CommitNewline -> commitNewline()
                ReturnKey.Behavior.SendEnterKey -> sendEnterKey()
            }
        }

        /**
         * Returns the exclusive end offset for the next commit chunk starting
         * at [start], aligned to a grapheme cluster boundary so surrogate pairs
         * and multi-codepoint emoji are never split across `commitText` calls.
         */
        fun nextCommitChunkEnd(
            text: String,
            start: Int,
            maxChunkSize: Int = COMMIT_CHUNK_SIZE,
        ): Int {
            val safeChunk = max(1, maxChunkSize)
            if (text.length - start <= safeChunk) return text.length
            val limit = start + safeChunk
            var windowStart = max(start, limit - CHUNK_CLUSTER_WINDOW)
            // Back up to a safe cluster start so surrogate pairs, Regional Indicator
            // runs, ZWJ chains, and combining marks spanning the 64-char window edge
            // are never sliced mid-cluster.
            while (windowStart > start) {
                if (Character.isLowSurrogate(text[windowStart])) {
                    windowStart--
                    continue
                }
                val cpAt = Character.codePointAt(text, windowStart)
                val cpBefore = Character.codePointBefore(text, windowStart)
                val joinedAcrossEdge = isClusterExtendOrJoiner(cpAt) ||
                    cpBefore == ZWJ_CODE_POINT ||
                    (isRegionalIndicator(cpAt) && isRegionalIndicator(cpBefore))
                if (!joinedAcrossEdge) break
                windowStart -= Character.charCount(cpBefore)
            }
            val windowEnd = min(text.length, limit + CHUNK_CLUSTER_WINDOW)
            val localEnd = GraphemeText.floorClusterBoundary(
                text.substring(windowStart, windowEnd),
                limit - windowStart,
            )
            val candidate = windowStart + localEnd
            if (candidate > start) return candidate
            // Pathological single cluster exceeding maxChunkSize (or maxChunkSize == 1
            // on a supplementary code point): never split a UTF-16 surrogate pair.
            if (Character.isHighSurrogate(text[limit - 1]) &&
                limit < text.length &&
                Character.isLowSurrogate(text[limit])
            ) {
                return if (limit - 1 > start) limit - 1 else min(text.length, limit + 1)
            }
            return limit
        }

        /** Extracts (selected, before, absStart, absEnd) from a single API 31+ SurroundingText payload, or null if bounds are unknown. */
        internal fun extractSurroundingForDelete(
            text: CharSequence,
            selectionStart: Int,
            selectionEnd: Int,
            offset: Int = -1,
        ): DeleteContext? {
            if (selectionStart < 0 || selectionEnd < 0) return null
            val length = text.length
            val start = min(selectionStart, selectionEnd).coerceIn(0, length)
            val end = max(selectionStart, selectionEnd).coerceIn(0, length)
            val absStart = if (offset >= 0) offset + start else -1
            val absEnd = if (offset >= 0) offset + end else -1
            return if (end > start) {
                DeleteContext(
                    selected = text.subSequence(start, end),
                    before = null,
                    absStart = absStart,
                    absEnd = absEnd,
                )
            } else {
                DeleteContext(
                    selected = null,
                    before = text.subSequence(0, start),
                    absStart = absStart,
                    absEnd = absEnd,
                )
            }
        }

        private const val ZWJ_CODE_POINT = 0x200D

        private fun isClusterExtendOrJoiner(codePoint: Int): Boolean {
            if (codePoint == ZWJ_CODE_POINT ||
                codePoint == 0xFE0E ||
                codePoint == 0xFE0F ||
                codePoint in 0x1F3FB..0x1F3FF ||
                codePoint in 0xE0020..0xE007F
            ) {
                return true
            }
            val type = Character.getType(codePoint)
            return type == Character.NON_SPACING_MARK.toInt() ||
                type == Character.COMBINING_SPACING_MARK.toInt() ||
                type == Character.ENCLOSING_MARK.toInt()
        }

        private fun isRegionalIndicator(codePoint: Int): Boolean =
            codePoint in 0x1F1E6..0x1F1FF

        /**
         * Matches the editor's surrounding `(before, after)` text against
         * [expectedText] to recover the true composing caret offset.
         *
         * Priority order resolves ambiguous repeated strings safely:
         * 1. [expectedCaret] (host moved as requested; echo was merely in flight),
         * 2. [anchorCaret] (host rejected `setSelection`; caret never moved),
         * 3. `expectedText.length` (host rejected mid-span `setSelection` after `setComposingText`),
         * 4. nearest matching offset to [expectedCaret] (host clamped `setSelection`).
         */
        internal fun matchVerifiedCaret(
            expectedText: String,
            before: String?,
            after: String?,
            expectedCaret: Int,
            anchorCaret: Int,
        ): Int? {
            val len = expectedText.length
            if (len == 0) return 0

            fun matchesAt(k: Int): Boolean {
                val beforePart = expectedText.substring(0, k)
                val afterPart = expectedText.substring(k)
                if (beforePart.isNotEmpty() && (before == null || !before.endsWith(beforePart))) {
                    return false
                }
                if (afterPart.isNotEmpty() && (after == null || !after.startsWith(afterPart))) {
                    return false
                }
                return true
            }

            val clampedExpected = expectedCaret.coerceIn(0, len)
            val clampedAnchor = anchorCaret.coerceIn(0, len)
            if (matchesAt(clampedExpected)) return clampedExpected
            if (clampedAnchor != clampedExpected && matchesAt(clampedAnchor)) return clampedAnchor
            if (len != clampedExpected && len != clampedAnchor && matchesAt(len)) return len

            var best: Int? = null
            var bestDist = Int.MAX_VALUE
            for (k in 0..len) {
                if (k == clampedExpected || k == clampedAnchor || k == len) continue
                if (matchesAt(k)) {
                    val dist = kotlin.math.abs(k - clampedExpected)
                    if (dist < bestDist) {
                        bestDist = dist
                        best = k
                    }
                }
            }
            return best
        }
    }
}
