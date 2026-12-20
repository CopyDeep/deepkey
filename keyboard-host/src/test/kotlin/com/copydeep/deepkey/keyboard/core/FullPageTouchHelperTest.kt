package com.copydeep.deepkey.keyboard.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FullPageTouchHelperTest {

    private enum class Button { LEFT, RIGHT }

    @Test
    fun latchingControlPressCancelsPermanentlyOnLeaveAndCommitsOnlyWhenStillInside() {
        val press = LatchingControlPress<Button>()
        assertFalse(press.isActive)
        assertNull(press.pressedTarget)

        // Normal tap inside target commits.
        press.start(Button.LEFT)
        assertTrue(press.isActive)
        assertEquals(Button.LEFT, press.pressedTarget)
        assertFalse(press.update(Button.LEFT))
        assertEquals(Button.LEFT, press.finish(Button.LEFT))
        assertFalse(press.isActive)

        // Sliding off cancels highlight permanently; sliding back does not resurrect it.
        press.start(Button.RIGHT)
        assertTrue(press.update(null))
        assertNull(press.pressedTarget)
        assertFalse(press.update(Button.RIGHT))
        assertNull(press.pressedTarget)
        assertNull(press.finish(Button.RIGHT))
        assertFalse(press.isActive)

        // Release outside target cancels commit even if pressedTarget was still set.
        press.start(Button.LEFT)
        assertNull(press.finish(Button.RIGHT))
        assertFalse(press.isActive)
    }

    @Test
    fun resolveDragAxisArbitratesHorizontalVerticalAndBelowSlop() {
        assertEquals(DragAxis.NONE, resolveDragAxis(dx = 5f, dy = 5f, slopPx = 10f))
        assertEquals(DragAxis.HORIZONTAL, resolveDragAxis(dx = 10f, dy = 10f, slopPx = 10f))
        assertEquals(DragAxis.HORIZONTAL, resolveDragAxis(dx = -15f, dy = 8f, slopPx = 10f))
        assertEquals(DragAxis.VERTICAL, resolveDragAxis(dx = 8f, dy = 15f, slopPx = 10f))
        assertEquals(DragAxis.VERTICAL, resolveDragAxis(dx = -9f, dy = -10f, slopPx = 10f))
    }
}
