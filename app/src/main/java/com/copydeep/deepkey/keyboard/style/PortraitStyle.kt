package com.copydeep.deepkey.keyboard.style

import com.copydeep.deepkey.keyboard.theme.KeyAppearanceSpec
import kotlin.math.max
import kotlin.math.min

/**
 * Portrait rules measured from iPhone 16 Pro Max (440 x 956 pt @3x).
 * The key height follows the keyboard width, clamped to a usable minimum.
 */
object PortraitStyle : KeyboardStyle {

    override val layout = LayoutSpec(
        referenceWidth = KeyboardReference.WIDTH_PT,
        outerMargin = 4f,
        keyWidth = 41.2f,
        keyPitch = 43.8f,
        wideModifier = 50.5f,
        row2Side = 25.9f,
        row3LetterX = 71f,
        row3LetterPitch = 43.7f,
        row3DeleteX = 387.7f,
        row3DeleteWidth = 48.3f,
        middleFiveX = 73.3f,
        middleFiveWidth = 56.4f,
        middleFivePitch = 59.4f,
        // Chinese rows: six keys centered between Shift and Delete, with the
        // regular 6pt gap. Measured from the portrait reference (x=188..1131px
        // at @3x, width 142px, pitch 160px); 62.8pt also centers the block
        // exactly between the 48.3pt Shift/Delete keys.
        middleSixX = 62.4f,
        middleSixWidth = 50.4f,
        middleSixPitch = 53.4f,
        bottomLeftWidth = 52.5f,
        bottomLanguageX = 59.7f,
        bottomLanguageWidth = 52f,
        bottomSpaceX = 114.3f,
        bottomSpaceWidth = 216f,
        bottomReturnX = 332.7f,
        bottomReturnWidth = 104.5f,
        // Reference letters row: 123, globe, comma, space, period, Return.
        bottomCommaX = 115.4f,
        bottomCommaWidth = 43.5f,
        bottomPeriodX = 304.2f,
        bottomPeriodWidth = 43.5f,
        bottomPunctSpaceX = 162.2f,
        bottomPunctSpaceWidth = 138.5f,
        bottomPunctReturnX = 351.0f,
        bottomPunctReturnWidth = 86.5f,
    )

    override val appearance: KeyAppearanceSpec = KeyAppearanceSpec.Portrait

    override val strip = StripSpec(
        leftInset = Length.IosPt(4f),
        cellPadding = Length.IosPt(8f),
        gap = Length.IosPt(5f),
        selectedInset = Length.VisualPt(8f),
        // The scroll viewport ends at the reference divider (x=1183px @3x);
        // the chevron sits centered in the remaining 46pt.
        expandWidth = Length.IosPt(46f),
        chevronHalfSize = Length.VisualPt(8f),
        chevronStroke = Length.VisualPt(1.6f),
        quickTypeTextInset = Length.IosPt(4f),
        quickTypeDividerWidth = Length.IosPt(1f),
        quickTypeDividerHeightRatio =
            KeyboardReference.SUGGESTION_DIVIDER_HEIGHT_PT /
                KeyboardReference.SUGGESTION_BAR_HEIGHT_PT,
        // Measured from iOS 18 portrait QuickType bar (53pt): 6pt top / 8pt bottom
        // (height 39pt), keeping text, dividers and pressed pill aligned to the
        // upper 51pt band with a 2pt gap above the top key row.
        quickTypeHighlightTopInset = Length.VisualPt(6f),
        quickTypeHighlightBottomInset = Length.VisualPt(8f),
    )

    override val panel = PanelSpec(
        // Every expanded row uses the collapsed candidate row height.
        rowHeight = Length.BarHeight(1f),
        columns = 6,
        kaomojiColumns = 2,
        // The grid divider starts 1pt from the content edge. The cell content
        // is inset so the expanded first-row selection lines up with the
        // collapsed strip's first candidate background (strip.leftInset).
        leftInset = Length.IosPt(1f),
        contentInset = Length.IosPt(3f),
        itemGap = Length.IosPt(2f),
        cellPadding = Length.IosPt(8f),
        textInset = Length.IosPt(0.5f),
        selectionTextMargin = Length.IosPt(1f),
        dividerWidth = Length.IosPt(0.33f),
        selectedInset = Length.VisualPt(8f),
        selectedGapXLimit = Length.IosPt(8f),
        selectedGapXMaxFactor = 0.08f,
        selectedGapY = Length.VisualPt(8f),
        selectedGapYMaxFactor = 0.11f,
        chevronPressedSize = Length.IosPt(44f),
    )

    /**
     * iOS 18-inspired emoji page with the search area omitted: 8 x 5 lush grid
     * (40 emoji per viewport, matching history capacity), continuous horizontal
     * category scrolling, and a symmetric icon bottom bar aligned to the regular
     * keyboard's bottom row.
     */
    override val emojiPage = EmojiPageSpec(
        referenceWidthPt = KeyboardReference.WIDTH_PT,
        columns = 8,
        rows = 5,
        cellWidthPt = 53f,
        cellHeightPt = 42.4f,
        topPaddingPt = 9f,
        glyphSizePt = 31f,
        controlBarHeightPt = KeyboardReference.KEY_HEIGHT_PT,
        bottomAreaHeightPt = KeyboardReference.BOTTOM_AREA_HEIGHT_PT,
        controlCenterOffsetPt = 0f,
        sideControlInsetPt = 46f,
        categoryBarInsetPt = 86f,
    )

    override fun contentWidthPx(environment: KeyboardEnvironment): Float =
        max(environment.windowWidthPx, 1).toFloat()

    override fun contentLeftPx(
        environment: KeyboardEnvironment,
        contentWidthPx: Float,
    ): Float = 0f

    /** Automatic portrait bottom blank area in reference pt (before any user override). */
    fun autoBottomAreaPt(isButtonNavigation: Boolean): Float =
        if (isButtonNavigation) {
            AdaptivePolicy.BUTTON_NAV_PORTRAIT_BOTTOM_AREA_PT
        } else {
            KeyboardReference.BOTTOM_AREA_HEIGHT_PT
        }

    private fun portraitKeyHeightPx(environment: KeyboardEnvironment): Float {
        val widthPx = max(environment.windowWidthPx, 1).toFloat()
        val widthBasedKeyHeightPx =
            KeyboardReference.KEY_HEIGHT_PT * widthPx / KeyboardReference.WIDTH_PT *
                KeyboardReference.PORTRAIT_KEY_SCALE
        // Compute in physical pixels so portrait stays DPI-immune across system
        // Display Size changes and strictly honors the 38% display-height cap.
        val maxKeyHeightPx = AdaptivePolicy.maxPortraitKeyHeightPx(
            environment.displayHeightPx.toFloat(),
        )
        return max(1f, min(widthBasedKeyHeightPx, maxKeyHeightPx))
    }

    override fun verticalMetrics(
        environment: KeyboardEnvironment,
        scaleX: Float,
        barVisible: Boolean,
    ): VerticalMetrics {
        val keyHeightPx = portraitKeyHeightPx(environment)
        val scaleY = keyHeightPx / KeyboardReference.KEY_HEIGHT_PT

        val topPadding = KeyboardReference.TOP_PADDING_PT * scaleY
        val barHeight = if (barVisible) {
            KeyboardReference.SUGGESTION_BAR_HEIGHT_PT * scaleY
        } else {
            0f
        }
        // The 44pt candidate strip starts row 1 directly, matching the 44pt
        // bottom band so the top and bottom whitespace read as equal.
        val keyAreaTop = if (barVisible) {
            barHeight + KeyboardReference.KEY_AREA_TOP_GAP_PT * scaleY
        } else {
            topPadding
        }
        val keyArea = KeyboardReference.KEY_AREA_HEIGHT_PT * scaleY
        val autoBottom = autoBottomAreaPt(environment.isButtonNavigation) * scaleY
        val bottom = AdaptivePolicy.resolveBottomAreaPx(
            overridePt = environment.portraitBottomAreaPt,
            defaultBottomPx = autoBottom,
            visualPtPx = scaleY,
            maxPt = AdaptivePolicy.MAX_PORTRAIT_BOTTOM_AREA_PT,
        )
        val rowPitch = KeyboardReference.ROW_PITCH_PT * scaleY
        return VerticalMetrics(
            keyHeightPx = keyHeightPx,
            scaleY = scaleY,
            topPaddingPx = topPadding,
            suggestionBarHeightPx = barHeight,
            keyAreaTopPx = keyAreaTop,
            keyAreaHeightPx = keyArea,
            bottomAreaHeightPx = bottom,
            defaultBottomAreaHeightPx = autoBottom,
            rowPitchPx = rowPitch,
            totalHeightPx = (keyAreaTop + keyArea + bottom).toInt(),
        )
    }

    override fun typography(
        environment: KeyboardEnvironment,
        scaleX: Float,
        scaleY: Float,
        contentWidthPx: Float,
    ): TypographyMetrics {
        val fontSize = KeyboardReference.FONT_SIZE_PT * scaleY
        return TypographyMetrics(
            fontSizePx = fontSize,
            specialFontSizePx = KeyboardReference.SPECIAL_FONT_SIZE_PT * scaleY,
            suggestionFontSizePx = KeyboardReference.SUGGESTION_FONT_SIZE_PT * scaleY,
            chineseCandidateFontSizePx = KeyboardReference.CHINESE_CANDIDATE_FONT_SIZE_PT * scaleY,
        )
    }

    override fun visualPtPx(scaleX: Float, scaleY: Float, contentWidthPx: Float): Float = scaleY

    override fun iosPtToPx(contentWidthPx: Float): Float =
        contentWidthPx / layout.referenceWidth
}
