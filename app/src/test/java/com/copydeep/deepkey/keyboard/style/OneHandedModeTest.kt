package com.copydeep.deepkey.keyboard.style

import org.junit.Assert.assertEquals
import org.junit.Test

class OneHandedModeTest {

    @Test
    fun globeMenuCyclesOffLeftRightOff() {
        assertEquals(OneHandedMode.LEFT, OneHandedMode.OFF.next())
        assertEquals(OneHandedMode.RIGHT, OneHandedMode.LEFT.next())
        assertEquals(OneHandedMode.OFF, OneHandedMode.RIGHT.next())
    }
}
