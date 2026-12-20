package com.copydeep.deepkey.keyboard.popup

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.RectF
import android.graphics.drawable.ColorDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.PopupWindow
import com.copydeep.deepkey.keyboard.KeyboardMetrics
import com.copydeep.deepkey.keyboard.KeyboardView
import com.copydeep.deepkey.keyboard.theme.KeyboardTheme

/**
 * Small touchable vertical choice card used by the globe menu for secondary
 * choices (one-handed placement, keyboard list). It reuses the globe menu
 * card metrics and painter so the controls match the rest of the keyboard.
 */
internal class KeyboardChoicePopup(private val host: KeyboardView) {

    private var popup: PopupWindow? = null

    val isShowing: Boolean get() = popup?.isShowing == true

    fun show(
        anchor: RectF,
        metrics: KeyboardMetrics,
        theme: KeyboardTheme,
        labels: List<String>,
        selected: Int,
        onPick: (Int) -> Unit,
    ) {
        dismiss()
        if (labels.isEmpty()) return
        val width = metrics.appearance.languageMenu.widthPx
        val rowHeight = metrics.appearance.languageMenu.rowHeightPx
        val height = rowHeight * labels.size
        val content = ChoiceView(
            context = host.context,
            widthPx = width,
            heightPx = height,
            rowHeightPx = rowHeight,
            labels = labels,
            selected = selected,
            metrics = metrics,
            theme = theme,
            onPick = { index ->
                dismiss()
                onPick(index)
            },
        )
        val window = PopupWindow(content, width.toInt(), height.toInt(), false).apply {
            isFocusable = false
            isTouchable = true
            isOutsideTouchable = true
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            windowLayoutType = WindowManager.LayoutParams.TYPE_APPLICATION_PANEL
        }
        val location = IntArray(2)
        host.getLocationOnScreen(location)
        val screen = host.resources.displayMetrics
        val x = (location[0] + anchor.centerX() - width / 2f)
            .coerceIn(0f, (screen.widthPixels - width).coerceAtLeast(0f))
        val y = (location[1] + anchor.top - height - metrics.appearance.languageMenu.gapPx)
            .coerceAtLeast(0f)
        popup = window
        try {
            window.showAtLocation(host, Gravity.NO_GRAVITY, x.toInt(), y.toInt())
        } catch (_: RuntimeException) {
            popup = null
        }
    }

    fun dismiss() {
        val current = popup ?: return
        popup = null
        try {
            current.dismiss()
        } catch (_: IllegalArgumentException) {
        }
    }

    private class ChoiceView(
        context: Context,
        private val widthPx: Float,
        private val heightPx: Float,
        private val rowHeightPx: Float,
        private val labels: List<String>,
        selected: Int,
        private val metrics: KeyboardMetrics,
        private val theme: KeyboardTheme,
        private val onPick: (Int) -> Unit,
    ) : View(context) {

        private val painter = FloatingMenuPainter()
        private var selected = selected.coerceIn(0, labels.lastIndex)

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            setMeasuredDimension(widthPx.toInt(), heightPx.toInt())
        }

        override fun onDraw(canvas: Canvas) {
            painter.draw(
                canvas = canvas,
                width = widthPx,
                height = heightPx,
                axis = FloatingMenuPainter.Axis.VERTICAL,
                count = labels.size,
                selected = selected,
                theme = theme,
                appearance = metrics.appearance,
                fontSizePx = metrics.appearance.languageMenu.fontSizePx,
                dividerInsetPx = metrics.appearance.languageMenu.dividerInsetPx,
                labelAt = { index -> labels[index] },
            )
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN,
                MotionEvent.ACTION_MOVE,
                -> {
                    val index = (event.y / rowHeightPx).toInt().coerceIn(0, labels.lastIndex)
                    if (index != selected) {
                        selected = index
                        invalidate()
                    }
                    return true
                }
                MotionEvent.ACTION_UP -> {
                    val index = (event.y / rowHeightPx).toInt()
                    if (index in labels.indices) onPick(index)
                    return true
                }
                MotionEvent.ACTION_CANCEL -> return true
            }
            return true
        }
    }
}
