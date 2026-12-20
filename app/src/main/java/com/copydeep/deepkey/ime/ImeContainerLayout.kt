package com.copydeep.deepkey.ime

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.view.MotionEvent
import android.view.ViewGroup
import com.copydeep.deepkey.keyboard.KeyboardView
import com.copydeep.deepkey.keyboard.clipboard.ClipboardCapsuleView
import com.copydeep.deepkey.keyboard.style.OneHandedMode
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Lightweight IME input root that reserves a transparent header band above
 * [keyboardView] for [capsuleView] without shifting [KeyboardView]'s internal
 * `y = 0` coordinate system.
 *
 * [DeepKeyService.onComputeInsets] aligns `contentTopInsets` and
 * `visibleTopInsets` to [keyboardView]'s top edge and uses
 * `TOUCHABLE_INSETS_REGION` so the transparent band passes touches through to
 * the underlying app whenever outside the active capsule pill.
 */
@SuppressLint("ViewConstructor")
internal class ImeContainerLayout(
    context: Context,
    val keyboardView: KeyboardView,
    val capsuleView: ClipboardCapsuleView,
) : ViewGroup(context) {

    var headerHeightPx: Int = 0
        private set

    private var bottomOverlapPx: Int = 0

    /**
     * One-handed placement: the keyboard is measured at a narrower logical
     * width and laid out against the left or right edge. Re-measuring (instead
     * of applying a scaleX transform) keeps icons, glyphs and key corners at
     * their native aspect ratio while the keys reflow into the smaller width.
     * The empty margin keeps the keyboard background colour and tapping it
     * recentres the keyboard.
     */
    var oneHandedMode: OneHandedMode = OneHandedMode.OFF
        private set

    var onRecenterRequested: (() -> Unit)? = null

    fun setOneHandedMode(mode: OneHandedMode) {
        if (oneHandedMode == mode) return
        oneHandedMode = mode
        requestLayout()
        invalidate()
    }

    init {
        // Keep clipChildren = true so KeyboardView's canvas.drawColor(...) stays
        // strictly inside KeyboardView's bounds and never paints the transparent
        // header band above it. capsuleView already owns its own bottom shadow
        // overlap inside its layout bounds.
        clipChildren = true
        clipToPadding = true
        background = null
        // Only the one-handed side margin is painted, and only inside the
        // keyboard's own vertical band; the transparent capsule header above
        // it must stay fully transparent so it never shows as an empty strip.
        setWillNotDraw(false)
        // Keyboard sits at index 0; capsule sits above it so the pill's soft
        // bottom drop shadow is never clipped at the header seam.
        addView(keyboardView)
        addView(capsuleView)
    }

    /** Redraws the one-handed side margin after a keyboard theme change. */
    fun syncBackground() {
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (oneHandedMode == OneHandedMode.OFF) return
        val width = width.toFloat()
        if (width <= 0f) return
        val keyboardWidth = keyboardView.width.toFloat()
        if (keyboardWidth <= 0f) return
        val gapWidth = width - keyboardWidth
        val left = if (oneHandedMode == OneHandedMode.RIGHT) 0f else keyboardWidth
        canvas.drawRect(
            left,
            headerHeightPx.toFloat(),
            left + gapWidth,
            height.toFloat(),
            android.graphics.Paint().apply { color = keyboardView.theme.background },
        )
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val fullWidth = MeasureSpec.getSize(widthMeasureSpec).coerceAtLeast(1)
        val keyboardWidth = if (oneHandedMode == OneHandedMode.OFF) {
            fullWidth
        } else {
            (fullWidth * ONE_HANDED_WIDTH_FRACTION).roundToInt().coerceAtLeast(1)
        }
        keyboardView.measure(
            MeasureSpec.makeMeasureSpec(keyboardWidth, MeasureSpec.EXACTLY),
            heightMeasureSpec,
        )
        val kbWidth = keyboardView.measuredWidth
        val kbHeight = keyboardView.measuredHeight
        val metrics = keyboardView.metrics
        headerHeightPx = capsuleView.desiredHeaderHeightPx(metrics)
        bottomOverlapPx = capsuleView.desiredBottomOverlapPx(metrics)
        val capsuleHeight = min(headerHeightPx + kbHeight, headerHeightPx + bottomOverlapPx)
        capsuleView.measure(
            MeasureSpec.makeMeasureSpec(kbWidth, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(capsuleHeight, MeasureSpec.EXACTLY),
        )
        // Keep the IME window at full width; only the keyboard content narrows.
        setMeasuredDimension(fullWidth, headerHeightPx + kbHeight)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val w = r - l
        val h = b - t
        val keyboardWidth = keyboardView.measuredWidth
        val keyboardLeft = if (oneHandedMode == OneHandedMode.RIGHT) {
            (w - keyboardWidth).coerceAtLeast(0)
        } else {
            0
        }
        keyboardView.pivotX = 0f
        keyboardView.pivotY = 0f
        keyboardView.scaleX = 1f
        keyboardView.translationX = 0f
        keyboardView.layout(keyboardLeft, headerHeightPx, keyboardLeft + keyboardWidth, h)
        val capsuleBottom = min(h, headerHeightPx + bottomOverlapPx)
        capsuleView.pivotX = 0f
        capsuleView.pivotY = 0f
        capsuleView.scaleX = 1f
        capsuleView.translationX = 0f
        capsuleView.layout(keyboardLeft, 0, keyboardLeft + keyboardWidth, capsuleBottom)
        capsuleView.updateLayout(
            metrics = keyboardView.metrics,
            theme = keyboardView.theme,
            headerHeightPx = headerHeightPx,
        )
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (oneHandedMode != OneHandedMode.OFF) {
            if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                onRecenterRequested?.invoke()
                return true
            }
            if (event.actionMasked == MotionEvent.ACTION_UP) return true
        }
        return super.onTouchEvent(event)
    }

    private companion object {
        /** Keyboard width while shifted left/right (iPhone one-handed is roughly 85%). */
        const val ONE_HANDED_WIDTH_FRACTION = 0.85f
    }
}
