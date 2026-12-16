package com.copydeep.deepkey.ime

/**
 * Tracks whether the host editor has acknowledged our active composing span
 * (shared across Chinese pinyin composing and T9 punctuation cycling).
 *
 * Editors emit transient `candidatesStart = -1` callbacks before acknowledging
 * a newly opened composing span; only once an active span has been observed
 * should a subsequent `(-1, -1)` callback tear down local composing state.
 */
internal class ComposingSpanTracker {

    var observedInEditor: Boolean = false
        private set

    fun reset() {
        observedInEditor = false
    }

    /**
     * Updates observation state from `InputMethodService.onUpdateSelection`.
     * Returns `true` when the editor previously acknowledged our composing
     * span and has now explicitly cleared it (e.g. user tapped elsewhere).
     */
    fun onSelectionUpdate(
        hasLocalComposing: Boolean,
        candidatesStart: Int,
        candidatesEnd: Int,
    ): Boolean {
        if (!hasLocalComposing) {
            observedInEditor = false
            return false
        }
        if (candidatesStart >= 0 && candidatesEnd > candidatesStart) {
            observedInEditor = true
            return false
        }
        if (candidatesStart < 0 && candidatesEnd < 0 && observedInEditor) {
            observedInEditor = false
            return true
        }
        return false
    }
}
