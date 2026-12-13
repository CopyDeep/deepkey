package com.copydeep.deepkey.keyboard.t9

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import com.copydeep.deepkey.keyboard.KeyboardMetrics
import com.copydeep.deepkey.keyboard.theme.KeyShapePaths
import com.copydeep.deepkey.keyboard.theme.KeyboardPaints
import com.copydeep.deepkey.keyboard.theme.KeyboardText
import com.copydeep.deepkey.keyboard.theme.KeyboardTheme
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Draws the persistent top pinyin bar in portrait Chinese T9 mode:
 * - Always draws the bottom hairline divider (blank placeholder when idle).
 * - Draws selectable pinyin options with rounded highlight pills for the
 *   locked/pressed item (light white / dark bright gray, matching iOS 18).
 */
class T9PinyinBarPainter(private val paints: KeyboardPaints) {

    private val pillRect = RectF()

    fun draw(
        canvas: Canvas,
        t9Metrics: T9Metrics,
        metrics: KeyboardMetrics,
        theme: KeyboardTheme,
        layout: T9PinyinBarLayout?,
        selectedIndex: Int,
        pressedIndex: Int,
        scrollPx: Float,
        contentAlpha: Float = 1f,
    ) {
        val barHeight = t9Metrics.pinyinBarHeightPx
        if (barHeight <= 0f) return

        val contentLeft = t9Metrics.contentLeftPx
        val contentRight = contentLeft + t9Metrics.contentWidthPx
        val divider = t9Metrics.pinyinBarDividerPx
        paints.fill.style = Paint.Style.FILL
        paints.fill.color = theme.panelDivider
        paints.fill.alpha = 255
        canvas.drawRect(
            contentLeft,
            barHeight - divider,
            contentRight,
            barHeight,
            paints.fill,
        )

        if (layout == null || layout.options.isEmpty()) return
        val alphaScale = contentAlpha.coerceIn(0f, 1f)
        val textAlpha = (alphaScale * 255f).roundToInt().coerceIn(0, 255)
        if (textAlpha == 0) return

        canvas.save()
        canvas.clipRect(contentLeft, 0f, contentRight, barHeight - divider)

        if (selectedIndex in layout.options.indices) {
            drawPill(canvas, t9Metrics, metrics, theme, layout, selectedIndex, scrollPx, alphaScale)
        }
        if (pressedIndex in layout.options.indices && pressedIndex != selectedIndex) {
            drawPill(canvas, t9Metrics, metrics, theme, layout, pressedIndex, scrollPx, alphaScale)
        }

        paints.text.typeface = paints.typefaceCandidate
        paints.text.textSize = t9Metrics.pinyinBarFontSizePx
        paints.text.color = theme.text
        paints.text.alpha = textAlpha
        val fm = paints.fontMetrics
        paints.text.getFontMetrics(fm)
        val baseline = (barHeight - divider) / 2f - (fm.ascent + fm.descent) / 2f
        for (i in layout.options.indices) {
            val left = layout.cellLeft(i, scrollPx)
            if (left >= contentRight) break
            val width = layout.cellWidth(i)
            val right = left + width
            if (right <= contentLeft) continue
            val label = layout.options[i]
            canvas.save()
            canvas.clipRect(max(contentLeft, left), 0f, min(contentRight, right), barHeight - divider)
            val x = KeyboardText.inkCenteredX(
                paints.text,
                label,
                left + width / 2f,
                paints.textBounds,
                paints.text.measureText(label),
            )
            canvas.drawText(label, x, baseline, paints.text)
            canvas.restore()
        }
        paints.text.alpha = 255
        canvas.restore()
    }

    private fun drawPill(
        canvas: Canvas,
        t9Metrics: T9Metrics,
        metrics: KeyboardMetrics,
        theme: KeyboardTheme,
        layout: T9PinyinBarLayout,
        index: Int,
        scrollPx: Float,
        alphaScale: Float,
    ) {
        val left = layout.cellLeft(index, scrollPx)
        val insetY = t9Metrics.pinyinBarPillInsetYPx
        val usableHeight = t9Metrics.pinyinBarHeightPx - t9Metrics.pinyinBarDividerPx
        pillRect.set(left, insetY, left + layout.cellWidth(index), max(insetY, usableHeight - insetY))
        paints.fill.style = Paint.Style.FILL
        paints.fill.color = theme.candidateSelected
        paints.fill.alpha = (android.graphics.Color.alpha(theme.candidateSelected) * alphaScale)
            .roundToInt()
            .coerceIn(0, 255)
        val highlight = metrics.appearance.candidateHighlight
        KeyShapePaths.buildSquircleRect(
            path = paints.capPath,
            rect = pillRect,
            cornerExtent = highlight.cornerExtentPx,
            control = highlight.cornerControl,
        )
        canvas.drawPath(paints.capPath, paints.fill)
        paints.fill.alpha = 255
    }
}
