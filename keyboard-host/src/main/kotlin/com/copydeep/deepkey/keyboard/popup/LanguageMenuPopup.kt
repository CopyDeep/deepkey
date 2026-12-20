package com.copydeep.deepkey.keyboard.popup

import android.graphics.RectF
import com.copydeep.deepkey.keyboard.KeyboardMetrics
import com.copydeep.deepkey.keyboard.overlay.OverlayRenderer
import com.copydeep.deepkey.keyboard.overlay.SharedOverlayHost
import com.copydeep.deepkey.keyboard.theme.KeyboardTheme
import kotlin.math.max

/**
 * Globe long-press menu rendered inside the host's [SharedOverlayHost]
 * (zero extra `PopupWindow` or `View`). The keyboard view continues receiving
 * pointer motion and drives selection updates in place.
 */
internal class LanguageMenuPopup(
    private val overlayHost: SharedOverlayHost,
) {
    private val painter = FloatingMenuPainter()
    private val labelAt: (Int) -> String = { labels[it] }

    private var placement: LanguageMenuPlacement? = null
    private var theme: KeyboardTheme = KeyboardTheme.Light
    private var metrics: KeyboardMetrics? = null
    private var labels: List<String> = emptyList()
    private var selected = 0

    private val renderer = OverlayRenderer { canvas, frame, sharedShadows ->
        val currentPlacement = placement ?: return@OverlayRenderer
        val currentMetrics = metrics ?: return@OverlayRenderer
        canvas.save()
        canvas.translate(frame.drawOffsetX, frame.drawOffsetY)
        painter.draw(
            canvas = canvas,
            width = currentPlacement.width,
            height = currentPlacement.totalHeight,
            axis = FloatingMenuPainter.Axis.VERTICAL,
            count = labels.size,
            selected = selected,
            theme = theme,
            appearance = currentMetrics.appearance,
            shadows = sharedShadows,
            fontSizePx = currentMetrics.appearance.languageMenu.fontSizePx,
            dividerInsetPx = currentMetrics.appearance.languageMenu.dividerInsetPx,
            labelAt = labelAt,
        )
        canvas.restore()
    }

    val isShowing: Boolean
        get() = overlayHost.isShowing && overlayHost.activeOwner === this

    fun show(
        keyRect: RectF,
        metrics: KeyboardMetrics,
        theme: KeyboardTheme,
        labels: List<String>,
        selected: Int,
        onPreempted: (() -> Unit)? = null,
    ): Boolean {
        val resolved = LanguageMenuGeometry.compute(
            keyRect = keyRect,
            metrics = metrics,
            rowCount = labels.size,
        )
        placement = resolved
        this.metrics = metrics
        this.theme = theme
        this.labels = labels
        this.selected = selected.coerceIn(0, max(0, labels.lastIndex))
        val shown = overlayHost.show(
            owner = this,
            contentLeft = resolved.left,
            contentTop = resolved.top,
            contentRight = resolved.left + resolved.width,
            contentBottom = resolved.top + resolved.totalHeight,
            paddingPx = metrics.appearance.elevation.shadowPaddingPx,
            renderer = renderer,
            onPreempted = {
                clearStateWithoutDismissingWindow()
                onPreempted?.invoke()
            },
        )
        if (overlayHost.isHostAttached && !shown) {
            clearStateWithoutDismissingWindow()
            return false
        }
        return true
    }

    fun updateSelection(selected: Int) {
        val clamped = selected.coerceIn(0, max(0, labels.lastIndex))
        if (this.selected == clamped) return
        this.selected = clamped
        overlayHost.invalidate(this)
    }

    val menuRightPx: Float
        get() = placement?.let { it.left + it.width } ?: Float.POSITIVE_INFINITY

    fun indexAt(y: Float): Int = placement?.indexAt(y) ?: -1

    fun clearStateWithoutDismissingWindow() {
        placement = null
    }

    fun dismiss() {
        clearStateWithoutDismissingWindow()
        overlayHost.dismiss(this)
    }
}
