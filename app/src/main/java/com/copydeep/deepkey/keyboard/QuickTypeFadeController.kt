package com.copydeep.deepkey.keyboard

/**
 * Coordinates the short crossfade applied to non-tapped English QuickType
 * suggestion slots after the user selects a suggestion.
 *
 * Matches iOS 18's confirmation rhythm:
 *  - The tapped slot snaps immediately to the new word.
 *  - Unchanged slots stay completely still.
 *  - Other changed slots crossfade cleanly from old to new text.
 */
internal class QuickTypeFadeController(
    private val durationMs: Long,
    private val invalidate: () -> Unit,
    private val runAnimation: (
        durationMs: Long,
        onUpdate: (Float) -> Unit,
        onEnd: () -> Unit,
    ) -> Unit,
    private val cancelAnimation: () -> Unit,
) {
    constructor(
        durationMs: Long,
        invalidate: () -> Unit,
        animator: FloatValueAnimator = FloatValueAnimator(
            snapEpsilon = FloatValueAnimator.NORMALIZED_EPSILON,
        ),
    ) : this(
        durationMs = durationMs,
        invalidate = invalidate,
        runAnimation = { duration, onUpdate, onEnd ->
            animator.animate(
                from = 0f,
                to = 1f,
                durationMs = duration,
                onUpdate = onUpdate,
                onEnd = onEnd,
            )
        },
        cancelAnimation = animator::cancel,
    )

    private var armedSlot = -1
    private var armedPrevious: List<String> = emptyList()

    var previousSuggestions: List<String> = emptyList()
        private set

    /** Slot index that should snap immediately without fading, or -1. */
    var snappedSlot: Int = -1
        private set

    /** Crossfade progress in `[0f, 1f]`; `1f` means idle (no active transition). */
    var progress: Float = 1f
        private set

    val isActive: Boolean get() = progress < 1f && previousSuggestions.isNotEmpty()

    /** Arms a pending crossfade right before committing the suggestion at [slotIndex]. */
    fun armSelection(slotIndex: Int, currentSuggestions: List<String>) {
        if (slotIndex !in 0..2 || currentSuggestions.isEmpty()) {
            clearArm()
            return
        }
        armedSlot = slotIndex
        armedPrevious = currentSuggestions.toList()
    }

    /** Clears any unconsumed arm without interrupting an already-running crossfade. */
    fun clearArm() {
        armedSlot = -1
        armedPrevious = emptyList()
    }

    /** Called when QuickType suggestions replace the previous list. */
    fun onSuggestionsChanged(nextSuggestions: List<String>) {
        val slot = armedSlot
        val previous = armedPrevious
        clearArm()
        if (slot < 0 || durationMs <= 0L || nextSuggestions.isEmpty()) {
            cancelRunning()
            return
        }
        val hasAnimatedSlot = (0..2).any { i ->
            i != slot && previous.getOrNull(i) != nextSuggestions.getOrNull(i)
        }
        if (!hasAnimatedSlot) {
            cancelRunning()
            return
        }
        cancelAnimation()
        previousSuggestions = previous
        snappedSlot = slot
        progress = 0f
        runAnimation(
            durationMs,
            { value ->
                progress = value.coerceIn(0f, 1f)
                invalidate()
            },
            {
                previousSuggestions = emptyList()
                snappedSlot = -1
                progress = 1f
                invalidate()
            },
        )
    }

    /** Immediately cancels any running transition and wipes cached suggestions. */
    fun reset() {
        clearArm()
        cancelRunning()
    }

    private fun cancelRunning() {
        cancelAnimation()
        previousSuggestions = emptyList()
        snappedSlot = -1
        progress = 1f
    }
}
