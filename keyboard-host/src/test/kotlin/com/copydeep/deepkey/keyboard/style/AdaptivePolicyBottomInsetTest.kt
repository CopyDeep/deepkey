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
    fun solvePortraitVerticalAppliesNavigationBarPolicyConsistently() {
        val gestureEnv = KeyboardEnvironment.synthetic(
            windowWidthPx = 1272,
            density = 3.5f,
            displayHeightPx = 2800,
            navigationBarBottomInsetPx = 154,
        )
        val gestureSolved = AdaptivePolicy.solvePortraitVertical(
            environment = gestureEnv,
            referenceWidthPt = KeyboardReference.WIDTH_PT,
            keyHeightPt = KeyboardReference.KEY_HEIGHT_PT,
            totalRefHeightPt = KeyboardReference.SUGGESTION_BAR_HEIGHT_PT +
                KeyboardReference.KEY_AREA_HEIGHT_PT +
                KeyboardReference.BOTTOM_AREA_HEIGHT_PT,
            maxHeightRatio = AdaptivePolicy.MAX_PORTRAIT_KEYBOARD_HEIGHT_RATIO,
            defaultGestureBottomPt = KeyboardReference.BOTTOM_AREA_HEIGHT_PT,
        )
        assertEquals(0, gestureSolved.bottomExtensionPx)
        assertEquals(gestureSolved.defaultBottomAreaPx, gestureSolved.bottomAreaHeightPx, 0.001f)

        val buttonEnv = gestureEnv.copy(isButtonNavigation = true)
        val buttonSolved = AdaptivePolicy.solvePortraitVertical(
            environment = buttonEnv,
            referenceWidthPt = KeyboardReference.WIDTH_PT,
            keyHeightPt = KeyboardReference.KEY_HEIGHT_PT,
            totalRefHeightPt = KeyboardReference.SUGGESTION_BAR_HEIGHT_PT +
                KeyboardReference.KEY_AREA_HEIGHT_PT +
                KeyboardReference.BOTTOM_AREA_HEIGHT_PT,
            maxHeightRatio = AdaptivePolicy.MAX_PORTRAIT_KEYBOARD_HEIGHT_RATIO,
            defaultGestureBottomPt = KeyboardReference.BOTTOM_AREA_HEIGHT_PT,
        )
        assertEquals(154, buttonSolved.bottomExtensionPx)
        assertEquals(buttonSolved.defaultBottomAreaPx, buttonSolved.bottomAreaHeightPx, 0.001f)
        assertEquals("tall 20:9 phone must keep capFactor=1.0 under 3-button nav", 1f, buttonSolved.capFactor, 0.001f)
    }

    @Test
    fun portraitHeightCapIncludesButtonNavExtensionAndOversizedGestureInset() {
        // Short 16:9 high-DPI screen with 3-button navigation bar (48dp @3.5x = 168px).
        val button16x9 = KeyboardEnvironment.synthetic(
            windowWidthPx = 1080,
            density = 3.5f,
            displayWidthPx = 1080,
            displayHeightPx = 1920,
            isButtonNavigation = true,
            navigationBarBottomInsetPx = 168,
        )
        val metrics16x9 = com.copydeep.deepkey.keyboard.KeyboardMetrics.compute(
            environment = button16x9,
            suggestionBarVisible = true,
        )
        assertEquals(168, metrics16x9.bottomExtensionPx)
        assertTrue(
            "16:9 3-button portrait total height ${metrics16x9.totalHeightPx} must stay within 38% cap",
            metrics16x9.totalHeightPx <= 1920f * AdaptivePolicy.MAX_PORTRAIT_KEYBOARD_HEIGHT_RATIO + 1f,
        )
        assertTrue(metrics16x9.heightCapFactor < 1f)

        // Compact 1080x1600 screen with 3-button navigation bar (144px).
        val compactButton = KeyboardEnvironment.synthetic(
            windowWidthPx = 1080,
            density = 3.0f,
            displayWidthPx = 1080,
            displayHeightPx = 1600,
            isButtonNavigation = true,
            navigationBarBottomInsetPx = 144,
        )
        val metricsCompact = com.copydeep.deepkey.keyboard.KeyboardMetrics.compute(
            environment = compactButton,
            suggestionBarVisible = true,
        )
        assertTrue(
            "compact 3-button portrait total height ${metricsCompact.totalHeightPx} must stay within 38% cap",
            metricsCompact.totalHeightPx <= 1600f * AdaptivePolicy.MAX_PORTRAIT_KEYBOARD_HEIGHT_RATIO + 1f,
        )

        // Gesture navigation with an oversized bottom inset on a short screen stays within 38% cap.
        val oversizedGesture = KeyboardEnvironment.synthetic(
            windowWidthPx = 1080,
            density = 3.0f,
            displayWidthPx = 1080,
            displayHeightPx = 1600,
            isButtonNavigation = false,
            navigationBarBottomInsetPx = 180,
        )
        val metricsGesture = com.copydeep.deepkey.keyboard.KeyboardMetrics.compute(
            environment = oversizedGesture,
            suggestionBarVisible = true,
        )
        assertEquals(0, metricsGesture.bottomExtensionPx)
        assertTrue(
            "oversized gesture inset total height ${metricsGesture.totalHeightPx} must stay within 38% cap",
            metricsGesture.totalHeightPx <= 1600f * AdaptivePolicy.MAX_PORTRAIT_KEYBOARD_HEIGHT_RATIO + 1f,
        )

        // Tall 20:9 flagship phone with 3-button navigation (168px) must NOT be over-compressed.
        val flagshipButton = KeyboardEnvironment.synthetic(
            windowWidthPx = 1272,
            density = 3.5f,
            displayWidthPx = 1272,
            displayHeightPx = 2800,
            isButtonNavigation = true,
            navigationBarBottomInsetPx = 168,
        )
        val metricsFlagship = com.copydeep.deepkey.keyboard.KeyboardMetrics.compute(
            environment = flagshipButton,
            suggestionBarVisible = true,
        )
        assertEquals(1f, metricsFlagship.heightCapFactor, 0.001f)
        assertTrue(metricsFlagship.totalHeightPx <= 2800f * AdaptivePolicy.MAX_PORTRAIT_KEYBOARD_HEIGHT_RATIO + 1f)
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
