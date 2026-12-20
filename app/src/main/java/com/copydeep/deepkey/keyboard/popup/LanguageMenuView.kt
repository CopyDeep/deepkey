package com.copydeep.deepkey.keyboard.popup

import android.content.Context
import android.graphics.Canvas
import android.view.View
import com.copydeep.deepkey.keyboard.KeyboardMetrics
import com.copydeep.deepkey.keyboard.theme.KeyboardTheme
import kotlin.math.max

/**
 * View container for the globe long-press menu (Emoji, Keyboard Settings, One-Handed, Keyboards, Hide),
 * delegating all drawing to [FloatingMenuPainter].
 */
internal class LanguageMenuView(context: Context) : View(context) {

    private val painter = FloatingMenuPainter()
    private val labelAt: (Int) -> String = { labels[it] }

    private var placement = LanguageMenuPlacement(0f, 0f, 0f, 0f, 0)
    private var frame: OverlayWindowFrame? = null
    private var theme = KeyboardTheme.Light
    private var metrics: KeyboardMetrics? = null
    private var labels: List<String> = emptyList()
    private var selected = 0

    fun configure(
        placement: LanguageMenuPlacement,
        frame: OverlayWindowFrame,
        theme: KeyboardTheme,
        metrics: KeyboardMetrics,
        labels: List<String>,
        selected: Int,
    ) {
        this.placement = placement
        this.frame = frame
        this.theme = theme
        this.metrics = metrics
        this.labels = labels
        this.selected = selected.coerceIn(0, max(0, labels.lastIndex))
        requestLayout()
        invalidate()
    }

    fun updateSelection(selected: Int) {
        val clamped = selected.coerceIn(0, max(0, labels.lastIndex))
        if (this.selected == clamped) return
        this.selected = clamped
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val current = frame
        setMeasuredDimension(current?.windowWidth ?: 0, current?.windowHeight ?: 0)
    }

    override fun onDraw(canvas: Canvas) {
        val currentFrame = frame ?: return
        val metrics = metrics ?: return
        canvas.save()
        canvas.translate(currentFrame.drawOffsetX, currentFrame.drawOffsetY)
        painter.draw(
            canvas = canvas,
            width = placement.width,
            height = placement.totalHeight,
            axis = FloatingMenuPainter.Axis.VERTICAL,
            count = labels.size,
            selected = selected,
            theme = theme,
            appearance = metrics.appearance,
            fontSizePx = metrics.appearance.languageMenu.fontSizePx,
            dividerInsetPx = metrics.appearance.languageMenu.dividerInsetPx,
            labelAt = labelAt,
        )
        canvas.restore()
    }
}
