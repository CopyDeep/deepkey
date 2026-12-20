package com.copydeep.deepkey.keyboard.candidate

import android.view.MotionEvent
import com.copydeep.deepkey.keyboard.core.FlingScroller
import kotlin.math.abs
import kotlin.math.max

/**
 * Owns touch, vertical scroll/fling, and reveal/collapse animation state for
 * the expanded Chinese / kaomoji candidate grid panel.
 */
internal class ExpandedPanelController(
    private val host: CandidateHost,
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
        view = host.hostView,
        handler = host.handler,
        axis = FlingScroller.Axis.VERTICAL,
        fallbackFrameMs = host.tuning.animation.flingFrameMs,
        gestures = host.tuning.gestures,
        onScrollUpdate = { scroll ->
            scrollPx = scroll
            host.invalidate()
        },
    )

    private val animation = PanelAnimationController(
        durationMs = host.tuning.animation.chinesePanelRevealMs,
        invalidate = host::invalidate,
    )

    val progress: Float get() = animation.progress
    val closing: Boolean get() = animation.closing

    private val layouts: CandidateLayoutStore get() = host.candidateLayouts

    fun forEachActivePointer(action: (Int) -> Boolean): Boolean =
        pointer >= 0 && action(pointer)

    fun handleDown(event: MotionEvent, index: Int, pointerId: Int) {
        if (animation.progress < 1f) animation.finishReveal()
        if (pointer >= 0) return

        val x = event.getX(index)
        val localY = event.getY(index) - host.candidateStripTopPx
        if (localY < 0f || event.getY(index) > host.candidatePanelBottomPx) return
        fling.stop()

        if (chevronHit(x, localY)) {
            pointer = pointerId
            startedOnChevron = true
            chevronPressed = true
            host.invalidate()
            return
        }
        val hit = panelIndexAt(x, localY)
        if (hit < 0 &&
            (localY < host.candidateStripHeightPx || (layouts.panelLayout?.gridRows ?: 0) <= 0)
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
        host.invalidate()
    }

    fun handleMove(event: MotionEvent) {
        if (pointer < 0) return
        val idx = event.findPointerIndex(pointer)
        if (idx < 0) return

        fling.addMovement(event)
        val x = event.getX(idx)
        val y = event.getY(idx) - host.candidateStripTopPx
        if (startedOnChevron) {
            val pressed = chevronHit(x, y)
            if (pressed != chevronPressed) {
                chevronPressed = pressed
                host.invalidate()
            }
            return
        }

        val dx = x - downX
        val dy = y - downY
        val slop = host.moveSlopPx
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
        if (dirty) host.invalidate()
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
        host.invalidate()

        if (chevron) {
            collapse(animated = true, syncStripScroll = true)
            return
        } else if (!wasScrolled && hitIndex in host.suggestions.indices) {
            val mode = host.stripMode
            val text = host.suggestions[hitIndex]
            collapse(animated = false, syncStripScroll = true)
            host.dispatchStripItemSelected(mode, hitIndex, text)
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
        host.onCandidatePanelExpandedChanged(true)
        animation.reveal()
        host.invalidate()
    }

    fun collapse(animated: Boolean, syncStripScroll: Boolean) {
        if (!expanded) return
        fling.stop()
        if (animated) {
            animation.collapse(animation.progress) { finishCollapse(syncStripScroll = syncStripScroll) }
            return
        }
        finishCollapse(syncStripScroll = syncStripScroll)
    }

    fun finishCollapse(syncStripScroll: Boolean = true) {
        animation.reset()
        expanded = false
        val layout = layouts.panelLayout
        if (syncStripScroll && host.suggestions.isNotEmpty()) {
            val gridRows = layout?.gridRows ?: 0
            if (scrollPx > 0f && gridRows > 0 && layout != null) {
                val topRow = (1 + (scrollPx / host.candidatePanelRowHeightPx).toInt())
                    .coerceIn(1, gridRows)
                val index = layout.rowCells(topRow).firstOrNull()?.index
                if (index != null) {
                    val strip = layouts.stripLayout(host.metrics, host.stripMode, host.suggestions)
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
        host.onCandidatePanelExpandedChanged(false)
        host.invalidate()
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
            metrics = host.metrics,
            suggestionBarVisible = host.suggestionBarVisible,
            stripMode = host.stripMode,
            suggestions = host.suggestions,
            headerHeightPx = host.candidateStripHeightPx,
            rowHeightPx = host.candidatePanelRowHeightPx,
            panelHeightPx = max(0f, host.candidatePanelBottomPx - host.candidateStripTopPx),
        )
    }

    private fun viewportHeightPx(): Float =
        max(0f, host.candidatePanelBottomPx - host.candidateStripTopPx - host.candidateStripHeightPx)

    private fun panelIndexAt(x: Float, y: Float): Int =
        layouts.panelIndexAt(
            x = x,
            y = y,
            scrollPx = scrollPx,
            suggestionBarVisible = host.suggestionBarVisible,
            stripMode = host.stripMode,
            suggestions = host.suggestions,
        )

    private fun chevronHit(x: Float, y: Float): Boolean =
        layouts.chevronHit(
            x = x,
            y = y,
            expanded = true,
            metrics = host.metrics,
            suggestionBarVisible = host.suggestionBarVisible,
            stripMode = host.stripMode,
            suggestions = host.suggestions,
            barHeightPx = host.candidateStripHeightPx,
        )
}
