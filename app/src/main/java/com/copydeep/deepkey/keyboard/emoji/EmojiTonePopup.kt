package com.copydeep.deepkey.keyboard.emoji

import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.TextView
import com.copydeep.deepkey.keyboard.KeyboardView
import com.copydeep.deepkey.keyboard.theme.KeyboardTheme

/**
 * Touchable horizontal Fitzpatrick skin-tone picker shown after a long press
 * on an emoji cell. The list includes the default base emoji first, followed
 * by every skin-tone variant supported by the current font.
 */
internal class EmojiTonePopup(
    private val host: KeyboardView,
    private val choices: List<String>,
    private val theme: KeyboardTheme,
    private val onPick: (String) -> Unit,
) {
    private var popup: PopupWindow? = null

    val isShowing: Boolean get() = popup?.isShowing == true

    fun show(anchorX: Float, anchorY: Float) {
        if (choices.isEmpty()) return
        dismiss()
        val density = host.resources.displayMetrics.density
        val itemSize = (48f * density).toInt().coerceAtLeast(1)
        val gap = (2f * density).toInt()
        val horizontalPadding = (6f * density).toInt()
        val verticalPadding = (4f * density).toInt()
        val screenWidth = host.resources.displayMetrics.widthPixels
        val contentWidth = (choices.size * (itemSize + gap) + horizontalPadding * 2)
            .coerceAtMost((screenWidth * 0.92f).toInt().coerceAtLeast(itemSize))
        val row = LinearLayout(host.context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(horizontalPadding, verticalPadding, horizontalPadding, verticalPadding)
            background = GradientDrawable().apply {
                cornerRadius = 18f * density
                setColor(theme.key)
                setStroke((1f * density).toInt().coerceAtLeast(1), theme.suggestionDivider)
            }
        }
        choices.forEach { emoji ->
            val item = TextView(host.context).apply {
                text = emoji
                gravity = Gravity.CENTER
                setTextColor(theme.text)
                setTextSize(TypedValue.COMPLEX_UNIT_PX, 27f * density)
                minWidth = itemSize
                minHeight = itemSize
                isClickable = true
                setOnClickListener {
                    dismiss()
                    onPick(emoji)
                }
            }
            row.addView(
                item,
                LinearLayout.LayoutParams(itemSize, itemSize).apply {
                    marginStart = gap
                    marginEnd = gap
                },
            )
        }
        val scroll = HorizontalScrollView(host.context).apply {
            isHorizontalScrollBarEnabled = false
            addView(row)
        }
        val height = (itemSize + verticalPadding * 2).coerceAtLeast((48f * density).toInt())
        val popupWindow = PopupWindow(scroll, contentWidth, height, false).apply {
            isFocusable = false
            isTouchable = true
            isOutsideTouchable = true
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            windowLayoutType = WindowManager.LayoutParams.TYPE_APPLICATION_PANEL
        }
        val location = IntArray(2)
        host.getLocationOnScreen(location)
        val x = (location[0] + anchorX - contentWidth / 2f)
            .coerceIn(0f, (screenWidth - contentWidth).coerceAtLeast(0).toFloat())
        val y = (location[1] + anchorY - height - 10f * density)
            .coerceAtLeast(0f)
        popup = popupWindow
        try {
            popupWindow.showAtLocation(host, Gravity.NO_GRAVITY, x.toInt(), y.toInt())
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
}
