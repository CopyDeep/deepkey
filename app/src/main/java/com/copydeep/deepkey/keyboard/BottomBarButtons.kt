package com.copydeep.deepkey.keyboard

import kotlin.math.abs

/**
 * Geometry and hit testing for the two buttons in the keyboard's bottom blank
 * area: keyboard dismiss on the left and clipboard picker on the right.
 */
object BottomBarButtons {

    const val NONE = -1
    const val HIDE_KEYBOARD = 0
    const val CLIPBOARD = 1

    /** Buttons appear only when the user's bottom blank area is tall enough to host them. */
    const val MIN_VISIBLE_BOTTOM_AREA_PT = 34f
    const val SIDE_CENTER_INSET_PT = 46f
    const val CENTER_TOP_OFFSET_PT = 22f
    const val HIT_HALF_PT = 24f

    const val KEYBOARD_ICON_WIDTH_PT = 26f
    const val KEYBOARD_ICON_HEIGHT_PT = 30f
    const val CLIPBOARD_ICON_WIDTH_PT = 24f
    const val CLIPBOARD_ICON_HEIGHT_PT = 30f
    const val PRESSED_BACKGROUND_PT = 18f

    fun isVisible(metrics: KeyboardMetrics): Boolean {
        val pt = metrics.appearance.visualPtPx
        return pt > 0f && metrics.bottomAreaHeightPx >= MIN_VISIBLE_BOTTOM_AREA_PT * pt
    }

    fun centerX(metrics: KeyboardMetrics, button: Int): Float {
        val inset = SIDE_CENTER_INSET_PT * metrics.scaleX
        return when (button) {
            HIDE_KEYBOARD -> metrics.contentLeftPx + inset
            else -> metrics.contentLeftPx + metrics.contentWidthPx - inset
        }
    }

    fun centerY(metrics: KeyboardMetrics): Float =
        metrics.bottomAreaTopPx + CENTER_TOP_OFFSET_PT * metrics.appearance.visualPtPx

    /** Returns [HIDE_KEYBOARD], [CLIPBOARD] or [NONE] for the touch point. */
    fun buttonAt(metrics: KeyboardMetrics, x: Float, y: Float): Int {
        if (!isVisible(metrics)) return NONE
        val halfY = HIT_HALF_PT * metrics.appearance.visualPtPx
        if (abs(y - centerY(metrics)) > halfY) return NONE
        val halfX = HIT_HALF_PT * metrics.scaleX
        if (abs(x - centerX(metrics, HIDE_KEYBOARD)) <= halfX) return HIDE_KEYBOARD
        if (abs(x - centerX(metrics, CLIPBOARD)) <= halfX) return CLIPBOARD
        return NONE
    }
}
