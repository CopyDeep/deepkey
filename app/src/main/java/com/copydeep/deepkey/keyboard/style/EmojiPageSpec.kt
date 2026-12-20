package com.copydeep.deepkey.keyboard.style

/**
 * Full-page emoji/clipboard picker reference values in the orientation's own
 * point space (`440pt` portrait, `715pt` landscape content block).
 *
 * The search field from the iOS reference is intentionally omitted; the grid
 * begins near the top and matches the bar-visible regular keyboard height.
 * Both orientations share a symmetric bottom bar: return-back icon on the left,
 * nine category icons centered in the middle, and delete icon on the right.
 */
data class EmojiPageSpec(
    val referenceWidthPt: Float,
    /** Visible grid columns within the work area (vertical rows x columns). */
    val columns: Int,
    val rows: Int,
    val cellWidthPt: Float,
    val cellHeightPt: Float,
    val topPaddingPt: Float,
    /** Horizontal visual gap between adjacent emoji category sections. */
    val sectionGapPt: Float = 14f,
    val glyphSizePt: Float,
    val controlBarHeightPt: Float,
    /** Bottom accessory area below the control bar; 0 when landscape folds bottom space in. */
    val bottomAreaHeightPt: Float,
    /** Landscape: control-row center measured from the control bar top. */
    val controlCenterOffsetPt: Float,
    /** Symmetric inset from work-area left/right edges to Return / Delete centers. */
    val sideControlInsetPt: Float,
    /** Symmetric inset from work-area left/right edges to the 9-category bar bounds. */
    val categoryBarInsetPt: Float,
    val categoryIconSizePt: Float = 24f,
    val categoryIconStrokePt: Float = 1.8f,
    val categorySelectedRadiusPt: Float = 20f,
    /** Outer ink dimensions of the left return-back icon (matched to Delete). */
    val returnIconWidthPt: Float = 24f,
    val returnIconHeightPt: Float = 28f,
    val returnIconStrokePt: Float = 1.9f,
    /** Outer ink dimensions of the right Delete icon, matching KeyIcons.drawDelete. */
    val deleteWidthPt: Float = 26f,
    val deleteHeightPt: Float = 30f,
    val deleteStrokePt: Float = 1.9f,
    /** Outer ink dimensions of the clipboard page's right-side trash icon. */
    val trashIconWidthPt: Float = 24f,
    val trashIconHeightPt: Float = 30f,
    val trashIconStrokePt: Float = 1.9f,
    /** Rounded upward send/paste arrow in the clipboard viewer bottom bar (iOS pt). */
    val sendUpIconWidthPt: Float = 24f,
    val sendUpIconHeightPt: Float = 30f,
    val sendUpIconStrokePt: Float = 1.9f,
    /** Base text size for empty-state captions, clipboard cards, viewer, and confirm bar. */
    val labelFontPt: Float = 17f,
    val pressedRadiusRatio: Float = 0.44f,
    /** Horizontal touch hit half-widths for bottom controls in reference pt. */
    val returnHitRadiusPt: Float = 30f,
    val deleteHitRadiusPt: Float = 30f,
    val clearHitRadiusPt: Float = 34f,
)
