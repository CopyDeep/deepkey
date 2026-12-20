package com.copydeep.deepkey.keyboard.overlay

import android.content.Context
import android.graphics.Canvas
import android.view.View
import com.copydeep.deepkey.keyboard.popup.OverlayPopupWindow
import com.copydeep.deepkey.keyboard.popup.OverlayWindowFrame
import com.copydeep.deepkey.keyboard.theme.FloatingSurfaceShadows

/**
 * Renders one floating overlay frame inside [SharedOverlayHost]'s single
 * pre-sized transparent [OverlayPopupWindow]. Implementations must keep
 * [draw] allocation-free and reuse [sharedShadows] for consistent elevation.
 */
fun interface OverlayRenderer {
    fun draw(
        canvas: Canvas,
        frame: OverlayWindowFrame,
        sharedShadows: FloatingSurfaceShadows,
    )
}

/**
 * Single transparent non-touchable overlay window host shared by all modal
 * keyboard overlays: QWERTY callouts/accent bars, globe language menu,
 * clipboard card context menu, and pack-provided overlays (such as T9 cross
 * popups and 4-way flick bubbles).
 *
 * Pre-sizing one transparent window and repainting inside it avoids Android /
 * ColorOS `PopupWindow.update()` surface glitches and keeps window count at 1
 * regardless of how many keyboard packs are installed.
 *
 * The underlying `PopupWindow` and [View] are created lazily on first [show] so
 * instantiating the host has zero startup cost.
 */
class SharedOverlayHost(
    private val hostView: View,
    private val logTag: String = DEFAULT_TAG,
) {
    val hostWidthPx: Int get() = hostView.width

    private var contentView: SharedOverlayView? = null
    private var overlay: OverlayPopupWindow? = null

    private var windowContentLeft = 0f
    private var windowContentTop = 0f
    private var windowContentRight = 0f
    private var windowContentBottom = 0f
    private var windowPaddingPx = 0f
    private var windowFrame: OverlayWindowFrame? = null

    var activeOwner: Any? = null
        private set

    private var activeOnPreempted: (() -> Unit)? = null

    val isShowing: Boolean get() = overlay?.isShowing == true

    /** True when the anchor view is currently attached to a live window token. */
    val isHostAttached: Boolean
        get() = hostView.isAttachedToWindow && hostView.windowToken != null

    /** Shared elevation shadow stack reused across all overlay renderers. */
    val sharedShadows: FloatingSurfaceShadows
        get() = ensureViews().sharedShadows

    private fun ensureViews(): SharedOverlayView {
        val existing = contentView
        if (existing != null) return existing
        val created = SharedOverlayView(hostView.context)
        contentView = created
        overlay = OverlayPopupWindow(hostView, created, logTag)
        return created
    }

    /**
     * Shows or reuses the pre-sized transparent overlay window covering
     * `[contentLeft, contentTop, contentRight, contentBottom]` plus [paddingPx],
     * painting via [renderer]. When [owner] differs from [activeOwner], the
     * previous owner's [onPreempted] callback is notified first.
     *
     * Returns `true` when the overlay window is visible after this call, or
     * `false` if showing failed (with ownership rolled back cleanly).
     */
    fun show(
        owner: Any,
        contentLeft: Float,
        contentTop: Float,
        contentRight: Float,
        contentBottom: Float,
        paddingPx: Float,
        renderer: OverlayRenderer,
        onPreempted: (() -> Unit)? = null,
    ): Boolean {
        notifyPreemptedIfOwnerChanged(owner)
        val view = ensureViews()
        val window = overlay ?: return false
        val frame = OverlayPopupWindow.computeFrame(
            contentLeft = contentLeft,
            contentTop = contentTop,
            contentWidth = contentRight - contentLeft,
            contentHeight = contentBottom - contentTop,
            paddingPx = paddingPx,
        )
        val reuseWindow = window.canReuse(frame)
        windowContentLeft = contentLeft
        windowContentTop = contentTop
        windowContentRight = contentRight
        windowContentBottom = contentBottom
        windowPaddingPx = paddingPx
        windowFrame = frame
        activeOwner = owner
        activeOnPreempted = onPreempted
        view.configure(frame = frame, renderer = renderer, keepCanvas = reuseWindow)
        if (!reuseWindow && !window.show(frame)) {
            activeOwner = null
            activeOnPreempted = null
            windowFrame = null
            windowPaddingPx = 0f
            view.clearRenderer()
            return false
        }
        return true
    }

    /**
     * True when the overlay window is already visible, owned by [owner],
     * aligned with the host view's current window coordinates, has enough shadow
     * padding for [paddingPx], and fully contains `[left, top, right, bottom]`
     * so an overlay can morph in place without moving or resizing the popup.
     */
    fun fitsCurrentWindow(
        owner: Any,
        left: Float,
        top: Float,
        right: Float,
        bottom: Float,
        paddingPx: Float,
    ): Boolean {
        if (!isShowing || activeOwner !== owner) return false
        if (paddingPx > windowPaddingPx) return false
        val frame = windowFrame ?: return false
        if (overlay?.canReuse(frame) != true) return false
        return left >= windowContentLeft &&
            right <= windowContentRight &&
            top >= windowContentTop &&
            bottom <= windowContentBottom
    }

    fun currentContentLeft(): Float = windowContentLeft

    fun currentContentTop(): Float = windowContentTop

    /** Repaints the already-shown window in place with a new [renderer] (zero window move/resize). */
    fun repaintInPlace(
        owner: Any,
        renderer: OverlayRenderer,
        onPreempted: (() -> Unit)? = null,
    ): Boolean {
        if (!isShowing) return false
        notifyPreemptedIfOwnerChanged(owner)
        activeOwner = owner
        activeOnPreempted = onPreempted
        contentView?.configureInPlace(renderer)
        return true
    }

    /** Requests a repaint when [owner] still owns the active overlay. */
    fun invalidate(owner: Any) {
        if (activeOwner === owner) {
            contentView?.invalidate()
        }
    }

    /**
     * Dismisses the shared overlay window. When [owner] is non-null, dismisses
     * only if [owner] is still the [activeOwner] so one overlay cannot clobber
     * another overlay that already took over the window.
     */
    fun dismiss(owner: Any? = null) {
        if (owner != null && activeOwner !== owner) return
        activeOwner = null
        activeOnPreempted = null
        windowFrame = null
        windowPaddingPx = 0f
        contentView?.clearRenderer()
        overlay?.dismiss()
    }

    private fun notifyPreemptedIfOwnerChanged(nextOwner: Any) {
        val prevOwner = activeOwner
        if (prevOwner != null && prevOwner !== nextOwner) {
            val callback = activeOnPreempted
            activeOwner = null
            activeOnPreempted = null
            callback?.invoke()
        }
    }

    private class SharedOverlayView(context: Context) : View(context) {
        val sharedShadows = FloatingSurfaceShadows()
        private var frame: OverlayWindowFrame? = null
        private var renderer: OverlayRenderer? = null

        fun configure(
            frame: OverlayWindowFrame,
            renderer: OverlayRenderer,
            keepCanvas: Boolean,
        ) {
            this.frame = frame
            this.renderer = renderer
            if (!keepCanvas) requestLayout()
            invalidate()
        }

        fun configureInPlace(renderer: OverlayRenderer) {
            this.renderer = renderer
            invalidate()
        }

        fun clearRenderer() {
            this.renderer = null
        }

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val current = frame
            setMeasuredDimension(current?.windowWidth ?: 0, current?.windowHeight ?: 0)
        }

        override fun onDraw(canvas: Canvas) {
            val currentFrame = frame ?: return
            val currentRenderer = renderer ?: return
            canvas.save()
            try {
                currentRenderer.draw(canvas, currentFrame, sharedShadows)
            } finally {
                canvas.restore()
            }
        }
    }

    companion object {
        const val DEFAULT_TAG = "KeyboardPopup"
    }
}
