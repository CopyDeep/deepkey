package com.copydeep.deepkey.keyboard.candidate

import android.view.MotionEvent
import com.copydeep.deepkey.keyboard.KeyboardView
import com.copydeep.deepkey.keyboard.core.FlingScroller
import kotlin.math.abs
import kotlin.math.max

/**
 * Owns touch, vertical scroll/fling, and reveal/collapse animation state for
 * the expanded Chinese / kaomoji candidate grid panel.
 */
internal class ExpandedPanelController(
    private val view: KeyboardView,
    private val onSyncStripScrollOnCollapse: (Float) -> Unit,
    private val onClearExpandTouch: () -> Unit,
) {

    var expanded = false
        private set
    var scrollPx = 0f
        private set
    private var pointer = -1
    var pressedIndex = -1
        private set
    var chevronPressed = false
        private set
    private var startedOnChevron = false
    private var downX = 0f
    private var downY = 0f
    private var scrolled = false
    private var vertical = false

    private val fling = FlingScroller(
        view = view,
        handler = view.handler,
        axis = FlingScroller.Axis.VERTICAL,
        fallbackFrameMs = view.tuning.animation.flingFrameMs,
        gestures = view.tuning.gestures,
        onScrollUpdate = { scroll ->
            scrollPx = scroll
            view.invalidate()
        },
    )

    private val animation = PanelAnimationController(
        durationMs = view.tuning.animation.chinesePanelRevealMs,
        invalidate = view::invalidate,
    )

    val progress: Float get() = animation.progress
    val closing: Boolean get() = animation.closing

    private val layouts: CandidateLayoutStore get() = view.candidateLayouts

    fun forEachActivePointer(action: (Int) -> Boolean): Boolean =
        pointer >= 0 && action(pointer)

    fun handleDown(event: MotionEvent, index: Int, pointerId: Int) {
        if (animation.closing) {
            finishCollapse(syncStripScroll = true)
            return
        }
        if (animation.progress < 1f) animation.finishReveal()
        if (pointer >= 0) return

        val x = event.getX(index)
        val localY = event.getY(index) - view.candidateStripTopPx
        if (localY < 0f || event.getY(index) > view.candidatePanelBottomPx) return
        fling.stop()

        if (chevronHit(x, localY)) {
            pointer = pointerId
            startedOnChevron = true
            chevronPressed = true
            view.invalidate()
            return
        }
        val hit = panelIndexAt(x, localY)
        if (hit < 0 &&
            (localY < view.candidateStripHeightPx || (layouts.panelLayout?.gridRows ?: 0) <= 0)
        ) {
            fling.springBackIfOverscrolled(scrollPx, layouts.maxPanelScroll())
            return
        }

        pointer = pointerId
        pressedIndex = hit
        downX = x
        downY = localY
        scrolled = false
        vertical = false
        fling.startTracking(event)
        view.invalidate()
    }

    fun handleMove(event: MotionEvent) {
        if (pointer < 0) return
        val idx = event.findPointerIndex(pointer)
        if (idx < 0) return

        fling.addMovement(event)
        val x = event.getX(idx)
        val y = event.getY(idx) - view.candidateStripTopPx
        if (startedOnChevron) {
            val pressed = chevronHit(x, y)
            if (pressed != chevronPressed) {
                chevronPressed = pressed
                view.invalidate()
            }
            return
        }

        val dx = x - downX
        val dy = y - downY
        val slop = view.moveSlopPx
        var dirty = false
        if (!scrolled) {
            if (abs(dy) >= slop && abs(dy) > abs(dx)) {
                scrolled = true
                vertical = true
                fling.beginDrag(
                    currentScrollPx = scrollPx,
                    downCoordPx = downY,
                    currentCoordPx = y,
                    slopPx = slop,
                    maxScrollPx = layouts.maxPanelScroll(),
                    viewportSpanPx = viewportHeightPx(),
                )
                if (pressedIndex != -1) {
                    pressedIndex = -1
                    dirty = true
                }
            } else if (abs(dx) >= slop) {
                scrolled = true
                vertical = false
                if (pressedIndex != -1) {
                    pressedIndex = -1
                    dirty = true
                }
            }
        }
        if (scrolled) {
            if (vertical) {
                val nextScroll = fling.dragTo(
                    coordPx = y,
                    maxScrollPx = layouts.maxPanelScroll(),
                    viewportSpanPx = viewportHeightPx(),
                )
                if (nextScroll != scrollPx) {
                    scrollPx = nextScroll
                    dirty = true
                }
            }
        } else {
            val hit = panelIndexAt(x, y)
            val next = if (hit >= 0) hit else -1
            if (next != pressedIndex) {
                pressedIndex = next
                dirty = true
            }
        }
        if (dirty) view.invalidate()
    }

    fun handleUp(event: MotionEvent, pointerId: Int) {
        if (pointerId != pointer) return
        val hitIndex = pressedIndex
        val chevron = chevronPressed
        val wasScrolled = scrolled
        val wasVertical = vertical
        fling.addMovement(event)
        val velocity = fling.dominantAxisVelocity(pointerId)
        resetTouch()
        view.invalidate()

        if (chevron) {
            collapse(animated = true, syncStripScroll = true)
            return
        } else if (!wasScrolled && hitIndex in view.suggestions.indices) {
            val mode = view.stripMode
            val text = view.suggestions[hitIndex]
            collapse(animated = false, syncStripScroll = true)
            view.dispatchStripItemSelected(mode, hitIndex, text)
            return
        }
        if (wasScrolled && wasVertical) {
            fling.endDrag(
                currentScrollPx = scrollPx,
                velocityPxPerSec = velocity,
                maxScrollPx = layouts.maxPanelScroll(),
                viewportSpanPx = viewportHeightPx(),
            )
        } else if (expanded && !animation.closing) {
            fling.springBackIfOverscrolled(scrollPx, layouts.maxPanelScroll())
        }
    }

    fun expand() {
        scrollPx = 0f
        expanded = true
        rebuildLayout()
        onClearExpandTouch()
        resetTouch()
        view.onCandidatePanelExpandedChanged(true)
        animation.reveal()
        view.invalidate()
    }

    fun collapse(animated: Boolean, syncStripScroll: Boolean) {
        if (!expanded) return
        fling.stop()
        if (animated) {
            animation.collapse(animation.progress) { finishCollapse(syncStripScroll = true) }
            return
        }
        finishCollapse(syncStripScroll = syncStripScroll)
    }

    fun finishCollapse(syncStripScroll: Boolean = true) {
        animation.reset()
        expanded = false
        val layout = layouts.panelLayout
        if (syncStripScroll && view.suggestions.isNotEmpty()) {
            val gridRows = layout?.gridRows ?: 0
            if (scrollPx > 0f && gridRows > 0 && layout != null) {
                val topRow = (1 + (scrollPx / view.candidatePanelRowHeightPx).toInt())
                    .coerceIn(1, gridRows)
                val index = layout.rowCells(topRow).firstOrNull()?.index
                if (index != null) {
                    val strip = layouts.stripLayout(view.metrics, view.stripMode, view.suggestions)
                    onSyncStripScrollOnCollapse(
                        strip.scrollForCandidate(index).coerceIn(0f, strip.maxScrollPx),
                    )
                }
            } else {
                onSyncStripScrollOnCollapse(0f)
            }
        } else if (!syncStripScroll) {
            onSyncStripScrollOnCollapse(0f)
        }
        scrollPx = 0f
        layouts.clearPanel()
        onClearExpandTouch()
        resetTouch()
        view.onCandidatePanelExpandedChanged(false)
        view.invalidate()
    }

    fun refreshInPlaceForUpdatedItems() {
        if (animation.closing) animation.finishReveal()
        fling.reset()
        pointer = -1
        startedOnChevron = false
        chevronPressed = false
        scrolled = false
        vertical = false
        scrollPx = 0f
        pressedIndex = -1
        rebuildLayout()
    }

    fun onMetricsChanged() {
        if (!expanded) return
        rebuildLayout()
        scrollPx = scrollPx.coerceIn(0f, layouts.maxPanelScroll())
    }

    fun onDetached() {
        fling.stop()
        animation.reset()
        layouts.clearPanel()
        expanded = false
        scrollPx = 0f
        resetTouch()
    }

    fun stopFling() {
        fling.stop()
    }

    private fun resetTouch() {
        pointer = -1
        pressedIndex = -1
        startedOnChevron = false
        chevronPressed = false
        scrolled = false
        downX = 0f
        downY = 0f
        vertical = false
        fling.recycleTracker()
    }

    private fun rebuildLayout() {
        layouts.rebuildPanel(
            metrics = view.metrics,
            suggestionBarVisible = view.suggestionBarVisible,
            stripMode = view.stripMode,
            suggestions = view.suggestions,
            headerHeightPx = view.candidateStripHeightPx,
            rowHeightPx = view.candidatePanelRowHeightPx,
            panelHeightPx = max(0f, view.candidatePanelBottomPx - view.candidateStripTopPx),
        )
    }

    private fun viewportHeightPx(): Float =
        max(0f, view.candidatePanelBottomPx - view.candidateStripTopPx - view.candidateStripHeightPx)

    private fun panelIndexAt(x: Float, y: Float): Int =
        layouts.panelIndexAt(
            x = x,
            y = y,
            scrollPx = scrollPx,
            suggestionBarVisible = view.suggestionBarVisible,
            stripMode = view.stripMode,
            suggestions = view.suggestions,
        )

    private fun chevronHit(x: Float, y: Float): Boolean =
        layouts.chevronHit(
            x = x,
            y = y,
            expanded = true,
            metrics = view.metrics,
            suggestionBarVisible = view.suggestionBarVisible,
            stripMode = view.stripMode,
            suggestions = view.suggestions,
            barHeightPx = view.candidateStripHeightPx,
        )
}
