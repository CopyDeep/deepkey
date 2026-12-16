package com.copydeep.deepkey.keyboard.t9

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class T9PinyinBarLayoutTest {

    @Test
    fun laysOutOptionsHitTestsAndScrollsSelectedItemIntoView() {
        val options = listOf("mi", "ni", "m", "n", "o")
        val layout = T9PinyinBarLayout(
            options = options,
            contentLeftPx = 0f,
            viewportWidthPx = 500f,
            leftInsetPx = 10f,
            cellPaddingPx = 20f,
            minCellWidthPx = 80f,
            gapPx = 10f,
            measurer = { it.length * 20f },
        )

        assertEquals(0f, layout.maxScrollPx, 0.001f)
        // First item starts at leftInsetPx = 10f, width = max(80, 40+40) = 80f.
        assertEquals(10f, layout.cellLeft(0, 0f), 0.001f)
        assertEquals(80f, layout.cellWidth(0), 0.001f)
        assertEquals(0, layout.indexAt(50f, 0f))
        assertEquals(1, layout.indexAt(120f, 0f))
        // Leading inset (0..10) snaps to item 0; gap (90..100) splits at midpoint 95.
        assertEquals(0, layout.indexAt(0f, 0f))
        assertEquals(0, layout.indexAt(94.9f, 0f))
        assertEquals(1, layout.indexAt(95.1f, 0f))
        // Trailing empty space past the last item + half-gap returns -1.
        assertEquals(-1, layout.indexAt(470f, 0f))
        assertEquals(-1, layout.indexAt(-5f, 0f))
        assertEquals(-1, layout.indexAt(520f, 0f))

        // Narrow viewport forces horizontal scrolling and scrollToEnsureVisible follows selection.
        val narrow = T9PinyinBarLayout(
            options = listOf("zhuang", "chuang", "shuang", "zh", "ch", "sh"),
            contentLeftPx = 0f,
            viewportWidthPx = 250f,
            leftInsetPx = 10f,
            cellPaddingPx = 20f,
            minCellWidthPx = 80f,
            gapPx = 10f,
            measurer = { it.length * 20f },
        )
        assertTrue(narrow.maxScrollPx > 0f)
        val scrolled = narrow.scrollToEnsureVisible(5, 0f)
        assertTrue(scrolled > 0f)
        assertEquals(5, narrow.indexAt(200f, scrolled))
        // Wrapping back to index 0 restores scroll to 0f so the leading inset stays visible.
        assertEquals(0f, narrow.scrollToEnsureVisible(0, scrolled), 0.001f)
    }
}
