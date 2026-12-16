package com.copydeep.deepkey.keyboard.popup

import android.graphics.RectF
import android.view.View
import com.copydeep.deepkey.keyboard.KeyboardMetrics
import com.copydeep.deepkey.keyboard.theme.KeyboardTheme

/**
 * PopupWindow wrapper for the globe long-press menu. It is not touchable; the
 * keyboard view continues to receive the finger and drives the selection.
 */
internal class LanguageMenuPopup(host: View) {

    private val contentView = LanguageMenuView(host.context)
    private val overlay = OverlayPopupWindow(host, contentView, TAG)
    private var placement: LanguageMenuPlacement? = null

    val isShowing: Boolean
        get() = overlay.isShowing

    fun show(
        keyRect: RectF,
        metrics: KeyboardMetrics,
        theme: KeyboardTheme,
        labels: List<String>,
        selected: Int,
    ) {
        val placement = LanguageMenuGeometry.compute(
            keyRect = keyRect,
            metrics = metrics,
            rowCount = labels.size,
        )
        this.placement = placement
        val frame = OverlayPopupWindow.computeFrame(
            contentLeft = placement.left,
            contentTop = placement.top,
            contentWidth = placement.width,
            contentHeight = placement.totalHeight,
            paddingPx = metrics.appearance.elevation.shadowPaddingPx,
        )
        contentView.configure(
            placement = placement,
            frame = frame,
            theme = theme,
            metrics = metrics,
            labels = labels,
            selected = selected,
        )
        overlay.show(frame)
    }

    fun updateSelection(selected: Int) {
        contentView.updateSelection(selected)
    }

    val menuRightPx: Float
        get() = placement?.let { it.left + it.width } ?: Float.POSITIVE_INFINITY

    fun indexAt(y: Float): Int = placement?.indexAt(y) ?: -1

    fun dismiss() {
        placement = null
        overlay.dismiss()
    }

    private companion object {
        const val TAG = "LanguageMenuPopup"
    }
}
