package com.copydeep.deepkey.keyboard.core

import android.os.Handler
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.widget.OverScroller
import com.copydeep.deepkey.keyboard.tuning.GestureTuning
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sign

/**
 * Reusable 1D inertial scroller, velocity tracker, and rubber-band drag helper
 * shared by every continuous scroll surface (candidate strip, expanded
 * candidate panel, emoji picker, and clipboard full-text viewer).
 *
 * Combines [OverscrollPhysics] rubber-band dragging with [OverScroller]'s
 * native edge overscroll (`fling(..., overX/overY)`) and `springBack(...)` so
 * all four surfaces share identical zero-jump drag and bounce physics. Frame
 * callbacks use [View.postOnAnimation] when attached and fall back to
 * [handler] when running standalone in instrumentation tests.
 */
internal class FlingScroller(
    private val view: View,
    private val handler: Handler,
    private val axis: Axis,
    private val fallbackFrameMs: Long,
    private val gestures: GestureTuning = GestureTuning(),
    private val onScrollUpdate: (Float) -> Unit,
) {
    enum class Axis { HORIZONTAL, VERTICAL }

    private val scroller = OverScroller(view.context)
    private val minFlingVelocity: Float =
        ViewConfiguration.get(view.context).scaledMinimumFlingVelocity.toFloat()
    private val maxFlingVelocity: Float =
        ViewConfiguration.get(view.context).scaledMaximumFlingVelocity.toFloat()

    private var tracker: VelocityTracker? = null
    private var activeMaxScrollPx = 0f
    private var dragOriginCoordPx = 0f
    private var dragOriginRawScrollPx = 0f

    val isRunning: Boolean get() = !scroller.isFinished

    private val frameRunnable = object : Runnable {
        override fun run() {
            if (!scroller.computeScrollOffset()) return
            val raw = when (axis) {
                Axis.HORIZONTAL -> scroller.currX.toFloat()
                Axis.VERTICAL -> scroller.currY.toFloat()
            }
            val current = if (scroller.isFinished) {
                raw.coerceIn(0f, activeMaxScrollPx)
            } else {
                raw
            }
            onScrollUpdate(current)
            if (!scroller.isFinished) {
                postFrame()
            }
        }
    }

    fun startTracking(event: MotionEvent) {
        recycleTracker()
        tracker = VelocityTracker.obtain().also { it.addMovement(event) }
    }

    fun addMovement(event: MotionEvent) {
        tracker?.addMovement(event)
    }

    /**
     * Computes scroll velocity along [axis] (sign-inverted so positive moves
     * scroll offset forward) for [pointerId], returning `0f` when the gesture
     * velocity is dominated by the perpendicular axis.
     */
    fun dominantAxisVelocity(pointerId: Int): Float {
        val current = tracker ?: return 0f
        current.computeCurrentVelocity(1000, maxFlingVelocity)
        val vx = current.getXVelocity(pointerId)
        val vy = current.getYVelocity(pointerId)
        return when (axis) {
            Axis.HORIZONTAL -> if (abs(vx) > abs(vy)) -vx else 0f
            Axis.VERTICAL -> if (abs(vy) > abs(vx)) -vy else 0f
        }
    }

    fun recycleTracker() {
        tracker?.recycle()
        tracker = null
    }

    /**
     * Captures the rubber-band drag anchor when movement first crosses
     * [slopPx]. Shifting the anchor by `sign(current - down) * slopPx` avoids
     * a 1-slop jump on continuous finger drags while still applying the excess
     * delta immediately on large single-move jumps.
     */
    fun beginDrag(
        currentScrollPx: Float,
        downCoordPx: Float,
        currentCoordPx: Float,
        slopPx: Float,
        maxScrollPx: Float,
        viewportSpanPx: Float,
    ) {
        val delta = currentCoordPx - downCoordPx
        val compensatedSlop = if (slopPx > 0f && abs(delta) >= slopPx) {
            sign(delta) * slopPx
        } else {
            0f
        }
        dragOriginCoordPx = downCoordPx + compensatedSlop
        dragOriginRawScrollPx = OverscrollPhysics.undamp(
            scroll = currentScrollPx,
            maxScroll = maxScrollPx,
            maxOverscrollPx = dragOverscrollPx(viewportSpanPx),
            resistance = gestures.scrollOverscrollResistance,
        )
    }

    /** Maps the latest touch coordinate along [axis] to a damped scroll offset. */
    fun dragTo(
        coordPx: Float,
        maxScrollPx: Float,
        viewportSpanPx: Float,
    ): Float = OverscrollPhysics.damp(
        raw = dragOriginRawScrollPx - (coordPx - dragOriginCoordPx),
        maxScroll = maxScrollPx,
        maxOverscrollPx = dragOverscrollPx(viewportSpanPx),
        resistance = gestures.scrollOverscrollResistance,
    )

    /**
     * Completes a drag release: springs back smoothly if [currentScrollPx] is
     * outside `[0, maxScrollPx]`, otherwise launches an inertial fling with
     * edge overscroll proportional to [viewportSpanPx].
     */
    fun endDrag(
        currentScrollPx: Float,
        velocityPxPerSec: Float,
        maxScrollPx: Float,
        viewportSpanPx: Float,
    ) {
        release(
            currentScrollPx = currentScrollPx,
            velocityPxPerSec = velocityPxPerSec,
            maxScrollPx = maxScrollPx,
            overScrollPx = flingOverscrollPx(viewportSpanPx),
        )
    }

    /** Launches [springBack] only when [currentScrollPx] is outside `[0, maxScrollPx]`. */
    fun springBackIfOverscrolled(currentScrollPx: Float, maxScrollPx: Float) {
        val safeMax = max(0f, maxScrollPx)
        if (currentScrollPx < 0f || currentScrollPx > safeMax) {
            springBack(currentScrollPx, safeMax)
        }
    }

    /**
     * Completes a user scroll release: springs back smoothly if [currentScrollPx]
     * is outside `[0, maxScrollPx]`, otherwise launches an inertial fling with
     * optional edge overscroll [overScrollPx].
     */
    fun release(
        currentScrollPx: Float,
        velocityPxPerSec: Float,
        maxScrollPx: Float,
        overScrollPx: Float = 0f,
    ) {
        val safeMax = max(0f, maxScrollPx)
        if (currentScrollPx < 0f || currentScrollPx > safeMax) {
            springBack(currentScrollPx, safeMax)
        } else {
            fling(currentScrollPx, velocityPxPerSec, safeMax, overScrollPx)
        }
    }

    /** Springs an overscrolled [currentScrollPx] smoothly back into `[0, maxScrollPx]`. */
    fun springBack(currentScrollPx: Float, maxScrollPx: Float) {
        val safeMax = max(0f, maxScrollPx)
        val clamped = currentScrollPx.coerceIn(0f, safeMax)
        stop()
        activeMaxScrollPx = safeMax
        val start = currentScrollPx.roundToInt()
        val limit = safeMax.roundToInt()
        val started = when (axis) {
            Axis.HORIZONTAL -> scroller.springBack(start, 0, 0, limit, 0, 0)
            Axis.VERTICAL -> scroller.springBack(0, start, 0, 0, 0, limit)
        }
        if (started) {
            postFrame()
        } else if (currentScrollPx != clamped) {
            onScrollUpdate(clamped)
        }
    }

    /** Starts a 1D fling in `[0, maxScrollPx]` with optional edge bounce [overScrollPx]. */
    fun fling(
        currentScrollPx: Float,
        velocityPxPerSec: Float,
        maxScrollPx: Float,
        overScrollPx: Float = 0f,
    ) {
        stop()
        val safeMax = max(0f, maxScrollPx)
        if (safeMax <= 0f || abs(velocityPxPerSec) < minFlingVelocity) return
        val limit = safeMax.roundToInt()
        val maxVel = maxFlingVelocity.toInt()
        val vel = velocityPxPerSec.toInt().coerceIn(-maxVel, maxVel)
        val start = currentScrollPx.roundToInt().coerceIn(0, limit)
        val over = max(0, overScrollPx.roundToInt())
        activeMaxScrollPx = safeMax
        when (axis) {
            Axis.HORIZONTAL -> scroller.fling(start, 0, vel, 0, 0, limit, 0, 0, over, 0)
            Axis.VERTICAL -> scroller.fling(0, start, 0, vel, 0, 0, 0, limit, 0, over)
        }
        postFrame()
    }

    fun stop() {
        view.removeCallbacks(frameRunnable)
        handler.removeCallbacks(frameRunnable)
        if (!scroller.isFinished) scroller.forceFinished(true)
    }

    fun reset() {
        stop()
        recycleTracker()
    }

    private fun dragOverscrollPx(viewportSpanPx: Float): Float =
        max(0f, viewportSpanPx) * gestures.scrollDragOverscrollFraction

    private fun flingOverscrollPx(viewportSpanPx: Float): Float =
        max(0f, viewportSpanPx) * gestures.scrollFlingOverscrollFraction

    private fun postFrame() {
        if (view.isAttachedToWindow) {
            view.postOnAnimation(frameRunnable)
        } else {
            handler.postDelayed(frameRunnable, fallbackFrameMs)
        }
    }
}
