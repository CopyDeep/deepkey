package com.copydeep.deepkey.keyboard.popup

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import com.copydeep.deepkey.keyboard.theme.FloatingSurfaceShadows
import com.copydeep.deepkey.keyboard.theme.KeyAppearanceMetrics
import com.copydeep.deepkey.keyboard.theme.KeyShapePaths
import com.copydeep.deepkey.keyboard.theme.KeyboardText
import com.copydeep.deepkey.keyboard.theme.KeyboardTheme
import com.copydeep.deepkey.keyboard.theme.SystemTypefaces
import kotlin.math.max

/**
 * Unified iOS 18 floating card menu renderer shared by the vertical globe menu
 * (`LanguageMenuPopup`) and the horizontal clipboard context menu
 * (`ClipboardMenuPopup`). Draws the continuous-corner card, layered elevation
 * via [FloatingSurfaceShadows], concentric selection pill, hairline dividers,
 * and ink-centered fitted labels with zero per-frame allocations.
 */
internal class FloatingMenuPainter {

    enum class Axis { VERTICAL, HORIZONTAL }

    private val cardFill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val divider = Paint(Paint.ANTI_ALIAS_FLAG)
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = SystemTypefaces.regular
    }
    private val cardPath = Path()
    private val selectionPath = Path()
    private val textBounds = Rect()
    private val fontMetrics = Paint.FontMetrics()
    private var cachedCardWidth = -1f
    private var cachedCardHeight = -1f
    private var cachedCardCornerExtent = -1f
    private var cachedCardCornerControl = -1f

    fun draw(
        canvas: Canvas,
        width: Float,
        height: Float,
        axis: Axis,
        count: Int,
        selected: Int,
        theme: KeyboardTheme,
        appearance: KeyAppearanceMetrics,
        shadows: FloatingSurfaceShadows,
        fontSizePx: Float,
        dividerInsetPx: Float,
        labelAt: (Int) -> String,
        enabledAt: (Int) -> Boolean = ALWAYS_ENABLED,
        destructiveAt: (Int) -> Boolean = NEVER_DESTRUCTIVE,
    ) {
        if (width <= 0f || height <= 0f || count <= 0) return
        val card = appearance.floatingMenu
        shadows.ensure(theme, appearance.elevation)

        if (cachedCardWidth != width ||
            cachedCardHeight != height ||
            cachedCardCornerExtent != card.cardCornerExtentPx ||
            cachedCardCornerControl != card.cardCornerControl
        ) {
            cachedCardWidth = width
            cachedCardHeight = height
            cachedCardCornerExtent = card.cardCornerExtentPx
            cachedCardCornerControl = card.cardCornerControl
            KeyShapePaths.buildSquircleRect(
                path = cardPath,
                left = 0f,
                top = 0f,
                right = width,
                bottom = height,
                cornerExtent = card.cardCornerExtentPx,
                control = card.cardCornerControl,
            )
        }
        // drawCardElevation finishes with contactShadowPaint (opaque theme.key),
        // keeping Skia's GPU shadow blur cache intact across selection slides.
        shadows.drawCardElevation(canvas, cardPath)

        val cellSpan = (if (axis == Axis.VERTICAL) height else width) / count
        val inset = card.selectionInsetPx
        if (selected in 0 until count && enabledAt(selected)) {
            if (axis == Axis.VERTICAL) {
                val cellTop = selected * cellSpan
                KeyShapePaths.buildSquircleRect(
                    path = selectionPath,
                    left = inset,
                    top = cellTop + inset,
                    right = width - inset,
                    bottom = cellTop + cellSpan - inset,
                    cornerExtent = card.selectionCornerExtentPx,
                    control = card.selectionCornerControl,
                )
            } else {
                val cellLeft = selected * cellSpan
                KeyShapePaths.buildSquircleRect(
                    path = selectionPath,
                    left = cellLeft + inset,
                    top = inset,
                    right = cellLeft + cellSpan - inset,
                    bottom = height - inset,
                    cornerExtent = card.selectionCornerExtentPx,
                    control = card.selectionCornerControl,
                )
            }
            cardFill.color = theme.pressOverlay
            canvas.drawPath(selectionPath, cardFill)
        }

        divider.color = theme.suggestionDivider
        val halfDivider = max(1f, card.dividerWidthPx) / 2f
        for (i in 1 until count) {
            val pos = i * cellSpan
            if (axis == Axis.VERTICAL) {
                canvas.drawRect(
                    dividerInsetPx,
                    pos - halfDivider,
                    width - dividerInsetPx,
                    pos + halfDivider,
                    divider,
                )
            } else {
                canvas.drawRect(
                    pos - halfDivider,
                    dividerInsetPx,
                    pos + halfDivider,
                    height - dividerInsetPx,
                    divider,
                )
            }
        }

        val maxTextWidth = max(0f, (if (axis == Axis.VERTICAL) width else cellSpan) - 2f * inset)
        for (i in 0 until count) {
            val label = labelAt(i)
            text.color = when {
                !enabledAt(i) -> theme.disabledText
                destructiveAt(i) -> theme.destructive
                else -> theme.text
            }
            val centerX = if (axis == Axis.VERTICAL) width / 2f else (i + 0.5f) * cellSpan
            val centerY = if (axis == Axis.VERTICAL) (i + 0.5f) * cellSpan else height / 2f
            KeyboardText.drawFittedCentered(
                canvas = canvas,
                paint = text,
                text = label,
                centerX = centerX,
                centerY = centerY,
                baseSizePx = fontSizePx,
                maxWidthPx = maxTextWidth,
                bounds = textBounds,
                fontMetrics = fontMetrics,
            )
        }
    }

    private companion object {
        val ALWAYS_ENABLED: (Int) -> Boolean = { true }
        val NEVER_DESTRUCTIVE: (Int) -> Boolean = { false }
    }
}
