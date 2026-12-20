package com.copydeep.deepkey.keyboard.theme

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.util.LongSparseArray
import kotlin.math.roundToInt

/**
 * Paint and typeface objects shared by the keyboard painters. The keyboard is
 * drawn on a single canvas, so one set of paints is reused for every frame.
 * Text uses the device's system sans-serif family; no font ships in the APK.
 */
class KeyboardPaints {

    val fill = Paint(Paint.ANTI_ALIAS_FLAG)

    val shadow = Paint(Paint.ANTI_ALIAS_FLAG)

    val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
    }

    val icon = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    val capPath = Path()

    val iconPath = Path()

    val iconRect = RectF()

    val textBounds = Rect()

    val fontMetrics = Paint.FontMetrics()

    /** Shared [TextMeasurer] backed by [text] paint for pure-Kotlin layout calculators. */
    val textMeasurer: TextMeasurer = object : TextMeasurer {
        override fun measure(text: String): Float = this@KeyboardPaints.text.measureText(text)
        override fun breakText(text: String, maxWidth: Float): Int =
            this@KeyboardPaints.text.breakText(text, true, maxWidth, null)
        override fun inkCenterOffsetX(text: String, measuredWidth: Float): Float {
            this@KeyboardPaints.text.getTextBounds(text, 0, text.length, textBounds)
            return measuredWidth * 0.5f - textBounds.exactCenterX()
        }
    }

    val typefaceRegular: Typeface = SystemTypefaces.regular

    val typefaceFunction: Typeface = SystemTypefaces.functionLabel

    val typefaceCandidate: Typeface = SystemTypefaces.candidate

    val typefaceKaomoji: Typeface = SystemTypefaces.kaomoji

    val typefaceMedium: Typeface = SystemTypefaces.medium

    private var cachedCapCornerExtent = -1f
    private var cachedCapCornerControl = -1f
    private val squircleCache = LongSparseArray<Path>(16)

    /**
     * Returns an immutable origin-local squircle [Path] cached by half-pixel
     * `(width, height)` so Skia HWUI retains its GPU tessellation cache across
     * frames (all 26 letter keys share a single cached path).
     */
    fun cachedSquirclePath(width: Float, height: Float, cap: KeyCapMetrics): Path {
        if (cachedCapCornerExtent != cap.cornerExtentPx || cachedCapCornerControl != cap.cornerControl) {
            cachedCapCornerExtent = cap.cornerExtentPx
            cachedCapCornerControl = cap.cornerControl
            squircleCache.clear()
        }
        val safeWidth = if (width.isFinite()) width.coerceIn(0f, 1e6f) else 0f
        val safeHeight = if (height.isFinite()) height.coerceIn(0f, 1e6f) else 0f
        val wKey = (safeWidth * 2f).roundToInt().toLong()
        val hKey = (safeHeight * 2f).roundToInt().toLong()
        val key = (wKey shl 32) or (hKey and 0xFFFF_FFFFL)
        squircleCache.get(key)?.let { return it }
        if (squircleCache.size() >= MAX_SQUIRCLE_CACHE_SIZE) squircleCache.clear()
        return Path().also { path ->
            KeyShapePaths.buildSquircleRect(
                path = path,
                left = 0f,
                top = 0f,
                right = wKey * 0.5f,
                bottom = hKey * 0.5f,
                cornerExtent = cap.cornerExtentPx,
                control = cap.cornerControl,
            )
            squircleCache.put(key, path)
        }
    }

    /**
     * Draws an iOS 18 continuous-corner squircle cap with its `1pt` hard
     * bottom shadow using a cached origin-local [Path] (zero per-frame
     * `Path.reset()`), optionally stroking [strokePaint] along the same path.
     */
    fun drawSquircleCap(
        canvas: Canvas,
        rect: RectF,
        cap: KeyCapMetrics,
        fillColor: Int,
        shadowColor: Int,
        shadowAlpha: Int,
        strokePaint: Paint? = null,
    ) {
        val path = cachedSquirclePath(rect.width(), rect.height(), cap)
        val save = canvas.save()
        if (shadowAlpha > 0 && cap.shadowOffsetPx > 0f) {
            canvas.translate(rect.left, rect.top + cap.shadowOffsetPx)
            shadow.color = shadowColor
            shadow.alpha = shadowAlpha
            canvas.drawPath(path, shadow)
            shadow.alpha = 255
            canvas.translate(0f, -cap.shadowOffsetPx)
        } else {
            canvas.translate(rect.left, rect.top)
        }
        fill.style = Paint.Style.FILL
        fill.color = fillColor
        canvas.drawPath(path, fill)
        if (strokePaint != null) {
            canvas.drawPath(path, strokePaint)
        }
        canvas.restoreToCount(save)
    }

    private companion object {
        const val MAX_SQUIRCLE_CACHE_SIZE = 32
    }
}
