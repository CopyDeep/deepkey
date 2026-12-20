package com.copydeep.deepkey.keyboard.t9

import com.copydeep.deepkey.keyboard.KeyboardMetrics
import com.copydeep.deepkey.keyboard.style.AdaptivePolicy
import com.copydeep.deepkey.keyboard.style.KeyboardEnvironment
import com.copydeep.deepkey.keyboard.style.KeyboardSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class T9MetricsTest {

    @Test
    fun portraitGeometryPreservesIos378PtProportionsOnTargetPhone() {
        // Target phone PLQ110: 1272 x 2800 @ 560 dpi (density 3.5).
        val env = KeyboardEnvironment.synthetic(
            windowWidthPx = 1272,
            density = 3.5f,
            displayWidthPx = 1272,
            displayHeightPx = 2800,
        )
        val m = T9Metrics.computePortrait(env, suggestionBarVisible = true)
        val expectedScale = 1272f / T9Metrics.REFERENCE_WIDTH_PT

        val expectedScaleY = expectedScale * T9Metrics.PORTRAIT_KEY_SCALE
        assertEquals(expectedScale, m.scaleX, 0.001f)
        assertEquals(expectedScaleY, m.scaleY, 0.001f)
        assertEquals(32f * expectedScaleY, m.pinyinBarHeightPx, 0.01f)
        assertEquals(51f * expectedScaleY, m.candidateBarHeightPx, 0.01f)
        assertEquals(217f * expectedScaleY, m.keyAreaHeightPx, 0.01f)
        assertEquals(78f * expectedScaleY, m.bottomAreaHeightPx, 0.01f)
        assertEquals(378f * expectedScaleY, m.totalHeightPx.toFloat(), 1.0f)
        assertEquals(m.pinyinBarHeightPx, m.candidateBarTopPx, 0.001f)
        assertEquals(m.pinyinBarHeightPx + m.candidateBarHeightPx, m.keyAreaTopPx, 0.001f)
        assertEquals(m.keyAreaHeightPx / T9Metrics.EXPANDED_PANEL_ROWS, m.expandedPanelRowHeightPx, 0.01f)
    }

    @Test
    fun shortScreenCapsPortraitHeightRatioCleanly() {
        // Compact 16:9 screen: 1080 x 1920 @ 3.0.
        val env = KeyboardEnvironment.synthetic(
            windowWidthPx = 1080,
            density = 3.0f,
            displayWidthPx = 1080,
            displayHeightPx = 1920,
        )
        val m = T9Metrics.computePortrait(env, suggestionBarVisible = true)
        assertTrue(
            "total height ${m.totalHeightPx} should stay within 42% cap",
            m.totalHeightPx <= (1920f * T9Metrics.MAX_PORTRAIT_T9_HEIGHT_RATIO + 2f),
        )
        assertTrue(m.scaleY < m.scaleX)
    }

    @Test
    fun buttonNavigationAndCustomOverridesApplyUniformly() {
        val buttonEnv = KeyboardEnvironment.synthetic(
            windowWidthPx = 1272,
            density = 3.5f,
            displayWidthPx = 1272,
            displayHeightPx = 2800,
            isButtonNavigation = true,
        )
        val buttonMetrics = T9Metrics.computePortrait(buttonEnv, suggestionBarVisible = true)
        assertEquals(
            AdaptivePolicy.BUTTON_NAV_PORTRAIT_BOTTOM_AREA_PT * buttonMetrics.scaleY,
            buttonMetrics.bottomAreaHeightPx,
            0.01f,
        )

        val customEnv = KeyboardEnvironment.synthetic(
            windowWidthPx = 1272,
            density = 3.5f,
            displayWidthPx = 1272,
            displayHeightPx = 2800,
            settings = KeyboardSettings(
                portraitBottomAreaPt = 40f,
                keyFontScale = 1.15f,
                chineseCandidateFontScale = 0.90f,
            ),
        )
        val defaultMetrics = T9Metrics.computePortrait(
            KeyboardEnvironment.synthetic(1272, 3.5f, 1272, 2800),
            suggestionBarVisible = true,
        )
        val customMetrics = T9Metrics.computePortrait(customEnv, suggestionBarVisible = true)
        assertEquals(40f * customMetrics.scaleY, customMetrics.bottomAreaHeightPx, 0.01f)
        assertEquals(defaultMetrics.letterFontSizePx * 1.15f, customMetrics.letterFontSizePx, 0.01f)
        assertEquals(defaultMetrics.pinyinBarFontSizePx * 0.90f, customMetrics.pinyinBarFontSizePx, 0.01f)
    }

    @Test
    fun barOffCollapsesPinyinAndCandidateBarsToTopPadding() {
        val env = KeyboardEnvironment.synthetic(1272, 3.5f, 1272, 2800)
        val m = T9Metrics.computePortrait(env, suggestionBarVisible = false)
        assertEquals(0f, m.pinyinBarHeightPx, 0.001f)
        assertEquals(0f, m.candidateBarHeightPx, 0.001f)
        assertEquals(T9Metrics.TOP_PADDING_PT * m.scaleY, m.keyAreaTopPx, 0.01f)
        assertNull(m.landscapePanel)
    }

    @Test
    fun landscapeGeometryReusesBarOffVerticalFrameAndSplits715PtContentBlock() {
        // Target phone PLQ110 in landscape: 2800 x 1272 @ 560 dpi (density 3.5).
        val env = KeyboardEnvironment.synthetic(
            windowWidthPx = 2800,
            density = 3.5f,
            displayWidthPx = 2800,
            displayHeightPx = 1272,
            landscape = true,
        )
        val landscapeMetrics = KeyboardMetrics.compute(env, suggestionBarVisible = false)
        val t9 = T9Metrics.computeLandscape(env, landscapeMetrics)

        assertTrue(t9.isLandscape)
        assertEquals(0f, t9.pinyinBarHeightPx, 0.001f)
        assertEquals(0f, t9.candidateBarHeightPx, 0.001f)
        assertEquals(landscapeMetrics.totalHeightPx, t9.totalHeightPx)
        assertEquals(landscapeMetrics.contentLeftPx, t9.contentLeftPx, 0.01f)
        assertEquals(landscapeMetrics.contentWidthPx, t9.contentWidthPx, 0.01f)
        assertEquals(landscapeMetrics.keyAreaTopPx, t9.keyAreaTopPx, 0.01f)
        assertEquals(landscapeMetrics.keyAreaHeightPx, t9.keyAreaHeightPx, 0.01f)
        assertEquals(landscapeMetrics.keyHeightPx, t9.keyHeightPx, 0.01f)
        assertEquals(landscapeMetrics.rowPitchPx, t9.rowPitchPx, 0.01f)

        val panel = t9.landscapePanel
        assertNotNull(panel)
        panel!!
        assertEquals(t9.keyAreaTopPx, panel.topPx, 0.01f)
        assertEquals(t9.keyAreaHeightPx, panel.heightPx, 0.01f)
        assertEquals(panel.heightPx / 4f, panel.rowHeightPx, 0.01f)
        assertEquals(T9Metrics.LANDSCAPE_PANEL_WIDTH_PT * t9.scaleX, panel.widthPx, 0.05f)
        assertEquals(T9Metrics.LANDSCAPE_PANEL_CAND_WIDTH_PT * t9.scaleX, panel.candidateWidthPx, 0.05f)
        assertTrue(panel.pinyinWidthPx > 0f)
        assertEquals(panel.rightPx, panel.pinyinLeftPx + panel.pinyinWidthPx, 0.05f)
        assertEquals(landscapeMetrics.chineseCandidateFontSizePx, panel.candidateFontSizePx, 0.01f)

        // Custom landscape bottom spacing and font scales propagate cleanly.
        val customEnv = env.copy(
            settings = KeyboardSettings(
                landscapeBottomAreaPt = 28f,
                keyFontScale = 1.15f,
                chineseCandidateFontScale = 0.90f,
            ),
        )
        val customBase = KeyboardMetrics.compute(customEnv, suggestionBarVisible = false)
        val customT9 = T9Metrics.computeLandscape(customEnv, customBase)
        assertEquals(28f * customBase.appearance.visualPtPx, customT9.bottomAreaHeightPx, 0.05f)
        assertEquals(t9.letterFontSizePx * 1.15f, customT9.letterFontSizePx, 0.05f)
        assertEquals(panel.pinyinFontSizePx * 0.90f, customT9.landscapePanel!!.pinyinFontSizePx, 0.05f)
    }

    @Test
    fun landscapeShortScreenRespectsFiftyPercentHeightCap() {
        val env = KeyboardEnvironment.synthetic(
            windowWidthPx = 1920,
            density = 3.0f,
            displayWidthPx = 1920,
            displayHeightPx = 1080,
            landscape = true,
        )
        val base = KeyboardMetrics.compute(env, suggestionBarVisible = false)
        val t9 = T9Metrics.computeLandscape(env, base)
        assertTrue(t9.totalHeightPx <= (1080f * AdaptivePolicy.MAX_LANDSCAPE_KEYBOARD_HEIGHT_RATIO).toInt())
        assertNotNull(t9.landscapePanel)
    }

    @Test
    fun hitBoundsExpandByHalfGapClampToGridEdgesAndAbsorbLandscapePanelGap() {
        val portraitEnv = KeyboardEnvironment.synthetic(
            windowWidthPx = 1272,
            density = 3.5f,
            displayWidthPx = 1272,
            displayHeightPx = 2800,
            landscape = false,
        )
        val portrait = T9Metrics.computePortrait(portraitEnv, suggestionBarVisible = true)
        val row0Col2 = T9Rect(
            left = portrait.xPx(T9Metrics.OUTER_MARGIN_PT + 2f * T9Metrics.COL_PITCH_PT),
            top = portrait.rowTopPx(0),
            right = portrait.xPx(T9Metrics.OUTER_MARGIN_PT + 2f * T9Metrics.COL_PITCH_PT) +
                portrait.widthPx(T9Metrics.COL_WIDTH_PT),
            bottom = portrait.rowBottomPx(0),
        )
        val hitRow0 = portrait.hitBoundsFor(row0Col2)
        val halfGapX = (portrait.colPitchPx - row0Col2.width) * 0.5f
        val halfGapY = (portrait.rowPitchPx - row0Col2.height) * 0.5f
        assertEquals(row0Col2.left - halfGapX, hitRow0.left, 0.01f)
        assertEquals(row0Col2.right + halfGapX, hitRow0.right, 0.01f)
        // Row 0 top clamps strictly to keyAreaTopPx (never reaches into candidate bar).
        assertEquals(portrait.keyAreaTopPx, hitRow0.top, 0.01f)
        assertEquals(row0Col2.bottom + halfGapY, hitRow0.bottom, 0.01f)

        // Landscape T9 col 1 sits directly right of landscapePanel: hitBounds.left extends to panel.rightPx.
        val landscapeEnv = KeyboardEnvironment.synthetic(
            windowWidthPx = 2800,
            density = 3.5f,
            displayWidthPx = 2800,
            displayHeightPx = 1272,
            landscape = true,
        )
        val base = KeyboardMetrics.compute(landscapeEnv, suggestionBarVisible = false)
        val landscape = T9Metrics.computeLandscape(landscapeEnv, base)
        val panel = landscape.landscapePanel!!
        val col1Row1 = T9Rect(
            left = landscape.xPx(T9Metrics.LANDSCAPE_RIGHT_GRID_X_PT),
            top = landscape.rowTopPx(1),
            right = landscape.xPx(T9Metrics.LANDSCAPE_RIGHT_GRID_X_PT) +
                landscape.widthPx(T9Metrics.LANDSCAPE_COL_WIDTH_PT),
            bottom = landscape.rowBottomPx(1),
        )
        val hitCol1 = landscape.hitBoundsFor(col1Row1)
        assertEquals(panel.rightPx, hitCol1.left, 0.01f)
        assertTrue(hitCol1.top < col1Row1.top)
        assertTrue(hitCol1.bottom > col1Row1.bottom)
    }

    @Test
    fun narrowPortraitWindowKeepsT9SymbolBlockInsideT9KeyAreaAndDpiImmune() {
        val narrowEnv = KeyboardEnvironment.synthetic(
            windowWidthPx = 600,
            density = 3.0f,
            displayWidthPx = 1080,
            displayHeightPx = 2400,
            landscape = false,
        )
        val qwerty = KeyboardMetrics.compute(narrowEnv, suggestionBarVisible = true)
        val t9 = T9Metrics.computePortrait(narrowEnv, suggestionBarVisible = true)
        assertEquals(t9.scaleX * T9Metrics.PORTRAIT_KEY_SCALE, t9.scaleY, 0.0001f)
        assertTrue(
            "QWERTY symbol block (${qwerty.keyAreaHeightPx}) must fit inside T9 key area (${t9.keyAreaHeightPx})",
            qwerty.keyAreaHeightPx <= t9.keyAreaHeightPx,
        )

        // Changing Display Size density on 1080x2400 keeps T9 key height identical in px.
        val t9At30 = T9Metrics.computePortrait(
            KeyboardEnvironment.synthetic(1080, 3.0f, 1080, 2400),
            suggestionBarVisible = true,
        )
        val t9At40 = T9Metrics.computePortrait(
            KeyboardEnvironment.synthetic(1080, 4.0f, 1080, 2400),
            suggestionBarVisible = true,
        )
        assertEquals(t9At30.keyHeightPx, t9At40.keyHeightPx, 0.01f)
        assertEquals(t9At30.totalHeightPx, t9At40.totalHeightPx)
    }
}
