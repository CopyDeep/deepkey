package com.copydeep.deepkey.ime

import com.copydeep.deepkey.core.model.ComposingDeleteResult
import com.copydeep.deepkey.core.model.ComposingState
import com.copydeep.deepkey.core.model.PinyinTapHint
import com.copydeep.deepkey.core.spi.ComposingCaretVerification
import com.copydeep.deepkey.core.spi.ComposingReplaceResult
import com.copydeep.deepkey.core.spi.EditorGateway
import com.copydeep.deepkey.core.spi.MainScheduler
import java.util.ArrayDeque

/**
 * Owns Chinese composing: input, candidate selection, commit rules, and the
 * snapshot used to survive an input-view recreation during rotation.
 *
 * Pure Kotlin over [EditorGateway] + [MainScheduler] so the full state machine
 * is unit-testable on the JVM with zero Android View or Handler dependencies.
 */
class ChineseInputController(
    private val editor: EditorGateway,
    private val onClearCandidates: () -> Unit,
    private val sessionProvider: () -> InputSession?,
    private val scheduler: MainScheduler,
    private val settleMs: Long,
    private val isChineseMode: () -> Boolean,
    private val canCompose: () -> Boolean,
    private val textBeforeCursor: (Int) -> CharSequence? = editor::textBeforeCursor,
    private val onComposingSpanEnded: () -> Unit = {},
    private val clockMs: () -> Long = { System.nanoTime() / 1_000_000L },
) {

    enum class DeleteResult {
        NOT_COMPOSING,
        BLOCKED_AT_START,
        CONSUMED,
    }

    enum class MoveInComposingResult {
        NOT_HANDLED,
        MOVED,
        CLAMPED,
        FALLBACK_COMMIT_AND_MOVE,
    }

    private data class ExpectedComposingSelection(
        val spanLen: Int,
        val caret: Int,
        val issuedAtMs: Long,
        var allowIntermediateEnd: Boolean = false,
    )

    private var currentFieldKey: EditorFieldKey? = null
    private var pendingComposition: ComposingState? = null
    private var pendingFieldKey: EditorFieldKey? = null
    private var externalCancelBackup: ComposingState? = null
    private var externalCancelFieldKey: EditorFieldKey? = null
    private var externalCancelAtMs: Long = 0L
    private var lastComposingText: String? = null
    private var lastComposingCaret: Int = 0
    private var trackpadActiveInComposing: Boolean = false
    private var trackpadAnchorCaret: Int = -1
    private var trackpadTargetAcked: Boolean = false
    private var midSpanCaretUnacked: Boolean = false
    private val pendingOwnSelections = ArrayDeque<ExpectedComposingSelection>()
    private var configurationChangeInProgress = false

    private val clearConfigurationChange = Runnable {
        configurationChangeInProgress = false
    }

    private val clearPendingComposition = Runnable {
        clearPending()
    }

    val isComposing: Boolean
        get() = sessionProvider()?.chineseComposing != null

    /**
     * True while an orientation/configuration change is actively preserving a
     * Chinese composition so [InputMethodService] skips calling
     * `super.onFinishInputView()` / `super.onFinishInput()`, avoiding a
     * redundant `ic.finishComposingText()` on a live connection that would
     * queue a stale `(-1, -1)` selection update behind the next restore.
     */
    val isPreservingAcrossRotation: Boolean
        get() = configurationChangeInProgress && (isComposing || pendingComposition != null)

    /**
     * Handles a lowercase letter while composing; returns false for uppercase
     * letters, punctuation, and numbers.
     */
    fun inputChar(text: String, tapHint: PinyinTapHint? = null): Boolean {
        if (!isChineseMode() || !canCompose()) return false
        clearExternalCancelBackup()
        val session = sessionProvider() ?: return false
        return when (classifyInput(text)) {
            InputAction.PINYIN_LETTER -> {
                reconcilePendingMidSpanCaret(session)
                clearTrackpadSyncState()
                updateComposing(session.inputChinese(text[0], tapHint))
                true
            }
            InputAction.UPPERCASE_LITERAL -> {
                // Uppercase letters commit directly as literal Latin characters;
                // keep any pending pinyin letters intact (e.g. "iOS", "macOS")
                // rather than replacing them with a Chinese candidate.
                commitTypedLetters()
                false
            }
            InputAction.NON_LETTER -> {
                // Punctuation and numbers commit the pending candidate first.
                commitPending()
                false
            }
        }
    }

    /**
     * Handles a T9 composing token (`2`–`9` key tap, exact `a`–`z` flick/long-press,
     * or `'` syllable delimiter). Kept separate from [inputChar] so literal digits
     * and apostrophes on numbers/symbols pages never enter T9 composing.
     */
    fun inputT9Token(token: Char): Boolean {
        if (!isChineseMode() || !canCompose()) return false
        clearExternalCancelBackup()
        val session = sessionProvider() ?: return false
        reconcilePendingMidSpanCaret(session)
        clearTrackpadSyncState()
        updateComposing(session.inputChinese(token))
        return true
    }

    /** Toggles locking the T9 first-syllable pinyin option at [index]. */
    fun selectPinyin(index: Int): Boolean {
        if (!isChineseMode() || !canCompose()) return false
        val session = sessionProvider() ?: return false
        if (session.chineseComposing == null) return false
        reconcilePendingMidSpanCaret(session)
        clearTrackpadSyncState()
        updateComposing(session.selectChinesePinyin(index))
        return true
    }

    /** Cycles T9 first-syllable pinyin options via「选拼音」. */
    fun cyclePinyin(): Boolean {
        if (!isChineseMode() || !canCompose()) return false
        val session = sessionProvider() ?: return false
        if (session.chineseComposing == null) return false
        reconcilePendingMidSpanCaret(session)
        clearTrackpadSyncState()
        updateComposing(session.cycleChinesePinyin())
        return true
    }

    /**
     * Requests full candidate expansion when the engine initially served a
     * compact first page. Returns true only if candidates expanded synchronously.
     */
    fun expandCandidates(): Boolean {
        if (!isChineseMode() || !canCompose()) return false
        val session = sessionProvider() ?: return false
        val before = session.chineseComposing ?: return false
        val after = session.expandChineseCandidates() ?: return false
        if (after !== before && after.candidates.size > before.candidates.size) {
            onAsyncComposingUpdated(after)
            return true
        }
        return false
    }

    /** Returns true when the backspace was consumed by the pinyin buffer. */
    fun delete(isRepeat: Boolean = false): Boolean =
        deleteWithResult(isRepeat) == DeleteResult.CONSUMED

    /**
     * Structured delete distinguishing non-composing passthrough, start-of-span
     * boundary clamp (no-op that never touches the editor or starts repeat),
     * auto-commit when the last pinyin character is removed, and normal edits.
     */
    fun deleteWithResult(isRepeat: Boolean = false): DeleteResult {
        if (!isChineseMode()) return DeleteResult.NOT_COMPOSING
        clearExternalCancelBackup()
        val session = sessionProvider() ?: return DeleteResult.NOT_COMPOSING
        if (session.chineseComposing == null) {
            if (!configurationChangeInProgress) clearPending()
            return DeleteResult.NOT_COMPOSING
        }
        reconcilePendingMidSpanCaret(session)
        clearTrackpadSyncState()
        return when (val result = session.deleteChineseWithResult(deferQuery = isRepeat)) {
            ComposingDeleteResult.NotComposing -> DeleteResult.NOT_COMPOSING
            ComposingDeleteResult.BlockedAtStart -> DeleteResult.BLOCKED_AT_START
            ComposingDeleteResult.Cleared -> {
                onComposingSpanEnded()
                lastComposingText = null
                lastComposingCaret = 0
                clearSelectionSyncState()
                editor.clearComposing()
                clearPending()
                DeleteResult.CONSUMED
            }
            is ComposingDeleteResult.AutoCommitted -> {
                onComposingSpanEnded()
                lastComposingText = null
                lastComposingCaret = 0
                clearSelectionSyncState()
                editor.commit(result.text)
                clearPending()
                DeleteResult.CONSUMED
            }
            is ComposingDeleteResult.Updated -> {
                updateComposing(result.state)
                DeleteResult.CONSUMED
            }
        }
    }

    /**
     * Steps the caret inside the active QWERTY composing span during a spacebar
     * trackpad gesture. Clamps cleanly at `[0, len]` without ending composing;
     * degrades to [MoveInComposingResult.FALLBACK_COMMIT_AND_MOVE] only if the
     * host editor cannot position the selection inside the composing span.
     */
    fun moveCursorInComposing(direction: Int): MoveInComposingResult {
        if (!isChineseMode()) return MoveInComposingResult.NOT_HANDLED
        val session = sessionProvider() ?: return MoveInComposingResult.NOT_HANDLED
        if (!session.supportsChineseInComposingCursor) return MoveInComposingResult.NOT_HANDLED
        val current = session.chineseComposing ?: return MoveInComposingResult.NOT_HANDLED
        val expectedText = lastComposingText ?: current.text
        val prevCaret = lastComposingCaret.coerceIn(0, expectedText.length)
        val nextCaret = session.moveChineseComposingCaret(direction)
            ?: return MoveInComposingResult.CLAMPED
        if (!editor.setSelectionInComposing(nextCaret, expectedText, prevCaret)) {
            clearTrackpadSyncState()
            return MoveInComposingResult.FALLBACK_COMMIT_AND_MOVE
        }
        if (trackpadAnchorCaret < 0) {
            trackpadAnchorCaret = prevCaret
        }
        trackpadActiveInComposing = true
        trackpadTargetAcked = false
        midSpanCaretUnacked = false
        lastComposingCaret = nextCaret
        recordOwnSelection(expectedText.length, nextCaret)
        remember(session.chineseComposing)
        return MoveInComposingResult.MOVED
    }

    /**
     * Finalizes a spacebar trackpad gesture as one logical cursor move on
     * finger release, refreshing candidates once if net displacement != 0.
     *
     * When the host has not yet echoed back `onUpdateSelection` for the final
     * caret (either due to fast release or because a hostile editor silently
     * rejected/clamped the asynchronous `setSelection` IPC), runs a single
     * FIFO sync-barrier read-back via [EditorGateway.verifyComposingCaret] so
     * the composing buffer never desynchronizes from the real editor caret.
     */
    fun finishTrackpadCursorMove(): Boolean {
        val wasTrackpadInComposing = trackpadActiveInComposing
        val anchorCaret = trackpadAnchorCaret
        val wasTargetAcked = trackpadTargetAcked
        clearTrackpadSyncState()
        if (!isChineseMode()) return false
        val session = sessionProvider() ?: return false
        val current = session.chineseComposing ?: return wasTrackpadInComposing
        val expectedText = lastComposingText ?: current.text
        var verifiedCaret: Int? = null
        if (wasTrackpadInComposing &&
            session.supportsChineseInComposingCursor &&
            !wasTargetAcked
        ) {
            val fallbackAnchor = if (anchorCaret >= 0) anchorCaret else expectedText.length
            when (val verification = editor.verifyComposingCaret(expectedText, current.caretIndex, fallbackAnchor)) {
                is ComposingCaretVerification.Verified -> {
                    verifiedCaret = verification.caretIndex
                }
                is ComposingCaretVerification.Corrected -> {
                    verifiedCaret = verification.caretIndex
                    pendingOwnSelections.clear()
                }
                ComposingCaretVerification.Unverified -> {
                    commitTypedLetters()
                    return true
                }
            }
        }
        val next = session.finishChineseTrackpadMove(verifiedCaret)
        if (next != null) {
            lastComposingText = next.text
            lastComposingCaret = next.caretIndex
            remember(next)
            return true
        }
        return wasTrackpadInComposing
    }

    /**
     * Syncs the composing caret after the user taps directly inside the
     * composing span in the host editor, filtering out our own async echoes.
     * Returns `true` when the caret genuinely changed and candidates should refresh.
     */
    fun onEditorSelectionInsideComposing(
        candidatesStart: Int,
        candidatesEnd: Int,
        selStart: Int,
        selEnd: Int,
    ): Boolean {
        if (!isChineseMode() || selStart != selEnd) return false
        val session = sessionProvider() ?: return false
        if (!session.supportsChineseInComposingCursor) return false
        val current = session.chineseComposing ?: return false
        val spanLen = candidatesEnd - candidatesStart
        if (spanLen != current.text.length || current.text != lastComposingText) {
            return false
        }
        val relCaret = (selStart - candidatesStart).coerceIn(0, spanLen)
        if (consumePendingOwnSelection(spanLen, relCaret)) {
            if (relCaret == lastComposingCaret && pendingOwnSelections.isEmpty()) {
                if (trackpadActiveInComposing) trackpadTargetAcked = true
                midSpanCaretUnacked = false
            }
            return false
        }
        if (trackpadActiveInComposing) {
            return false
        }
        midSpanCaretUnacked = false
        if (relCaret == current.caretIndex) {
            lastComposingCaret = relCaret
            return false
        }
        val updated = session.syncChineseComposingCaret(relCaret) ?: return false
        lastComposingText = updated.text
        lastComposingCaret = updated.caretIndex
        remember(updated)
        return true
    }

    /** Triggers the deferred post-repeat candidate refresh on Delete release. */
    fun finishDeleteRepeat(): Boolean {
        if (!isChineseMode()) return false
        val session = sessionProvider() ?: return false
        if (session.chineseComposing == null) return false
        updateComposing(session.flushChineseDelete())
        return true
    }

    /**
     * Commits the current candidate (Space / 选定). When cursor-prefix query
     * mode is active (e.g. `ni|hao`), selects candidate 0 for the prefix and
     * keeps the remaining tail in composing with caret at end; otherwise
     * commits the full pending composition.
     */
    fun space(): Boolean {
        if (!isChineseMode()) return false
        clearExternalCancelBackup()
        val session = sessionProvider() ?: return false
        if (session.chineseComposing == null) {
            if (!configurationChangeInProgress) clearPending()
            return false
        }
        reconcilePendingMidSpanCaret(session)
        clearTrackpadSyncState()
        if (session.isChinesePrefixQueryActive && selectCandidate(0)) {
            return true
        }
        return commitPending()
    }

    /**
     * Ends composing with the typed letters kept as literal text, without
     * committing a candidate. This matches the editor's focus-loss behaviour
     * and is used by Return, the language switch and accent selection.
     */
    fun commitTypedLetters(): Boolean {
        if (!isChineseMode()) return false
        clearExternalCancelBackup()
        val session = sessionProvider() ?: return false
        val literal = session.chineseLiteralText() ?: return false
        if (literal.isEmpty()) return false
        clearSelectionSyncState()
        if (literal != lastComposingText) {
            editor.setComposingText(literal)
        }
        // finishComposingText keeps the marked pinyin in the editor and ends
        // the composition; resetting the engine drops its unused candidates.
        onComposingSpanEnded()
        lastComposingText = null
        lastComposingCaret = 0
        editor.finishComposing()
        session.resetChinese()
        clearPending()
        return true
    }

    fun selectCandidate(index: Int): Boolean {
        if (!isChineseMode()) return false
        clearExternalCancelBackup()
        val session = sessionProvider() ?: return false
        val selection = session.selectChineseCandidate(index) ?: return false
        clearTrackpadSyncState()
        val state = selection.state
        val hasRemaining = state != null && state.text.isNotEmpty()
        if (selection.committed.isNotEmpty() && hasRemaining) {
            // Keep prefix commit + remaining composing span inside one batch
            // edit so the editor emits a single selection update instead of a
            // transient candidatesStart = -1 callback.
            onComposingSpanEnded()
            clearSelectionSyncState()
            editor.batchEdit {
                editor.commit(selection.committed)
                editor.setComposingText(state!!.text)
            }
            lastComposingText = state!!.text
            lastComposingCaret = state.caretIndex
            recordOwnSelection(state.text.length, state.caretIndex)
            remember(state)
        } else {
            if (selection.committed.isNotEmpty()) {
                onComposingSpanEnded()
                clearSelectionSyncState()
                editor.commit(selection.committed)
            }
            if (hasRemaining) {
                // QWERTY partial selection stays inside the same composing span
                // (e.g. `nihao` -> `你hao|`); keep ComposingSpanTracker observation intact.
                remember(applyComposingToEditor(state!!))
            } else {
                // commit() already terminated the composing span; only clear if nothing was committed.
                if (selection.committed.isEmpty()) {
                    onComposingSpanEnded()
                    clearSelectionSyncState()
                    editor.clearComposing()
                }
                lastComposingText = null
                lastComposingCaret = 0
                clearPending()
            }
        }
        return true
    }

    /** Commits the current default candidate (Space, punctuation/symbol jump keys, `^_^`). */
    fun commitPending(): Boolean {
        if (!isChineseMode()) return false
        clearExternalCancelBackup()
        val session = sessionProvider() ?: return false
        if (session.chineseComposing == null) return false
        clearSelectionSyncState()
        val text = session.commitChinese() ?: return false
        onComposingSpanEnded()
        lastComposingText = null
        lastComposingCaret = 0
        editor.commit(text)
        clearPending()
        return true
    }

    fun onStartInputView(fieldKey: EditorFieldKey, restarting: Boolean = false) {
        val session = sessionProvider()
        val sessionState = session?.chineseComposing
        val isRotation = configurationChangeInProgress
        val pending = pendingComposition?.takeIf {
            fieldMatchesForRestore(pendingFieldKey, fieldKey, allowRotationFallback = isRotation)
        }
        val isRotationOrRestart = isRotation || restarting
        val fieldMatchesCurrent = fieldMatchesForRestore(
            saved = currentFieldKey,
            incoming = fieldKey,
            allowRotationFallback = isRotation,
        )
        val preserve = isChineseMode() &&
            isRotationOrRestart &&
            fieldMatchesCurrent &&
            (sessionState != null || pending != null)

        if (!preserve) {
            session?.resetChinese()
            lastComposingText = null
            lastComposingCaret = 0
            clearSelectionSyncState()
            clearPending()
            clearExternalCancelBackup()
        }
        currentFieldKey = fieldKey

        if (preserve) {
            restore(fieldKey, sessionState, pending)
        }
    }

    fun onConfigurationChanged() {
        configurationChangeInProgress = true
        clearSelectionSyncState()
        scheduler.removeCallbacks(clearPendingComposition)
        scheduler.removeCallbacks(clearConfigurationChange)
        scheduler.postDelayed(clearConfigurationChange, settleMs)
        val liveState = sessionProvider()?.chineseComposing
        if (liveState != null && liveState.text.isNotEmpty()) {
            pendingComposition = liveState
            pendingFieldKey = currentFieldKey
            clearExternalCancelBackup()
        } else if (pendingComposition == null) {
            val backup = externalCancelBackup
            val backupField = externalCancelFieldKey
            if (backup != null &&
                backupField != null &&
                clockMs() - externalCancelAtMs <= EXTERNAL_CANCEL_ROTATION_GRACE_MS
            ) {
                pendingComposition = backup
                pendingFieldKey = backupField
                if (currentFieldKey == null) {
                    currentFieldKey = backupField
                }
            }
            clearExternalCancelBackup()
        }
    }

    fun onFinishInputView() {
        // A rotation recreates the input view; keep the marked text so the
        // next start can show the same candidates instead of committing pinyin.
        if (configurationChangeInProgress) return
        onComposingSpanEnded()
        lastComposingText = null
        lastComposingCaret = 0
        clearSelectionSyncState()
        editor.finishComposing()
        sessionProvider()?.resetChinese()
        if (isChineseMode()) onClearCandidates()
        schedulePendingClear()
    }

    fun onFinishInput() {
        if (!configurationChangeInProgress) {
            onComposingSpanEnded()
            lastComposingText = null
            lastComposingCaret = 0
            clearSelectionSyncState()
            sessionProvider()?.resetChinese()
            schedulePendingClear()
        }
    }

    /**
     * Rime became ready; seamlessly restore any pinyin buffered while the
     * placeholder engine was active so the user gets real candidates without
     * losing typed letters.
     */
    fun onEngineReady(
        bufferedPinyin: String?,
        lockedPinyin: String? = null,
        bufferedText: String? = null,
        bufferedCaretIndex: Int? = null,
    ) {
        val session = sessionProvider()
        if (!bufferedPinyin.isNullOrEmpty() && isChineseMode() && canCompose() && session != null) {
            var restored = session.restoreChinese(bufferedPinyin, lockedPinyin)
            if (restored != null && restored.text.isNotEmpty()) {
                val hadMidSpanCaret = bufferedCaretIndex != null &&
                    bufferedText != null &&
                    bufferedCaretIndex in 0 until bufferedText.length
                if (hadMidSpanCaret && session.supportsChineseInComposingCursor) {
                    val targetCaret = bufferedCaretIndex!!.coerceIn(0, restored.text.length)
                    if (targetCaret < restored.text.length) {
                        restored = session.syncChineseComposingCaret(targetCaret) ?: restored
                    }
                }
                remember(applyComposingToEditor(restored))
            } else {
                onComposingSpanEnded()
                lastComposingText = null
                lastComposingCaret = 0
                pendingOwnSelections.clear()
                editor.finishComposing()
                clearPending()
            }
        }
    }

    /**
     * Syncs the editor composing span and rotation snapshot when an async Rime
     * query completes on the main thread. Skips redundant `setComposingText`
     * IPCs when the visible composing text is unchanged (the common QWERTY case).
     */
    fun onAsyncComposingUpdated(state: ComposingState) {
        if (!isChineseMode() || !isComposing || state.text.isEmpty()) return
        val applied = if (state.text != lastComposingText) {
            applyComposingToEditor(state)
        } else {
            state
        }
        remember(applied)
    }

    /**
     * Cancels active composing when the host editor externally clears or
     * escapes the composing span. Unlike [reset], keeps an in-flight rotation
     * settle window and pending snapshot intact (and keeps a short
     * rotation-only grace backup when called just before [onConfigurationChanged])
     * so cross-process Binder skew during orientation changes cannot wipe
     * composing state.
     */
    fun onExternalComposingCancelled() {
        val cancelled = sessionProvider()?.chineseComposing?.takeIf { it.text.isNotEmpty() }
            ?: pendingComposition?.takeIf { it.text.isNotEmpty() }
        val cancelledField = pendingFieldKey ?: currentFieldKey
        sessionProvider()?.resetChinese()
        lastComposingText = null
        lastComposingCaret = 0
        clearSelectionSyncState()
        if (configurationChangeInProgress) {
            if (pendingComposition == null && cancelled != null && cancelledField != null) {
                pendingComposition = cancelled
                pendingFieldKey = cancelledField
                schedulePendingClear()
            }
            clearExternalCancelBackup()
            return
        }
        clearPending()
        if (cancelled != null && cancelledField != null) {
            externalCancelBackup = cancelled
            externalCancelFieldKey = cancelledField
            externalCancelAtMs = clockMs()
        } else {
            clearExternalCancelBackup()
        }
    }

    /** Language switch or a full keyboard reset. */
    fun reset() {
        configurationChangeInProgress = false
        scheduler.removeCallbacks(clearConfigurationChange)
        sessionProvider()?.resetChinese()
        lastComposingText = null
        lastComposingCaret = 0
        clearSelectionSyncState()
        clearPending()
        clearExternalCancelBackup()
    }

    fun onDestroy() {
        scheduler.removeCallbacks(clearConfigurationChange)
        scheduler.removeCallbacks(clearPendingComposition)
        clearSelectionSyncState()
        clearPending()
        clearExternalCancelBackup()
    }

    private fun clearTrackpadSyncState() {
        trackpadActiveInComposing = false
        trackpadAnchorCaret = -1
        trackpadTargetAcked = false
    }

    private fun clearSelectionSyncState() {
        clearTrackpadSyncState()
        midSpanCaretUnacked = false
        pendingOwnSelections.clear()
    }

    /**
     * Reconciles an unacknowledged mid-span caret (e.g. after a hostile editor
     * rejected the `setSelection` inside `setComposingTextWithCaret`) before
     * the next insert, delete, or Space action executes.
     */
    private fun reconcilePendingMidSpanCaret(session: InputSession) {
        if (!midSpanCaretUnacked || trackpadActiveInComposing) return
        if (!session.supportsChineseInComposingCursor) {
            midSpanCaretUnacked = false
            return
        }
        val current = session.chineseComposing ?: run {
            midSpanCaretUnacked = false
            return
        }
        val expectedText = lastComposingText ?: current.text
        if (current.caretIndex >= expectedText.length) {
            midSpanCaretUnacked = false
            return
        }
        midSpanCaretUnacked = false
        when (val verification = editor.verifyComposingCaret(expectedText, current.caretIndex, expectedText.length)) {
            is ComposingCaretVerification.Verified -> Unit
            is ComposingCaretVerification.Corrected -> {
                pendingOwnSelections.clear()
                val synced = session.syncChineseComposingCaret(verification.caretIndex)
                if (synced != null) {
                    lastComposingText = synced.text
                    lastComposingCaret = synced.caretIndex
                    remember(synced)
                }
            }
            ComposingCaretVerification.Unverified -> {
                pendingOwnSelections.clear()
                val synced = session.syncChineseComposingCaret(expectedText.length)
                if (synced != null) {
                    lastComposingText = synced.text
                    lastComposingCaret = synced.caretIndex
                    remember(synced)
                }
            }
        }
    }

    private fun updateComposing(state: ComposingState?) {
        if (state == null || state.text.isEmpty()) {
            onComposingSpanEnded()
            lastComposingText = null
            lastComposingCaret = 0
            clearSelectionSyncState()
            editor.clearComposing()
            clearPending()
        } else {
            remember(applyComposingToEditor(state))
        }
    }

    private fun applyComposingToEditor(state: ComposingState): ComposingState {
        val textChanged = state.text != lastComposingText
        val caretChanged = state.caretIndex != lastComposingCaret
        if (!textChanged && !caretChanged) return state
        val prevText = lastComposingText
        val prevCaret = lastComposingCaret
        if (!textChanged && prevText != null) {
            if (editor.setSelectionInComposing(state.caretIndex, prevText, prevCaret)) {
                lastComposingCaret = state.caretIndex
                midSpanCaretUnacked = state.caretIndex < state.text.length
                recordOwnSelection(state.text.length, state.caretIndex)
                return state
            }
            val fallbackCaret = prevCaret.coerceIn(0, state.text.length)
            val synced = sessionProvider()?.syncChineseComposingCaret(fallbackCaret) ?: state
            lastComposingText = synced.text
            lastComposingCaret = synced.caretIndex
            midSpanCaretUnacked = synced.caretIndex < synced.text.length
            return synced
        }
        if (state.caretIndex < state.text.length) {
            val positioned = editor.setComposingTextWithCaret(state.text, state.caretIndex)
            lastComposingText = state.text
            if (positioned) {
                lastComposingCaret = state.caretIndex
                midSpanCaretUnacked = true
                recordOwnSelection(
                    textLen = state.text.length,
                    caret = state.caretIndex,
                    allowIntermediateEnd = true,
                )
                return state
            }
            // setComposingText succeeded (leaving the editor caret at the end),
            // but setSelection was rejected or span bounds were unknown.
            // Sync the engine buffer to the end so subsequent edits never desync.
            val synced = sessionProvider()?.syncChineseComposingCaret(state.text.length) ?: state
            lastComposingText = synced.text
            lastComposingCaret = synced.text.length
            midSpanCaretUnacked = false
            recordOwnSelection(
                textLen = synced.text.length,
                caret = synced.text.length,
                allowIntermediateEnd = false,
            )
            return synced
        } else {
            editor.setComposingText(state.text)
            lastComposingText = state.text
            lastComposingCaret = state.text.length
            midSpanCaretUnacked = false
            recordOwnSelection(state.text.length, state.text.length)
            return state
        }
    }

    private fun recordOwnSelection(
        textLen: Int,
        caret: Int,
        allowIntermediateEnd: Boolean = false,
    ) {
        while (pendingOwnSelections.size >= MAX_PENDING_OWN_SELECTIONS) {
            pendingOwnSelections.removeFirst()
        }
        pendingOwnSelections.addLast(
            ExpectedComposingSelection(
                spanLen = textLen,
                caret = caret,
                issuedAtMs = clockMs(),
                allowIntermediateEnd = allowIntermediateEnd,
            ),
        )
    }

    private fun consumePendingOwnSelection(spanLen: Int, relCaret: Int): Boolean {
        if (pendingOwnSelections.isEmpty()) return false
        val nowMs = clockMs()
        while (pendingOwnSelections.isNotEmpty()) {
            val head = pendingOwnSelections.first()
            val expired = nowMs - head.issuedAtMs > PENDING_OWN_SELECTION_TIMEOUT_MS
            if (head.spanLen != spanLen || expired) {
                pendingOwnSelections.removeFirst()
            } else {
                break
            }
        }
        if (pendingOwnSelections.isEmpty()) return false
        var matchedIndex = -1
        var idx = 0
        for (entry in pendingOwnSelections) {
            if (entry.spanLen == spanLen && entry.caret == relCaret) {
                matchedIndex = idx
                break
            }
            idx++
        }
        if (matchedIndex >= 0) {
            repeat(matchedIndex + 1) { pendingOwnSelections.removeFirst() }
            return true
        }
        val latest = pendingOwnSelections.last()
        if (relCaret == spanLen && latest.allowIntermediateEnd && latest.caret < spanLen) {
            latest.allowIntermediateEnd = false
            return true
        }
        pendingOwnSelections.clear()
        return false
    }

    private fun remember(state: ComposingState?) {
        clearExternalCancelBackup()
        if (state != null && state.text.isNotEmpty()) {
            pendingComposition = state
            pendingFieldKey = currentFieldKey
            scheduler.removeCallbacks(clearPendingComposition)
        } else {
            clearPending()
        }
    }

    private fun clearPending() {
        pendingComposition = null
        pendingFieldKey = null
        scheduler.removeCallbacks(clearPendingComposition)
    }

    private fun clearExternalCancelBackup() {
        externalCancelBackup = null
        externalCancelFieldKey = null
        externalCancelAtMs = 0L
    }

    /** Keeps the snapshot briefly so a rotation that starts with a finish works. */
    private fun schedulePendingClear() {
        scheduler.removeCallbacks(clearPendingComposition)
        scheduler.postDelayed(clearPendingComposition, settleMs)
    }

    private fun fieldMatchesForRestore(
        saved: EditorFieldKey?,
        incoming: EditorFieldKey,
        allowRotationFallback: Boolean,
    ): Boolean {
        if (saved == null) return false
        return if (allowRotationFallback) {
            saved.matchesAcrossRotation(incoming)
        } else {
            saved == incoming
        }
    }

    private fun deferPendingRestoreForRetry(
        session: InputSession,
        preservedState: ComposingState,
        preservedFieldKey: EditorFieldKey,
    ) {
        onComposingSpanEnded()
        session.resetChinese()
        lastComposingText = null
        lastComposingCaret = 0
        clearSelectionSyncState()
        if (configurationChangeInProgress) {
            pendingComposition = preservedState
            pendingFieldKey = preservedFieldKey
            scheduler.removeCallbacks(clearConfigurationChange)
            scheduler.postDelayed(clearConfigurationChange, settleMs)
            schedulePendingClear()
        } else {
            clearPending()
            clearExternalCancelBackup()
        }
    }

    private sealed interface EditorMatchResult {
        data class Matched(val text: String, val caret: Int) : EditorMatchResult
        data object ConnectionUnavailable : EditorMatchResult
        data object TextMismatch : EditorMatchResult
    }

    /**
     * Re-attaches the last Chinese composition after an orientation change.
     * The Rime session normally survives, but [InputSession.restoreChinese]
     * rebuilds it if the system recreated the input view.
     */
    private fun restore(
        fieldKey: EditorFieldKey,
        sessionState: ComposingState?,
        pending: ComposingState?,
    ) {
        val session = sessionProvider() ?: return
        val snapshotToPreserve = sessionState ?: pending
        var state = sessionState ?: pending?.let {
            session.restoreChinese(it.rawBuffer, it.lockedPinyin, it.segments, it.undoStack)
        }
        if (state == null || state.text.isEmpty()) {
            lastComposingText = null
            lastComposingCaret = 0
            clearSelectionSyncState()
            clearPending()
            clearExternalCancelBackup()
            return
        }
        if (sessionState == null &&
            pending != null &&
            pending.caretIndex < pending.text.length &&
            pending.caretIndex < state.text.length
        ) {
            state = session.syncChineseComposingCaret(pending.caretIndex) ?: state
        }
        val pendingText = pending?.text?.takeIf { it.isNotEmpty() && it != state.text }
        val matched = when (
            val matchResult = matchEditorComposingText(
                stateText = state.text,
                stateCaret = state.caretIndex,
                pendingText = pendingText,
                pendingCaret = pending?.caretIndex ?: (pendingText?.length ?: 0),
            )
        ) {
            is EditorMatchResult.Matched -> matchResult.text to matchResult.caret
            EditorMatchResult.ConnectionUnavailable -> {
                // During orientation change, InputMethodService.resetStateForNewConfiguration()
                // often runs an initial onStartInputView() against the host's already-deactivated
                // old InputConnection before IMMS delivers the new live InputConnection. Keep the
                // pending snapshot alive across the settle window so the next onStartInputView()
                // retries cleanly on the live connection.
                deferPendingRestoreForRetry(
                    session = session,
                    preservedState = snapshotToPreserve ?: state,
                    preservedFieldKey = pendingFieldKey ?: currentFieldKey ?: fieldKey,
                )
                return
            }
            EditorMatchResult.TextMismatch -> {
                // The live editor confirmed different text at the cursor; do not resurrect text.
                session.resetChinese()
                lastComposingText = null
                lastComposingCaret = 0
                clearSelectionSyncState()
                clearPending()
                clearExternalCancelBackup()
                return
            }
        }
        val replaceResult = editor.tryReplaceWithComposingWithCaretResult(
            text = state.text,
            existingText = matched.first,
            caretIndex = state.caretIndex,
            existingCaretIndex = matched.second,
        )
        if (replaceResult == ComposingReplaceResult.CONNECTION_UNAVAILABLE) {
            deferPendingRestoreForRetry(
                session = session,
                preservedState = snapshotToPreserve ?: state,
                preservedFieldKey = pendingFieldKey ?: currentFieldKey ?: fieldKey,
            )
            return
        }
        if (replaceResult == ComposingReplaceResult.FAILED) {
            onComposingSpanEnded()
            session.resetChinese()
            lastComposingText = null
            lastComposingCaret = 0
            clearSelectionSyncState()
            clearPending()
            clearExternalCancelBackup()
            return
        }
        if (replaceResult == ComposingReplaceResult.REPLACED_AT_END && state.caretIndex < state.text.length) {
            state = session.syncChineseComposingCaret(state.text.length) ?: state
        }
        val restoredMidSpan = replaceResult == ComposingReplaceResult.REPLACED_AT_CARET &&
            state.caretIndex < state.text.length
        lastComposingText = state.text
        lastComposingCaret = if (restoredMidSpan) state.caretIndex else state.text.length
        midSpanCaretUnacked = restoredMidSpan
        recordOwnSelection(
            textLen = state.text.length,
            caret = lastComposingCaret,
            allowIntermediateEnd = restoredMidSpan,
        )
        pendingComposition = state
        pendingFieldKey = fieldKey
        clearExternalCancelBackup()
        configurationChangeInProgress = true
        scheduler.removeCallbacks(clearPendingComposition)
        scheduler.removeCallbacks(clearConfigurationChange)
        scheduler.postDelayed(clearConfigurationChange, settleMs)
    }

    private fun matchEditorComposingText(
        stateText: String,
        stateCaret: Int,
        pendingText: String?,
        pendingCaret: Int,
    ): EditorMatchResult {
        var sawUnavailable = false
        var sawAnyNonNullRead = false

        fun matchesAt(candidate: String, caret: Int): Boolean {
            val clamped = caret.coerceIn(0, candidate.length)
            val beforePart = candidate.substring(0, clamped)
            val afterPart = candidate.substring(clamped)
            if (beforePart.isNotEmpty()) {
                val rawBefore = textBeforeCursor(beforePart.length)
                if (rawBefore == null) {
                    sawUnavailable = true
                    return false
                }
                sawAnyNonNullRead = true
                if (!rawBefore.toString().endsWith(beforePart)) return false
            }
            if (afterPart.isNotEmpty()) {
                val rawAfter = editor.textAfterCursor(afterPart.length)
                if (rawAfter == null) {
                    sawUnavailable = true
                    return false
                }
                sawAnyNonNullRead = true
                if (!rawAfter.toString().startsWith(afterPart)) return false
            }
            return true
        }

        val candidates = ArrayList<Pair<String, Int>>(4)
        if (pendingText != null && pendingText.length > stateText.length) {
            candidates.add(pendingText to pendingCaret)
            if (pendingCaret != pendingText.length) candidates.add(pendingText to pendingText.length)
            candidates.add(stateText to stateCaret)
            if (stateCaret != stateText.length) candidates.add(stateText to stateText.length)
        } else {
            candidates.add(stateText to stateCaret)
            if (stateCaret != stateText.length) candidates.add(stateText to stateText.length)
            if (pendingText != null) {
                candidates.add(pendingText to pendingCaret)
                if (pendingCaret != pendingText.length) candidates.add(pendingText to pendingText.length)
            }
        }
        for ((text, caret) in candidates) {
            if (matchesAt(text, caret)) {
                return EditorMatchResult.Matched(text, caret.coerceIn(0, text.length))
            }
        }
        return if (sawUnavailable && !sawAnyNonNullRead) {
            EditorMatchResult.ConnectionUnavailable
        } else {
            EditorMatchResult.TextMismatch
        }
    }

    internal enum class InputAction {
        PINYIN_LETTER,
        UPPERCASE_LITERAL,
        NON_LETTER,
    }

    internal companion object {
        private const val MAX_PENDING_OWN_SELECTIONS = 64
        private const val PENDING_OWN_SELECTION_TIMEOUT_MS = 500L
        private const val EXTERNAL_CANCEL_ROTATION_GRACE_MS = 250L

        fun classifyInput(text: String): InputAction {
            val ch = text.singleOrNull() ?: return InputAction.NON_LETTER
            return when (ch) {
                in 'a'..'z' -> InputAction.PINYIN_LETTER
                in 'A'..'Z' -> InputAction.UPPERCASE_LITERAL
                else -> InputAction.NON_LETTER
            }
        }
    }
}
