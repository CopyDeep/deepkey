package com.copydeep.deepkey.keyboard.core

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Pure iOS-style rubber-band overscroll math shared by every continuous
 * scrollable surface (candidate strip, expanded candidate panel, emoji page,
 * and clipboard full-text viewer).
 *
 * Uses the asymptotic curve `y = (x * limit * c) / (limit + c * x)` along with
 * its exact inverse so catching a scroll mid-bounce resumes seamlessly with
 * zero jump. Works identically when content fits in one screen (`maxScroll == 0`).
 */
internal object OverscrollPhysics {

    const val DEFAULT_RESISTANCE = 0.55f
    private const val MAX_UNDAMP_RATIO = 0.98f

    /** Applies asymptotic rubber-band resistance whenever [raw] leaves `[0, maxScroll]`. */
    fun damp(
        raw: Float,
        maxScroll: Float,
        maxOverscrollPx: Float,
        resistance: Float = DEFAULT_RESISTANCE,
    ): Float {
        if (!raw.isFinite()) return 0f
        val safeMax = if (maxScroll.isFinite()) max(0f, maxScroll) else 0f
        if (!maxOverscrollPx.isFinite() || maxOverscrollPx <= 0f ||
            !resistance.isFinite() || resistance <= 0f
        ) {
            return raw.coerceIn(0f, safeMax)
        }
        return when {
            raw < 0f -> -rubberBand(-raw, maxOverscrollPx, resistance)
            raw > safeMax -> safeMax + rubberBand(raw - safeMax, maxOverscrollPx, resistance)
            else -> raw
        }
    }

    /** Exact inverse of [damp], mapping an overscrolled [scroll] back to raw drag coordinates. */
    fun undamp(
        scroll: Float,
        maxScroll: Float,
        maxOverscrollPx: Float,
        resistance: Float = DEFAULT_RESISTANCE,
    ): Float {
        if (!scroll.isFinite()) return 0f
        val safeMax = if (maxScroll.isFinite()) max(0f, maxScroll) else 0f
        if (!maxOverscrollPx.isFinite() || maxOverscrollPx <= 0f ||
            !resistance.isFinite() || resistance <= 0f
        ) {
            return scroll.coerceIn(0f, safeMax)
        }
        return when {
            scroll < 0f -> -inverseRubberBand(-scroll, maxOverscrollPx, resistance)
            scroll > safeMax -> safeMax + inverseRubberBand(scroll - safeMax, maxOverscrollPx, resistance)
            else -> scroll
        }
    }

    private fun rubberBand(delta: Float, limit: Float, c: Float): Float {
        val d = abs(delta)
        return (d * limit * c) / (limit + c * d)
    }

    private fun inverseRubberBand(offset: Float, limit: Float, c: Float): Float {
        val clamped = min(abs(offset), limit * MAX_UNDAMP_RATIO)
        return (clamped * limit) / (c * (limit - clamped))
    }
}
