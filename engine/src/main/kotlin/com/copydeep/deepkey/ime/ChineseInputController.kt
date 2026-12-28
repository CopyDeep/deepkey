package com.copydeep.deepkey.ime

import com.copydeep.deepkey.core.model.ComposingState
import com.copydeep.deepkey.core.model.PinyinTapHint
import com.copydeep.deepkey.core.spi.EditorGateway
import com.copydeep.deepkey.core.spi.MainScheduler
import com.copydeep.deepkey.ime.prediction.ChineseLearningTracker
import com.copydeep.deepkey.ime.prediction.ChinesePredictor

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
    private val onWordCommitted: (committed: String, contextBeforeWord: CharSequence?) -> Unit = { _, _ -> },
    private val isLearningAllowed: () -> Boolean = { true },
    private val onComposingSpanEnded: () -> Unit = {},
) {

    private var currentFieldKey: EditorFieldKey? = null
    private var pendingComposition: ComposingState? = null
    private var pendingFieldKey: EditorFieldKey? = null
    private var lastComposingText: String? = null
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
     * Handles a lowercase letter while composing; returns false for uppercase
     * letters, punctuation, and numbers.
     */
    fun inputChar(text: String, tapHint: PinyinTapHint? = null): Boolean {
        if (!isChineseMode() || !canCompose()) return false
        val session = sessionProvider() ?: return false
        return when (classifyInput(text)) {
            InputAction.PINYIN_LETTER -> {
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
        val session = sessionProvider() ?: return false
        updateComposing(session.inputChinese(token))
        return true
    }

    /** Toggles locking the T9 first-syllable pinyin option at [index]. */
    fun selectPinyin(index: Int): Boolean {
        if (!isChineseMode() || !canCompose()) return false
        val session = sessionProvider() ?: return false
        if (session.chineseComposing == null) return false
        updateComposing(session.selectChinesePinyin(index))
        return true
    }

    /** Cycles T9 first-syllable pinyin options via「选拼音」. */
    fun cyclePinyin(): Boolean {
        if (!isChineseMode() || !canCompose()) return false
        val session = sessionProvider() ?: return false
        if (session.chineseComposing == null) return false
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
    fun delete(isRepeat: Boolean = false): Boolean {
        if (!isChineseMode()) return false
        val session = sessionProvider() ?: return false
        if (session.chineseComposing == null) return false
        updateComposing(session.deleteChinese(deferQuery = isRepeat))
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

    /** Commits the current candidate (Space). */
    fun space(): Boolean = commitPending()

    /**
     * Ends composing with the typed letters kept as literal text, without
     * committing a candidate. This matches the editor's focus-loss behaviour
     * and is used by Return, the language switch and accent selection.
     */
    fun commitTypedLetters(): Boolean {
        if (!isChineseMode()) return false
        val session = sessionProvider() ?: return false
        val literal = session.chineseLiteralText() ?: return false
        if (literal.isEmpty()) return false
        if (literal != lastComposingText) {
            editor.setComposingText(literal)
        }
        // finishComposingText keeps the marked pinyin in the editor and ends
        // the composition; resetting the engine drops its unused candidates.
        onComposingSpanEnded()
        lastComposingText = null
        editor.finishComposing()
        session.resetChinese()
        clearPending()
        return true
    }

    fun selectCandidate(index: Int): Boolean {
        if (!isChineseMode()) return false
        val session = sessionProvider() ?: return false
        val selection = session.selectChineseCandidate(index) ?: return false
        val state = selection.state
        val hasRemaining = state != null && state.text.isNotEmpty()
        onComposingSpanEnded()
        if (selection.committed.isNotEmpty() && hasRemaining) {
            // Keep prefix commit + remaining composing span inside one batch
            // edit so the editor emits a single selection update instead of a
            // transient candidatesStart = -1 callback.
            editor.batchEdit {
                editor.commit(selection.committed)
                editor.setComposingText(state!!.text)
            }
            lastComposingText = state!!.text
            remember(state)
            notifyCommitted(selection.committed, trailingComposing = state.text)
        } else {
            if (selection.committed.isNotEmpty()) {
                editor.commit(selection.committed)
                notifyCommitted(selection.committed)
            }
            if (hasRemaining) {
                editor.setComposingText(state!!.text)
                lastComposingText = state.text
                remember(state)
            } else {
                // commit() already terminated the composing span; only clear if nothing was committed.
                if (selection.committed.isEmpty()) editor.clearComposing()
                lastComposingText = null
                clearPending()
            }
        }
        return true
    }

    /** Commits the current default candidate (Space, punctuation/symbol jump keys, `^_^`). */
    fun commitPending(): Boolean {
        if (!isChineseMode()) return false
        val session = sessionProvider() ?: return false
        if (session.chineseComposing == null) return false
        val text = session.commitChinese() ?: return false
        onComposingSpanEnded()
        lastComposingText = null
        editor.commit(text)
        clearPending()
        notifyCommitted(text)
        return true
    }

    private fun notifyCommitted(committed: String, trailingComposing: String = "") {
        if (!isLearningAllowed()) return
        val after = textBeforeCursor(
            committed.length + trailingComposing.length + ChinesePredictor.CONTEXT_CHARS,
        )
        val before = extractContextBeforeCommit(after, committed, trailingComposing) ?: return
        onWordCommitted(committed, before)
    }

    fun onStartInputView(fieldKey: EditorFieldKey, restarting: Boolean = false) {
        val session = sessionProvider()
        val sessionState = session?.chineseComposing
        val pending = pendingComposition?.takeIf { pendingFieldKey == fieldKey }
        val isRotationOrRestart = configurationChangeInProgress || restarting
        val preserve = isChineseMode() &&
            isRotationOrRestart &&
            fieldKey == currentFieldKey &&
            (sessionState != null || pending != null)

        if (!preserve) {
            session?.resetChinese()
            lastComposingText = null
            clearPending()
        }
        currentFieldKey = fieldKey

        if (preserve) {
            restore(fieldKey, sessionState, pending)
        }
    }

    fun onConfigurationChanged() {
        configurationChangeInProgress = true
        scheduler.removeCallbacks(clearPendingComposition)
        scheduler.removeCallbacks(clearConfigurationChange)
        scheduler.postDelayed(clearConfigurationChange, settleMs)
        sessionProvider()?.chineseComposing?.let { state ->
            pendingComposition = state
            pendingFieldKey = currentFieldKey
        }
    }

    fun onFinishInputView() {
        // A rotation recreates the input view; keep the marked text so the
        // next start can show the same candidates instead of committing pinyin.
        if (configurationChangeInProgress) return
        onComposingSpanEnded()
        lastComposingText = null
        editor.finishComposing()
        sessionProvider()?.resetChinese()
        if (isChineseMode()) onClearCandidates()
        schedulePendingClear()
    }

    fun onFinishInput() {
        if (!configurationChangeInProgress) {
            onComposingSpanEnded()
            lastComposingText = null
            sessionProvider()?.resetChinese()
            schedulePendingClear()
        }
    }

    /**
     * Rime became ready; seamlessly restore any pinyin buffered while the
     * placeholder engine was active so the user gets real candidates without
     * losing typed letters.
     */
    fun onEngineReady(bufferedPinyin: String?, lockedPinyin: String? = null) {
        val session = sessionProvider()
        if (!bufferedPinyin.isNullOrEmpty() && isChineseMode() && canCompose() && session != null) {
            val restored = session.restoreChinese(bufferedPinyin, lockedPinyin)
            if (restored != null && restored.text.isNotEmpty()) {
                editor.setComposingText(restored.text)
                lastComposingText = restored.text
                remember(restored)
            } else {
                onComposingSpanEnded()
                lastComposingText = null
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
        if (state.text != lastComposingText) {
            editor.setComposingText(state.text)
            lastComposingText = state.text
        }
        remember(state)
    }

    /** Language switch or a full keyboard reset. */
    fun reset() {
        configurationChangeInProgress = false
        scheduler.removeCallbacks(clearConfigurationChange)
        sessionProvider()?.resetChinese()
        lastComposingText = null
        clearPending()
    }

    fun onDestroy() {
        scheduler.removeCallbacks(clearConfigurationChange)
        scheduler.removeCallbacks(clearPendingComposition)
        clearPending()
    }

    private fun updateComposing(state: ComposingState?) {
        if (state == null || state.text.isEmpty()) {
            onComposingSpanEnded()
            lastComposingText = null
            editor.clearComposing()
            clearPending()
        } else {
            if (state.text != lastComposingText) {
                editor.setComposingText(state.text)
                lastComposingText = state.text
            }
            remember(state)
        }
    }

    private fun remember(state: ComposingState?) {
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

    /** Keeps the snapshot briefly so a rotation that starts with a finish works. */
    private fun schedulePendingClear() {
        scheduler.removeCallbacks(clearPendingComposition)
        scheduler.postDelayed(clearPendingComposition, settleMs)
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
        val state = sessionState ?: pending?.let {
            session.restoreChinese(it.rawBuffer, it.lockedPinyin)
        }
        if (state == null || state.text.isEmpty()) {
            lastComposingText = null
            clearPending()
            return
        }
        val pendingText = pending?.text?.takeIf { it.isNotEmpty() && it != state.text }
        val matchedEditorText = matchEditorComposingText(state.text, pendingText)
        if (matchedEditorText == null) {
            // The field/cursor changed while rotating; do not resurrect text.
            session.resetChinese()
            lastComposingText = null
            clearPending()
            return
        }
        if (!editor.tryReplaceWithComposing(text = state.text, existingText = matchedEditorText)) {
            onComposingSpanEnded()
            session.resetChinese()
            lastComposingText = null
            clearPending()
            return
        }
        lastComposingText = state.text
        pendingComposition = state
        pendingFieldKey = fieldKey
        configurationChangeInProgress = true
        scheduler.removeCallbacks(clearPendingComposition)
        scheduler.removeCallbacks(clearConfigurationChange)
        scheduler.postDelayed(clearConfigurationChange, settleMs)
    }

    private fun matchEditorComposingText(stateText: String, pendingText: String?): String? {
        val first: String
        val second: String?
        if (pendingText == null) {
            first = stateText
            second = null
        } else if (pendingText.length > stateText.length) {
            first = pendingText
            second = stateText
        } else {
            first = stateText
            second = pendingText
        }
        val before = textBeforeCursor(first.length)?.toString() ?: return null
        if (before.endsWith(first)) return first
        if (second != null && before.endsWith(second)) return second
        return null
    }

    internal enum class InputAction {
        PINYIN_LETTER,
        UPPERCASE_LITERAL,
        NON_LETTER,
    }

    internal companion object {
        fun extractContextBeforeCommit(
            after: CharSequence?,
            committed: String,
            trailingComposing: String = "",
        ): CharSequence? {
            val afterCommitted = if (trailingComposing.isEmpty()) {
                after
            } else {
                ChineseLearningTracker.stripCommittedSuffix(after, trailingComposing) ?: return null
            }
            return ChineseLearningTracker.stripCommittedSuffix(afterCommitted, committed)
        }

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
