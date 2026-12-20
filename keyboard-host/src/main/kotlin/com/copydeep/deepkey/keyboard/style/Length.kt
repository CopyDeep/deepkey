package com.copydeep.deepkey.keyboard.style

/**
 * A DPI-immune value in one explicit reference unit. Each style stores raw
 * reference values; [com.copydeep.deepkey.keyboard.KeyboardMetrics] resolves
 * them to pixels once per size change.
 *
 *  - [IosPt]: iOS reference points mapped horizontally across the active
 *    content block (`440pt` portrait, `715pt` landscape).
 *  - [VisualPt]: iOS visual reference points (`scaleY` portrait,
 *    `iosPtToPx * heightCapFactor` landscape) tracking vertical key/height caps.
 *  - [BarHeight]: a fraction of the suggestion/candidate bar height.
 */
sealed interface Length {
    data class IosPt(val value: Float) : Length
    data class VisualPt(val value: Float) : Length
    data class BarHeight(val factor: Float) : Length
}

data class LengthScale(
    val iosPtToPx: Float,
    val visualPtPx: Float,
    val barHeightPx: Float,
)

fun Length.resolve(scale: LengthScale): Float = when (this) {
    is Length.IosPt -> value * scale.iosPtToPx
    is Length.VisualPt -> value * scale.visualPtPx
    is Length.BarHeight -> factor * scale.barHeightPx
}
