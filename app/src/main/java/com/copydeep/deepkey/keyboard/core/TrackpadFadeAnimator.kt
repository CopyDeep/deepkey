package com.copydeep.deepkey.keyboard.core

import android.view.animation.AccelerateDecelerateInterpolator
import com.copydeep.deepkey.keyboard.candidate.PanelAnimationController

/**
 * Smoothly animates key-cap dimming while the spacebar trackpad is active,
 * mirroring [PanelAnimationController].
 */
internal class TrackpadFadeAnimator(
    private val durationMs: Long,
    private val invalidate: () -> Unit,
) {
    var progress: Float = 0f
        private set

    private val animator = FloatValueAnimator(
        interpolator = AccelerateDecelerateInterpolator(),
        snapEpsilon = FloatValueAnimator.NORMALIZED_EPSILON,
    )

    fun animateTo(target: Float) {
        if (progress == target) {
            animator.cancel()
            return
        }
        animator.animate(
            from = progress,
            to = target,
            durationMs = durationMs,
            onUpdate = { value ->
                progress = value
                invalidate()
            },
        )
    }

    fun reset() {
        animator.cancel()
        progress = 0f
    }
}
