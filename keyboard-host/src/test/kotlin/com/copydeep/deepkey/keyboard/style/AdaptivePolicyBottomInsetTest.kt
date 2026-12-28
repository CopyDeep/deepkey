package com.copydeep.deepkey.keyboard.style

import com.copydeep.deepkey.keyboard.KeyboardGeometryStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AdaptivePolicyBottomInsetTest {

    @Test
    fun gestureNavigationAbsorbsTheInsetIntoTheBottomBlankArea() {
        assertEquals(0, AdaptivePolicy.navigationBarExtensionPx(154, isButtonNavigation = false))
        assertEquals(
            "a blank area taller than the inset is kept",
            231f,
            AdaptivePolicy.resolvedBottomAreaHeightPx(231f, 154, isButtonNavigation = false),
            0.001f,
        )
        assertEquals(
            "a user-shrunk blank area is backstopped by the inset",
            154f,
            AdaptivePolicy.resolvedBottomAreaHeightPx(30f, 154, isButtonNavigation = false),
            0.001f,
        )
        assertEquals(
            0f,
            AdaptivePolicy.resolvedBottomAreaHeightPx(-8f, -4, isButtonNavigation = false),
            0.001f,
        )
        assertEquals(
            120f,
            AdaptivePolicy.resolvedBottomAreaHeightPx(Float.NaN, 120, isButtonNavigation = false),
            0.001f,
        )
    }

    @Test
    fun buttonNavigationAppendsTheStripBelowTheBlankArea() {
        assertEquals(154, AdaptivePolicy.navigationBarExtensionPx(154, isButtonNavigation = true))
        assertEquals(0, AdaptivePolicy.navigationBarExtensionPx(-8, isButtonNavigation = true))
        assertEquals(
            "the compact bottom blank area stays the net gap above the bar",
            30f,
            AdaptivePolicy.resolvedBottomAreaHeightPx(30f, 154, isButtonNavigation = true),
            0.001f,
        )
    }

    @Test
    fun insetAndNavigationRefreshPredicateNeverSwallowsUnappliedChanges() {
        // Unchanged cached environment is a no-op.
        assertFalse(
            KeyboardGeometryStore.needsInsetOrNavRefresh(
                cachedIsButtonNav = false,
                cachedInsetPx = 56,
                latestIsButtonNav = false,
                latestInsetPx = 56,
                recordedInsetPx = 56,
            ),
        )
        // Switching navigation mode while inset stays identical still requires refresh.
        assertTrue(
            KeyboardGeometryStore.needsInsetOrNavRefresh(
                cachedIsButtonNav = false,
                cachedInsetPx = 56,
                latestIsButtonNav = true,
                latestInsetPx = 56,
                recordedInsetPx = 56,
            ),
        )
        // P0 regression: once onMeasure records recordedInsetPx = 154 while
        // cached environment still holds 56, cache validation must still return true.
        assertTrue(
            KeyboardGeometryStore.needsInsetOrNavRefresh(
                cachedIsButtonNav = true,
                cachedInsetPx = 56,
                latestIsButtonNav = true,
                latestInsetPx = 154,
                recordedInsetPx = 154,
            ),
        )
        // Recorded inset differing from cached inset triggers refresh even if
        // a detached read still sees the cached value.
        assertTrue(
            KeyboardGeometryStore.needsInsetOrNavRefresh(
                cachedIsButtonNav = true,
                cachedInsetPx = 56,
                latestIsButtonNav = true,
                latestInsetPx = 56,
                recordedInsetPx = 154,
            ),
        )
        // Negative insets sanitize to 0 and match cached 0.
        assertFalse(
            KeyboardGeometryStore.needsInsetOrNavRefresh(
                cachedIsButtonNav = false,
                cachedInsetPx = 0,
                latestIsButtonNav = false,
                latestInsetPx = -12,
                recordedInsetPx = 0,
            ),
        )
    }
}
