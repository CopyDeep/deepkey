package com.copydeep.deepkey.keyboard.core

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.TimeInterpolator
import android.animation.ValueAnimator
import android.view.animation.DecelerateInterpolator
import com.copydeep.deepkey.keyboard.candidate.PanelAnimationController
import com.copydeep.deepkey.keyboard.candidate.QuickTypeFadeController
import com.copydeep.deepkey.keyboard.clipboard.ClipboardPageController
import kotlin.math.abs

/**
 * Reusable single-slot float animator with identity-guarded update/end
 * callbacks, shared across pixel-based settles ([ClipboardPageController]) and
 * normalized `[0, 1]` transitions ([QuickTypeFadeController],
 * [TrackpadFadeAnimator], [PanelAnimationController]).
 */
internal class FloatValueAnimator(
    private val interpolator: TimeInterpolator = DecelerateInterpolator(),
    private val snapEpsilon: Float = PIXEL_EPSILON,
) {

    private var animator: ValueAnimator? = null

    fun cancel() {
        val current = animator ?: return
        animator = null
        current.cancel()
    }

    fun animate(
        from: Float,
        to: Float,
        durationMs: Long,
        onUpdate: (Float) -> Unit,
        onEnd: () -> Unit = {},
    ) {
        cancel()
        if (durationMs <= 0L || abs(from - to) < snapEpsilon) {
            onUpdate(to)
            onEnd()
            return
        }
        val created = ValueAnimator.ofFloat(from, to).apply {
            duration = durationMs
            interpolator = this@FloatValueAnimator.interpolator
            addUpdateListener {
                if (animator !== it) return@addUpdateListener
                onUpdate(it.animatedValue as Float)
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    if (animator !== animation) return
                    animator = null
                    onEnd()
                }
            })
        }
        // Assign before starting so synchronous updates/end callbacks (e.g.
        // animator_duration_scale == 0) see the active animator reference.
        animator = created
        created.start()
    }

    companion object {
        /** Half-pixel snap threshold for scroll/offset settles. */
        const val PIXEL_EPSILON = 0.5f

        /** Epsilon for normalized `[0, 1]` alpha/progress transitions. */
        const val NORMALIZED_EPSILON = 0.001f
    }
}
