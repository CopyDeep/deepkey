package com.copydeep.deepkey.keyboard.popup

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.Typeface
import com.copydeep.deepkey.keyboard.theme.FloatingSurfaceShadows
import com.copydeep.deepkey.keyboard.theme.KeyAppearanceMetrics
import com.copydeep.deepkey.keyboard.theme.KeyShapePaths
import com.copydeep.deepkey.keyboard.theme.KeyboardGlyphs
import com.copydeep.deepkey.keyboard.theme.KeyboardTheme
import com.copydeep.deepkey.keyboard.theme.SystemTypefaces
import com.copydeep.deepkey.keyboard.tuning.KeyboardTuning
import kotlin.math.max

/**
 * Self-contained renderer for the iOS 18 tap callout bubble.
 *
 * Uses [FloatingSurfaceShadows.drawAnchoredSurface] for the 4-layer borderless
 * elevation pipeline (key-bottom strip, upper ambient shadow, full-silhouette
 * contact shadow, and solid fill) followed by an optically centered glyph.
 */
internal class CalloutPainter(
    private val tuning: KeyboardTuning,
    private val shadows: FloatingSurfaceShadows = FloatingSurfaceShadows(),
) {
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glyphPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
    }

    private val path = Path()
    private val textBounds = Rect()
    private val fontMetrics = Paint.FontMetrics()
    private val typefaceRegular: Typeface = SystemTypefaces.regular
    private val typefaceMedium: Typeface = SystemTypefaces.medium

    fun draw(
        canvas: Canvas,
        width: Float,
        aboveKey: Float,
        keyHeight: Float,
        keyLeft: Float,
        keyRight: Float,
        flatLeft: Boolean,
        flatRight: Boolean,
        label: String,
        theme: KeyboardTheme,
        appearance: KeyAppearanceMetrics,
    ) {
        val cap = appearance.cap
        val callout = appearance.callout
        val keyTop = max(0f, aboveKey)
        val keyBottom = keyTop + max(0f, keyHeight)
        val baseLeft = if (flatLeft) 0f else keyLeft.coerceIn(0f, width)
        val baseRight = if (flatRight) width else keyRight.coerceIn(baseLeft, width)

        shadows.drawAnchoredSurface(
            canvas = canvas,
            keyLeft = baseLeft,
            keyTop = keyTop,
            keyRight = baseRight,
            keyBottom = keyBottom,
            cap = cap,
            elevation = appearance.elevation,
            theme = theme,
            path = path,
        ) { targetPath, bottomOverride ->
            KeyShapePaths.buildCalloutPath(
                path = targetPath,
                width = width,
                aboveKey = aboveKey,
                keyHeight = keyHeight,
                keyLeft = keyLeft,
                keyRight = keyRight,
                flatLeft = flatLeft,
                flatRight = flatRight,
                cap = cap,
                callout = callout,
                bottomOverride = bottomOverride,
            )
        }

        KeyboardGlyphs.drawOpticalGlyph(
            canvas = canvas,
            label = label,
            centerX = width / 2f,
            centerY = aboveKey * callout.glyphCenterRatio,
            baseFontSizePx = callout.fontSizePx,
            color = theme.text,
            alpha = 255,
            textPaint = glyphPaint,
            barPaint = fillPaint,
            typefaceRegular = typefaceRegular,
            typefaceMedium = typefaceMedium,
            typography = tuning.typography,
            bounds = textBounds,
            fontMetrics = fontMetrics,
            verticalAlignment = KeyboardGlyphs.VerticalAlignment.INK,
            maxMultiCharWidth = if (width > 0f) width * 0.78f else 0f,
        )
    }
}
