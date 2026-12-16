package com.copydeep.deepkey.ime

import android.annotation.SuppressLint
import android.content.Context
import android.view.ViewGroup
import com.copydeep.deepkey.keyboard.KeyboardView
import com.copydeep.deepkey.keyboard.clipboard.ClipboardCapsuleView
import kotlin.math.min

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

    init {
        // Keep clipChildren = true so KeyboardView's canvas.drawColor(...) stays
        // strictly inside KeyboardView's bounds and never paints the transparent
        // header band above it. capsuleView already owns its own bottom shadow
        // overlap inside its layout bounds.
        clipChildren = true
        clipToPadding = true
        background = null
        // Keyboard sits at index 0; capsule sits above it so the pill's soft
        // bottom drop shadow is never clipped at the header seam.
        addView(keyboardView)
        addView(capsuleView)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        keyboardView.measure(widthMeasureSpec, heightMeasureSpec)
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
        setMeasuredDimension(kbWidth, headerHeightPx + kbHeight)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val w = r - l
        val h = b - t
        keyboardView.layout(0, headerHeightPx, w, h)
        val capsuleBottom = min(h, headerHeightPx + bottomOverlapPx)
        capsuleView.layout(0, 0, w, capsuleBottom)
        capsuleView.updateLayout(
            metrics = keyboardView.metrics,
            theme = keyboardView.theme,
            headerHeightPx = headerHeightPx,
        )
    }
}
