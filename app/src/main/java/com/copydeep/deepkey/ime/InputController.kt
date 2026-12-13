package com.copydeep.deepkey.ime

import android.inputmethodservice.InputMethodService
import android.os.Build
import android.os.SystemClock
import android.text.InputType
import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import com.copydeep.deepkey.ime.prediction.Suggestion
import kotlin.math.max
import kotlin.math.min

class InputController internal constructor(
    private val connectionProvider: () -> InputConnection?,
    private val sendEnterKey: () -> Unit,
) {

    constructor(service: InputMethodService) : this(
        connectionProvider = { service.currentInputConnection },
        sendEnterKey = { service.sendDownUpKeyEvents(KeyEvent.KEYCODE_ENTER) },
    )

    private val ic: InputConnection?
        get() = connectionProvider()

    private var trackedSelectionStart = -1
    private var trackedSelectionEnd = -1

    fun onSelectionChanged(start: Int, end: Int) {
        if (start >= 0 && end >= 0) {
            trackedSelectionStart = start
            trackedSelectionEnd = end
        } else {
            resetSelection()
        }
    }

    fun resetSelection() {
        trackedSelectionStart = -1
        trackedSelectionEnd = -1
    }

    fun commit(text: String) {
        val connection = ic ?: return
        if (text.length <= COMMIT_CHUNK_SIZE) {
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
    fun batchEdit(block: () -> Unit) {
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
    fun setComposingText(text: String) {
        ic?.setComposingText(text, 1)
    }

    /**
     * Re-enters composition for [text] after a configuration change. The text
     * may still be marked as composing, or it may have been committed as
     * literal text by the old input view; remove it first so selecting a
     * candidate replaces it instead of appending.
     */
    fun replaceWithComposing(text: String) {
        if (text.isEmpty()) return
        val connection = ic ?: return
        connection.beginBatchEdit()
        try {
            val before = connection.getTextBeforeCursor(text.length, 0)?.toString()
            if (before == text) {
                if (!connection.deleteSurroundingText(text.length, 0)) {
                    val codePoints = text.codePointCount(0, text.length)
                    connection.deleteSurroundingTextInCodePoints(codePoints, 0)
                }
            }
            connection.setComposingText(text, 1)
        } finally {
            connection.endBatchEdit()
        }
    }

    /** Removes an empty composing span after the buffer has been cleared. */
    fun clearComposing() {
        val connection = ic ?: return
        connection.beginBatchEdit()
        try {
            connection.setComposingText("", 1)
            connection.finishComposingText()
        } finally {
            connection.endBatchEdit()
        }
    }

    fun finishComposing() {
        ic?.finishComposingText()
    }

    /**
     * Applies a QuickType cell. Completions replace the typed prefix; next-word
     * predictions may need a leading space after punctuation.
     */
    fun commitSuggestion(suggestion: Suggestion) {
        val connection = ic ?: return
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
            connection.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DEL))
            connection.sendKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DEL))
        }
    }

    fun delete(): Boolean {
        val connection = ic ?: return false
        // If text is currently selected (including Select All starting at 0),
        // delete the selection instead of trying to delete before it.
        if (!connection.getSelectedText(0).isNullOrEmpty()) {
            connection.commitText("", 1)
            return true
        }
        val before = connection.getTextBeforeCursor(DELETE_CONTEXT, 0)
        if (before == null) {
            // Raw-key / TYPE_NULL editors (terminals, games, custom views)
            // return null from getTextBeforeCursor(); fall back to KEYCODE_DEL.
            connection.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DEL))
            connection.sendKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DEL))
            return true
        }
        if (before.isEmpty()) return false
        // Delete the whole grapheme cluster: skin-tone, ZWJ and flag emoji are
        // made of several code points, and removing one leaves a different
        // emoji behind.
        val clusterLength = GraphemeText.lastClusterLength(before)
        if (clusterLength <= 0) return false
        if (connection.deleteSurroundingText(clusterLength, 0)) return true
        val cluster = before.toString().takeLast(clusterLength)
        val codePoints = cluster.codePointCount(0, cluster.length)
        if (connection.deleteSurroundingTextInCodePoints(codePoints, 0)) return true
        connection.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DEL))
        connection.sendKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DEL))
        return true
    }

    fun space() {
        commit(" ")
    }

    fun performReturn(editorInfo: EditorInfo?) {
        val connection = ic ?: return
        dispatchReturn(
            behavior = ReturnKey.resolve(editorInfo, chinese = false).behavior,
            performAction = { actionId -> connection.performEditorAction(actionId) },
            commitNewline = { connection.commitText("\n", 1) },
            sendEnterKey = sendEnterKey,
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
        val isRawKeyInput = editorInfo?.inputType == InputType.TYPE_NULL
        if (isRawKeyInput) {
            sendDpadKey(connection, direction)
            return true
        }

        val action = resolveCursorMoveForConnection(connection, direction)
        return when (action) {
            CursorMoveAction.ClampAtBoundary -> false
            is CursorMoveAction.SetSelection -> {
                if (connection.setSelection(action.index, action.index)) {
                    trackedSelectionStart = action.index
                    trackedSelectionEnd = action.index
                    true
                } else {
                    // Boundary was already confirmed non-empty; fall back to
                    // touch-mode-safe DPAD for editors that ignore setSelection.
                    sendDpadKey(connection, direction)
                    true
                }
            }
            is CursorMoveAction.SendDpad -> {
                sendDpadKey(connection, action.direction)
                true
            }
        }
    }

    private fun resolveCursorMoveForConnection(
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
        val before = if (direction < 0) connection.getTextBeforeCursor(CURSOR_CONTEXT, 0) else null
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

    internal sealed interface CursorMoveAction {
        data object ClampAtBoundary : CursorMoveAction
        data class SetSelection(val index: Int) : CursorMoveAction
        data class SendDpad(val direction: Int) : CursorMoveAction
    }

    internal companion object {
        /** Enough context for any emoji grapheme cluster. */
        const val DELETE_CONTEXT = 64

        /** Surrounding text window inspected on each cursor trackpad step. */
        const val CURSOR_CONTEXT = 64

        /** Safe per-IPC chunk size for large clipboard pastes (~8 KB UTF-16). */
        const val COMMIT_CHUNK_SIZE = 4096

        /** Local window around each chunk edge for grapheme-safe splitting. */
        private const val CHUNK_CLUSTER_WINDOW = 64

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
                    (selectionTrusted || before == null || minSel >= before.length)
                return if (consistent) {
                    CursorMoveAction.SetSelection(maxSel + step)
                } else {
                    CursorMoveAction.SendDpad(direction)
                }
            }
        }

        /** Dispatches a resolved [ReturnKey.Behavior] to the concrete IME callbacks. */
        internal fun dispatchReturn(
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
            val windowStart = max(start, limit - CHUNK_CLUSTER_WINDOW)
            val windowEnd = min(text.length, limit + CHUNK_CLUSTER_WINDOW)
            val localEnd = GraphemeText.floorClusterBoundary(
                text.substring(windowStart, windowEnd),
                limit - windowStart,
            )
            val candidate = windowStart + localEnd
            if (candidate > start) return candidate
            // Pathological single cluster exceeding the window: avoid splitting a surrogate pair.
            return if (limit - 1 > start && Character.isHighSurrogate(text[limit - 1])) {
                limit - 1
            } else {
                limit
            }
        }
    }
}
