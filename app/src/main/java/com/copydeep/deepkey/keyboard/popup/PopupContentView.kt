package com.copydeep.deepkey.keyboard.popup

import android.content.Context
import android.graphics.Canvas
import android.view.View
import com.copydeep.deepkey.keyboard.KeyboardMetrics
import com.copydeep.deepkey.keyboard.t9.T9CrossPopupState
import com.copydeep.deepkey.keyboard.t9.T9FlickBubbleState
import com.copydeep.deepkey.keyboard.t9.T9Metrics
import com.copydeep.deepkey.keyboard.t9.T9PopupPainter
import com.copydeep.deepkey.keyboard.theme.KeyboardPaints
import com.copydeep.deepkey.keyboard.theme.KeyboardTheme
import com.copydeep.deepkey.keyboard.tuning.KeyboardTuning

internal class PopupContentView(
    context: Context,
    tuning: KeyboardTuning,
) : View(context) {
    private enum class Mode { CALLOUT, ACCENTS, T9_CROSS, T9_FLICK }

    // All popup modes render one at a time, so share one FloatingSurfaceShadows
    // stack across CalloutPainter, AccentBarPainter, and T9PopupPainter.
    private val sharedShadows = FloatingSurfaceShadows()
    private val calloutPainter = CalloutPainter(tuning, sharedShadows)
    private val accentBarPainter = AccentBarPainter(tuning, sharedShadows)
    private val t9PopupPainter = T9PopupPainter(KeyboardPaints(), tuning, sharedShadows)

    private var mode = Mode.CALLOUT
    private var widthPx = 0f
    private var aboveKey = 0f
    private var keyHeight = 0f
    private var keyLeft = 0f
    private var keyRight = 0f
    private var frame: OverlayWindowFrame? = null
    private var shapeOffsetX = 0f
    private var shapeOffsetY = 0f
    private var label = ""
    private var accents: List<String> = emptyList()
    private var selected = 0
    private var showWidthBadge = false
    private var flatLeft = false
    private var flatRight = false
    private var geometry: AccentGeometry? = null
    private var t9CrossState: T9CrossPopupState? = null
    private var t9FlickState: T9FlickBubbleState? = null
    private var t9Metrics: T9Metrics? = null
    private var theme = KeyboardTheme.Light
    private var metrics: KeyboardMetrics? = null

    fun configureCallout(
        width: Float,
        aboveKey: Float,
        keyHeight: Float,
        keyLeft: Float,
        keyRight: Float,
        label: String,
        theme: KeyboardTheme,
        metrics: KeyboardMetrics,
        frame: OverlayWindowFrame,
        shapeOffsetX: Float,
        shapeOffsetY: Float,
        flatLeft: Boolean = false,
        flatRight: Boolean = false,
        keepCanvas: Boolean = false,
    ) {
        mode = Mode.CALLOUT
        widthPx = width
        this.frame = frame
        this.shapeOffsetX = shapeOffsetX
        this.shapeOffsetY = shapeOffsetY
        this.flatLeft = flatLeft
        this.flatRight = flatRight
        this.aboveKey = aboveKey
        this.keyHeight = keyHeight
        this.keyLeft = keyLeft
        this.keyRight = keyRight
        this.label = label
        this.t9CrossState = null
        this.t9FlickState = null
        this.t9Metrics = null
        this.theme = theme
        this.metrics = metrics
        if (!keepCanvas) requestLayout()
        invalidate()
    }

    fun configureAccents(
        geometry: AccentGeometry,
        accents: List<String>,
        selected: Int,
        theme: KeyboardTheme,
        metrics: KeyboardMetrics,
        showWidthBadge: Boolean,
        frame: OverlayWindowFrame? = null,
        shapeOffsetX: Float = 0f,
        shapeOffsetY: Float = 0f,
        keepCanvas: Boolean = false,
    ) {
        mode = Mode.ACCENTS
        this.geometry = geometry
        if (frame != null) {
            this.frame = frame
        }
        this.shapeOffsetX = shapeOffsetX
        this.shapeOffsetY = shapeOffsetY
        this.accents = accents
        this.selected = selected
        this.showWidthBadge = showWidthBadge
        this.t9CrossState = null
        this.t9FlickState = null
        this.t9Metrics = null
        this.theme = theme
        this.metrics = metrics
        if (!keepCanvas) requestLayout()
        invalidate()
    }

    fun configureT9Cross(
        state: T9CrossPopupState,
        t9Metrics: T9Metrics,
        theme: KeyboardTheme,
        metrics: KeyboardMetrics,
        frame: OverlayWindowFrame,
        keepCanvas: Boolean = false,
    ) {
        mode = Mode.T9_CROSS
        this.frame = frame
        this.t9CrossState = state
        this.t9FlickState = null
        this.t9Metrics = t9Metrics
        this.theme = theme
        this.metrics = metrics
        if (!keepCanvas) requestLayout()
        invalidate()
    }

    fun configureT9Flick(
        state: T9FlickBubbleState,
        t9Metrics: T9Metrics,
        theme: KeyboardTheme,
        metrics: KeyboardMetrics,
        frame: OverlayWindowFrame,
        keepCanvas: Boolean = false,
    ) {
        mode = Mode.T9_FLICK
        this.frame = frame
        this.t9CrossState = null
        this.t9FlickState = state
        this.t9Metrics = t9Metrics
        this.theme = theme
        this.metrics = metrics
        if (!keepCanvas) requestLayout()
        invalidate()
    }

    fun updateSelection(selected: Int) {
        this.selected = selected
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
        try {
            when (mode) {
                Mode.CALLOUT -> {
                    canvas.translate(currentFrame.drawOffsetX + shapeOffsetX, currentFrame.drawOffsetY + shapeOffsetY)
                    calloutPainter.draw(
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
                        appearance = metrics.appearance,
                    )
                }
                Mode.ACCENTS -> {
                    val g = geometry ?: return
                    canvas.translate(currentFrame.drawOffsetX + shapeOffsetX, currentFrame.drawOffsetY + shapeOffsetY)
                    accentBarPainter.draw(
                        canvas = canvas,
                        geometry = g,
                        accents = accents,
                        selected = selected,
                        showWidthBadge = showWidthBadge,
                        theme = theme,
                        appearance = metrics.appearance,
                    )
                }
                Mode.T9_CROSS -> {
                    val state = t9CrossState ?: return
                    val t9 = t9Metrics ?: return
                    canvas.translate(-currentFrame.windowLeft.toFloat(), -currentFrame.windowTop.toFloat())
                    t9PopupPainter.drawCrossPopup(canvas, state, t9, metrics, theme)
                }
                Mode.T9_FLICK -> {
                    val state = t9FlickState ?: return
                    val t9 = t9Metrics ?: return
                    canvas.translate(-currentFrame.windowLeft.toFloat(), -currentFrame.windowTop.toFloat())
                    t9PopupPainter.drawFlickBubble(canvas, state, t9, metrics, theme)
                }
            }
        } finally {
            canvas.restore()
        }
    }
}
