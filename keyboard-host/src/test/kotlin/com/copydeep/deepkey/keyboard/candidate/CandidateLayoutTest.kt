package com.copydeep.deepkey.keyboard.candidate

import com.copydeep.deepkey.keyboard.KeyboardMetrics
import com.copydeep.deepkey.keyboard.style.KeyboardEnvironment
import com.copydeep.deepkey.keyboard.theme.TextMeasurer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CandidateLayoutTest {

    private val metrics = KeyboardMetrics.compute(
        KeyboardEnvironment.synthetic(windowWidthPx = 1272, density = 3.5f),
        suggestionBarVisible = true,
    )

    private val measurer = TextMeasurer { it.length * 10f }

    @Test
    fun quickTypeSplitsTheContentBlockIntoThreeCells() {
        val cellWidth = QuickTypeStripLayout.cellWidth(300f)
        assertEquals(100f, cellWidth, 0.001f)
        assertEquals(20f, QuickTypeStripLayout.cellLeft(0, 20f, cellWidth), 0.001f)
        assertEquals(220f, QuickTypeStripLayout.cellLeft(2, 20f, cellWidth), 0.001f)
        assertEquals(0, QuickTypeStripLayout.indexAt(20f, 20f, 300f))
        assertEquals(1, QuickTypeStripLayout.indexAt(150f, 20f, 300f))
        assertEquals(2, QuickTypeStripLayout.indexAt(319f, 20f, 300f))
        assertEquals(-1, QuickTypeStripLayout.indexAt(10f, 20f, 300f))
    }

    @Test
    fun quickTypeHidesOnlyDividersAdjacentToPressedCell() {
        // Unpressed: both dividers visible.
        assertTrue(QuickTypeStripLayout.isDividerVisible(1, -1))
        assertTrue(QuickTypeStripLayout.isDividerVisible(2, -1))
        // Left cell pressed: divider 1 hidden, divider 2 stays visible.
        assertFalse(QuickTypeStripLayout.isDividerVisible(1, 0))
        assertTrue(QuickTypeStripLayout.isDividerVisible(2, 0))
        // Middle cell pressed: both adjacent dividers hidden.
        assertFalse(QuickTypeStripLayout.isDividerVisible(1, 1))
        assertFalse(QuickTypeStripLayout.isDividerVisible(2, 1))
        // Right cell pressed: divider 1 stays visible, divider 2 hidden.
        assertTrue(QuickTypeStripLayout.isDividerVisible(1, 2))
        assertFalse(QuickTypeStripLayout.isDividerVisible(2, 2))
    }

    @Test
    fun chineseStripUsesMeasuredWidthsAndScrollsToTheEnd() {
        val labels = listOf("a", "bb", "ccc")
        val layout = ChineseStripLayout(
            labels = labels,
            strip = metrics.strip,
            contentLeftPx = 0f,
            viewportWidthPx = 100f,
            measurer = measurer,
        )

        val padding = metrics.strip.cellPaddingPx * 2f
        val gap = metrics.strip.gapPx
        val firstWidth = 10f + padding
        assertEquals(firstWidth, layout.cellWidth(0), 0.001f)
        assertEquals(
            metrics.strip.leftInsetPx * 2f + (10f + 20f + 30f) + 3f * padding + 2f * gap,
            layout.contentWidthPx,
            0.001f,
        )
        assertEquals(layout.contentWidthPx - 100f, layout.maxScrollPx, 0.001f)
        assertEquals(0, layout.indexAt(layout.cellLeft(0, 0f) + 1f, 0f))
        assertEquals(-1, layout.indexAt(layout.contentWidthPx + 10f, 0f))
    }

    @Test
    fun chineseStripScrollForCandidateMatchesCumulativeCellWidths() {
        val layout = ChineseStripLayout(
            labels = listOf("a", "b", "c"),
            strip = metrics.strip,
            contentLeftPx = 0f,
            viewportWidthPx = 50f,
            measurer = measurer,
        )
        val gap = metrics.strip.gapPx
        assertEquals(0f, layout.scrollForCandidate(0), 0.001f)
        assertEquals(
            layout.cellWidth(0) + gap,
            layout.scrollForCandidate(1),
            0.001f,
        )
        assertEquals(
            layout.cellWidth(0) + gap + layout.cellWidth(1) + gap,
            layout.scrollForCandidate(2),
            0.001f,
        )
    }

    @Test
    fun emptyChineseStripHasNoScrollableContent() {
        val layout = ChineseStripLayout(
            labels = emptyList(),
            strip = metrics.strip,
            contentLeftPx = 0f,
            viewportWidthPx = 100f,
            measurer = measurer,
        )
        assertEquals(0f, layout.contentWidthPx, 0.001f)
        assertEquals(0f, layout.maxScrollPx, 0.001f)
        assertEquals(-1, layout.indexAt(0f, 0f))
    }

    @Test
    fun chineseStripCapsAndEllipsizesVeryLongCandidateWhileKeepingNeighborsReachable() {
        val breakMeasurer = object : TextMeasurer {
            override fun measure(text: String): Float = text.length * 10f
            override fun breakText(text: String, maxWidth: Float): Int =
                (maxWidth / 10f).toInt().coerceIn(0, text.length)
        }
        val longPhrase = "北京市朝阳区建国门外大街一号国贸大厦A座88层收件人张三"
        val viewportWidth = 300f
        val layout = ChineseStripLayout(
            labels = listOf(longPhrase, "游戏"),
            strip = metrics.strip,
            contentLeftPx = 0f,
            viewportWidthPx = viewportWidth,
            measurer = breakMeasurer,
        )

        val cap = viewportWidth * ChineseStripLayout.MAX_CELL_WIDTH_RATIO
        assertTrue("long candidate cell should be capped at 78% viewport", layout.cellWidth(0) <= cap + 0.01f)
        assertTrue("long candidate should be ellipsized", layout.displayText(0).endsWith("…"))
        assertTrue("truncated text should be shorter than raw", layout.displayText(0).length < longPhrase.length)
        assertEquals("short neighbor stays untouched", "游戏", layout.displayText(1))
        assertEquals(
            "second candidate remains visible inside viewport",
            1,
            layout.indexAt(layout.cellLeft(1, 0f) + 5f, 0f),
        )
    }

    @Test
    fun panelGridPutsShortCandidatesInTheHeaderAndWrapsLongOnes() {
        val labels = List(20) { "候选${it % 3}" }
        val layout = ChinesePanelLayout(
            labels = labels,
            panel = metrics.panel,
            gridLeftPx = 10f,
            gridWidthPx = 400f,
            headerHeightPx = 50f,
            rowHeightPx = 40f,
            viewportHeightPx = 200f,
            measurer = measurer,
        )

        assertTrue(layout.cells.isNotEmpty())
        assertEquals(labels.size, layout.cells.size)
        assertTrue(layout.gridRows > 0)
        assertEquals(0, layout.cells.first().row)
        assertTrue(layout.gridContentHeightPx > 0f)
        assertTrue(layout.maxScrollPx >= 0f)
    }

    @Test
    fun panelHitTestFindsTheCellUnderThePoint() {
        val labels = List(12) { "c$it" }
        val layout = ChinesePanelLayout(
            labels = labels,
            panel = metrics.panel,
            gridLeftPx = 0f,
            gridWidthPx = 400f,
            headerHeightPx = 50f,
            rowHeightPx = 40f,
            viewportHeightPx = 200f,
            measurer = measurer,
        )

        val first = layout.cells.first()
        val bounds = layout.cellBounds(first, 0f)
        assertEquals(first.index, layout.indexAt(bounds.centerX, bounds.centerY, 0f))
        assertEquals(-1, layout.indexAt(-10f, bounds.centerY, 0f))
    }

    @Test
    fun emptyPanelHasNoCells() {
        val layout = ChinesePanelLayout(
            labels = emptyList(),
            panel = metrics.panel,
            gridLeftPx = 0f,
            gridWidthPx = 400f,
            headerHeightPx = 50f,
            rowHeightPx = 40f,
            viewportHeightPx = 200f,
            measurer = measurer,
        )
        assertTrue(layout.cells.isEmpty())
        assertEquals(0, layout.gridRows)
        assertEquals(0f, layout.maxScrollPx, 0.001f)
    }

    @Test
    fun chineseStripAndPanelSnapInterItemGapsWithoutCapturingTrailingEmptySpace() {
        val strip = ChineseStripLayout(
            labels = listOf("你", "好"),
            strip = metrics.strip,
            contentLeftPx = 0f,
            viewportWidthPx = 600f,
            measurer = measurer,
        )
        val firstLeft = strip.cellLeft(0, 0f)
        val firstRight = firstLeft + strip.cellWidth(0)
        val secondLeft = strip.cellLeft(1, 0f)
        val secondRight = secondLeft + strip.cellWidth(1)
        val mid = (firstRight + secondLeft) * 0.5f

        // Leading inset snaps to first candidate.
        assertEquals(0, strip.indexAt(0f, 0f))
        // Inter-item gap splits cleanly at midpoint.
        assertEquals(0, strip.indexAt(mid - 0.1f, 0f))
        assertEquals(1, strip.indexAt(mid + 0.1f, 0f))
        // Empty space far past the last candidate returns -1.
        assertEquals(-1, strip.indexAt(secondRight + metrics.strip.gapPx + 20f, 0f))

        // Expanded panel row: leading inset + inter-cell gap split, trailing void ignored.
        val leadingInset = metrics.panel.leftInsetPx + metrics.panel.contentInsetPx
        val panel = ChinesePanelLayout(
            labels = listOf("你", "好"),
            panel = metrics.panel,
            gridLeftPx = leadingInset,
            gridWidthPx = 600f,
            headerHeightPx = 50f,
            rowHeightPx = 40f,
            viewportHeightPx = 200f,
            measurer = measurer,
        )
        val c0 = panel.cells[0]
        val c1 = panel.cells[1]
        val panelMid = (c0.left + c0.width + c1.left) * 0.5f
        assertEquals(0, panel.indexAt(0f, 25f, 0f))
        assertEquals(0, panel.indexAt(panelMid - 0.1f, 25f, 0f))
        assertEquals(1, panel.indexAt(panelMid + 0.1f, 25f, 0f))
        assertEquals(-1, panel.indexAt(c1.left + c1.width + metrics.panel.itemGapPx + 20f, 25f, 0f))
    }

    @Test
    fun panelIndexAtRejectsClippedRowsOutsideVisibleViewport() {
        val labels = (1..36).map { "词$it" }
        val sticky = ChinesePanelLayout(
            labels = labels,
            panel = metrics.panel,
            gridLeftPx = 0f,
            gridWidthPx = 400f,
            headerHeightPx = 50f,
            rowHeightPx = 40f,
            viewportHeightPx = 80f, // 2 visible rows below 50px header -> visible y in [0, 130)
            measurer = measurer,
            stickyHeader = true,
        )
        val sampleX = sticky.cells[0].left + 5f
        assertTrue(sticky.indexAt(sampleX, 125f, 0f) >= 0)
        assertEquals(-1, sticky.indexAt(sampleX, 130f, 0f))
        assertEquals(-1, sticky.indexAt(sampleX, -1f, 0f))

        val nonSticky = ChinesePanelLayout(
            labels = labels,
            panel = metrics.panel,
            gridLeftPx = 0f,
            gridWidthPx = 400f,
            headerHeightPx = 0f,
            rowHeightPx = 40f,
            viewportHeightPx = 80f,
            measurer = measurer,
            stickyHeader = false,
        )
        assertTrue(nonSticky.indexAt(sampleX, 10f, 40f) >= 0)
        assertEquals(-1, nonSticky.indexAt(sampleX, -5f, 40f))
        assertEquals(-1, nonSticky.indexAt(sampleX, 80f, 0f))
    }
}
