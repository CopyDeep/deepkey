package com.copydeep.deepkey.keyboard.core

import org.junit.Assert.assertEquals
import org.junit.Test

class HorizontalStripHitTestTest {

    @Test
    fun splitsGapsAtMidpointAndAbsorbsLeadingInsetWithoutExtendingIntoTrailingVoid() {
        val lefts = floatArrayOf(10f, 100f, 190f)
        val rights = floatArrayOf(90f, 180f, 270f)
        fun hit(x: Float): Int = HorizontalStripHitTest.indexAt(
            x = x,
            viewportLeft = 0f,
            viewportRight = 500f,
            count = lefts.size,
            trailingBufferPx = 5f,
            itemLeft = { lefts[it] },
            itemRight = { rights[it] },
        )

        // Outside viewport
        assertEquals(-1, hit(-0.5f))
        assertEquals(-1, hit(500.5f))

        // Leading inset [0, 10) snaps to item 0
        assertEquals(0, hit(0f))
        assertEquals(0, hit(5f))

        // Gap between item 0 (right=90) and item 1 (left=100) splits at midpoint 95
        assertEquals(0, hit(94.9f))
        assertEquals(0, hit(95.0f))
        assertEquals(1, hit(95.1f))

        // Gap between item 1 (right=180) and item 2 (left=190) splits at midpoint 185
        assertEquals(1, hit(185.0f))
        assertEquals(2, hit(185.1f))

        // Trailing half-gap [270, 275] belongs to last item; void beyond 275 returns -1
        assertEquals(2, hit(274.9f))
        assertEquals(2, hit(275.0f))
        assertEquals(-1, hit(275.1f))
        assertEquals(-1, hit(400f))
    }

    @Test
    fun handlesEmptyAndSingleItemRows() {
        assertEquals(
            -1,
            HorizontalStripHitTest.indexAt(
                x = 10f,
                viewportLeft = 0f,
                viewportRight = 100f,
                count = 0,
                trailingBufferPx = 5f,
                itemLeft = { 0f },
                itemRight = { 0f },
            ),
        )
        fun single(x: Float): Int = HorizontalStripHitTest.indexAt(
            x = x,
            viewportLeft = 10f,
            viewportRight = 200f,
            count = 1,
            trailingBufferPx = 4f,
            itemLeft = { 18f },
            itemRight = { 60f },
        )
        assertEquals(-1, single(9.9f))
        assertEquals(0, single(10f))
        assertEquals(0, single(64f))
        assertEquals(-1, single(64.1f))
    }
}
