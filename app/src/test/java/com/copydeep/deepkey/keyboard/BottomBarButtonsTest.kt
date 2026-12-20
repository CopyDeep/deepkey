package com.copydeep.deepkey.keyboard

import com.copydeep.deepkey.keyboard.style.KeyboardEnvironment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BottomBarButtonsTest {

    private fun metrics(
        isButtonNavigation: Boolean = false,
        landscape: Boolean = false,
    ): KeyboardMetrics = KeyboardMetrics.compute(
        environment = KeyboardEnvironment.synthetic(
            windowWidthPx = if (landscape) 2800 else 1272,
            density = 3.5f,
            landscape = landscape,
            isButtonNavigation = isButtonNavigation,
        ),
        suggestionBarVisible = true,
    )

    @Test
    fun portraitShowsDismissAndClipboardButtonsInTheBottomArea() {
        val metrics = metrics()
        assertTrue(BottomBarButtons.isVisible(metrics))
        val cy = BottomBarButtons.centerY(metrics)
        val left = BottomBarButtons.centerX(metrics, BottomBarButtons.HIDE_KEYBOARD)
        val right = BottomBarButtons.centerX(metrics, BottomBarButtons.CLIPBOARD)

        assertEquals(BottomBarButtons.HIDE_KEYBOARD, BottomBarButtons.buttonAt(metrics, left, cy))
        assertEquals(BottomBarButtons.CLIPBOARD, BottomBarButtons.buttonAt(metrics, right, cy))
        assertTrue(left < metrics.contentWidthPx / 2f)
        assertTrue(right > metrics.contentWidthPx / 2f)
        assertEquals(
            BottomBarButtons.NONE,
            BottomBarButtons.buttonAt(metrics, metrics.contentWidthPx / 2f, cy),
        )
        assertEquals(
            BottomBarButtons.NONE,
            BottomBarButtons.buttonAt(metrics, left, cy + BottomBarButtons.HIT_HALF_PT * 2f * metrics.appearance.visualPtPx),
        )
    }

    @Test
    fun shortBottomAreaHidesTheButtons() {
        assertFalse(BottomBarButtons.isVisible(metrics(isButtonNavigation = true)))
        assertEquals(
            BottomBarButtons.NONE,
            BottomBarButtons.buttonAt(metrics(isButtonNavigation = true), 100f, 100f),
        )
    }

    @Test
    fun landscapeDefaultBottomAreaHidesTheButtons() {
        assertFalse(BottomBarButtons.isVisible(metrics(landscape = true)))
    }
}
