package com.copydeep.deepkey.keyboard.style

/**
 * Every geometry and type value measured from the iOS 18 reference keyboard.
 *
 * This is the only place measured reference numbers live. Device-dependent
 * policy (clamps, breakpoints, content widths) belongs in [AdaptivePolicy];
 * Android pixels are produced by [KeyboardMetrics].
 *
 * Reference device: iPhone 16 Pro Max, 440 x 956 pt @3x, iOS 18.7.8.
 * Landscape uses the measured 715 pt content block of the same device.
 */
object KeyboardReference {

    // Shared portrait reference.
    const val WIDTH_PT = 440f
    const val TOP_PADDING_PT = 8f
    /** iOS 26/27 suggestion/candidate strip height. */
    const val SUGGESTION_BAR_HEIGHT_PT = 44f
    /** No extra band between the strip and row 1: the strip and bottom band are equal. */
    const val KEY_AREA_TOP_GAP_PT = 0f
    const val SUGGESTION_FONT_SIZE_PT = 17f
    /** QuickType divider ink height inside the 44pt portrait bar (iOS 26/27: 24pt). */
    const val SUGGESTION_DIVIDER_HEIGHT_PT = 24f
    /** Four 42pt key rows with three 11pt gaps (iOS 26/27). */
    const val KEY_AREA_HEIGHT_PT = 201f
    /** Bottom band matches the 44pt candidate strip and hosts the two corner buttons. */
    const val BOTTOM_AREA_HEIGHT_PT = 44f
    const val KEY_HEIGHT_PT = 42f
    const val ROW_PITCH_PT = 53f
    /** Global key-size increase used by the QWERTY portrait/landscape layouts. */
    const val PORTRAIT_KEY_SCALE = 1.10f
    const val LANDSCAPE_KEY_SCALE = 1.10f
    const val FONT_SIZE_PT = 25f
    const val SPECIAL_FONT_SIZE_PT = 16f
    /**
     * Portrait Chinese candidate size in reference points (scaled by scaleY so
     * its ratio to the 44pt candidate bar stays constant across every DPI,
     * matching 57.336px on the 1272px reference phone).
     */
    const val CHINESE_CANDIDATE_FONT_SIZE_PT = 17f * (3.5f / 3f)

    // Landscape reference: 956 x 440 pt, measured content block 715 pt wide.
    const val LANDSCAPE_CONTENT_WIDTH_PT = 715f
    const val LANDSCAPE_FONT_SIZE_PT = 22.5f
    const val LANDSCAPE_SPECIAL_FONT_SIZE_PT = 15.5f
    /**
     * Landscape candidate font sizes expressed at the 612.8dp reference
     * content width; scaled proportionally with the landscape vertical scale
     * so DPI changes never skew their ratio to the candidate bar.
     */
    const val LANDSCAPE_SUGGESTION_FONT_SIZE_DP = 14.5f
    const val LANDSCAPE_CHINESE_CANDIDATE_FONT_SIZE_DP = 17f

    /**
     * Landscape vertical values at the 612.8 dp reference content block;
     * scaled proportionally with the content block and capped by
     * [AdaptivePolicy.MAX_LANDSCAPE_KEYBOARD_HEIGHT_RATIO].
     */
    const val LANDSCAPE_KEY_HEIGHT_DP = 28f
    const val LANDSCAPE_ROW_PITCH_DP = 34.3f
    const val LANDSCAPE_TOP_PADDING_DP = 4f
    const val LANDSCAPE_SUGGESTION_BAR_HEIGHT_DP = 37.7f
}
