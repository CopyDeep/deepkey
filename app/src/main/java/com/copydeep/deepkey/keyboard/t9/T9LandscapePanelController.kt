package com.copydeep.deepkey.keyboard.t9

import android.graphics.RectF
import android.os.Handler
import android.view.MotionEvent
import android.view.View
import com.copydeep.deepkey.keyboard.KeyboardMetrics
import com.copydeep.deepkey.keyboard.KeyboardView
import com.copydeep.deepkey.keyboard.candidate.ChinesePanelLayout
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

    var candidateScrollPx: Float = 0f
        private set

    var pinyinScrollPx: Float = 0f
        private set

    var pressedCandidateIndex: Int = -1
        private set

    var pressedPinyinIndex: Int = -1
        private set

    private var cachedLayout: ChinesePanelLayout? = null
    private var cachedCandidates: List<String> = emptyList()
    private var cachedStripMode: KeyboardView.StripMode = KeyboardView.StripMode.CHINESE
    private var cachedPanel: T9LandscapePanelMetrics? = null
    private var lastPinyinMaxScrollPx: Float = 0f

    var activePointerId: Int = -1
        private set
    private var activeZone: Zone? = null
    private var downX = 0f
    private var downY = 0f
    private var scrolled = false

    private val candidateFling = FlingScroller(
        view = view,
        handler = handler,
        axis = FlingScroller.Axis.VERTICAL,
        fallbackFrameMs = tuning.animation.flingFrameMs,
        gestures = tuning.gestures,
        onScrollUpdate = { scroll ->
            candidateScrollPx = scroll
            invalidate()
        },
    )

    private val pinyinFling = FlingScroller(
        view = view,
        handler = handler,
        axis = FlingScroller.Axis.VERTICAL,
        fallbackFrameMs = tuning.animation.flingFrameMs,
        gestures = tuning.gestures,
        onScrollUpdate = { scroll ->
            pinyinScrollPx = scroll
            invalidate()
        },
    )

    fun onCandidatesChanged() {
        candidateFling.reset()
        candidateScrollPx = 0f
        pressedCandidateIndex = -1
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
            pinyinFling.reset()
            pinyinScrollPx = 0f
            pressedPinyinIndex = -1
            if (activeZone == Zone.PINYIN) {
                clearTouchState()
            }
        }
        if (panel != null && selectedIndex in 0 until optionCount) {
            pinyinScrollPx = scrollPinyinToEnsureVisible(
                index = selectedIndex,
                optionCount = optionCount,
                rowHeightPx = panel.rowHeightPx,
                viewportHeightPx = panel.heightPx,
                currentScrollPx = pinyinScrollPx,
            )
        }
    }

    fun invalidateLayout() {
        cachedLayout = null
    }

    fun cancel() {
        candidateFling.reset()
        pinyinFling.reset()
        val maxCand = cachedLayout?.maxScrollPx ?: 0f
        val clampedCand = candidateScrollPx.coerceIn(0f, maxCand)
        val clampedPinyin = pinyinScrollPx.coerceIn(0f, lastPinyinMaxScrollPx)
        val scrollClamped = clampedCand != candidateScrollPx || clampedPinyin != pinyinScrollPx
        candidateScrollPx = clampedCand
        pinyinScrollPx = clampedPinyin
        val dirty = scrollClamped || pressedCandidateIndex != -1 || pressedPinyinIndex != -1 || activePointerId != -1
        pressedCandidateIndex = -1
        pressedPinyinIndex = -1
        clearTouchState()
        if (dirty) invalidate()
    }

    fun resetForEditor() {
        cancel()
        candidateScrollPx = 0f
        pinyinScrollPx = 0f
        lastPinyinMaxScrollPx = 0f
        cachedLayout = null
    }

    fun onDetached() {
        candidateFling.reset()
        pinyinFling.reset()
        clearTouchState()
        pressedCandidateIndex = -1
        pressedPinyinIndex = -1
    }

    fun candidateLayoutFor(
        panel: T9LandscapePanelMetrics,
        metrics: KeyboardMetrics,
        stripMode: KeyboardView.StripMode,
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
        val columns = if (stripMode == KeyboardView.StripMode.KAOMOJI) {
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
        stripMode: KeyboardView.StripMode,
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
            pinyinFling.stop()
            if (pinyinOptions.isEmpty()) return true
            val hit = pinyinIndexAt(y, panel, pinyinOptions.size, pinyinScrollPx)
            activePointerId = pointerId
            activeZone = Zone.PINYIN
            downX = x
            downY = y
            scrolled = false
            pressedPinyinIndex = hit
            pinyinFling.startTracking(event)
            onChordInteraction()
            invalidate()
            return true
        } else {
            if (!GesturePolicy.allowsCandidateStrip(planeSwitchMode)) return true
            if (activePointerId >= 0) return true
            candidateFling.stop()
            if (candidates.isEmpty()) return true
            val layout = candidateLayoutFor(panel, metrics, stripMode, candidates) ?: return true
            val hit = layout.indexAt(x, y - panel.topPx, candidateScrollPx)
            activePointerId = pointerId
            activeZone = Zone.CANDIDATES
            downX = x
            downY = y
            scrolled = false
            pressedCandidateIndex = hit
            candidateFling.startTracking(event)
            onChordInteraction()
            invalidate()
            return true
        }
    }

    fun onMove(
        event: MotionEvent,
        panel: T9LandscapePanelMetrics,
        metrics: KeyboardMetrics,
        stripMode: KeyboardView.StripMode,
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
                candidateFling.addMovement(event)
                val layout = candidateLayoutFor(panel, metrics, stripMode, candidates)
                val maxScroll = layout?.maxScrollPx ?: 0f
                var dirty = false
                if (!scrolled && abs(y - downY) >= moveSlopPx && abs(y - downY) >= abs(x - downX)) {
                    scrolled = true
                    candidateFling.beginDrag(
                        currentScrollPx = candidateScrollPx,
                        downCoordPx = downY,
                        currentCoordPx = y,
                        slopPx = moveSlopPx,
                        maxScrollPx = maxScroll,
                        viewportSpanPx = panel.heightPx,
                    )
                    if (pressedCandidateIndex != -1) {
                        pressedCandidateIndex = -1
                        dirty = true
                    }
                }
                if (scrolled) {
                    val next = candidateFling.dragTo(
                        coordPx = y,
                        maxScrollPx = maxScroll,
                        viewportSpanPx = panel.heightPx,
                    )
                    if (next != candidateScrollPx) {
                        candidateScrollPx = next
                        dirty = true
                    }
                } else {
                    val hit = if (layout != null &&
                        x in panel.leftPx..panel.candidateRightPx &&
                        y in panel.topPx..panel.bottomPx
                    ) {
                        layout.indexAt(x, y - panel.topPx, candidateScrollPx)
                    } else {
                        -1
                    }
                    if (hit != pressedCandidateIndex) {
                        pressedCandidateIndex = hit
                        dirty = true
                    }
                }
                if (dirty) invalidate()
            }

            Zone.PINYIN -> {
                pinyinFling.addMovement(event)
                val maxScroll = maxPinyinScrollPx(pinyinOptions.size, panel.rowHeightPx, panel.heightPx)
                var dirty = false
                if (!scrolled && abs(y - downY) >= moveSlopPx && abs(y - downY) >= abs(x - downX)) {
                    scrolled = true
                    pinyinFling.beginDrag(
                        currentScrollPx = pinyinScrollPx,
                        downCoordPx = downY,
                        currentCoordPx = y,
                        slopPx = moveSlopPx,
                        maxScrollPx = maxScroll,
                        viewportSpanPx = panel.heightPx,
                    )
                    if (pressedPinyinIndex != -1) {
                        pressedPinyinIndex = -1
                        dirty = true
                    }
                }
                if (scrolled) {
                    val next = pinyinFling.dragTo(
                        coordPx = y,
                        maxScrollPx = maxScroll,
                        viewportSpanPx = panel.heightPx,
                    )
                    if (next != pinyinScrollPx) {
                        pinyinScrollPx = next
                        dirty = true
                    }
                } else {
                    val hit = if (x in panel.pinyinLeftPx..panel.rightPx &&
                        y in panel.topPx..panel.bottomPx
                    ) {
                        pinyinIndexAt(y, panel, pinyinOptions.size, pinyinScrollPx)
                    } else {
                        -1
                    }
                    if (hit != pressedPinyinIndex) {
                        pressedPinyinIndex = hit
                        dirty = true
                    }
                }
                if (dirty) invalidate()
            }
        }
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
        val wasScrolled = scrolled
        val candHit = pressedCandidateIndex
        val pinyinHit = pressedPinyinIndex
        when (zone) {
            Zone.CANDIDATES -> {
                candidateFling.addMovement(event)
                val velocity = candidateFling.dominantAxisVelocity(pointerId)
                candidateFling.recycleTracker()
                val maxScroll = cachedLayout?.maxScrollPx ?: 0f
                pressedCandidateIndex = -1
                clearTouchState()
                invalidate()
                if (!wasScrolled && candHit >= 0) {
                    onCandidateSelected(candHit)
                } else if (wasScrolled && panel != null) {
                    candidateFling.endDrag(
                        currentScrollPx = candidateScrollPx,
                        velocityPxPerSec = velocity,
                        maxScrollPx = maxScroll,
                        viewportSpanPx = panel.heightPx,
                    )
                } else {
                    candidateFling.springBackIfOverscrolled(candidateScrollPx, maxScroll)
                }
            }

            Zone.PINYIN -> {
                pinyinFling.addMovement(event)
                val velocity = pinyinFling.dominantAxisVelocity(pointerId)
                pinyinFling.recycleTracker()
                val maxScroll = if (panel != null) {
                    maxPinyinScrollPx(pinyinCount, panel.rowHeightPx, panel.heightPx).also {
                        lastPinyinMaxScrollPx = it
                    }
                } else {
                    0f
                }
                pressedPinyinIndex = -1
                clearTouchState()
                invalidate()
                if (!wasScrolled && pinyinHit in 0 until pinyinCount) {
                    onPinyinSelected(pinyinHit)
                } else if (wasScrolled && panel != null) {
                    pinyinFling.endDrag(
                        currentScrollPx = pinyinScrollPx,
                        velocityPxPerSec = velocity,
                        maxScrollPx = maxScroll,
                        viewportSpanPx = panel.heightPx,
                    )
                } else {
                    pinyinFling.springBackIfOverscrolled(pinyinScrollPx, maxScroll)
                }
            }
        }
        return true
    }

    fun candidateCellRectForTest(
        index: Int,
        panel: T9LandscapePanelMetrics,
        metrics: KeyboardMetrics,
        stripMode: KeyboardView.StripMode,
        candidates: List<String>,
    ): RectF? {
        val layout = candidateLayoutFor(panel, metrics, stripMode, candidates) ?: return null
        val cell = layout.cells.firstOrNull { it.index == index } ?: return null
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
