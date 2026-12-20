package com.copydeep.deepkey.keyboard.emoji

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import com.copydeep.deepkey.ime.emoji.EmojiCategory
import com.copydeep.deepkey.keyboard.core.EmojiPageMetrics
import com.copydeep.deepkey.keyboard.core.FullPageBottomBar
import com.copydeep.deepkey.keyboard.theme.KeyIcons
import com.copydeep.deepkey.keyboard.theme.KeyboardPaints
import com.copydeep.deepkey.keyboard.theme.KeyboardText
import com.copydeep.deepkey.keyboard.theme.KeyboardTheme
import com.copydeep.deepkey.keyboard.theme.SfSymbols
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * Canvas painter for the iOS 18-style full-page emoji picker:
 *  - Column-major continuous horizontal emoji strip with category gaps.
 *  - Subtle empty-state caption inside the History section when no recent emoji exist.
 *  - Symmetric bottom bar: return-back icon on the left, nine category icons
 *    centered in the middle, and delete icon on the right.
 */
class EmojiPagePainter(private val paints: KeyboardPaints) {

    private val clip = RectF()
    private var cachedFitGlyphSizePx = -1f
    private var cachedFitMaxWidthPx = -1f
    private var cachedBaseSizeBoxed: Float? = null
    private val fittedGlyphSizes = HashMap<String, Float>()

    fun draw(
        canvas: Canvas,
        context: Context,
        metrics: EmojiPageMetrics,
        theme: KeyboardTheme,
        layout: EmojiPageLayout,
        scrollPx: Float,
        activeCategory: EmojiCategory,
        pressedHit: EmojiHit?,
        emptyHistoryLabel: String,
        returnPressed: Boolean = false,
        deletePressed: Boolean = false,
        geometry: EmojiSearchGeometry,
        search: EmojiSearchUiState,
    ) {
        canvas.drawColor(theme.emojiBackground)
        drawSearchField(
            canvas = canvas,
            context = context,
            geometry = geometry,
            theme = theme,
            search = search,
        )

        val contentMetrics = if (search.active) geometry.resultsMetrics else geometry.contentMetrics
        if (search.active && layout.sections.isEmpty() && search.query.isNotEmpty()) {
            paints.text.typeface = paints.typefaceRegular
            paints.text.textAlign = Paint.Align.CENTER
            paints.text.textSize = metrics.labelFontSizePx
            paints.text.color = theme.disabledText
            paints.text.alpha = 255
            FullPageBottomBar.drawControlLabel(
                canvas = canvas,
                paints = paints,
                label = search.emptyLabel,
                centerX = contentMetrics.gridLeftPx + contentMetrics.gridWidthPx / 2f,
                centerY = contentMetrics.gridTopPx + contentMetrics.gridHeightPx / 2f,
                textSizePx = metrics.labelFontSizePx,
                color = theme.disabledText,
            )
        }

        clip.set(
            contentMetrics.gridLeftPx,
            contentMetrics.gridTopPx,
            contentMetrics.gridLeftPx + contentMetrics.gridWidthPx,
            contentMetrics.gridTopPx + contentMetrics.gridHeightPx,
        )
        val save = canvas.save()
        canvas.clipRect(clip)
        drawSections(
            canvas = canvas,
            metrics = contentMetrics,
            theme = theme,
            layout = layout,
            scrollPx = scrollPx,
            pressedHit = pressedHit,
            emptyHistoryLabel = emptyHistoryLabel,
        )
        canvas.restoreToCount(save)

        if (search.active) {
            drawSearchPad(
                canvas = canvas,
                geometry = geometry,
                theme = theme,
                pressedKey = search.pressedKey,
            )
            return
        }
        drawBottomBar(
            canvas = canvas,
            metrics = metrics,
            theme = theme,
            layout = layout,
            activeCategory = activeCategory,
            returnPressed = returnPressed,
            deletePressed = deletePressed,
        )
    }

    private fun drawSearchField(
        canvas: Canvas,
        context: Context,
        geometry: EmojiSearchGeometry,
        theme: KeyboardTheme,
        search: EmojiSearchUiState,
    ) {
        val rect = geometry.searchFieldRect
        val radius = rect.height() / 2f
        paints.fill.style = Paint.Style.FILL
        paints.fill.color = theme.key
        paints.fill.alpha = 255
        canvas.drawRoundRect(rect, radius, radius, paints.fill)

        val iconSize = rect.height() * 0.42f
        SfSymbols.draw(
            canvas = canvas,
            context = context,
            name = "magnifyingglass",
            centerX = rect.left + rect.height() * 0.56f,
            centerY = rect.centerY(),
            maxWidthPx = iconSize,
            maxHeightPx = iconSize,
            color = theme.disabledText,
            alpha = 255,
            paint = paints.icon,
        )

        val scale = geometry.contentMetrics.scale.coerceAtLeast(0.001f)
        val textSize = min(rect.height() * 0.46f, 17f * scale)
        paints.text.typeface = paints.typefaceRegular
        paints.text.textAlign = Paint.Align.LEFT
        paints.text.textSize = textSize
        paints.text.alpha = 255
        paints.text.color = if (search.active && search.query.isNotEmpty()) theme.text else theme.disabledText
        val fm = paints.fontMetrics
        paints.text.getFontMetrics(fm)
        val baseline = rect.centerY() - (fm.ascent + fm.descent) / 2f
        val textLeft = rect.left + rect.height() * 1.0f
        val textRight = if (search.active) {
            geometry.cancelRect.left - 4f * scale
        } else {
            rect.right - 6f * scale
        }
        val display = if (search.active) search.query.ifEmpty { search.hint } else search.hint
        val fitted = fitText(display, max(0f, textRight - textLeft))
        if (fitted.isNotEmpty()) {
            canvas.drawText(fitted, textLeft, baseline, paints.text)
        }

        if (search.active) {
            paints.text.textAlign = Paint.Align.CENTER
            paints.text.textSize = min(rect.height() * 0.44f, 15f * scale)
            paints.text.color = theme.accentSelected
            canvas.drawText(
                search.cancelLabel,
                geometry.cancelRect.centerX(),
                baseline,
                paints.text,
            )
        }
    }

    private fun drawSearchPad(
        canvas: Canvas,
        geometry: EmojiSearchGeometry,
        theme: KeyboardTheme,
        pressedKey: Int,
    ) {
        val scale = geometry.contentMetrics.scale.coerceAtLeast(0.001f)
        val radius = min(7f * scale, geometry.letterKeys.firstOrNull()?.rect?.height()?.times(0.22f) ?: 1f)
        geometry.letterKeys.forEachIndexed { index, key ->
            val pressed = index == pressedKey
            paints.fill.style = Paint.Style.FILL
            paints.fill.color = if (pressed) theme.keyPressed else theme.key
            paints.fill.alpha = 255
            canvas.drawRoundRect(key.rect, radius, radius, paints.fill)
            if (key.delete) {
                val iconHeight = key.rect.height() * 0.36f
                KeyIcons.drawDelete(
                    canvas = canvas,
                    centerX = key.rect.centerX(),
                    centerY = key.rect.centerY(),
                    widthPx = iconHeight * 1.2f,
                    heightPx = iconHeight,
                    strokePx = iconHeight * 0.09f,
                    pressed = false,
                    color = theme.text,
                    punchColor = if (pressed) theme.keyPressed else theme.key,
                    alpha = 255,
                    path = paints.iconPath,
                    paint = paints.icon,
                )
            } else {
                paints.text.typeface = paints.typefaceRegular
                paints.text.textAlign = Paint.Align.CENTER
                paints.text.textSize = key.rect.height() * 0.48f
                paints.text.color = theme.text
                paints.text.alpha = 255
                val fm = paints.fontMetrics
                paints.text.getFontMetrics(fm)
                val baseline = key.rect.centerY() - (fm.ascent + fm.descent) / 2f
                canvas.drawText(key.text, key.rect.centerX(), baseline, paints.text)
            }
        }
    }

    private fun fitText(text: String, maxWidth: Float): String {
        if (maxWidth <= 0f) return ""
        if (paints.text.measureText(text) <= maxWidth) return text
        var end = text.length
        while (end > 0 && paints.text.measureText(text.substring(0, end) + "…") > maxWidth) {
            end--
        }
        return if (end <= 0) "…" else text.substring(0, end) + "…"
    }

    private fun drawSections(
        canvas: Canvas,
        metrics: EmojiPageMetrics,
        theme: KeyboardTheme,
        layout: EmojiPageLayout,
        scrollPx: Float,
        pressedHit: EmojiHit?,
        emptyHistoryLabel: String,
    ) {
        val cellW = metrics.cellWidthPx
        if (cellW <= 0f || layout.rows <= 0) return

        val visibleLeftContent = scrollPx - cellW
        val visibleRightContent = scrollPx + metrics.gridWidthPx + cellW

        paints.text.typeface = paints.typefaceRegular
        paints.text.textSize = metrics.glyphSizePx
        paints.text.textAlign = Paint.Align.CENTER
        paints.text.color = theme.text
        paints.text.alpha = 255
        val fm = paints.fontMetrics
        paints.text.getFontMetrics(fm)
        val baselineOffset = -(fm.ascent + fm.descent) / 2f
        val maxGlyphWidth = cellW * 0.92f
        ensureFittedGlyphCache(metrics.glyphSizePx, maxGlyphWidth)

        for (sectionIndex in layout.sections.indices) {
            val section = layout.sections[sectionIndex]
            if (section.endXPx < visibleLeftContent) continue
            if (section.startXPx > visibleRightContent) break

            if (section.emoji.isEmpty()) {
                if (section.category == EmojiCategory.HISTORY && emptyHistoryLabel.isNotEmpty()) {
                    val centerX = metrics.gridLeftPx +
                        (section.startXPx + section.endXPx) / 2f - scrollPx
                    FullPageBottomBar.drawControlLabel(
                        canvas = canvas,
                        paints = paints,
                        label = emptyHistoryLabel,
                        centerX = centerX,
                        centerY = metrics.gridTopPx + metrics.gridHeightPx / 2f,
                        textSizePx = metrics.labelFontSizePx,
                        color = theme.disabledText,
                    )
                    // Restore emoji text paint state for subsequent sections.
                    paints.text.typeface = paints.typefaceRegular
                    paints.text.textSize = metrics.glyphSizePx
                    paints.text.textAlign = Paint.Align.CENTER
                    paints.text.color = theme.text
                    paints.text.alpha = 255
                }
                continue
            }

            drawSectionCells(
                canvas = canvas,
                metrics = metrics,
                theme = theme,
                layout = layout,
                sectionIndex = sectionIndex,
                section = section,
                scrollPx = scrollPx,
                pressedHit = pressedHit,
                baselineOffset = baselineOffset,
                maxGlyphWidth = maxGlyphWidth,
            )
        }
    }

    private fun drawSectionCells(
        canvas: Canvas,
        metrics: EmojiPageMetrics,
        theme: KeyboardTheme,
        layout: EmojiPageLayout,
        sectionIndex: Int,
        section: EmojiLayoutSection,
        scrollPx: Float,
        pressedHit: EmojiHit?,
        baselineOffset: Float,
        maxGlyphWidth: Float,
    ) {
        val cellW = metrics.cellWidthPx
        val rows = layout.rows
        val firstCol = max(0, floor((scrollPx - section.startXPx) / cellW).toInt() - 1)
        val lastCol = min(
            section.columnCount - 1,
            ceil((scrollPx + metrics.gridWidthPx - section.startXPx) / cellW).toInt(),
        )
        if (firstCol > lastCol) return

        if (pressedHit != null && pressedHit.sectionIndex == sectionIndex) {
            val cx = layout.cellCenterX(section, pressedHit.column, scrollPx)
            val cy = layout.cellCenterY(pressedHit.row)
            paints.fill.color = theme.pressOverlay
            paints.fill.style = Paint.Style.FILL
            canvas.drawCircle(cx, cy, metrics.pressedRadiusPx, paints.fill)
        }

        val fm = paints.fontMetrics
        val cellHalfW = cellW / 2f
        val cellHalfH = metrics.cellHeightPx / 2f

        for (col in firstCol..lastCol) {
            val centerX = layout.cellCenterX(section, col, scrollPx)
            if (centerX < clip.left - cellW || centerX > clip.right + cellW) continue
            for (row in 0 until rows) {
                val itemIndex = if (section.rowMajor) {
                    row * section.columnCount + col
                } else {
                    col * rows + row
                }
                if (itemIndex >= section.emoji.size) break
                val centerY = layout.cellCenterY(row)
                val glyph = section.emoji[itemIndex]
                val fittedSize = fittedGlyphSize(glyph, metrics.glyphSizePx, maxGlyphWidth)
                if (fittedSize != metrics.glyphSizePx) {
                    paints.text.textSize = fittedSize
                    paints.text.getFontMetrics(fm)
                    val scaledBaseline = -(fm.ascent + fm.descent) / 2f
                    canvas.save()
                    canvas.clipRect(
                        centerX - cellHalfW,
                        centerY - cellHalfH,
                        centerX + cellHalfW,
                        centerY + cellHalfH,
                    )
                    canvas.drawText(glyph, centerX, centerY + scaledBaseline, paints.text)
                    canvas.restore()
                    paints.text.textSize = metrics.glyphSizePx
                } else {
                    canvas.drawText(glyph, centerX, centerY + baselineOffset, paints.text)
                }
            }
        }
    }

    private fun ensureFittedGlyphCache(glyphSizePx: Float, maxGlyphWidth: Float) {
        if (cachedFitGlyphSizePx == glyphSizePx && cachedFitMaxWidthPx == maxGlyphWidth) return
        cachedFitGlyphSizePx = glyphSizePx
        cachedFitMaxWidthPx = maxGlyphWidth
        cachedBaseSizeBoxed = glyphSizePx
        fittedGlyphSizes.clear()
    }

    private fun fittedGlyphSize(glyph: String, glyphSizePx: Float, maxGlyphWidth: Float): Float {
        fittedGlyphSizes[glyph]?.let { return it }
        val fitted = KeyboardText.fitTextSize(
            paint = paints.text,
            text = glyph,
            baseSizePx = glyphSizePx,
            maxWidthPx = maxGlyphWidth,
            minScale = 0.45f,
        )
        val boxedBase = cachedBaseSizeBoxed
        fittedGlyphSizes[glyph] = if (fitted == glyphSizePx && boxedBase != null) boxedBase else fitted
        return fitted
    }

    private fun drawBottomBar(
        canvas: Canvas,
        metrics: EmojiPageMetrics,
        theme: KeyboardTheme,
        layout: EmojiPageLayout,
        activeCategory: EmojiCategory,
        returnPressed: Boolean,
        deletePressed: Boolean,
    ) {
        val cy = metrics.controlCenterYPx

        FullPageBottomBar.drawReturnIcon(
            canvas = canvas,
            paints = paints,
            metrics = metrics,
            theme = theme,
            pressed = returnPressed,
        )

        val categories = layout.categories
        val count = categories.size
        for (index in 0 until count) {
            val category = categories[index]
            val cx = metrics.categoryCenterX(index, count)
            val selected = category == activeCategory
            if (selected) {
                FullPageBottomBar.drawTabSelectionCircle(canvas, paints, metrics, theme, cx)
            }
            EmojiCategoryIcons.draw(
                canvas = canvas,
                category = category,
                centerX = cx,
                centerY = cy,
                sizePx = metrics.categoryIconSizePx,
                strokePx = metrics.categoryIconStrokePx,
                color = if (selected) theme.text else theme.emojiIcon,
                alpha = 255,
                path = paints.iconPath,
                rect = paints.iconRect,
                strokePaint = paints.icon,
                fillPaint = paints.fill,
            )
        }

        KeyIcons.drawDelete(
            canvas = canvas,
            centerX = metrics.deleteCenterXPx,
            centerY = cy,
            widthPx = metrics.deleteWidthPx,
            heightPx = metrics.deleteHeightPx,
            strokePx = metrics.deleteStrokePx,
            pressed = deletePressed,
            color = theme.emojiIcon,
            punchColor = theme.emojiBackground,
            alpha = 255,
            path = paints.iconPath,
            paint = paints.icon,
        )
    }
}
