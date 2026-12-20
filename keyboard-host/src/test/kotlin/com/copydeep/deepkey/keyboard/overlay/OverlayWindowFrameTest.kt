package com.copydeep.deepkey.keyboard.overlay

import com.copydeep.deepkey.keyboard.popup.OverlayPopupWindow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OverlayWindowFrameTest {

    @Test
    fun computeFrameFloorsOriginAndCeilsFarEdgeWithoutSubpixelDrift() {
        val frame = OverlayPopupWindow.computeFrame(
            contentLeft = 10.4f,
            contentTop = -25.2f,
            contentWidth = 100.5f,
            contentHeight = 50.3f,
            paddingPx = 14.2f,
        )

        // floor(10.4 - 14.2) = floor(-3.8) = -4
        assertEquals(-4, frame.windowLeft)
        // floor(-25.2 - 14.2) = floor(-39.4) = -40
        assertEquals(-40, frame.windowTop)
        // ceil(10.4 + 100.5 + 14.2) = ceil(125.1) = 126 -> width = 130
        assertEquals(130, frame.windowWidth)
        // ceil(-25.2 + 50.3 + 14.2) = ceil(39.3) = 40 -> height = 80
        assertEquals(80, frame.windowHeight)
        assertEquals(14.4f, frame.drawOffsetX, 0.001f)
        assertEquals(14.8f, frame.drawOffsetY, 0.001f)
        assertTrue(frame.windowLeft + frame.drawOffsetX == 10.4f)
        assertTrue(frame.windowTop + frame.drawOffsetY == -25.2f)
    }

    @Test
    fun computeFrameHandlesZeroDimensionSafely() {
        val frame = OverlayPopupWindow.computeFrame(
            contentLeft = 0f,
            contentTop = 0f,
            contentWidth = 0f,
            contentHeight = 0f,
            paddingPx = 0f,
        )
        assertEquals(0, frame.windowWidth)
        assertEquals(0, frame.windowHeight)
        assertEquals(0f, frame.drawOffsetX, 0.001f)
        assertEquals(0f, frame.drawOffsetY, 0.001f)
    }
}
