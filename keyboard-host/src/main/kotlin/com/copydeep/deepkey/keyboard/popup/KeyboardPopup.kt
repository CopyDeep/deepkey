package com.copydeep.deepkey.keyboard.popup

import android.graphics.RectF
import com.copydeep.deepkey.keyboard.KeyboardMetrics
import com.copydeep.deepkey.keyboard.overlay.OverlayRenderer
import com.copydeep.deepkey.keyboard.overlay.SharedOverlayHost
import com.copydeep.deepkey.keyboard.theme.KeyboardTheme
import com.copydeep.deepkey.keyboard.tuning.KeyboardTuning
import kotlin.math.max
import kotlin.math.min

/**
 * Renders the iOS 18 QWERTY key callout and long-press accent bar inside a
 * [SharedOverlayHost], because top-row callouts extend above the IME window.
 *
 * All per-frame rendering reuses pre-allocated [OverlayRenderer] instances and
 * [SharedOverlayHost.sharedShadows] with zero allocations in `onDraw`.
 */
internal class KeyboardPopup(
    private val overlayHost: SharedOverlayHost,
    tuning: KeyboardTuning = KeyboardTuning.Default,
) {
    companion object {
        const val TAG = "KeyboardPopup"
    }

    private var calloutPainter: CalloutPainter? = null
    private var accentBarPainter: AccentBarPainter? = null
    private val tuningRef = tuning

    private var widthPx = 0f
    private var aboveKey = 0f
    private var keyHeight = 0f
    private var keyLeft = 0f
    private var keyRight = 0f
    private var shapeOffsetX = 0f
    private var shapeOffsetY = 0f
    private var flatLeft = false
    private var flatRight = false
    private var label = ""

    private var accentGeometry: AccentGeometry? = null
    private var accents: List<String> = emptyList()
    private var selectedAccent = 0
    private var showWidthBadge = false

    private var theme = KeyboardTheme.Light
    private var metrics: KeyboardMetrics? = null

    private val calloutRenderer = OverlayRenderer { canvas, frame, _ ->
        val currentMetrics = metrics ?: return@OverlayRenderer
        val painter = calloutPainter ?: return@OverlayRenderer
        canvas.translate(frame.drawOffsetX + shapeOffsetX, frame.drawOffsetY + shapeOffsetY)
        painter.draw(
            canvas = canvas,
            width = widthPx,
            aboveKey = aboveKey,
            keyHeight = keyHeight,
            keyLeft = keyLeft,
            keyRight = keyRight,
            flatLeft = flatLeft,
            flatRight = flatRight,
            label = label,
            theme = theme,
            appearance = currentMetrics.appearance,
        )
    }

    private val accentRenderer = OverlayRenderer { canvas, frame, _ ->
        val currentMetrics = metrics ?: return@OverlayRenderer
        val g = accentGeometry ?: return@OverlayRenderer
        val painter = accentBarPainter ?: return@OverlayRenderer
        canvas.translate(frame.drawOffsetX + shapeOffsetX, frame.drawOffsetY + shapeOffsetY)
        painter.draw(
            canvas = canvas,
            geometry = g,
            accents = accents,
            selected = selectedAccent,
            showWidthBadge = showWidthBadge,
            theme = theme,
            appearance = currentMetrics.appearance,
        )
    }

    fun showCallout(
        rect: RectF,
        label: String,
        hostWidth: Int,
        theme: KeyboardTheme,
        metrics: KeyboardMetrics,
        onPreempted: (() -> Unit)? = null,
    ): Boolean {
        val callout = metrics.appearance.callout
        val accent = metrics.appearance.accentBar
        val bubbleW = callout.bubbleWidthFor(rect.width())
        val aboveKeyPx = callout.aboveKeyPx
        val keyH = rect.height()
        val pad = metrics.appearance.elevation.shadowPaddingPx
        val keyContentLeft = metrics.contentLeftPx +
            metrics.layout.outerMargin * metrics.scaleX
        val keyContentRight = metrics.contentLeftPx + metrics.contentWidthPx -
            metrics.layout.outerMargin * metrics.scaleX
        val allowedLeft = if (callout.constrainToContent) {
            metrics.contentLeftPx
        } else {
            keyContentLeft
        }
        val allowedRight = if (callout.constrainToContent) {
            metrics.contentLeftPx + metrics.contentWidthPx
        } else {
            keyContentRight
        }
        val placement = PopupGeometry.placeCallout(
            keyCenterX = rect.centerX(),
            bubbleWidth = bubbleW,
            allowedLeft = allowedLeft,
            allowedRight = allowedRight,
            flattenEdges = callout.flatEdge,
        )
        val popupLeft = placement.left
        val calloutTop = rect.top - aboveKeyPx

        val topOverhang = max(aboveKeyPx, accent.aboveKeyPx)
        val contentLeft = min(0f, popupLeft)
        val contentRight = max(hostWidth.toFloat(), popupLeft + bubbleW)
        val contentTop = min(metrics.keyAreaTopPx - topOverhang, calloutTop)
        val contentBottom = max(metrics.keyAreaTopPx + metrics.keyAreaHeightPx, rect.bottom)

        this.widthPx = bubbleW
        this.aboveKey = aboveKeyPx
        this.keyHeight = keyH
        this.keyLeft = rect.left - popupLeft
        this.keyRight = rect.right - popupLeft
        this.shapeOffsetX = popupLeft - contentLeft
        this.shapeOffsetY = calloutTop - contentTop
        this.flatLeft = placement.flatLeft
        this.flatRight = placement.flatRight
        this.label = label
        this.theme = theme
        this.metrics = metrics
        if (calloutPainter == null) {
            calloutPainter = CalloutPainter(tuningRef, overlayHost.sharedShadows)
        }

        return overlayHost.show(
            owner = this,
            contentLeft = contentLeft,
            contentTop = contentTop,
            contentRight = contentRight,
            contentBottom = contentBottom,
            paddingPx = pad,
            renderer = calloutRenderer,
            onPreempted = onPreempted,
        )
    }

    /**
     * Switches the pre-sized overlay window directly to the accent panel at its
     * final [geometry] so the window never moves or resizes when it fits.
     */
    fun morphToAccents(
        keyRect: RectF,
        geometry: AccentGeometry,
        accents: List<String>,
        selected: Int,
        theme: KeyboardTheme,
        metrics: KeyboardMetrics,
        showWidthBadge: Boolean = false,
        onPreempted: (() -> Unit)? = null,
    ): Boolean {
        val accentTop = keyRect.top - geometry.bodyHeight - geometry.taperHeight
        val accentBottom = max(keyRect.bottom, accentTop + geometry.totalHeight)
        val pad = metrics.appearance.elevation.shadowPaddingPx
        this.accentGeometry = geometry
        this.accents = accents
        this.selectedAccent = selected
        this.showWidthBadge = showWidthBadge
        this.theme = theme
        this.metrics = metrics
        if (accentBarPainter == null) {
            accentBarPainter = AccentBarPainter(tuningRef, overlayHost.sharedShadows)
        }

        if (overlayHost.fitsCurrentWindow(
                owner = this,
                left = geometry.barLeft,
                top = accentTop,
                right = geometry.barLeft + geometry.barWidth,
                bottom = accentBottom,
                paddingPx = pad,
            )
        ) {
            this.shapeOffsetX = geometry.barLeft - overlayHost.currentContentLeft()
            this.shapeOffsetY = accentTop - overlayHost.currentContentTop()
            return overlayHost.repaintInPlace(
                owner = this,
                renderer = accentRenderer,
                onPreempted = onPreempted,
            )
        }

        this.shapeOffsetX = 0f
        this.shapeOffsetY = 0f
        return overlayHost.show(
            owner = this,
            contentLeft = geometry.barLeft,
            contentTop = accentTop,
            contentRight = geometry.barLeft + geometry.barWidth,
            contentBottom = accentBottom,
            paddingPx = pad,
            renderer = accentRenderer,
            onPreempted = onPreempted,
        )
    }

    fun updateAccentSelection(selected: Int) {
        this.selectedAccent = selected
        overlayHost.invalidate(owner = this)
    }

    fun dismiss() {
        overlayHost.dismiss(owner = this)
    }
}
