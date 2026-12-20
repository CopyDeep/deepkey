package com.copydeep.deepkey.keyboard.gesture

import com.copydeep.deepkey.keyboard.tuning.GestureTuning
import kotlin.math.abs
import kotlin.math.max

/**
 * Space-bar trackpad: hold Space for [GestureTuning.longPressMs], then move
 * the finger to step the cursor left/right. The host owns the visual fade and
 * the actual cursor movement.
 */
class SpaceTrackpadController(
    private val host: Host,
    private val tuning: GestureTuning = GestureTuning(),
) {

    interface Host {
        /** Pixels of horizontal movement per cursor step. */
        val stepPx: Float

        fun postDelayed(runnable: Runnable, delayMs: Long)
        fun removeCallbacks(runnable: Runnable)
        fun setActive(active: Boolean)
        fun moveCursor(direction: Int)
        fun beginSelection() {}
        fun moveSelection(direction: Int) {}
        fun endSelection() {}
        fun onLongPressDictation()
        fun onDictationReleased()
        fun feedback()
        fun invalidate()
    }

    private var pointerId = -1
    private var active = false
    private var lastX = 0f
    private var accumulated = 0f
    private var longPress: Runnable? = null
    private var dictationTimer: Runnable? = null
    private var voiceAnchorX = 0f
    private var dictationTriggered = false
    private var selectionPointerId = -1
    private var selectionActive = false

    val isActive: Boolean get() = active

    val activePointerId: Int get() = pointerId

    /** True after the longer hold has started voice and until the finger lifts. */
    val isDictationGestureActive: Boolean get() = dictationTriggered
    val selectionPointer: Int get() = selectionPointerId
    val isSelectionActive: Boolean get() = selectionActive

    fun isDictationGesture(pointerId: Int): Boolean =
        pointerId == this.pointerId && dictationTriggered

    fun start(pointerId: Int, x: Float) {
        cancel()
        if (!x.isFinite()) return
        this.pointerId = pointerId
        lastX = x
        voiceAnchorX = x
        accumulated = 0f
        dictationTriggered = false
        val runnable = Runnable {
            if (this.pointerId == pointerId) {
                active = true
                voiceAnchorX = lastX
                host.setActive(true)
                host.feedback()
                host.invalidate()
                val dictation = Runnable {
                    if (this.pointerId == pointerId && active && !dictationTriggered) {
                        active = false
                        dictationTriggered = true
                        dictationTimer = null
                        host.setActive(false)
                        host.onLongPressDictation()
                        host.invalidate()
                    }
                }
                dictationTimer = dictation
                host.postDelayed(dictation, tuning.spaceDictationExtraMs)
            }
        }
        longPress = runnable
        host.postDelayed(runnable, tuning.longPressMs)
    }

    fun beginSelection(pointerId: Int) {
        if (!active || pointerId == this.pointerId) return
        selectionPointerId = pointerId
        if (!selectionActive) {
            selectionActive = true
            host.beginSelection()
            host.feedback()
            host.invalidate()
        }
    }

    fun endSelection(pointerId: Int) {
        if (pointerId != selectionPointerId) return
        selectionPointerId = -1
        if (selectionActive) {
            selectionActive = false
            host.endSelection()
            host.invalidate()
        }
    }

    fun move(x: Float) {
        if (pointerId < 0 || !x.isFinite()) return
        if (dictationTriggered) return
        val dx = x - lastX
        lastX = x
        if (!active || !dx.isFinite()) return
        if (kotlin.math.abs(x - voiceAnchorX) >= max(1f, host.stepPx * 0.5f)) {
            cancelDictationTimer()
        }
        accumulated += dx
        if (!accumulated.isFinite()) {
            accumulated = 0f
            return
        }
        val rawStep = host.stepPx
        val threshold = if (rawStep.isFinite()) max(1f, rawStep) else 1f
        while (abs(accumulated) >= threshold) {
            val direction = if (accumulated > 0f) 1 else -1
            if (selectionActive) host.moveSelection(direction) else host.moveCursor(direction)
            accumulated -= direction * threshold
        }
    }

    private fun cancelDictationTimer() {
        dictationTimer?.let(host::removeCallbacks)
        dictationTimer = null
    }

    fun cancel(notifyDeactivated: Boolean = true) {
        val wasActive = active
        val wasDictation = dictationTriggered
        longPress?.let(host::removeCallbacks)
        longPress = null
        cancelDictationTimer()
        pointerId = -1
        active = false
        dictationTriggered = false
        selectionPointerId = -1
        if (selectionActive) {
            selectionActive = false
            host.endSelection()
        }
        accumulated = 0f
        if (wasActive && notifyDeactivated) host.setActive(false)
        if (wasDictation) host.onDictationReleased()
        host.invalidate()
    }
}
