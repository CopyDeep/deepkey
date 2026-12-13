package com.copydeep.deepkey.keyboard.popup

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import com.copydeep.deepkey.keyboard.theme.FloatingElevationMetrics
import com.copydeep.deepkey.keyboard.theme.KeyCapMetrics
import com.copydeep.deepkey.keyboard.theme.KeyShapePaths
import com.copydeep.deepkey.keyboard.theme.KeyboardTheme
import kotlin.math.max

/**
 * Shared borderless layered elevation renderer for floating keyboard surfaces
 * (tap callouts, long-press accent bars, floating menus, and capsule toasts).
 *
 * Encapsulates the cached ambient + contact shadow layers and the optional
 * `1pt` key-bottom shadow strip used by anchored key popups so every floating
 * surface shares the exact same shadow physics and zero-allocation path.
 */
internal class FloatingSurfaceShadows {

    private val keyShadowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ambientShadowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val contactShadowPaint = Paint(Paint.ANTI_ALIAS_FLAG)

    private var cachedValid = false
    private var cachedSurfaceColor = 0
    private var cachedAmbientColor = 0
    private var cachedContactColor = 0
    private var cachedAmbientRadius = -1f
    private var cachedAmbientDy = -1f
    private var cachedContactRadius = -1f
    private var cachedContactDy = -1f

    fun ensure(theme: KeyboardTheme, elevation: FloatingElevationMetrics) {
        if (cachedValid &&
            cachedSurfaceColor == theme.key &&
            cachedAmbientColor == theme.popupAmbientShadow &&
            cachedContactColor == theme.popupContactShadow &&
            cachedAmbientRadius == elevation.ambientShadowRadiusPx &&
            cachedAmbientDy == elevation.ambientShadowDyPx &&
            cachedContactRadius == elevation.contactShadowRadiusPx &&
            cachedContactDy == elevation.contactShadowDyPx
        ) {
            return
        }
        cachedValid = true
        cachedSurfaceColor = theme.key
        cachedAmbientColor = theme.popupAmbientShadow
        cachedContactColor = theme.popupContactShadow
        cachedAmbientRadius = elevation.ambientShadowRadiusPx
        cachedAmbientDy = elevation.ambientShadowDyPx
        cachedContactRadius = elevation.contactShadowRadiusPx
        cachedContactDy = elevation.contactShadowDyPx

        ambientShadowPaint.color = theme.key
        ambientShadowPaint.setShadowLayer(
            max(0.5f, elevation.ambientShadowRadiusPx),
            0f,
            elevation.ambientShadowDyPx,
            theme.popupAmbientShadow,
        )

        contactShadowPaint.color = theme.key
        contactShadowPaint.setShadowLayer(
            max(0.5f, elevation.contactShadowRadiusPx),
            0f,
            elevation.contactShadowDyPx,
            theme.popupContactShadow,
        )
    }

    /** Draws the crisp `1pt` key-bottom shadow strip beneath an anchored popup's key cell. */
    fun drawAnchoredKeyShadow(
        canvas: Canvas,
        keyLeft: Float,
        keyTop: Float,
        keyRight: Float,
        keyBottom: Float,
        cap: KeyCapMetrics,
        theme: KeyboardTheme,
        path: Path,
    ) {
        KeyShapePaths.buildSquircleRect(
            path = path,
            left = keyLeft,
            top = keyTop + cap.shadowOffsetPx,
            right = keyRight,
            bottom = keyBottom + cap.shadowOffsetPx,
            cornerExtent = cap.cornerExtentPx,
            control = cap.cornerControl,
        )
        keyShadowPaint.color = theme.popupKeyShadow
        canvas.drawPath(path, keyShadowPaint)
    }

    /**
     * Vertical cutoff for an anchored popup's wide ambient shadow so Gaussian
     * blur decays inside the key cell without spilling below [keyBottom].
     */
    fun ambientCutoffY(
        keyTop: Float,
        keyBottom: Float,
        elevation: FloatingElevationMetrics,
    ): Float = max(
        keyTop,
        keyBottom - (elevation.ambientShadowRadiusPx + elevation.ambientShadowDyPx),
    )

    fun drawAmbient(canvas: Canvas, path: Path) {
        canvas.drawPath(path, ambientShadowPaint)
    }

    fun drawContact(canvas: Canvas, path: Path) {
        canvas.drawPath(path, contactShadowPaint)
    }

    /** Draws both ambient and contact elevation layers for a standalone floating card. */
    fun drawCardElevation(canvas: Canvas, path: Path) {
        canvas.drawPath(path, ambientShadowPaint)
        canvas.drawPath(path, contactShadowPaint)
    }

    /**
     * Executes the 4-layer anchored-popup elevation pipeline shared by
     * [CalloutPainter] and [AccentBarPainter]:
     *  1. Crisp `1pt` key-bottom shadow strip directly beneath the key cell.
     *  2. Wide soft ambient drop shadow cast by a shortened upper silhouette.
     *  3. Tight `1pt` contact shadow around the complete continuous silhouette.
     *  4. Solid popup surface fill using that complete silhouette.
     */
    inline fun drawAnchoredSurface(
        canvas: Canvas,
        keyLeft: Float,
        keyTop: Float,
        keyRight: Float,
        keyBottom: Float,
        cap: KeyCapMetrics,
        elevation: FloatingElevationMetrics,
        theme: KeyboardTheme,
        path: Path,
        fillPaint: Paint,
        buildPath: (path: Path, bottomOverride: Float?) -> Unit,
    ) {
        ensure(theme, elevation)
        drawAnchoredKeyShadow(canvas, keyLeft, keyTop, keyRight, keyBottom, cap, theme, path)
        val ambientCutoff = ambientCutoffY(keyTop, keyBottom, elevation)
        buildPath(path, ambientCutoff)
        drawAmbient(canvas, path)
        buildPath(path, null)
        drawContact(canvas, path)
        fillPaint.color = theme.key
        fillPaint.alpha = 255
        canvas.drawPath(path, fillPaint)
    }
}
