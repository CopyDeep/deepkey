package com.copydeep.deepkey.keyboard.theme

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import com.copydeep.deepkey.keyboard.candidate.TextMeasurer

/**
 * Paint and typeface objects shared by the keyboard painters. The keyboard is
 * drawn on a single canvas, so one set of paints is reused for every frame.
 * Text uses the device's system sans-serif family; no font ships in the APK.
 */
class KeyboardPaints {

    val fill = Paint(Paint.ANTI_ALIAS_FLAG)

    val shadow = Paint(Paint.ANTI_ALIAS_FLAG)

    val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
    }

    val icon = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    val capPath = Path()

    val iconPath = Path()

    val iconRect = RectF()

    val shadowRect = RectF()

    val textBounds = Rect()

    val fontMetrics = Paint.FontMetrics()

    /** Shared [TextMeasurer] backed by [text] paint for pure-Kotlin layout calculators. */
    val textMeasurer: TextMeasurer = object : TextMeasurer {
        override fun measure(text: String): Float = this@KeyboardPaints.text.measureText(text)
        override fun breakText(text: String, maxWidth: Float): Int =
            this@KeyboardPaints.text.breakText(text, true, maxWidth, null)
    }

    val typefaceRegular: Typeface = SystemTypefaces.regular

    val typefaceFunction: Typeface = SystemTypefaces.functionLabel

    val typefaceCandidate: Typeface = SystemTypefaces.candidate

    val typefaceKaomoji: Typeface = SystemTypefaces.kaomoji

    val typefaceMedium: Typeface = SystemTypefaces.medium

    /**
     * Draws an iOS 18 continuous-corner squircle cap with its `1pt` hard
     * bottom shadow into [capPath], leaving the cap outline in [capPath] for
     * optional caller overlays (such as the clipboard delete highlight ring).
     */
    internal fun drawSquircleCap(
        canvas: Canvas,
        rect: RectF,
        cap: KeyCapMetrics,
        fillColor: Int,
        shadowColor: Int,
        shadowAlpha: Int,
    ) {
        if (shadowAlpha > 0 && cap.shadowOffsetPx > 0f) {
            shadowRect.set(rect)
            shadowRect.offset(0f, cap.shadowOffsetPx)
            KeyShapePaths.buildSquircleRect(
                path = capPath,
                rect = shadowRect,
                cornerExtent = cap.cornerExtentPx,
                control = cap.cornerControl,
            )
            shadow.color = shadowColor
            shadow.alpha = shadowAlpha
            canvas.drawPath(capPath, shadow)
            shadow.alpha = 255
        }
        KeyShapePaths.buildSquircleRect(
            path = capPath,
            rect = rect,
            cornerExtent = cap.cornerExtentPx,
            control = cap.cornerControl,
        )
        fill.style = Paint.Style.FILL
        fill.color = fillColor
        canvas.drawPath(capPath, fill)
    }
}
