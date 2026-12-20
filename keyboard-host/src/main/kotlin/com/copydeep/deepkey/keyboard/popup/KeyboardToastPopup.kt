package com.copydeep.deepkey.keyboard.popup

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.os.Handler
import android.view.View
import android.view.animation.DecelerateInterpolator
import com.copydeep.deepkey.keyboard.KeyboardMetrics
import com.copydeep.deepkey.keyboard.core.DelayedTimer
import com.copydeep.deepkey.keyboard.theme.FloatingSurfaceShadows
import com.copydeep.deepkey.keyboard.theme.KeyboardText
import com.copydeep.deepkey.keyboard.theme.KeyboardTheme
import com.copydeep.deepkey.keyboard.theme.SystemTypefaces
import com.copydeep.deepkey.keyboard.tuning.AnimationTuning
import kotlin.math.max
import kotlin.math.min

private class KeyboardToastView(context: Context) : View(context) {

    private val shadows = FloatingSurfaceShadows()
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = SystemTypefaces.medium
    }
    private val pillPath = Path()
    private var cachedPillWidth = -1f
    private var cachedPillHeight = -1f
    private val textBounds = Rect()
    private val fontMetrics = Paint.FontMetrics()

    private var message: String = ""
    private var pillWidth = 0f
    private var pillHeight = 0f
    private var frame: OverlayWindowFrame? = null
    private var theme: KeyboardTheme = KeyboardTheme.Light
    private var metrics: KeyboardMetrics? = null
    private var fittedTextSizePx = 0f

    fun measureTextWidth(text: String, fontSizePx: Float): Float {
        textPaint.textSize = fontSizePx
        return textPaint.measureText(text)
    }

    fun configure(
        message: String,
        pillWidth: Float,
        pillHeight: Float,
        horizontalPaddingPx: Float,
        baseFontSizePx: Float,
        frame: OverlayWindowFrame,
        theme: KeyboardTheme,
        metrics: KeyboardMetrics,
    ) {
        this.message = message
        this.pillWidth = pillWidth
        this.pillHeight = pillHeight
        this.frame = frame
        this.theme = theme
        this.metrics = metrics
        val maxTextWidth = max(1f, pillWidth - 2f * horizontalPaddingPx)
        textPaint.textSize = baseFontSizePx
        fittedTextSizePx = KeyboardText.fitTextSize(
            paint = textPaint,
            text = message,
            baseSizePx = baseFontSizePx,
            maxWidthPx = maxTextWidth,
            minScale = metrics.appearance.toast.minTextFitScale,
        )
        requestLayout()
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val current = frame
        setMeasuredDimension(current?.windowWidth ?: 0, current?.windowHeight ?: 0)
    }

    override fun onDraw(canvas: Canvas) {
        val currentFrame = frame ?: return
        val currentMetrics = metrics ?: return
        if (pillWidth <= 0f || pillHeight <= 0f || message.isEmpty()) return

        shadows.ensure(theme, currentMetrics.appearance.elevation)

        canvas.save()
        canvas.translate(currentFrame.drawOffsetX, currentFrame.drawOffsetY)

        if (cachedPillWidth != pillWidth || cachedPillHeight != pillHeight) {
            cachedPillWidth = pillWidth
            cachedPillHeight = pillHeight
            val radius = pillHeight / 2f
            pillPath.reset()
            pillPath.addRoundRect(0f, 0f, pillWidth, pillHeight, radius, radius, Path.Direction.CW)
        }
        shadows.drawCardElevation(canvas, pillPath)

        textPaint.color = theme.text
        textPaint.textSize = fittedTextSizePx
        textPaint.getFontMetrics(fontMetrics)
        val baselineOffset = -(fontMetrics.ascent + fontMetrics.descent) / 2f
        val drawX = KeyboardText.inkCenteredX(textPaint, message, pillWidth / 2f, textBounds)
        canvas.drawText(message, drawX, pillHeight / 2f + baselineOffset, textPaint)

        canvas.restore()
    }
}

/**
 * Lightweight, permission-free iOS-styled floating capsule toast attached to
 * [KeyboardView] via [OverlayPopupWindow]. Replaces system [android.widget.Toast]
 * inside the IME window, where Android 13+ suppresses toasts whenever the user
 * has not granted `POST_NOTIFICATIONS`.
 */
internal class KeyboardToastPopup(
    private val host: View,
    handler: Handler,
    private val animation: AnimationTuning,
) {
    private val contentView = KeyboardToastView(host.context)
    private val overlay = OverlayPopupWindow(host, contentView, TAG)
    private val dismissTimer = DelayedTimer(handler)
    private val interpolator = DecelerateInterpolator()
    private var generation = 0

    fun show(
        message: String,
        metrics: KeyboardMetrics,
        theme: KeyboardTheme,
    ) {
        if (message.isBlank() || host.width <= 0) return

        val toast = metrics.appearance.toast
        val height = toast.heightPx
        val horizontalPad = toast.horizontalPadPx
        val sideMargin = toast.sideMarginPx
        val topGap = toast.topGapPx
        val fontSize = toast.fontSizePx

        val maxWidth = max(height, min(metrics.contentWidthPx, host.width.toFloat()) - 2f * sideMargin)
        val minWidth = min(toast.minWidthPx, maxWidth)
        val textWidth = contentView.measureTextWidth(message, fontSize)
        val width = (textWidth + 2f * horizontalPad).coerceIn(minWidth, maxWidth)

        val centerX = metrics.contentLeftPx + metrics.contentWidthPx / 2f
        val maxLeft = max(sideMargin, host.width - width - sideMargin)
        val left = (centerX - width / 2f).coerceIn(sideMargin, maxLeft)
        val top = -height - topGap

        val frame = OverlayPopupWindow.computeFrame(
            contentLeft = left,
            contentTop = top,
            contentWidth = width,
            contentHeight = height,
            paddingPx = metrics.appearance.elevation.shadowPaddingPx,
        )

        val token = ++generation
        dismissTimer.cancel()
        contentView.animate().cancel()
        val wasShowing = overlay.isShowing

        contentView.configure(
            message = message,
            pillWidth = width,
            pillHeight = height,
            horizontalPaddingPx = horizontalPad,
            baseFontSizePx = fontSize,
            frame = frame,
            theme = theme,
            metrics = metrics,
        )
        val reused = overlay.canReuse(frame)
        if (!wasShowing || !reused) {
            contentView.alpha = 0f
        }
        if (!reused) {
            overlay.show(frame)
        }
        if (!overlay.isShowing) return

        contentView.animate()
            .alpha(1f)
            .setDuration(if (wasShowing) animation.toastReplaceFadeMs else animation.toastFadeInMs)
            .setInterpolator(interpolator)
            .withEndAction(null)
            .start()

        dismissTimer.schedule(animation.toastHoldMs) {
            if (token != generation || !overlay.isShowing) return@schedule
            contentView.animate()
                .alpha(0f)
                .setDuration(animation.toastFadeOutMs)
                .setInterpolator(interpolator)
                .withEndAction {
                    if (token == generation) {
                        overlay.dismiss()
                        contentView.alpha = 1f
                    }
                }
                .start()
        }
    }

    fun dismiss() {
        generation++
        dismissTimer.cancel()
        contentView.animate().cancel()
        overlay.dismiss()
        contentView.alpha = 1f
    }

    private companion object {
        const val TAG = "KeyboardToastPopup"
    }
}
