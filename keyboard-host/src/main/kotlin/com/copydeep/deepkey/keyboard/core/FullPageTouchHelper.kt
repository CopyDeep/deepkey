package com.copydeep.deepkey.keyboard.core

import kotlin.math.abs

/**
 * Tracks a single-finger press on a full-page bottom-bar control: latches the
 * pressed target on down, permanently cancels once the finger slides off the
 * target, and commits only if released while still inside the original target.
 */
internal class LatchingControlPress<T : Any> {

    var startedTarget: T? = null
        private set

    var pressedTarget: T? = null
        private set

    val isActive: Boolean get() = startedTarget != null

    fun start(target: T) {
        startedTarget = target
        pressedTarget = target
    }

    /** Returns true if the pressed highlight just cancelled because the finger left [pressedTarget]. */
    fun update(currentHit: T?): Boolean {
        val active = pressedTarget ?: return false
        if (currentHit != active) {
            pressedTarget = null
            return true
        }
        return false
    }

    /** Resolves the committed control on pointer up and resets tracking state. */
    fun finish(currentHit: T?): T? {
        val committed = pressedTarget?.takeIf { it == startedTarget && currentHit == it }
        reset()
        return committed
    }

    fun reset() {
        startedTarget = null
        pressedTarget = null
    }
}

/** Resolved drag axis once pointer travel crosses `moveSlopPx`. */
internal enum class DragAxis {
    NONE,
    HORIZONTAL,
    VERTICAL,
}

/** Arbitrates horizontal vs vertical drag intent once displacement reaches [slopPx]. */
internal fun resolveDragAxis(dx: Float, dy: Float, slopPx: Float): DragAxis {
    val absDx = abs(dx)
    val absDy = abs(dy)
    return when {
        absDy >= slopPx && absDy > absDx -> DragAxis.VERTICAL
        absDx >= slopPx && absDx >= absDy -> DragAxis.HORIZONTAL
        else -> DragAxis.NONE
    }
}
