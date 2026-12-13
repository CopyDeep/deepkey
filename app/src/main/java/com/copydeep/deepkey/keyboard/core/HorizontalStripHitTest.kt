package com.copydeep.deepkey.keyboard.core

/**
 * Shared seamless horizontal hit-testing for variable-width item strips and
 * grid rows (Chinese candidate strip, expanded candidate panel rows, portrait
 * T9 pinyin bar).
 *
 * - Leading inset before item `0` snaps to item `0` within `[viewportLeft, viewportRight]`.
 * - Inter-item gaps split cleanly at the midpoint between adjacent items.
 * - The trailing side of the last item grants at most [trailingBufferPx]
 *   (half the inter-item gap) so empty trailing row space does not trigger
 *   the last item.
 */
internal object HorizontalStripHitTest {

    inline fun indexAt(
        x: Float,
        viewportLeft: Float,
        viewportRight: Float,
        count: Int,
        trailingBufferPx: Float,
        itemLeft: (Int) -> Float,
        itemRight: (Int) -> Float,
    ): Int {
        if (count <= 0 || x < viewportLeft || x > viewportRight) return -1
        val safeTrailing = if (trailingBufferPx > 0f) trailingBufferPx else 0f
        if (x > itemRight(count - 1) + safeTrailing) return -1
        for (i in 0 until count - 1) {
            val mid = (itemRight(i) + itemLeft(i + 1)) * 0.5f
            if (x <= mid) return i
        }
        return count - 1
    }
}
