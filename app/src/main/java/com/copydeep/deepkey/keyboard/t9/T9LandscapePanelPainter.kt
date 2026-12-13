package com.copydeep.deepkey.keyboard.t9

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import com.copydeep.deepkey.keyboard.KeyboardMetrics
import com.copydeep.deepkey.keyboard.candidate.ChinesePanelLayout
import com.copydeep.deepkey.keyboard.theme.KeyShapePaths
import com.copydeep.deepkey.keyboard.theme.KeyboardPaints
import com.copydeep.deepkey.keyboard.theme.KeyboardText
import com.copydeep.deepkey.keyboard.theme.KeyboardTheme
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Draws the landscape Chinese T9 middle-left rounded container:
 * - Outer squircle surface with 1pt bottom shadow (matching iOS 18 key caps).
 * - Left 4-row scrollable candidate grid (reusing [ChinesePanelLayout] with
 *   `stickyHeader = false`, first-candidate highlight clipped cleanly to the
 *   top-left squircle corner, and 0.33pt horizontal hairline dividers).
 * - Full-height 0.33pt vertical hairline divider.
 * - Right 4-row scrollable vertical pinyin column (light: system blue selected /
 *   slate unselected; dark: pure white selected / muted light gray unselected).
 * - Smooth trackpad fade matching [com.copydeep.deepkey.keyboard.theme.KeyPainter].
 */
internal class T9LandscapePanelPainter(private val paints: KeyboardPaints) {

    private val panelRect = RectF()
    private val clipPath = Path()

    fun draw(
        canvas: Canvas,
        panel: T9LandscapePanelMetrics,
        metrics: KeyboardMetrics,
        theme: KeyboardTheme,
        candidateLayout: ChinesePanelLayout?,
        selectedCandidateIndex: Int,
        pressedCandidateIndex: Int,
        candidateScrollPx: Float,
        pinyinOptions: List<String>,
        selectedPinyinIndex: Int,
        pressedPinyinIndex: Int,
        pinyinScrollPx: Float,
        trackpadFade: Float = 0f,
    ) {
        val fade = trackpadFade.coerceIn(0f, 1f)
        val contentAlpha = 1f - fade
        val textAlpha = (contentAlpha * 255f).roundToInt().coerceIn(0, 255)

        panelRect.set(panel.leftPx, panel.topPx, panel.rightPx, panel.bottomPx)
        val panelSurface = theme.trackpadSurfaceColor(theme.key, theme.key, fade)
        val shadowAlpha = (contentAlpha * Color.alpha(theme.shadow)).roundToInt().coerceIn(0, 255)
        paints.drawSquircleCap(
            canvas = canvas,
            rect = panelRect,
            cap = metrics.appearance.cap,
            fillColor = panelSurface,
            shadowColor = theme.shadow,
            shadowAlpha = shadowAlpha,
        )

        KeyShapePaths.buildSquircleRect(
            path = clipPath,
            rect = panelRect,
            cornerExtent = metrics.appearance.cap.cornerExtentPx,
            control = metrics.appearance.cap.cornerControl,
        )

        val outerSave = canvas.save()
        canvas.clipPath(clipPath)

        // 1. Left candidate grid (cells + horizontal hairline dividers).
        if (textAlpha > 0) {
            drawCandidateGrid(
                canvas = canvas,
                panel = panel,
                theme = theme,
                layout = candidateLayout,
                selectedIndex = selectedCandidateIndex,
                pressedIndex = pressedCandidateIndex,
                scrollPx = candidateScrollPx,
                contentAlpha = contentAlpha,
                textAlpha = textAlpha,
            )
        }

        // 2. Vertical hairline divider between candidate grid and pinyin column.
        // Remains visible during spacebar trackpad fade (softened gently into the faded card).
        val vDivColor = if (fade > 0f) {
            KeyboardTheme.blendRgb(theme.t9LandscapeVerticalDivider, panelSurface, fade * 0.45f)
        } else {
            theme.t9LandscapeVerticalDivider
        }
        paints.fill.style = Paint.Style.FILL
        paints.fill.color = vDivColor
        paints.fill.alpha = 255
        canvas.drawRect(
            panel.candidateRightPx,
            panel.topPx,
            panel.candidateRightPx + panel.dividerWidthPx,
            panel.bottomPx,
            paints.fill,
        )

        // 3. Right vertical pinyin column (no horizontal dividers).
        if (textAlpha > 0 && pinyinOptions.isNotEmpty()) {
            drawPinyinColumn(
                canvas = canvas,
                panel = panel,
                theme = theme,
                options = pinyinOptions,
                selectedIndex = selectedPinyinIndex,
                pressedIndex = pressedPinyinIndex,
                scrollPx = pinyinScrollPx,
                contentAlpha = contentAlpha,
                textAlpha = textAlpha,
            )
        }

        canvas.restoreToCount(outerSave)
        paints.fill.alpha = 255
        paints.text.alpha = 255
    }

    private fun drawCandidateGrid(
        canvas: Canvas,
        panel: T9LandscapePanelMetrics,
        theme: KeyboardTheme,
        layout: ChinesePanelLayout?,
        selectedIndex: Int,
        pressedIndex: Int,
        scrollPx: Float,
        contentAlpha: Float,
        textAlpha: Int,
    ) {
        val candSave = canvas.save()
        canvas.clipRect(panel.leftPx, panel.topPx, panel.candidateRightPx, panel.bottomPx)

        val rowHeight = panel.rowHeightPx
        val divider = panel.dividerWidthPx
        val dividerAlpha = (contentAlpha * Color.alpha(theme.t9LandscapeHorizontalDivider))
            .roundToInt()
            .coerceIn(0, 255)

        if (layout != null && layout.cells.isNotEmpty() && rowHeight > 0f) {
            val firstRow = (scrollPx / rowHeight).toInt().coerceIn(0, layout.rowCount - 1)
            val lastRow = ((scrollPx + panel.heightPx) / rowHeight).toInt()
                .coerceIn(firstRow, layout.rowCount - 1)

            // Draw highlights first, then text, so dividers stay crisp over cell edges.
            paints.fill.style = Paint.Style.FILL
            paints.fill.color = theme.t9LandscapeFirstCandidate
            val hlAlpha = (contentAlpha * Color.alpha(theme.t9LandscapeFirstCandidate))
                .roundToInt()
                .coerceIn(0, 255)

            paints.text.typeface = paints.typefaceCandidate
            paints.text.textSize = panel.candidateFontSizePx
            paints.text.color = theme.text
            paints.text.alpha = textAlpha
            val fm = paints.fontMetrics
            paints.text.getFontMetrics(fm)
            val textInset = panel.candidateTextInsetPx

            for (row in firstRow..lastRow) {
                for (cell in layout.rowCells(row)) {
                    val top = panel.topPx + layout.cellTop(cell, scrollPx)
                    val bottom = top + rowHeight
                    if (bottom <= panel.topPx || top >= panel.bottomPx) continue
                    val left = cell.left
                    val right = cell.left + cell.width
                    if (cell.index == selectedIndex || cell.index == pressedIndex) {
                        paints.fill.alpha = hlAlpha
                        canvas.drawRect(left, top, right, bottom, paints.fill)
                    }
                    val display = layout.displayTexts[cell.index]
                    val textWidth = layout.displayTextWidths[cell.index]
                    val baseline = (top + bottom) * 0.5f - (fm.ascent + fm.descent) * 0.5f
                    val x = KeyboardText.inkCenteredX(
                        paints.text,
                        display,
                        (left + right) * 0.5f,
                        paints.textBounds,
                        textWidth,
                    )
                    val cellSave = canvas.save()
                    canvas.clipRect(
                        max(panel.leftPx, left + textInset),
                        max(panel.topPx, top),
                        minOf(panel.candidateRightPx, right - textInset),
                        minOf(panel.bottomPx, bottom),
                    )
                    canvas.drawText(display, x, baseline, paints.text)
                    canvas.restoreToCount(cellSave)
                }
            }

            // Horizontal dividers follow scrolled rows (minimum 3 dividers across the 4 slots).
            paints.fill.color = theme.t9LandscapeHorizontalDivider
            paints.fill.alpha = dividerAlpha
            val totalDividerRows = max(T9Metrics.LANDSCAPE_PANEL_VISIBLE_ROWS, layout.rowCount)
            val startRow = max(1, firstRow + 1)
            val endRow = minOf(totalDividerRows - 1, lastRow + 1)
            for (r in startRow..endRow) {
                val y = panel.topPx + r * rowHeight - scrollPx
                if (y > panel.topPx && y < panel.bottomPx) {
                    canvas.drawRect(
                        panel.leftPx,
                        y - divider * 0.5f,
                        panel.candidateRightPx,
                        y + divider * 0.5f,
                        paints.fill,
                    )
                }
            }
        } else if (rowHeight > 0f) {
            // Empty panel (idle with no predictions or numbers/more idle): still draw 3 row dividers.
            paints.fill.style = Paint.Style.FILL
            paints.fill.color = theme.t9LandscapeHorizontalDivider
            paints.fill.alpha = dividerAlpha
            for (r in 1 until T9Metrics.LANDSCAPE_PANEL_VISIBLE_ROWS) {
                val y = panel.topPx + r * rowHeight
                canvas.drawRect(
                    panel.leftPx,
                    y - divider * 0.5f,
                    panel.candidateRightPx,
                    y + divider * 0.5f,
                    paints.fill,
                )
            }
        }

        canvas.restoreToCount(candSave)
    }

    private fun drawPinyinColumn(
        canvas: Canvas,
        panel: T9LandscapePanelMetrics,
        theme: KeyboardTheme,
        options: List<String>,
        selectedIndex: Int,
        pressedIndex: Int,
        scrollPx: Float,
        contentAlpha: Float,
        textAlpha: Int,
    ) {
        val rowHeight = panel.rowHeightPx
        if (rowHeight <= 0f || panel.pinyinWidthPx <= 0f) return
        val pySave = canvas.save()
        canvas.clipRect(panel.pinyinLeftPx, panel.topPx, panel.rightPx, panel.bottomPx)

        val firstRow = (scrollPx / rowHeight).toInt().coerceIn(0, options.size - 1)
        val lastRow = ((scrollPx + panel.heightPx) / rowHeight).toInt()
            .coerceIn(firstRow, options.size - 1)

        paints.text.typeface = paints.typefaceCandidate
        val baseSize = panel.pinyinFontSizePx
        paints.text.textSize = baseSize
        val fm = paints.fontMetrics
        paints.text.getFontMetrics(fm)
        val baseMid = (fm.ascent + fm.descent) * 0.5f
        val centerX = panel.pinyinLeftPx + panel.pinyinWidthPx * 0.5f
        val maxTextWidth = max(0f, panel.pinyinWidthPx - panel.candidateTextInsetPx * 2f)

        for (i in firstRow..lastRow) {
            val top = panel.topPx + i * rowHeight - scrollPx
            val bottom = top + rowHeight
            if (bottom <= panel.topPx || top >= panel.bottomPx) continue
            if (i == pressedIndex) {
                paints.fill.style = Paint.Style.FILL
                paints.fill.color = theme.t9LandscapeFirstCandidate
                paints.fill.alpha = (contentAlpha * Color.alpha(theme.t9LandscapeFirstCandidate))
                    .roundToInt()
                    .coerceIn(0, 255)
                canvas.drawRect(panel.pinyinLeftPx, top, panel.rightPx, bottom, paints.fill)
            }
            val label = options[i]
            paints.text.color = if (i == selectedIndex) {
                theme.t9LandscapePinyinSelected
            } else {
                theme.t9LandscapePinyinUnselected
            }
            paints.text.alpha = textAlpha
            paints.text.textSize = baseSize
            val rawMeasured = paints.text.measureText(label)
            val fittedSize = if (maxTextWidth > 0f && rawMeasured > maxTextWidth) {
                KeyboardText.fitTextSize(paints.text, label, maxTextWidth, baseSize, minScale = 0.65f)
            } else {
                baseSize
            }
            val midOffset = if (fittedSize != baseSize) {
                paints.text.textSize = fittedSize
                paints.text.getFontMetrics(fm)
                (fm.ascent + fm.descent) * 0.5f
            } else {
                baseMid
            }
            val measured = if (fittedSize != baseSize) paints.text.measureText(label) else rawMeasured
            val baseline = (top + bottom) * 0.5f - midOffset
            val x = KeyboardText.inkCenteredX(
                paints.text,
                label,
                centerX,
                paints.textBounds,
                measured,
            )
            canvas.drawText(label, x, baseline, paints.text)
        }
        paints.text.textSize = baseSize

        canvas.restoreToCount(pySave)
    }
}
