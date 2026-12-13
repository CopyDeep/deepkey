package com.copydeep.deepkey.keyboard.t9

import com.copydeep.deepkey.keyboard.core.HorizontalStripHitTest
import kotlin.math.max

/**
 * Pure-Kotlin horizontal layout for the portrait T9 top pinyin bar
 * (`mi`, `ni`, `m`, `n`, ...). Supports hit-testing and auto-scrolling when
 * cycling through options via「选拼音」.
 */
class T9PinyinBarLayout(
    val options: List<String>,
    val contentLeftPx: Float,
    val viewportWidthPx: Float,
    leftInsetPx: Float,
    cellPaddingPx: Float,
    minCellWidthPx: Float,
    private val gapPx: Float,
    measurer: (String) -> Float,
) {
    private val lefts = FloatArray(options.size)
    private val widths = FloatArray(options.size)

    val contentWidthPx: Float
    val maxScrollPx: Float

    init {
        var cursor = contentLeftPx + leftInsetPx
        for (i in options.indices) {
            val textWidth = measurer(options[i])
            val width = max(minCellWidthPx, textWidth + 2f * cellPaddingPx)
            lefts[i] = cursor
            widths[i] = width
            cursor += width + gapPx
        }
        val trailing = if (options.isNotEmpty()) cursor - gapPx + leftInsetPx - contentLeftPx else 0f
        contentWidthPx = trailing
        maxScrollPx = max(0f, contentWidthPx - viewportWidthPx)
    }

    fun cellLeft(index: Int, scrollPx: Float): Float = lefts[index] - scrollPx

    fun cellWidth(index: Int): Float = widths[index]

    fun indexAt(x: Float, scrollPx: Float): Int {
        if (options.isEmpty()) return -1
        return HorizontalStripHitTest.indexAt(
            x = x,
            viewportLeft = contentLeftPx,
            viewportRight = contentLeftPx + viewportWidthPx,
            count = options.size,
            trailingBufferPx = gapPx * 0.5f,
            itemLeft = { i -> lefts[i] - scrollPx },
            itemRight = { i -> lefts[i] + widths[i] - scrollPx },
        )
    }

    /** Returns a scroll offset keeping [index] completely visible in the bar. */
    fun scrollToEnsureVisible(index: Int, currentScrollPx: Float): Float {
        if (index !in options.indices || maxScrollPx <= 0f) return 0f
        val left = lefts[index] - contentLeftPx
        val right = left + widths[index]
        return when {
            left < currentScrollPx -> left
            right > currentScrollPx + viewportWidthPx -> right - viewportWidthPx
            else -> currentScrollPx
        }.coerceIn(0f, maxScrollPx)
    }
}
