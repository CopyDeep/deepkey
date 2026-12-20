package com.copydeep.deepkey.packs.zht9

import android.view.MotionEvent
import com.copydeep.deepkey.keyboard.theme.KeyboardPaints
import kotlin.math.abs
import kotlin.math.sign

/**
 * Owns state, layout caching, tap selection, and horizontal scroll for the
 * portrait T9 top pinyin bar. Kept outside [com.copydeep.deepkey.keyboard.KeyboardView]
 * so T9 pinyin-bar touch logic stays self-contained.
 */
internal class T9PinyinBarController(
    private val paints: KeyboardPaints,
    private val invalidate: () -> Unit,
) {

    var options: List<String> = emptyList()
        private set

    var selectedIndex: Int = -1
        private set

    var pressedIndex: Int = -1
        private set

    var scrollPx: Float = 0f
        private set

    var cachedLayout: T9PinyinBarLayout? = null
        private set
    private var pointerId = -1
    val activePointerId: Int
        get() = pointerId
    private var downX = 0f
    private var downY = 0f
    private var dragOriginX = 0f
    private var downScrollPx = 0f
    private var scrolled = false
    private var cancelledByVerticalLeave = false

    fun setOptions(newOptions: List<String>, newSelectedIndex: Int, t9Metrics: T9Metrics?) {
        val optionsChanged = options != newOptions
        val selectionChanged = selectedIndex != newSelectedIndex
        if (!optionsChanged && !selectionChanged) return
        options = newOptions
        selectedIndex = newSelectedIndex
        if (optionsChanged) {
            cachedLayout = null
            scrollPx = 0f
            pointerId = -1
            pressedIndex = -1
            scrolled = false
            cancelledByVerticalLeave = false
        }
        if (t9Metrics != null && newOptions.isNotEmpty()) {
            val layout = layoutFor(t9Metrics)
            if (newSelectedIndex in newOptions.indices) {
                scrollPx = layout.scrollToEnsureVisible(newSelectedIndex, scrollPx)
            }
        }
        invalidate()
    }

    fun onMetricsChanged(t9Metrics: T9Metrics?, resetScroll: Boolean = false) {
        cachedLayout = null
        if (resetScroll) {
            scrollPx = 0f
            pointerId = -1
            pressedIndex = -1
            scrolled = false
            cancelledByVerticalLeave = false
        }
        if (t9Metrics == null || options.isEmpty()) {
            scrollPx = 0f
            return
        }
        val layout = layoutFor(t9Metrics)
        scrollPx = if (resetScroll && selectedIndex in options.indices) {
            layout.scrollToEnsureVisible(selectedIndex, 0f)
        } else {
            scrollPx.coerceIn(0f, layout.maxScrollPx)
        }
    }

    fun cancel() {
        val dirty = pressedIndex != -1 || pointerId != -1
        pointerId = -1
        pressedIndex = -1
        scrolled = false
        cancelledByVerticalLeave = false
        if (dirty) invalidate()
    }

    fun layoutFor(t9Metrics: T9Metrics): T9PinyinBarLayout {
        cachedLayout?.let { return it }
        paints.text.typeface = paints.typefaceCandidate
        paints.text.textSize = t9Metrics.pinyinBarFontSizePx
        return T9PinyinBarLayout(
            options = options,
            contentLeftPx = t9Metrics.contentLeftPx,
            viewportWidthPx = t9Metrics.contentWidthPx,
            leftInsetPx = t9Metrics.pinyinBarLeftInsetPx,
            cellPaddingPx = t9Metrics.pinyinBarCellPaddingPx,
            minCellWidthPx = t9Metrics.pinyinBarMinCellWidthPx,
            gapPx = t9Metrics.pinyinBarGapPx,
            measurer = { paints.text.measureText(it) },
            inkOffsetMeasurer = paints.textMeasurer::inkCenterOffsetX,
        ).also { cachedLayout = it }
    }

    /**
     * Handles ACTION_DOWN / ACTION_POINTER_DOWN in the top pinyin bar
     * (`y < t9Metrics.pinyinBarHeightPx`). Returns true when the touch lands
     * inside the bar and is consumed by this controller.
     */
    fun onDown(event: MotionEvent, t9Metrics: T9Metrics): Boolean {
        val barHeight = t9Metrics.pinyinBarHeightPx
        if (barHeight <= 0f) return false
        val idx = event.actionIndex
        val y = event.getY(idx)
        if (y < 0f || y >= barHeight) return false
        if (options.isEmpty() || pointerId >= 0) return true
        val x = event.getX(idx)
        val layout = layoutFor(t9Metrics)
        val hit = layout.indexAt(x, scrollPx)
        pointerId = event.getPointerId(idx)
        downX = x
        downY = y
        downScrollPx = scrollPx
        scrolled = false
        cancelledByVerticalLeave = false
        pressedIndex = hit
        invalidate()
        return true
    }

    /**
     * Updates horizontal scroll / press state for the pointer owned by the
     * pinyin bar without swallowing concurrent moves from other fingers.
     */
    fun onMove(event: MotionEvent, t9Metrics: T9Metrics, moveSlopPx: Float) {
        if (pointerId < 0) return
        val barHeight = t9Metrics.pinyinBarHeightPx
        if (barHeight <= 0f) return
        val idx = event.findPointerIndex(pointerId)
        if (idx < 0) return
        val x = event.getX(idx)
        val y = event.getY(idx)
        val layout = layoutFor(t9Metrics)
        var dirty = false
        if (!scrolled) {
            if (cancelledByVerticalLeave) return
            val dx = x - downX
            val dy = y - downY
            val outsideVertical = y < 0f || y >= barHeight
            val verticalDrag = abs(dy) >= moveSlopPx && abs(dy) > abs(dx)
            if (outsideVertical || verticalDrag) {
                cancelledByVerticalLeave = true
                if (pressedIndex != -1) {
                    pressedIndex = -1
                    dirty = true
                }
            } else if (abs(dx) >= moveSlopPx && layout.maxScrollPx > 0f) {
                scrolled = true
                dragOriginX = downX + sign(dx) * moveSlopPx
                if (pressedIndex != -1) {
                    pressedIndex = -1
                    dirty = true
                }
            }
        }
        if (scrolled) {
            val next = (downScrollPx - (x - dragOriginX)).coerceIn(0f, layout.maxScrollPx)
            if (next != scrollPx) {
                scrollPx = next
                dirty = true
            }
        } else if (!cancelledByVerticalLeave) {
            val hit = if (y >= 0f && y < barHeight) layout.indexAt(x, scrollPx) else -1
            if (hit != pressedIndex) {
                pressedIndex = hit
                dirty = true
            }
        }
        if (dirty) invalidate()
    }

    /**
     * Handles ACTION_UP / ACTION_POINTER_UP for the pointer owned by the pinyin
     * bar. Returns true when this controller consumed the release.
     */
    fun onUp(event: MotionEvent, onSelected: (Int) -> Unit): Boolean {
        if (pointerId < 0) return false
        val upId = event.getPointerId(event.actionIndex)
        if (upId != pointerId) return false
        val selected = if (!scrolled && !cancelledByVerticalLeave) pressedIndex else -1
        pointerId = -1
        pressedIndex = -1
        scrolled = false
        cancelledByVerticalLeave = false
        invalidate()
        if (selected in options.indices) {
            onSelected(selected)
        }
        return true
    }
}
