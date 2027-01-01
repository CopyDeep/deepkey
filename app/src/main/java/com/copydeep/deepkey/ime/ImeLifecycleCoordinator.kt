package com.copydeep.deepkey.ime

import android.view.inputmethod.EditorInfo
import com.copydeep.deepkey.core.model.ShiftState
import com.copydeep.deepkey.core.spi.KeyboardFieldConfig
import com.copydeep.deepkey.core.spi.MainScheduler
import com.copydeep.deepkey.keyboard.KeyboardPage
import com.copydeep.deepkey.keyboard.KeyboardUiState

/**
 * Pure-JVM-testable coordinator owning Android IME focus, rotation, selection,
 * and teardown lifecycle transitions for [DeepKeyService].
 *
 * Absorbs rotation [KeyboardUiState] snapshotting across settle windows (one
 * rotation can trigger multiple `onStartInputView` calls), the pre-reset
 * restarting fallback, two-stage Shift/Kaomoji restoration after candidate
 * refresh, and external composing cancellation via [ComposingSpanTracker].
 */
internal class ImeLifecycleCoordinator(
    private val host: Host,
    private val scheduler: MainScheduler,
    private val settleMs: Long,
    val composingSpan: ComposingSpanTracker = ComposingSpanTracker(),
) {
    interface Host {
        val hasAttachedView: Boolean
        val isDriverComposing: Boolean
        /** Current physical display rotation (`Surface.ROTATION_*`), or `-1` if unavailable. */
        fun currentDisplayRotation(): Int = -1

        fun onSelectionChanged(selStart: Int, selEnd: Int)
        fun onSelectionChanged(
            selStart: Int,
            selEnd: Int,
            candidatesStart: Int,
            candidatesEnd: Int,
        ) = onSelectionChanged(selStart, selEnd)
        fun resetSelection()
        fun confirmAuxiliaryTransient()
        fun resetAuxiliaryTransient()
        fun syncModeAndSuggestionsForEditor(context: EditorContext)
        fun onChineseInputStartView(fieldKey: EditorFieldKey, restarting: Boolean)
        fun prepareViewForEditor(fieldConfig: KeyboardFieldConfig)
        fun ensureInputResources()
        fun syncClipboardEntriesToView()
        fun snapshotUiState(): KeyboardUiState?
        fun restoreUiState(state: KeyboardUiState)
        fun ensureEmojiDataLoaded()
        fun refreshSuggestions()
        fun refreshSuggestionsFromSelectionUpdate() = refreshSuggestions()
        fun consumeExpectedSelectionEcho(
            selStart: Int,
            selEnd: Int,
            candidatesStart: Int,
            candidatesEnd: Int,
        ): Boolean = false
        fun restoreShift(state: ShiftState, manual: Boolean)
        fun restoreKaomojiStripIfEligible()
        fun syncClipboardFromSystemAndCapsule()
        fun cancelExternalComposing()
        fun cancelExternalComposing(finishEditorSpan: Boolean) = cancelExternalComposing()
        fun onComposingSelectionUpdated(
            candidatesStart: Int,
            candidatesEnd: Int,
            selStart: Int,
            selEnd: Int,
        ): Boolean = false
        fun onChineseInputFinishView()
        fun teardownTransientViewUi()
        fun onChineseInputConfigurationChanged()
        fun refreshThemeAndCapsuleLayout()
        fun onFinishInputCleanup()
    }

    var editorContext: EditorContext? = null
        private set

    val editorInfo: EditorInfo?
        get() = editorContext?.info

    val editorProfile: EditorFieldProfile?
        get() = editorContext?.profile

    var keyboardShown: Boolean = false
        private set

    private var lastViewFieldKey: EditorFieldKey? = null
    private var pendingUiState: KeyboardUiState? = null
    private var pendingFieldKey: EditorFieldKey? = null
    private var lastDisplayRotation: Int = -1

    private val clearPendingUiState = Runnable {
        clearRotationSnapshot()
    }

    fun onStartInput(attribute: EditorInfo?) {
        editorContext = attribute?.let(EditorContext::from)
        if (attribute != null) {
            host.onSelectionChanged(attribute.initialSelStart, attribute.initialSelEnd)
        } else {
            host.resetSelection()
        }
    }

    fun onStartInputView(
        info: EditorInfo,
        restarting: Boolean,
        invokeSuper: () -> Unit = {},
    ) {
        // Capture old view state before super/onEditorField resets or rebuilds it.
        val previousFieldKey = lastViewFieldKey
        val context = EditorContext.from(info)
        val fieldKey = context.fieldKey
        val preResetState = host.snapshotUiState()
        val restorePreReset = restarting && previousFieldKey == fieldKey
        if (detectPendingDisplayRotation()) {
            captureRotationSnapshot(
                fallbackFieldKey = previousFieldKey,
                fallbackState = preResetState,
            )
            host.onChineseInputConfigurationChanged()
        }

        invokeSuper()

        editorContext = context
        lastViewFieldKey = fieldKey
        host.onSelectionChanged(info.initialSelStart, info.initialSelEnd)
        composingSpan.reset()
        keyboardShown = true
        if (restarting && previousFieldKey == fieldKey) {
            host.confirmAuxiliaryTransient()
        } else {
            host.resetAuxiliaryTransient()
        }

        // Resolve settings, temporary ASCII-safe fallback, and editor learning
        // policy BEFORE ChineseInputController restores any pending composition
        // so rotation/restart sees the final pack, schema, and learning flags.
        host.syncModeAndSuggestionsForEditor(context)
        host.onChineseInputStartView(fieldKey, restarting)
        if (!host.hasAttachedView) return

        host.prepareViewForEditor(context.fieldConfig)
        host.ensureInputResources()
        // Reload clipboard entries before restoring a clipboard full page.
        host.syncClipboardEntriesToView()

        var restored = restoreRotationSnapshot(fieldKey)
        if (restored == null && restorePreReset && preResetState != null) {
            // The framework can emit onStartInputView before onConfigurationChanged
            // (or rebuild the view during super); fall back to the pre-reset snapshot.
            host.restoreUiState(preResetState)
            restored = preResetState
        }
        if (restored?.page == KeyboardPage.EMOJI) {
            host.ensureEmojiDataLoaded()
        }

        host.refreshSuggestions()
        if (restored != null && restored.page == null) {
            // Shift and the kaomoji strip depend on candidates installed by
            // refreshSuggestions(), so restore them in a second stage. Only
            // restore explicit user Shift/Caps so an automatic restartInput()
            // after clearing a field (e.g. sending a chat message) does not
            // clobber freshly computed AutoCaps.
            if (restored.shiftManual || restored.shiftState == ShiftState.CAPS) {
                host.restoreShift(restored.shiftState, restored.shiftManual)
            }
            if (restored.kaomojiActive) {
                host.restoreKaomojiStripIfEligible()
            }
        }
        host.syncClipboardFromSystemAndCapsule()
    }

    fun onUpdateSelection(
        newSelStart: Int,
        newSelEnd: Int,
        candidatesStart: Int,
        candidatesEnd: Int,
    ) {
        host.onSelectionChanged(newSelStart, newSelEnd, candidatesStart, candidatesEnd)
        val cancelledComposing = composingSpan.onSelectionUpdate(
            hasLocalComposing = host.isDriverComposing,
            candidatesStart = candidatesStart,
            candidatesEnd = candidatesEnd,
            selStart = newSelStart,
            selEnd = newSelEnd,
        )
        if (cancelledComposing) {
            if (detectPendingDisplayRotation()) {
                captureRotationSnapshot()
                host.onChineseInputConfigurationChanged()
            }
            val finishEditorSpan = candidatesStart >= 0 && candidatesEnd > candidatesStart
            host.cancelExternalComposing(finishEditorSpan)
        }
        val syncedComposingCaret = !cancelledComposing &&
            host.isDriverComposing &&
            candidatesStart >= 0 &&
            candidatesEnd > candidatesStart &&
            host.onComposingSelectionUpdated(
                candidatesStart = candidatesStart,
                candidatesEnd = candidatesEnd,
                selStart = newSelStart,
                selEnd = newSelEnd,
            )
        val skipEcho = !cancelledComposing &&
            !syncedComposingCaret &&
            !host.isDriverComposing &&
            host.consumeExpectedSelectionEcho(newSelStart, newSelEnd, candidatesStart, candidatesEnd)
        if (keyboardShown && !skipEcho) {
            if (cancelledComposing || syncedComposingCaret) {
                host.refreshSuggestions()
            } else {
                host.refreshSuggestionsFromSelectionUpdate()
            }
        }
    }

    fun onFinishInputView() {
        if (detectPendingDisplayRotation()) {
            captureRotationSnapshot()
            host.onChineseInputConfigurationChanged()
        }
        keyboardShown = false
        composingSpan.reset()
        host.confirmAuxiliaryTransient()
        host.onChineseInputFinishView()
        host.teardownTransientViewUi()
    }

    fun onBeforeConfigurationChanged() {
        val currentRotation = host.currentDisplayRotation()
        if (currentRotation >= 0) {
            lastDisplayRotation = currentRotation
        }
        host.confirmAuxiliaryTransient()
        captureRotationSnapshot()
        host.onChineseInputConfigurationChanged()
    }

    fun onAfterConfigurationChanged() {
        host.refreshThemeAndCapsuleLayout()
    }

    fun onFinishInput() {
        if (detectPendingDisplayRotation()) {
            captureRotationSnapshot()
            host.onChineseInputConfigurationChanged()
        }
        editorContext = null
        lastViewFieldKey = null
        host.resetSelection()
        composingSpan.reset()
        host.onFinishInputCleanup()
    }

    fun onDestroy() {
        lastDisplayRotation = -1
        clearRotationSnapshot()
    }

    private fun detectPendingDisplayRotation(): Boolean {
        val current = host.currentDisplayRotation()
        if (current < 0) return false
        val previous = lastDisplayRotation
        lastDisplayRotation = current
        return previous >= 0 && previous != current
    }

    private fun captureRotationSnapshot(
        fallbackFieldKey: EditorFieldKey? = null,
        fallbackState: KeyboardUiState? = null,
    ) {
        if (!keyboardShown && pendingUiState != null) {
            // Transient UI (emoji/clipboard/kaomoji) was already torn down in
            // onFinishInputView(); keep the pre-teardown snapshot captured when
            // early rotation was detected.
            scheduleClearRotationSnapshot()
            return
        }
        val state = host.snapshotUiState() ?: fallbackState
        val fieldKey = editorContext?.fieldKey ?: fallbackFieldKey
        if (state != null && fieldKey != null) {
            pendingUiState = state
            pendingFieldKey = fieldKey
            scheduleClearRotationSnapshot()
        } else if (pendingUiState != null) {
            scheduleClearRotationSnapshot()
        } else {
            clearRotationSnapshot()
        }
    }

    private fun restoreRotationSnapshot(fieldKey: EditorFieldKey): KeyboardUiState? {
        val state = pendingUiState ?: return null
        if (pendingFieldKey != fieldKey) {
            clearRotationSnapshot()
            return null
        }
        host.restoreUiState(state)
        // Extend the settle window because one rotation may emit multiple start pairs.
        scheduleClearRotationSnapshot()
        return state
    }

    private fun clearRotationSnapshot() {
        scheduler.removeCallbacks(clearPendingUiState)
        pendingUiState = null
        pendingFieldKey = null
    }

    private fun scheduleClearRotationSnapshot() {
        scheduler.removeCallbacks(clearPendingUiState)
        scheduler.postDelayed(clearPendingUiState, settleMs)
    }
}
