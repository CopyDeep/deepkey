package com.copydeep.deepkey.packs.zht9

import android.graphics.RectF
import android.os.Handler
import android.view.MotionEvent
import android.view.View
import com.copydeep.deepkey.keyboard.KeyboardMetrics
import com.copydeep.deepkey.keyboard.candidate.ChinesePanelLayout
import com.copydeep.deepkey.keyboard.candidate.StripMode
import com.copydeep.deepkey.keyboard.core.FlingScroller
import com.copydeep.deepkey.keyboard.gesture.GesturePolicy
import com.copydeep.deepkey.keyboard.gesture.PlaneSwitchController
import com.copydeep.deepkey.keyboard.theme.KeyboardPaints
import com.copydeep.deepkey.keyboard.tuning.KeyboardTuning
import kotlin.math.abs
import kotlin.math.max

/**
 * Owns layout caching, vertical fling scrolling, and touch hit-testing for the
 * landscape Chinese T9 middle-left rounded panel (4-row candidate grid + 4-row
 * vertical pinyin column).
 *
 * Reuses [ChinesePanelLayout] (`stickyHeader = false`) for flexible candidate
 * wrapping/truncation and [FlingScroller] for rubber-band vertical inertial
 * scrolling in both columns.
 */
internal class T9LandscapePanelController(
    view: View,
    handler: Handler,
    tuning: KeyboardTuning,
    private val paints: KeyboardPaints,
    private val invalidate: () -> Unit,
) {

    private enum class Zone { CANDIDATES, PINYIN }

    private inner class VerticalColumn(
        view: View,
        handler: Handler,
        tuning: KeyboardTuning,
    ) {
        var scrollPx: Float = 0f
        var pressedIndex: Int = -1
        val fling = FlingScroller(
            view = view,
            handler = handler,
            axis = FlingScroller.Axis.VERTICAL,
            fallbackFrameMs = tuning.animation.flingFrameMs,
            gestures = tuning.gestures,
            onScrollUpdate = { scroll ->
                scrollPx = scroll
                invalidate()
            },
        )
    }

    private val candidateCol = VerticalColumn(view, handler, tuning)
    private val pinyinCol = VerticalColumn(view, handler, tuning)

    val candidateScrollPx: Float get() = candidateCol.scrollPx
    val pinyinScrollPx: Float get() = pinyinCol.scrollPx
    val pressedCandidateIndex: Int get() = candidateCol.pressedIndex
    val pressedPinyinIndex: Int get() = pinyinCol.pressedIndex

    private var cachedLayout: ChinesePanelLayout? = null
    val cachedCandidateLayout: ChinesePanelLayout? get() = cachedLayout
    private var cachedCandidates: List<String> = emptyList()
    private var cachedStripMode: StripMode = StripMode.CHINESE
    private var cachedPanel: T9LandscapePanelMetrics? = null
    private var lastPinyinMaxScrollPx: Float = 0f

    var activePointerId: Int = -1
        private set
    private var activeZone: Zone? = null
    private var downX = 0f
    private var downY = 0f
    private var scrolled = false
    private var tapCancelled = false

    fun onCandidatesChanged() {
        candidateCol.fling.reset()
        candidateCol.scrollPx = 0f
        candidateCol.pressedIndex = -1
        cachedLayout = null
        if (activeZone == Zone.CANDIDATES) {
            clearTouchState()
        }
    }

    fun onPinyinOptionsChanged(
        optionsChanged: Boolean,
        selectedIndex: Int,
        optionCount: Int,
        panel: T9LandscapePanelMetrics?,
    ) {
        if (panel != null) {
            lastPinyinMaxScrollPx = maxPinyinScrollPx(optionCount, panel.rowHeightPx, panel.heightPx)
        }
        if (optionsChanged) {
            pinyinCol.fling.reset()
            pinyinCol.scrollPx = 0f
            pinyinCol.pressedIndex = -1
            if (activeZone == Zone.PINYIN) {
                clearTouchState()
            }
        }
        if (panel != null && selectedIndex in 0 until optionCount) {
            // Stop any active inertia fling so it cannot overwrite the auto-scroll
            // back off-screen on the next animation frame.
            pinyinCol.fling.reset()
            pinyinCol.scrollPx = scrollPinyinToEnsureVisible(
                index = selectedIndex,
                optionCount = optionCount,
                rowHeightPx = panel.rowHeightPx,
                viewportHeightPx = panel.heightPx,
                currentScrollPx = pinyinCol.scrollPx,
            )
        }
    }

    fun onMetricsChanged(panel: T9LandscapePanelMetrics?, pinyinOptionCount: Int = 0) {
        candidateCol.fling.reset()
        pinyinCol.fling.reset()
        cachedLayout = null
        lastPinyinMaxScrollPx = if (panel != null) {
            maxPinyinScrollPx(pinyinOptionCount, panel.rowHeightPx, panel.heightPx)
        } else {
            0f
        }
        candidateCol.scrollPx = 0f
        pinyinCol.scrollPx = pinyinCol.scrollPx.coerceIn(0f, lastPinyinMaxScrollPx)
    }

    fun cancel() {
        candidateCol.fling.reset()
        pinyinCol.fling.reset()
        val maxCand = cachedLayout?.maxScrollPx ?: 0f
        val clampedCand = candidateCol.scrollPx.coerceIn(0f, maxCand)
        val clampedPinyin = pinyinCol.scrollPx.coerceIn(0f, lastPinyinMaxScrollPx)
        val scrollClamped = clampedCand != candidateCol.scrollPx || clampedPinyin != pinyinCol.scrollPx
        candidateCol.scrollPx = clampedCand
        pinyinCol.scrollPx = clampedPinyin
        val dirty = scrollClamped || candidateCol.pressedIndex != -1 || pinyinCol.pressedIndex != -1 || activePointerId != -1
        candidateCol.pressedIndex = -1
        pinyinCol.pressedIndex = -1
        clearTouchState()
        if (dirty) invalidate()
    }

    fun resetForEditor() {
        cancel()
        candidateCol.scrollPx = 0f
        pinyinCol.scrollPx = 0f
        lastPinyinMaxScrollPx = 0f
        cachedLayout = null
    }

    fun onDetached() {
        candidateCol.fling.reset()
        pinyinCol.fling.reset()
        val maxCand = cachedLayout?.maxScrollPx ?: 0f
        candidateCol.scrollPx = candidateCol.scrollPx.coerceIn(0f, maxCand)
        pinyinCol.scrollPx = pinyinCol.scrollPx.coerceIn(0f, lastPinyinMaxScrollPx)
        clearTouchState()
        candidateCol.pressedIndex = -1
        pinyinCol.pressedIndex = -1
    }

    fun candidateLayoutFor(
        panel: T9LandscapePanelMetrics,
        metrics: KeyboardMetrics,
        stripMode: StripMode,
        candidates: List<String>,
    ): ChinesePanelLayout? {
        if (candidates.isEmpty()) {
            cachedLayout = null
            return null
        }
        val existing = cachedLayout
        if (existing != null &&
            cachedPanel == panel &&
            cachedStripMode == stripMode &&
            cachedCandidates == candidates
        ) {
            return existing
        }
        paints.text.typeface = paints.typefaceCandidate
        paints.text.textSize = panel.candidateFontSizePx
        val columns = if (stripMode == StripMode.KAOMOJI) {
            T9Metrics.LANDSCAPE_PANEL_KAOMOJI_COLUMNS
        } else {
            T9Metrics.LANDSCAPE_PANEL_CANDIDATE_COLUMNS
        }
        val panelSpec = metrics.panel.copy(
            rowHeightPx = panel.rowHeightPx,
            columns = columns,
            leftInsetPx = 0f,
            contentInsetPx = 0f,
            itemGapPx = 0f,
            cellPaddingPx = panel.candidateCellPaddingPx,
            textInsetPx = panel.candidateTextInsetPx,
            dividerWidthPx = panel.dividerWidthPx,
        )
        return ChinesePanelLayout(
            labels = candidates,
            panel = panelSpec,
            gridLeftPx = panel.leftPx,
            gridWidthPx = panel.candidateWidthPx,
            headerHeightPx = panel.rowHeightPx,
            rowHeightPx = panel.rowHeightPx,
            viewportHeightPx = panel.heightPx,
            measurer = paints.textMeasurer,
            stickyHeader = false,
        ).also {
            cachedLayout = it
            cachedPanel = panel
            cachedStripMode = stripMode
            cachedCandidates = candidates
        }
    }

    fun onDown(
        event: MotionEvent,
        panel: T9LandscapePanelMetrics,
        metrics: KeyboardMetrics,
        stripMode: StripMode,
        candidates: List<String>,
        pinyinOptions: List<String>,
        planeSwitchMode: PlaneSwitchController.Mode?,
        onChordInteraction: () -> Unit,
    ): Boolean {
        val idx = event.actionIndex
        val x = event.getX(idx)
        val y = event.getY(idx)
        if (x < panel.leftPx || x > panel.rightPx || y < panel.topPx || y > panel.bottomPx) {
            return false
        }
        val pointerId = event.getPointerId(idx)
        val inPinyin = x >= panel.pinyinLeftPx
        if (inPinyin) {
            if (!GesturePolicy.allowsPinyinBar(planeSwitchMode)) return true
            if (activePointerId >= 0) return true
            pinyinCol.fling.stop()
            if (pinyinOptions.isEmpty()) return true
            val hit = pinyinIndexAt(y, panel, pinyinOptions.size, pinyinCol.scrollPx)
            beginColumnPress(pointerId, Zone.PINYIN, pinyinCol, x, y, hit, event, onChordInteraction)
            return true
        } else {
            if (!GesturePolicy.allowsCandidateStrip(planeSwitchMode)) return true
            if (activePointerId >= 0) return true
            candidateCol.fling.stop()
            if (candidates.isEmpty()) return true
            val layout = candidateLayoutFor(panel, metrics, stripMode, candidates) ?: return true
            val hit = layout.indexAt(x, y - panel.topPx, candidateCol.scrollPx)
            beginColumnPress(pointerId, Zone.CANDIDATES, candidateCol, x, y, hit, event, onChordInteraction)
            return true
        }
    }

    private fun beginColumnPress(
        pointerId: Int,
        zone: Zone,
        col: VerticalColumn,
        x: Float,
        y: Float,
        hitIndex: Int,
        event: MotionEvent,
        onChordInteraction: () -> Unit,
    ) {
        activePointerId = pointerId
        activeZone = zone
        downX = x
        downY = y
        scrolled = false
        tapCancelled = false
        col.pressedIndex = hitIndex
        col.fling.startTracking(event)
        onChordInteraction()
        invalidate()
    }

    fun onMove(
        event: MotionEvent,
        panel: T9LandscapePanelMetrics,
        metrics: KeyboardMetrics,
        stripMode: StripMode,
        candidates: List<String>,
        pinyinOptions: List<String>,
        moveSlopPx: Float,
    ) {
        val zone = activeZone ?: return
        if (activePointerId < 0) return
        val idx = event.findPointerIndex(activePointerId)
        if (idx < 0) return
        val x = event.getX(idx)
        val y = event.getY(idx)
        when (zone) {
            Zone.CANDIDATES -> {
                val layout = candidateLayoutFor(panel, metrics, stripMode, candidates)
                handleColumnMove(
                    col = candidateCol,
                    event = event,
                    x = x,
                    y = y,
                    leftPx = panel.leftPx,
                    rightPx = panel.candidateRightPx,
                    panel = panel,
                    maxScroll = layout?.maxScrollPx ?: 0f,
                    moveSlopPx = moveSlopPx,
                    hitAt = { layout?.indexAt(x, y - panel.topPx, candidateCol.scrollPx) ?: -1 },
                )
            }

            Zone.PINYIN -> {
                handleColumnMove(
                    col = pinyinCol,
                    event = event,
                    x = x,
                    y = y,
                    leftPx = panel.pinyinLeftPx,
                    rightPx = panel.rightPx,
                    panel = panel,
                    maxScroll = maxPinyinScrollPx(pinyinOptions.size, panel.rowHeightPx, panel.heightPx),
                    moveSlopPx = moveSlopPx,
                    hitAt = { pinyinIndexAt(y, panel, pinyinOptions.size, pinyinCol.scrollPx) },
                )
            }
        }
    }

    private inline fun handleColumnMove(
        col: VerticalColumn,
        event: MotionEvent,
        x: Float,
        y: Float,
        leftPx: Float,
        rightPx: Float,
        panel: T9LandscapePanelMetrics,
        maxScroll: Float,
        moveSlopPx: Float,
        hitAt: () -> Int,
    ) {
        col.fling.addMovement(event)
        var dirty = false
        if (!scrolled && abs(y - downY) >= moveSlopPx && abs(y - downY) >= abs(x - downX)) {
            scrolled = true
            col.fling.beginDrag(
                currentScrollPx = col.scrollPx,
                downCoordPx = downY,
                currentCoordPx = y,
                slopPx = moveSlopPx,
                maxScrollPx = maxScroll,
                viewportSpanPx = panel.heightPx,
            )
            if (col.pressedIndex != -1) {
                col.pressedIndex = -1
                dirty = true
            }
        }
        if (scrolled) {
            val next = col.fling.dragTo(
                coordPx = y,
                maxScrollPx = maxScroll,
                viewportSpanPx = panel.heightPx,
            )
            if (next != col.scrollPx) {
                col.scrollPx = next
                dirty = true
            }
        } else if (!tapCancelled) {
            val slidOutHorizontally = abs(x - downX) >= moveSlopPx ||
                x !in leftPx..rightPx ||
                y !in panel.topPx..panel.bottomPx
            if (slidOutHorizontally) {
                tapCancelled = true
                if (col.pressedIndex != -1) {
                    col.pressedIndex = -1
                    dirty = true
                }
            } else {
                val hit = hitAt()
                if (hit != col.pressedIndex) {
                    col.pressedIndex = hit
                    dirty = true
                }
            }
        }
        if (dirty) invalidate()
    }

    fun onUp(
        event: MotionEvent,
        panel: T9LandscapePanelMetrics?,
        pinyinCount: Int,
        onCandidateSelected: (Int) -> Unit,
        onPinyinSelected: (Int) -> Unit,
    ): Boolean {
        val zone = activeZone ?: return false
        if (activePointerId < 0) return false
        val pointerId = event.getPointerId(event.actionIndex)
        if (pointerId != activePointerId) return false
        when (zone) {
            Zone.CANDIDATES -> handleColumnUp(
                col = candidateCol,
                event = event,
                pointerId = pointerId,
                panel = panel,
                maxScroll = cachedLayout?.maxScrollPx ?: 0f,
                validHit = { it >= 0 },
                onSelected = onCandidateSelected,
            )

            Zone.PINYIN -> {
                val maxScroll = if (panel != null) {
                    maxPinyinScrollPx(pinyinCount, panel.rowHeightPx, panel.heightPx).also {
                        lastPinyinMaxScrollPx = it
                    }
                } else {
                    0f
                }
                handleColumnUp(
                    col = pinyinCol,
                    event = event,
                    pointerId = pointerId,
                    panel = panel,
                    maxScroll = maxScroll,
                    validHit = { it in 0 until pinyinCount },
                    onSelected = onPinyinSelected,
                )
            }
        }
        return true
    }

    private inline fun handleColumnUp(
        col: VerticalColumn,
        event: MotionEvent,
        pointerId: Int,
        panel: T9LandscapePanelMetrics?,
        maxScroll: Float,
        validHit: (Int) -> Boolean,
        onSelected: (Int) -> Unit,
    ) {
        val wasScrolled = scrolled
        val hit = col.pressedIndex
        col.fling.addMovement(event)
        val velocity = col.fling.dominantAxisVelocity(pointerId)
        col.fling.recycleTracker()
        col.pressedIndex = -1
        clearTouchState()
        invalidate()
        if (!wasScrolled && validHit(hit)) {
            col.fling.springBackIfOverscrolled(col.scrollPx, maxScroll)
            onSelected(hit)
        } else if (wasScrolled && panel != null) {
            col.fling.endDrag(
                currentScrollPx = col.scrollPx,
                velocityPxPerSec = velocity,
                maxScrollPx = maxScroll,
                viewportSpanPx = panel.heightPx,
            )
        } else {
            col.fling.springBackIfOverscrolled(col.scrollPx, maxScroll)
        }
    }

    fun candidateCellRectForTest(
        index: Int,
        panel: T9LandscapePanelMetrics,
        metrics: KeyboardMetrics,
        stripMode: StripMode,
        candidates: List<String>,
    ): RectF? {
        val layout = candidateLayoutFor(panel, metrics, stripMode, candidates) ?: return null
        val cell = layout.cells.getOrNull(index) ?: return null
        val bounds = layout.cellBounds(cell, candidateScrollPx)
        return RectF(
            bounds.left,
            panel.topPx + bounds.top,
            bounds.right,
            panel.topPx + bounds.bottom,
        )
    }

    fun pinyinCellRectForTest(index: Int, panel: T9LandscapePanelMetrics, optionCount: Int): RectF? {
        if (index !in 0 until optionCount || panel.rowHeightPx <= 0f) return null
        val top = panel.topPx + index * panel.rowHeightPx - pinyinScrollPx
        return RectF(panel.pinyinLeftPx, top, panel.rightPx, top + panel.rowHeightPx)
    }

    private fun clearTouchState() {
        activePointerId = -1
        activeZone = null
        scrolled = false
        tapCancelled = false
    }

    companion object {
        fun maxPinyinScrollPx(optionCount: Int, rowHeightPx: Float, viewportHeightPx: Float): Float =
            max(0f, optionCount * rowHeightPx - viewportHeightPx)

        fun pinyinIndexAt(
            y: Float,
            panel: T9LandscapePanelMetrics,
            optionCount: Int,
            scrollPx: Float,
        ): Int {
            if (optionCount <= 0 || panel.rowHeightPx <= 0f) return -1
            val localY = y - panel.topPx + scrollPx
            if (localY < 0f) return -1
            val index = (localY / panel.rowHeightPx).toInt()
            return if (index in 0 until optionCount) index else -1
        }

        fun scrollPinyinToEnsureVisible(
            index: Int,
            optionCount: Int,
            rowHeightPx: Float,
            viewportHeightPx: Float,
            currentScrollPx: Float,
        ): Float {
            if (index !in 0 until optionCount || rowHeightPx <= 0f) return 0f
            val maxScroll = maxPinyinScrollPx(optionCount, rowHeightPx, viewportHeightPx)
            if (maxScroll <= 0f) return 0f
            val top = index * rowHeightPx
            val bottom = top + rowHeightPx
            return when {
                top < currentScrollPx -> top
                bottom > currentScrollPx + viewportHeightPx -> bottom - viewportHeightPx
                else -> currentScrollPx
            }.coerceIn(0f, maxScroll)
        }
    }
}
