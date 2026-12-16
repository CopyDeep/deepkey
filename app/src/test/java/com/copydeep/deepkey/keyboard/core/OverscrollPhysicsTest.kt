package com.copydeep.deepkey.keyboard.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OverscrollPhysicsTest {

    @Test
    fun inBoundsValuesPassThroughUnchanged() {
        assertEquals(0f, OverscrollPhysics.damp(0f, 500f, 200f), 0.0001f)
        assertEquals(250f, OverscrollPhysics.damp(250f, 500f, 200f), 0.0001f)
        assertEquals(500f, OverscrollPhysics.damp(500f, 500f, 200f), 0.0001f)
    }

    @Test
    fun overscrollAppliesAsymptoticResistanceBelowZeroAndPastMax() {
        val limit = 200f
        val negSmall = OverscrollPhysics.damp(-50f, 500f, limit)
        val negLarge = OverscrollPhysics.damp(-5000f, 500f, limit)
        assertTrue("negative overscroll should move below 0: $negSmall", negSmall < 0f)
        assertTrue("larger pull should stretch further: $negLarge < $negSmall", negLarge < negSmall)
        assertTrue("overscroll must stay strictly within -limit: $negLarge", negLarge > -limit)

        val posSmall = OverscrollPhysics.damp(550f, 500f, limit)
        val posLarge = OverscrollPhysics.damp(5500f, 500f, limit)
        assertTrue("positive overscroll should exceed max: $posSmall", posSmall > 500f)
        assertTrue("larger pull should stretch further: $posLarge > $posSmall", posLarge > posSmall)
        assertTrue("overscroll must stay strictly within max + limit: $posLarge", posLarge < 500f + limit)
    }

    @Test
    fun shortContentWithZeroMaxScrollStillAllowsSymmetricOverscroll() {
        val left = OverscrollPhysics.damp(-100f, 0f, 180f)
        val right = OverscrollPhysics.damp(100f, 0f, 180f)
        assertEquals(-left, right, 0.001f)
        assertTrue("short content should stretch smoothly past 0: $right", right in 30f..60f)
    }

    @Test
    fun undampIsTheExactInverseOfDampForSeamlessMidBounceCatch() {
        val samples = listOf(-400f, -80f, -12f, 0f, 120f, 300f, 312f, 380f, 700f)
        for (raw in samples) {
            val damped = OverscrollPhysics.damp(raw, maxScroll = 300f, maxOverscrollPx = 150f)
            val recovered = OverscrollPhysics.undamp(damped, maxScroll = 300f, maxOverscrollPx = 150f)
            assertEquals("round-trip failed for raw=$raw", raw, recovered, 0.01f)
        }
    }

    @Test
    fun nonPositiveLimitFallsBackToHardClamp() {
        assertEquals(0f, OverscrollPhysics.damp(-50f, 200f, 0f), 0.0001f)
        assertEquals(200f, OverscrollPhysics.damp(260f, 200f, -10f), 0.0001f)
        assertEquals(0f, OverscrollPhysics.damp(-50f, 200f, Float.NaN), 0.0001f)
    }

    @Test
    fun nonFiniteInputsNeverPropagateNaNOrInfinity() {
        assertEquals(0f, OverscrollPhysics.damp(Float.NaN, 200f, 100f), 0.0001f)
        assertEquals(0f, OverscrollPhysics.damp(Float.POSITIVE_INFINITY, 200f, 100f), 0.0001f)
        assertEquals(0f, OverscrollPhysics.undamp(Float.NaN, 200f, 100f), 0.0001f)
        assertEquals(0f, OverscrollPhysics.undamp(Float.NEGATIVE_INFINITY, 200f, 100f), 0.0001f)
    }
}
