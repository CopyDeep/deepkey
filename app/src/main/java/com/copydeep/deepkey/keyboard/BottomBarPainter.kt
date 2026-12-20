package com.copydeep.deepkey.keyboard

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import com.copydeep.deepkey.keyboard.theme.KeyboardPaints
import com.copydeep.deepkey.keyboard.theme.KeyboardTheme
import com.copydeep.deepkey.keyboard.theme.SfSymbols

/**
 * Paints the lower-left keyboard-dismiss button and lower-right clipboard
 * button inside the keyboard's bottom area. Both glyphs are Apple SF Symbols
 * (`keyboard.chevron.compact.down` and `document.on.document`) loaded from
 * bundled SVG assets.
 */
internal class BottomBarPainter {

    fun draw(
        canvas: Canvas,
        context: Context,
        metrics: KeyboardMetrics,
        theme: KeyboardTheme,
        pressedButton: Int,
        paints: KeyboardPaints,
    ) {
        if (!BottomBarButtons.isVisible(metrics)) return
        val xScale = metrics.scaleX
        val visualPt = metrics.appearance.visualPtPx
        val cy = BottomBarButtons.centerY(metrics)

        if (pressedButton != BottomBarButtons.NONE) {
            val cx = BottomBarButtons.centerX(metrics, pressedButton)
            val rx = BottomBarButtons.PRESSED_BACKGROUND_PT * xScale
            val ry = BottomBarButtons.PRESSED_BACKGROUND_PT * visualPt
            paints.fill.style = Paint.Style.FILL
            paints.fill.color = theme.suggestionPressed
            paints.fill.alpha = 255
            canvas.drawRoundRect(cx - rx, cy - ry, cx + rx, cy + ry, ry, ry, paints.fill)
        }

        val iconColor = theme.bottomBarIcon
        SfSymbols.draw(
            canvas = canvas,
            context = context,
            name = "keyboard.chevron.compact.down",
            centerX = BottomBarButtons.centerX(metrics, BottomBarButtons.HIDE_KEYBOARD),
            centerY = cy,
            maxWidthPx = BottomBarButtons.KEYBOARD_ICON_WIDTH_PT * xScale,
            maxHeightPx = BottomBarButtons.KEYBOARD_ICON_HEIGHT_PT * visualPt,
            color = if (pressedButton == BottomBarButtons.HIDE_KEYBOARD) theme.text else iconColor,
            alpha = 255,
            paint = paints.icon,
        )
        SfSymbols.draw(
            canvas = canvas,
            context = context,
            name = "document.on.document",
            centerX = BottomBarButtons.centerX(metrics, BottomBarButtons.CLIPBOARD),
            centerY = cy,
            maxWidthPx = BottomBarButtons.CLIPBOARD_ICON_WIDTH_PT * xScale,
            maxHeightPx = BottomBarButtons.CLIPBOARD_ICON_HEIGHT_PT * visualPt,
            color = if (pressedButton == BottomBarButtons.CLIPBOARD) theme.text else iconColor,
            alpha = 255,
            paint = paints.icon,
        )
    }
}
