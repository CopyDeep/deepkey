package com.copydeep.deepkey.keyboard.candidate

import com.copydeep.deepkey.keyboard.core.HorizontalStripHitTest
import com.copydeep.deepkey.keyboard.style.StripMetrics
import com.copydeep.deepkey.keyboard.theme.CellBounds
import com.copydeep.deepkey.keyboard.theme.TextMeasurer
import com.copydeep.deepkey.keyboard.theme.ellipsizeText
import kotlin.math.max

/**
 * Variable-width, horizontally scrolling Chinese candidate strip.
 *
 * Pure layout: it owns no paint or view state. Callers construct one whenever
 * the labels, text size, metrics or viewport change, then use the cached cell
 * widths for drawing and hit-testing.
 */
internal class ChineseStripLayout(
    labels: List<String>,
    private val strip: StripMetrics,
    private val contentLeftPx: Float,
    private val viewportWidthPx: Float,
    measurer: TextMeasurer,
) {
    private val widths = FloatArray(labels.size)
    private val inkOffsets = FloatArray(labels.size)
    private val displayTexts = Array(labels.size) { "" }

    init {
        val doublePad = 2f * strip.cellPaddingPx
        val maxCellWidthPx = if (viewportWidthPx > 0f) {
            viewportWidthPx * MAX_CELL_WIDTH_RATIO
        } else {
            Float.POSITIVE_INFINITY
        }
        val maxTextWidthPx = maxCellWidthPx - doublePad
        for (i in labels.indices) {
            val label = labels[i]
            val measured = measurer.measure(label)
            if (maxTextWidthPx > 0f && measured > maxTextWidthPx) {
                val display = ellipsizeText(
                    text = label,
                    maxWidth = maxTextWidthPx,
                    measuredWidth = measured,
                    trimEnd = false,
                    measure = measurer::measure,
                    breakText = measurer::breakText,
                )
                val displayWidth = if (display === label) measured else measurer.measure(display)
                displayTexts[i] = display
                widths[i] = (displayWidth + doublePad).coerceAtMost(maxCellWidthPx)
                inkOffsets[i] = measurer.inkCenterOffsetX(display, displayWidth)
            } else {
                displayTexts[i] = label
                widths[i] = measured + doublePad
                inkOffsets[i] = measurer.inkCenterOffsetX(label, measured)
            }
        }
    }

    private val gap = strip.gapPx
    private val leftInset = strip.leftInsetPx

    /** Prefix sums of `(width + gap)` so [cellLeft] and [scrollForCandidate] are O(1). */
    private val offsets = FloatArray(labels.size + 1).also { table ->
        var acc = 0f
        for (i in widths.indices) {
            table[i] = acc
            acc += widths[i] + gap
        }
        table[widths.size] = acc
    }

    /** Total scrollable content width, including both strip insets. */
    val contentWidthPx: Float = if (widths.isEmpty()) {
        0f
    } else {
        leftInset + leftInset + offsets[widths.size] - gap
    }

    val maxScrollPx: Float = max(0f, contentWidthPx - viewportWidthPx)

    fun cellWidth(index: Int): Float = widths[index]

    fun inkOffsetX(index: Int): Float = inkOffsets[index]

    fun displayText(index: Int): String = displayTexts[index]

    fun cellLeft(index: Int, scrollPx: Float): Float =
        contentLeftPx + leftInset + offsets[index] - scrollPx

    fun cellBounds(index: Int, scrollPx: Float, heightPx: Float): CellBounds {
        val left = cellLeft(index, scrollPx)
        return CellBounds(left, 0f, left + widths[index], heightPx)
    }

    /** Candidate under [x], snapping inter-item gaps at midpoints, or -1 outside the viewport. */
    fun indexAt(x: Float, scrollPx: Float): Int {
        if (widths.isEmpty()) return -1
        val baseLeft = contentLeftPx + leftInset - scrollPx
        return HorizontalStripHitTest.indexAt(
            x = x,
            viewportLeft = contentLeftPx,
            viewportRight = contentLeftPx + viewportWidthPx,
            count = widths.size,
            trailingBufferPx = gap * 0.5f,
            itemLeft = { i -> baseLeft + offsets[i] },
            itemRight = { i -> baseLeft + offsets[i] + widths[i] },
        )
    }

    /** Scroll offset that puts candidate [index] at the viewport's left inset. */
    fun scrollForCandidate(index: Int): Float {
        if (index <= 0) return 0f
        return offsets[index.coerceAtMost(widths.size)]
    }

    companion object {
        /**
         * Caps single-item strip width at 78% of the strip viewport so long
         * custom phrases truncate cleanly while keeping neighbor candidates visible.
         */
        const val MAX_CELL_WIDTH_RATIO = 0.78f
    }
}
