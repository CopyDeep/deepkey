package com.copydeep.deepkey.keyboard.candidate

/**
 * Three equal QuickType cells with hairlines at the cell boundaries.
 */
internal object QuickTypeStripLayout {

    fun cellWidth(contentWidthPx: Float): Float = contentWidthPx / 3f

    fun cellLeft(index: Int, contentLeftPx: Float, cellWidthPx: Float): Float =
        contentLeftPx + index * cellWidthPx

    /** Cell under [x], or -1 outside the three columns. */
    fun indexAt(x: Float, contentLeftPx: Float, contentWidthPx: Float): Int {
        val cellWidth = cellWidth(contentWidthPx)
        if (cellWidth <= 0f) return -1
        val relative = x - contentLeftPx
        if (relative < 0f || relative > contentWidthPx) return -1
        val index = (relative / cellWidth).toInt()
        return if (index in 0..2) index else -1
    }

    /**
     * True when the vertical divider at [dividerColumn] (`1` between cells 0–1,
     * `2` between cells 1–2) should be drawn. Dividers immediately adjacent to
     * the pressed suggestion cell are hidden, while non-adjacent dividers stay
     * visible as the user slides across the three columns.
     */
    fun isDividerVisible(dividerColumn: Int, pressedIndex: Int): Boolean =
        pressedIndex !in 0..2 ||
            (pressedIndex != dividerColumn - 1 && pressedIndex != dividerColumn)
}
