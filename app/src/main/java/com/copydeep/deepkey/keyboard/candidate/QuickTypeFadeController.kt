package com.copydeep.deepkey.keyboard.candidate

import com.copydeep.deepkey.keyboard.core.FloatValueAnimator

/**
 * Coordinates the short crossfade applied to English QuickType suggestion slots
 * when suggestions change from picking a suggestion, typing, spacing, or
 * deleting.
 *
 * Matches iOS 18's strip rhythm:
 *  - Picking a suggestion snaps the tapped slot and crossfades other changed slots.
 *  - Continuous typing/deleting inside a literal token snaps slot 0 (`“...”`) to
 *    avoid ghosting while crossfading changed completion slots.
 *  - Crossing a word boundary (literal ↔ predictions, or predictions ↔ predictions)
 *    crossfades every changed slot.
 *  - Unchanged slots stay completely still; mid-fade interruptions carry each
 *    slot's exact current opacity so fast typing or repeat-delete never flickers.
 */
internal class QuickTypeFadeController(
    private val selectionDurationMs: Long,
    private val typingDurationMs: Long = selectionDurationMs,
    private val invalidate: () -> Unit,
    private val runAnimation: (
        durationMs: Long,
        onUpdate: (Float) -> Unit,
        onEnd: () -> Unit,
    ) -> Unit,
    private val cancelAnimation: () -> Unit,
) {
    constructor(
        selectionDurationMs: Long,
        typingDurationMs: Long = selectionDurationMs,
        invalidate: () -> Unit,
        animator: FloatValueAnimator = FloatValueAnimator(
            snapEpsilon = FloatValueAnimator.NORMALIZED_EPSILON,
        ),
    ) : this(
        selectionDurationMs = selectionDurationMs,
        typingDurationMs = typingDurationMs,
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
    private var suppressNext = false

    var previousSuggestions: List<String> = emptyList()
        private set

    /** Starting alpha per slot for [previousSuggestions] when interrupting an active fade. */
    val previousStartAlphas: FloatArray = FloatArray(SLOT_COUNT) { 1f }

    /** Slot index that should snap immediately without fading, or -1. */
    var snappedSlot: Int = -1
        private set

    /** Crossfade progress in `[0f, 1f]`; `1f` means idle (no active transition). */
    var progress: Float = 1f
        private set

    val isActive: Boolean get() = progress < 1f && previousSuggestions.isNotEmpty()

    /** Arms a pending crossfade right before committing the suggestion at [slotIndex]. */
    fun armSelection(slotIndex: Int, currentSuggestions: List<String>) {
        if (slotIndex !in 0 until SLOT_COUNT || currentSuggestions.isEmpty()) {
            clearArm()
            return
        }
        armedSlot = slotIndex
        armedPrevious = currentSuggestions.toList()
        suppressNext = false
    }

    /** Clears any unconsumed arm without interrupting an already-running crossfade. */
    fun clearArm() {
        armedSlot = -1
        armedPrevious = emptyList()
    }

    /** Skips the fade on the next unarmed suggestion update (e.g. trackpad release). */
    fun suppressNextTransition() {
        suppressNext = true
    }

    /** Clears a pending suppression when the refreshed list already matches the strip. */
    fun consumeSuppression() {
        suppressNext = false
    }

    /** Called when QuickType suggestions replace [previousSuggestionsList] with [nextSuggestions]. */
    fun onSuggestionsChanged(
        previousSuggestionsList: List<String>,
        nextSuggestions: List<String>,
    ) {
        val slot = armedSlot
        val armedPrev = armedPrevious
        val suppressed = suppressNext
        clearArm()
        suppressNext = false

        if (nextSuggestions.isEmpty()) {
            cancelRunning()
            return
        }

        val isSelection = slot >= 0
        if (!isSelection && (suppressed || previousSuggestionsList.isEmpty())) {
            cancelRunning()
            return
        }

        val basePrevious = if (isSelection) armedPrev else previousSuggestionsList
        val duration = if (isSelection) selectionDurationMs else typingDurationMs
        if (duration <= 0L || basePrevious.isEmpty()) {
            cancelRunning()
            return
        }

        val nextSnapped = when {
            isSelection -> slot
            isLiteralSlot(basePrevious.firstOrNull()) && isLiteralSlot(nextSuggestions.firstOrNull()) -> 0
            else -> -1
        }

        val hasAnimatedSlot = (0 until SLOT_COUNT).any { i ->
            i != nextSnapped && basePrevious.getOrNull(i) != nextSuggestions.getOrNull(i)
        }
        if (!hasAnimatedSlot) {
            // If only the literal slot (slot 0) updated while completion slots
            // are still mid-fade toward identical targets, let that fade finish
            // smoothly instead of snapping them abruptly to full opacity.
            if (isActive && !isSelection && nextSnapped == 0) {
                snappedSlot = 0
                return
            }
            cancelRunning()
            return
        }

        // Preserve each slot's exact visible opacity if interrupting an active fade.
        val wasActive = isActive
        val oldProgress = progress
        val oldPrev = previousSuggestions
        val oldSnapped = snappedSlot
        for (i in 0 until SLOT_COUNT) {
            val wasFadingIn = wasActive &&
                i != oldSnapped &&
                oldPrev.getOrNull(i) != basePrevious.getOrNull(i)
            previousStartAlphas[i] = if (wasFadingIn) oldProgress else 1f
        }

        cancelAnimation()
        previousSuggestions = basePrevious.toList()
        snappedSlot = nextSnapped
        progress = 0f
        runAnimation(
            duration,
            { value ->
                progress = value.coerceIn(0f, 1f)
                invalidate()
            },
            {
                previousSuggestions = emptyList()
                previousStartAlphas.fill(1f)
                snappedSlot = -1
                progress = 1f
                invalidate()
            },
        )
    }

    /** Immediately cancels any running transition, wipes cached text, and suppresses the next snap-in. */
    fun reset() {
        clearArm()
        cancelRunning()
        suppressNext = true
    }

    private fun cancelRunning() {
        cancelAnimation()
        previousSuggestions = emptyList()
        previousStartAlphas.fill(1f)
        snappedSlot = -1
        progress = 1f
    }

    private companion object {
        const val SLOT_COUNT = 3

        fun isLiteralSlot(label: String?): Boolean =
            label != null && label.length >= 2 && label.first() == '“' && label.last() == '”'
    }
}
