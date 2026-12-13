package com.copydeep.deepkey.keyboard.candidate

import android.view.animation.AccelerateDecelerateInterpolator
import com.copydeep.deepkey.keyboard.core.FloatValueAnimator

/**
 * Expand/collapse timing for the Chinese candidate grid.
 *
 * The controller owns only animation progress; the candidate touch controller
 * owns geometry, scroll and panel state. A collapse finishes asynchronously on
 * the main thread when the animator ends, so the caller supplies [onFinished].
 */
internal class PanelAnimationController(
    private val durationMs: Long,
    private val invalidate: () -> Unit,
) {

    var progress: Float = 1f
        private set

    var closing: Boolean = false
        private set

    private val animator = FloatValueAnimator(
        interpolator = AccelerateDecelerateInterpolator(),
        snapEpsilon = FloatValueAnimator.NORMALIZED_EPSILON,
    )

    fun reveal() {
        animator.cancel()
        closing = false
        progress = 0f
        invalidate()
        animator.animate(
            from = 0f,
            to = 1f,
            durationMs = durationMs,
            onUpdate = { value ->
                progress = value
                invalidate()
            },
        )
    }

    fun finishReveal() {
        animator.cancel()
        closing = false
        progress = 1f
        invalidate()
    }

    fun reset() {
        animator.cancel()
        closing = false
        progress = 1f
    }

    fun collapse(fromProgress: Float, onFinished: () -> Unit) {
        animator.cancel()
        closing = true
        invalidate()
        animator.animate(
            from = fromProgress,
            to = 0f,
            durationMs = durationMs,
            onUpdate = { value ->
                progress = value
                invalidate()
            },
            onEnd = onFinished,
        )
    }

    fun cancel() {
        animator.cancel()
    }
}
