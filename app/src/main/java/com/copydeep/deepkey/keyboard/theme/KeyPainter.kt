package com.copydeep.deepkey.keyboard.theme

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.RectF
import com.copydeep.deepkey.keyboard.KeyRect
import com.copydeep.deepkey.keyboard.KeyType
import com.copydeep.deepkey.keyboard.KeyboardMetrics
import com.copydeep.deepkey.keyboard.Plane
import com.copydeep.deepkey.keyboard.SecondaryKeyLabels
import com.copydeep.deepkey.keyboard.gesture.ShiftState
import com.copydeep.deepkey.keyboard.t9.T9Metrics
import com.copydeep.deepkey.keyboard.tuning.KeyboardTuning
import kotlin.math.max
import kotlin.math.roundToInt

/** Dynamic state needed to paint one key frame (mutated in place by KeyboardView). */
class KeyRenderState(
    var shiftState: ShiftState = ShiftState.OFF,
    var plane: Plane = Plane.LETTERS,
    var returnLabel: String? = null,
    var returnActive: Boolean = false,
    var trackpadContentFade: Float = 0f,
    var calloutKey: KeyRect? = null,
    var accentKey: KeyRect? = null,
    var accentActive: Boolean = false,
    var isT9Grid: Boolean = false,
    var t9MoreActive: Boolean = false,
    var t9Metrics: T9Metrics? = null,
    var t9DimOtherKeys: Boolean = false,
    var t9CrossPopupKeyId: String? = null,
    var t9BlankKeyId: String? = null,
    var t9ActivePunctKeyId: String? = null,
    /** Letter key whose secondary (slide-up) character is currently armed. */
    var swipeUpKeyId: String? = null,
    /** Chinese QWERTY shows uppercase letter faces and curly-quote H/J hints. */
    var chineseKeyboard: Boolean = false,
    val isPressed: (KeyRect) -> Boolean,
)

/** Draws key caps, labels and modifier icons onto the keyboard canvas. */
class KeyPainter(
    private val paints: KeyboardPaints,
    private val tuning: KeyboardTuning,
) {

    fun drawKeys(
        canvas: Canvas,
        keys: List<KeyRect>,
        metrics: KeyboardMetrics,
        theme: KeyboardTheme,
        state: KeyRenderState,
    ) {
        val t9 = if (state.isT9Grid) state.t9Metrics else null
        val charBaseSize = t9?.digitFontSizePx ?: metrics.fontSizePx
        paints.text.typeface = paints.typefaceRegular
        paints.text.textSize = charBaseSize
        paints.text.getFontMetrics(paints.fontMetrics)
        val charBaselineOffset = -(paints.fontMetrics.ascent + paints.fontMetrics.descent) * 0.5f
        for (i in keys.indices) {
            drawKey(canvas, keys[i], metrics, theme, state, charBaselineOffset)
        }
    }

    private fun drawKey(
        canvas: Canvas,
        item: KeyRect,
        metrics: KeyboardMetrics,
        theme: KeyboardTheme,
        state: KeyRenderState,
        charBaselineOffset: Float,
    ) {
        val key = item.key
        val modifier = key.modifierCap ?: KeyLabels.isModifier(key.type)
        val activeShift = key.type == KeyType.SHIFT && state.shiftState != ShiftState.OFF
        val activeReturn = key.type == KeyType.RETURN && state.returnActive
        val activeT9More = key.type == KeyType.T9_MORE && state.t9MoreActive
        val activeT9PunctCycle = key.type == KeyType.T9_PUNCT_CYCLE && state.t9ActivePunctKeyId == key.id
        val t9BlankNow = state.t9BlankKeyId == key.id
        // The popup paints the pressed key cell as part of the callout shape.
        val calloutNow = state.calloutKey?.key?.id == key.id
        // iOS leaves the key cell under the accent panel in its normal state.
        val accentNow = state.accentActive && state.accentKey?.key?.id == key.id
        val pressedNow = !calloutNow && !accentNow && (t9BlankNow || activeT9PunctCycle || state.isPressed(item))

        val baseColor = when {
            activeShift -> theme.activeShift
            activeReturn -> theme.returnActive
            activeT9More -> theme.modifierPressed
            modifier -> theme.modifier
            else -> theme.key
        }
        val color = when {
            activeShift -> theme.activeShift
            pressedNow && activeReturn -> theme.returnActivePressed
            pressedNow && activeT9More -> theme.modifier
            pressedNow && modifier -> theme.modifierPressed
            pressedNow && (key.type == KeyType.SPACE || key.type == KeyType.KAOMOJI || state.isT9Grid) -> theme.keyPressed
            else -> baseColor
        }

        val fade = state.trackpadContentFade.coerceIn(0f, 1f)
        // While trackpad mode is active, every key smoothly blends toward
        // theme.background at trackpadKeyAlpha (Space releases its pressed tint
        // back to baseColor in the same transition) and bottom shadows fade out.
        val drawColor = theme.trackpadSurfaceColor(color, baseColor, fade)

        val shadowAlpha = ((1f - fade) * Color.alpha(theme.shadow)).roundToInt().coerceIn(0, 255)
        paints.drawSquircleCap(
            canvas = canvas,
            rect = item.rect,
            cap = metrics.appearance.cap,
            fillColor = drawColor,
            shadowColor = theme.shadow,
            shadowAlpha = shadowAlpha,
        )

        drawKeyContent(canvas, item, activeShift, pressedNow, drawColor, metrics, theme, state, charBaselineOffset)
    }

    private fun drawKeyContent(
        canvas: Canvas,
        item: KeyRect,
        activeShift: Boolean,
        pressed: Boolean,
        capColor: Int,
        metrics: KeyboardMetrics,
        theme: KeyboardTheme,
        state: KeyRenderState,
        charBaselineOffset: Float,
    ) {
        val key = item.key
        if (state.t9BlankKeyId == key.id) return
        val baseAlpha = ((1f - state.trackpadContentFade) * 255f).toInt().coerceIn(0, 255)
        val contentAlpha = if (state.t9DimOtherKeys && key.id != state.t9CrossPopupKeyId) {
            (baseAlpha * KeyboardTheme.T9_DIMMED_KEY_ALPHA).roundToInt().coerceIn(0, 255)
        } else {
            baseAlpha
        }
        if (contentAlpha == 0) return
        val rect = item.rect
        val t9 = if (state.isT9Grid) state.t9Metrics else null
        when (key.type) {
            KeyType.CHAR -> {
                if (key.id == state.calloutKey?.key?.id ||
                    (state.accentActive && key.id == state.accentKey?.key?.id)
                ) {
                    return
                }
                val rawLabel = KeyLabels.displayLabelOf(key, state.plane, state.shiftState)
                val label = if (state.chineseKeyboard &&
                    state.plane == Plane.LETTERS &&
                    key.chars.size > 1
                ) {
                    rawLabel.uppercase()
                } else {
                    rawLabel
                }
                val secondary = if (t9 == null) {
                    SecondaryKeyLabels.forKey(state.plane, key, state.chineseKeyboard)
                } else {
                    null
                }
                val baseSize = t9?.digitFontSizePx ?: metrics.fontSizePx
                // Letter keys carry a small superscript character, so the main
                // glyph shrinks to the reference proportion and moves down;
                // otherwise a 25pt letter collides with the superscript inside
                // the 45pt-tall Android key cap.
                val mainSize = if (secondary != null) {
                    baseSize * SECONDARY_LETTER_FONT_SCALE
                } else {
                    baseSize
                }
                val mainCenterY = rect.centerY() +
                    if (secondary != null) rect.height() * SECONDARY_MAIN_LABEL_SHIFT_RATIO else 0f
                KeyboardGlyphs.drawOpticalGlyph(
                    canvas = canvas,
                    label = label,
                    centerX = rect.centerX(),
                    centerY = mainCenterY,
                    baseFontSizePx = mainSize,
                    color = theme.text,
                    alpha = contentAlpha,
                    textPaint = paints.text,
                    barPaint = paints.icon,
                    typefaceRegular = paints.typefaceRegular,
                    typefaceMedium = paints.typefaceMedium,
                    typography = tuning.typography,
                    bounds = paints.textBounds,
                    fontMetrics = paints.fontMetrics,
                    verticalAlignment = KeyboardGlyphs.VerticalAlignment.INK_FOR_SCALED,
                    maxMultiCharWidth = max(0f, rect.width() - metrics.appearance.cap.labelInsetPx * 2f),
                    sharedBaseline = mainCenterY + charBaselineOffset,
                )
                if (secondary != null) {
                    val restoreTypeface = paints.text.typeface
                    val restoreSize = paints.text.textSize
                    val armed = state.swipeUpKeyId == key.id
                    paints.text.typeface = if (armed) paints.typefaceMedium else paints.typefaceRegular
                    paints.text.textSize = baseSize * SECONDARY_FONT_SIZE_RATIO
                    paints.text.color = if (armed) theme.accentSelected else theme.keySecondaryText
                    paints.text.alpha = contentAlpha
                    paints.text.getFontMetrics(paints.fontMetrics)
                    val secondaryCenterY = rect.top + rect.height() * SECONDARY_CENTER_Y_RATIO
                    val secondaryBaseline =
                        secondaryCenterY - (paints.fontMetrics.ascent + paints.fontMetrics.descent) * 0.5f
                    canvas.drawText(secondary, rect.centerX(), secondaryBaseline, paints.text)
                    paints.text.typeface = restoreTypeface
                    paints.text.textSize = restoreSize
                    paints.text.alpha = 255
                }
            }

            KeyType.T9_LETTER,
            KeyType.T9_PUNCT_CYCLE,
            -> {
                paints.text.typeface = paints.typefaceRegular
                paints.text.textSize = t9?.letterFontSizePx ?: metrics.fontSizePx
                paints.text.color = theme.text
                paints.text.alpha = contentAlpha
                val spaced = key.type == KeyType.T9_LETTER
                if (spaced) paints.text.letterSpacing = T9Metrics.LETTER_SPACING_EM
                try {
                    drawFittedCenteredText(canvas, key.label, rect, metrics.appearance.cap.labelInsetPx)
                } finally {
                    if (spaced) paints.text.letterSpacing = 0f
                    paints.text.alpha = 255
                }
            }

            KeyType.SPACE,
            KeyType.SWITCH_NUMBERS,
            KeyType.SWITCH_SYMBOLS,
            KeyType.SWITCH_ALPHA,
            KeyType.T9_PINYIN_SELECT,
            KeyType.T9_DELIMITER,
            KeyType.T9_MORE,
            -> {
                // Function-key labels use the dedicated system weight.
                paints.text.typeface = paints.typefaceFunction
                paints.text.textSize = t9?.functionFontSizePx ?: metrics.specialFontSizePx
                paints.text.color = theme.text
                paints.text.alpha = contentAlpha
                drawFittedCenteredText(canvas, key.label, rect, metrics.appearance.cap.labelInsetPx)
                paints.text.alpha = 255
            }

            KeyType.RETURN -> {
                paints.text.typeface = paints.typefaceFunction
                paints.text.textSize = t9?.functionFontSizePx ?: metrics.specialFontSizePx
                paints.text.color = if (state.returnActive) theme.onAccent else theme.text
                paints.text.alpha = contentAlpha
                drawFittedCenteredText(
                    canvas,
                    state.returnLabel ?: key.label,
                    rect,
                    metrics.appearance.cap.labelInsetPx,
                )
                paints.text.alpha = 255
            }

            KeyType.SHIFT -> KeyIcons.drawShift(
                canvas = canvas,
                rect = rect,
                active = activeShift,
                caps = state.shiftState == ShiftState.CAPS,
                alpha = contentAlpha,
                icons = metrics.appearance.icons,
                theme = theme,
                path = paints.iconPath,
                paint = paints.icon,
            )
            KeyType.DELETE -> KeyIcons.drawDelete(
                canvas = canvas,
                rect = rect,
                pressed = pressed,
                capColor = capColor,
                alpha = contentAlpha,
                icons = metrics.appearance.icons,
                theme = theme,
                path = paints.iconPath,
                paint = paints.icon,
            )
            KeyType.LANGUAGE -> KeyIcons.drawGlobe(
                canvas = canvas,
                rect = rect,
                alpha = contentAlpha,
                icons = metrics.appearance.icons,
                theme = theme,
                path = paints.iconPath,
                ovalRect = paints.iconRect,
                paint = paints.icon,
            )
            KeyType.KAOMOJI -> {
                // Kaomoji key face; matches Chinese QWERTY's exact typography across all modes.
                paints.text.typeface = paints.typefaceKaomoji
                paints.text.textSize = metrics.specialFontSizePx * tuning.typography.kaomojiSizeRatio
                paints.text.color = theme.text
                paints.text.alpha = contentAlpha
                drawFittedCenteredText(canvas, key.label, rect, metrics.appearance.cap.labelInsetPx)
                paints.text.alpha = 255
            }
        }
    }

    /**
     * Safeguard for OEM custom system fonts or narrow screens: if a function
     * key label exceeds the cap width, shrink it cleanly to fit instead of
     * overflowing onto adjacent keys. Measures once in the common non-shrinking path.
     */
    private fun drawFittedCenteredText(
        canvas: Canvas,
        text: String,
        rect: RectF,
        horizontalPaddingPx: Float,
    ) {
        if (text.isEmpty()) return
        val maxWidth = max(0f, rect.width() - horizontalPaddingPx * 2f)
        val originalSize = paints.text.textSize
        val rawWidth = paints.text.measureText(text)
        var drawn = text
        var measuredWidth = rawWidth
        if (maxWidth > 0f && rawWidth > maxWidth) {
            val scale = (maxWidth / rawWidth).coerceAtLeast(KeyboardText.DEFAULT_MIN_FIT_SCALE)
            paints.text.textSize = originalSize * scale
            val scaledWidth = paints.text.measureText(text)
            if (scaledWidth > maxWidth) {
                drawn = KeyboardText.ellipsize(paints.text, text, maxWidth)
                measuredWidth = paints.text.measureText(drawn)
            } else {
                measuredWidth = scaledWidth
            }
        }
        val fm = paints.fontMetrics
        paints.text.getFontMetrics(fm)
        val baseline = rect.centerY() - (fm.ascent + fm.descent) / 2f
        val x = KeyboardText.inkCenteredX(
            paints.text,
            drawn,
            rect.centerX(),
            paints.textBounds,
            measuredWidth,
        )
        canvas.drawText(drawn, x, baseline, paints.text)
        if (paints.text.textSize != originalSize) {
            paints.text.textSize = originalSize
        }
    }
}

private const val SECONDARY_FONT_SIZE_RATIO = 0.44f
private const val SECONDARY_CENTER_Y_RATIO = 0.19f
private const val SECONDARY_MAIN_LABEL_SHIFT_RATIO = 0.08f
private const val SECONDARY_LETTER_FONT_SCALE = 0.88f
