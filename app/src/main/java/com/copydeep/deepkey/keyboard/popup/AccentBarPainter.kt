package com.copydeep.deepkey.keyboard.popup

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.Typeface
import com.copydeep.deepkey.keyboard.theme.KeyAppearanceMetrics
import com.copydeep.deepkey.keyboard.theme.KeyShapePaths
import com.copydeep.deepkey.keyboard.theme.KeyboardGlyphs
import com.copydeep.deepkey.keyboard.theme.KeyboardTheme
import com.copydeep.deepkey.keyboard.theme.SystemTypefaces
import com.copydeep.deepkey.keyboard.tuning.KeyboardStrings
import com.copydeep.deepkey.keyboard.tuning.KeyboardTuning
import kotlin.math.max
import kotlin.math.min

/**
 * Self-contained renderer for the iOS 18 long-press accent bar.
 *
 * Uses [FloatingSurfaceShadows.drawAnchoredSurface] for the 4-layer borderless
 * elevation pipeline, followed by the continuous-squircle blue selection pill,
 * shared-baseline candidate glyphs, and optional Chinese width badge (`半`/`全`).
 */
internal class AccentBarPainter(
    private val tuning: KeyboardTuning = KeyboardTuning.Default,
    private val shadows: FloatingSurfaceShadows = FloatingSurfaceShadows(),
) {

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
    }
    private val badgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.RIGHT
    }

    private val path = Path()
    private val pillPath = Path()
    private val textBounds = Rect()
    private val fontMetrics = Paint.FontMetrics()
    private val typefaceRegular: Typeface = SystemTypefaces.regular
    private val typefaceMedium: Typeface = SystemTypefaces.medium

    fun draw(
        canvas: Canvas,
        geometry: AccentGeometry,
        accents: List<String>,
        selected: Int,
        showWidthBadge: Boolean,
        theme: KeyboardTheme,
        appearance: KeyAppearanceMetrics,
    ) {
        val cap = appearance.cap
        val accent = appearance.accentBar
        val keyTop = geometry.bodyHeight + geometry.taperHeight
        val keyBottom = keyTop + geometry.keyHeight
        val keyLeft = (geometry.keyCenterInBar - geometry.keyWidth / 2f).coerceIn(0f, geometry.barWidth)
        val keyRight = (geometry.keyCenterInBar + geometry.keyWidth / 2f).coerceIn(keyLeft, geometry.barWidth)

        shadows.drawAnchoredSurface(
            canvas = canvas,
            keyLeft = keyLeft,
            keyTop = keyTop,
            keyRight = keyRight,
            keyBottom = keyBottom,
            cap = cap,
            elevation = appearance.elevation,
            theme = theme,
            path = path,
            fillPaint = fillPaint,
        ) { targetPath, bottomOverride ->
            KeyShapePaths.buildAccentBarPath(
                path = targetPath,
                width = geometry.barWidth,
                bodyHeight = geometry.bodyHeight,
                taperHeight = geometry.taperHeight,
                keyHeight = geometry.keyHeight,
                keyLeft = keyLeft,
                keyRight = keyRight,
                flatLeft = geometry.flatLeft,
                flatRight = geometry.flatRight,
                cap = cap,
                accent = accent,
                bottomOverride = bottomOverride,
            )
        }

        // Highlight pill and shared-baseline candidate glyphs.
        val hlTop = accent.highlightTopInsetPx.coerceIn(0f, geometry.bodyHeight)
        val hlHeight = min(accent.highlightHeightPx, max(0f, geometry.bodyHeight - hlTop))
        val hlBottom = hlTop + hlHeight
        val hlCenterY = hlTop + hlHeight / 2f

        val baseFontSize = accent.fontSizePx
        textPaint.typeface = typefaceRegular
        textPaint.textSize = baseFontSize
        textPaint.getFontMetrics(fontMetrics)
        val sharedBaseline = hlCenterY - (fontMetrics.ascent + fontMetrics.descent) / 2f
        val maxMultiCharWidth = max(geometry.pillWidth, geometry.cellPitch * 0.88f) * 0.90f

        for (i in accents.indices) {
            val centerX = geometry.cellCenterInBar(i)
            val label = accents[i]
            val glyphColor = if (i == selected) theme.onAccent else theme.text
            if (i == selected) {
                val hlLeft = (centerX - geometry.pillWidth / 2f).coerceAtLeast(0f)
                val hlRight = (centerX + geometry.pillWidth / 2f).coerceAtMost(geometry.barWidth)
                KeyShapePaths.buildSquircleRect(
                    path = pillPath,
                    left = hlLeft,
                    top = hlTop,
                    right = hlRight,
                    bottom = hlBottom,
                    cornerExtent = accent.highlightCornerExtentPx,
                    control = accent.highlightCornerControl,
                )
                fillPaint.color = theme.accentSelected
                fillPaint.alpha = 255
                canvas.drawPath(pillPath, fillPaint)
            }

            KeyboardGlyphs.drawOpticalGlyph(
                canvas = canvas,
                label = label,
                centerX = centerX,
                centerY = hlCenterY,
                baseFontSizePx = baseFontSize,
                color = glyphColor,
                alpha = 255,
                textPaint = textPaint,
                barPaint = fillPaint,
                typefaceRegular = typefaceRegular,
                typefaceMedium = typefaceMedium,
                typography = tuning.typography,
                bounds = textBounds,
                fontMetrics = fontMetrics,
                verticalAlignment = KeyboardGlyphs.VerticalAlignment.FONT_METRICS,
                maxMultiCharWidth = maxMultiCharWidth,
                sharedBaseline = sharedBaseline,
            )
        }

        // Optional DeepKey width hint (`半`/`全`) for Chinese punctuation rows.
        if (showWidthBadge) {
            val selectedText = accents.getOrNull(selected) ?: return
            val badge = if (selectedText.all { it.code < 128 }) {
                KeyboardStrings.WIDTH_BADGE_HALF
            } else {
                KeyboardStrings.WIDTH_BADGE_FULL
            }
            badgePaint.typeface = typefaceRegular
            badgePaint.textSize = accent.badgeFontSizePx
            badgePaint.color = theme.text
            badgePaint.alpha = (255 * 0.55f).toInt()
            badgePaint.getFontMetrics(fontMetrics)
            val x = keyRight - accent.badgeInsetXPx
            val baseline = keyTop - fontMetrics.ascent + accent.badgeInsetYPx
            canvas.drawText(badge, x, baseline, badgePaint)
        }
    }
}
