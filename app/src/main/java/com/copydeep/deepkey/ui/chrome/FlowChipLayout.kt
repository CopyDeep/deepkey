package com.copydeep.deepkey.ui.chrome

import android.content.Context
import android.view.ViewGroup
import com.copydeep.deepkey.ui.data.PersonalDataDetailDialog
import kotlin.math.max

/**
 * Lightweight horizontal wrapping layout for variable-width frequency chips
 * inside [PersonalDataDetailDialog].
 */
internal class FlowChipLayout(context: Context) : ViewGroup(context) {
    private val horizontalGapPx = (7 * context.resources.displayMetrics.density).toInt()
    private val verticalGapPx = (7 * context.resources.displayMetrics.density).toInt()

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val maxWidth = MeasureSpec.getSize(widthMeasureSpec)
        val widthMode = MeasureSpec.getMode(widthMeasureSpec)
        val limit = if (widthMode == MeasureSpec.UNSPECIFIED) Int.MAX_VALUE else maxWidth

        val startPad = paddingStart
        val endPad = paddingEnd
        var x = startPad
        var y = paddingTop
        var lineHeight = 0
        var usedWidth = startPad + endPad

        val childWidthSpec = MeasureSpec.makeMeasureSpec(
            (limit - startPad - endPad).coerceAtLeast(0),
            if (widthMode == MeasureSpec.UNSPECIFIED) MeasureSpec.UNSPECIFIED else MeasureSpec.AT_MOST,
        )
        val childHeightSpec = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)

        for (i in 0 until childCount) {
            val child = getChildAt(i)
            if (child.visibility == GONE) continue
            child.measure(childWidthSpec, childHeightSpec)
            val cw = child.measuredWidth
            val ch = child.measuredHeight
            if (x > startPad && x + cw > limit - endPad) {
                x = startPad
                y += lineHeight + verticalGapPx
                lineHeight = 0
            }
            usedWidth = max(usedWidth, x + cw + endPad)
            x += cw + horizontalGapPx
            lineHeight = max(lineHeight, ch)
        }

        val totalHeight = y + lineHeight + paddingBottom
        val resolvedWidth = when (widthMode) {
            MeasureSpec.EXACTLY -> maxWidth
            MeasureSpec.AT_MOST -> minOf(maxWidth, usedWidth)
            else -> usedWidth
        }
        setMeasuredDimension(resolvedWidth, resolveSize(totalHeight, heightMeasureSpec))
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val width = r - l
        val isRtl = layoutDirection == LAYOUT_DIRECTION_RTL
        val startPad = paddingStart
        val endPad = paddingEnd
        val limit = width - endPad
        var x = startPad
        var y = paddingTop
        var lineHeight = 0

        for (i in 0 until childCount) {
            val child = getChildAt(i)
            if (child.visibility == GONE) continue
            val cw = child.measuredWidth
            val ch = child.measuredHeight
            if (x > startPad && x + cw > limit) {
                x = startPad
                y += lineHeight + verticalGapPx
                lineHeight = 0
            }
            val childLeft = if (isRtl) width - x - cw else x
            child.layout(childLeft, y, childLeft + cw, y + ch)
            x += cw + horizontalGapPx
            lineHeight = max(lineHeight, ch)
        }
    }
}
