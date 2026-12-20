package com.copydeep.deepkey.keyboard

import android.content.res.Configuration
import android.graphics.RectF
import com.copydeep.deepkey.ime.chinese.PinyinTapHint
import com.copydeep.deepkey.keyboard.clipboard.ClipboardPageLayout
import kotlin.math.sqrt
import com.copydeep.deepkey.keyboard.emoji.EmojiPageLayout
import com.copydeep.deepkey.keyboard.emoji.EmojiSearchLayout
import com.copydeep.deepkey.keyboard.style.KeyboardEnvironment
import com.copydeep.deepkey.keyboard.style.KeyboardSettings
import com.copydeep.deepkey.keyboard.t9.T9Layout
import com.copydeep.deepkey.keyboard.t9.T9Metrics
import com.copydeep.deepkey.keyboard.t9.T9Page
import com.copydeep.deepkey.keyboard.tuning.KeyboardStrings

/**
 * Owns environment caching, [KeyboardMetrics] / [T9Metrics] computation,
 * [KeyRect] layout construction, full-page layout caching, and hit-testing
 * for [KeyboardView].
 */
internal class KeyboardGeometryStore(
    private val view: KeyboardView,
) {
    var settings: KeyboardSettings = KeyboardSettings.Default
        private set
    private var testEnvironmentOverride: KeyboardEnvironment? = null
    var environment: KeyboardEnvironment = KeyboardEnvironment.read(view.context)
        private set
    var environmentDirty: Boolean = false
    val screenLocation: IntArray = IntArray(2)

    var metrics: KeyboardMetrics = KeyboardMetrics.compute(environment)
        private set
    var t9Metrics: T9Metrics? = null
        private set
    var keyRects: List<KeyRect> = emptyList()
        private set
    var emojiPageLayout: EmojiPageLayout? = null
    var clipboardPageLayout: ClipboardPageLayout? = null

    val isT9Active: Boolean
        get() = !view.isFullPageActive && view.inputMode.isT9

    val isPortraitT9: Boolean
        get() = isT9Active && !environment.isLandscape

    val isLandscapeT9: Boolean
        get() = isT9Active && environment.isLandscape

    val isT9Grid: Boolean
        get() = isT9Active && view.t9Page.isGridPage

    val isPortraitT9Grid: Boolean
        get() = isPortraitT9 && view.t9Page.isGridPage

    val isLandscapeT9Grid: Boolean
        get() = isLandscapeT9 && view.t9Page.isGridPage

    val candidateStripTopPx: Float
        get() = if (isPortraitT9) t9Metrics?.candidateBarTopPx ?: 0f else 0f

    val candidateStripHeightPx: Float
        get() = if (isPortraitT9) {
            t9Metrics?.candidateBarHeightPx ?: 0f
        } else {
            metrics.suggestionBarHeightPx
        }

    val candidatePanelRowHeightPx: Float
        get() = if (isPortraitT9) {
            t9Metrics?.expandedPanelRowHeightPx ?: metrics.panel.rowHeightPx
        } else {
            metrics.panel.rowHeightPx
        }

    val candidatePanelBottomPx: Float
        get() = if (isPortraitT9) {
            t9Metrics?.bottomAreaTopPx ?: metrics.bottomAreaTopPx
        } else {
            metrics.bottomAreaTopPx
        }

    val moveSlopPx: Float
        get() = metrics.appearance.visualPtPx * view.tuning.gestures.moveSlopPt

    /** Updates stored settings and returns true if appearance metrics changed. */
    fun updateSettings(newSettings: KeyboardSettings): Boolean {
        val sanitized = newSettings.sanitized()
        if (settings == sanitized) return false
        val appearanceChanged = !settings.hasSameAppearance(sanitized)
        settings = sanitized
        view.updateFeedbackSettings(sanitized)
        if (!appearanceChanged) return false
        environmentDirty = true
        applyEnvironment(
            windowWidthPx = if (view.width > 0) view.width else environment.windowWidthPx,
            windowLeftPx = environment.windowLeftPx,
        )
        return true
    }

    fun setEnvironmentOverride(override: KeyboardEnvironment?) {
        testEnvironmentOverride = override
        environmentDirty = true
        applyEnvironment(
            windowWidthPx = override?.windowWidthPx
                ?: if (view.width > 0) view.width else environment.windowWidthPx,
            windowLeftPx = override?.windowLeftPx ?: environment.windowLeftPx,
        )
    }

    fun applyEnvironment(
        windowWidthPx: Int,
        windowLeftPx: Float,
    ) {
        val nextEnvironment = testEnvironmentOverride?.copy(settings = settings)
            ?: KeyboardEnvironment.read(
                view.context,
                windowWidthPx = windowWidthPx,
                windowLeftPx = windowLeftPx,
                settings = settings,
            )
        environmentDirty = false
        val effectiveBarVisible = view.suggestionBarVisible && !isLandscapeT9
        if (nextEnvironment == environment &&
            (view.isFullPageActive || (
                metrics.suggestionBarVisible == effectiveBarVisible &&
                    isT9Active == (t9Metrics != null) &&
                    (t9Metrics == null || t9Metrics?.isLandscape == nextEnvironment.isLandscape)
                ))
        ) {
            return
        }
        val emojiAnchor = if (view.isEmojiPageActive) view.emojiPage.currentAnchor() else null
        val orientationChanged = environment.isLandscape != nextEnvironment.isLandscape
        environment = nextEnvironment
        if (orientationChanged) {
            view.candidates.collapsePanel()
            view.t9LandscapePanel.resetForEditor()
        }
        recomputeMetrics(rebuildKeys = true)
        if (orientationChanged) {
            if (isPortraitT9Grid) {
                view.t9PinyinBar.onMetricsChanged(t9Metrics, resetScroll = true)
            } else if (isLandscapeT9Grid &&
                view.t9PinyinBar.selectedIndex in view.t9PinyinBar.options.indices
            ) {
                view.t9LandscapePanel.onPinyinOptionsChanged(
                    optionsChanged = false,
                    selectedIndex = view.t9PinyinBar.selectedIndex,
                    optionCount = view.t9PinyinBar.options.size,
                    panel = t9Metrics?.landscapePanel,
                )
            }
        }
        refreshFullPageLayouts()
        if (emojiAnchor != null) view.emojiPage.onLayoutChanged(emojiAnchor)
        if (view.isClipboardPageActive) view.clipboardPage.onMetricsChanged()
    }

    fun recomputeMetrics(rebuildKeys: Boolean) {
        val effectiveBarVisible = view.suggestionBarVisible && !isLandscapeT9
        metrics = KeyboardMetrics.compute(environment, effectiveBarVisible)
        t9Metrics = when {
            isPortraitT9 -> T9Metrics.computePortrait(environment, view.suggestionBarVisible)
            isLandscapeT9 -> T9Metrics.computeLandscape(environment, metrics)
            else -> null
        }
        view.t9PinyinBar.onMetricsChanged(t9Metrics)
        view.t9LandscapePanel.onMetricsChanged(
            panel = t9Metrics?.landscapePanel,
            pinyinOptionCount = view.t9PinyinBar.options.size,
        )
        view.candidateLayouts.invalidate()
        view.candidates.onMetricsChanged()
        if (rebuildKeys) rebuildKeys()
    }

    fun rebuildEmojiLayout() {
        val geometry = EmojiSearchLayout.compute(metrics.emojiPage)
        emojiPageLayout = EmojiPageLayout(view.emojiSections, geometry.contentMetrics, view.emojiHistory)
    }

    fun rebuildClipboardLayout() {
        clipboardPageLayout = ClipboardPageLayout(
            recentEntries = view.clipboardRecentEntries,
            favoriteEntries = view.clipboardFavoriteEntries,
            recentTimestamps = view.clipboardRecentTimestamps,
            favoriteTimestamps = view.clipboardFavoriteTimestamps,
            metrics = metrics.emojiPage,
            columns = ClipboardPageLayout.DEFAULT_COLUMNS,
        )
    }

    fun refreshFullPageLayouts() {
        if (view.isEmojiPageActive) rebuildEmojiLayout() else emojiPageLayout = null
        if (view.isClipboardPageActive) rebuildClipboardLayout() else clipboardPageLayout = null
    }

    fun rebuildKeys() {
        val result = ArrayList<KeyRect>()
        if (isT9Grid) {
            val t9 = t9Metrics ?: (
                if (environment.isLandscape) {
                    T9Metrics.computeLandscape(environment, metrics)
                } else {
                    T9Metrics.computePortrait(environment, view.suggestionBarVisible)
                }
                ).also { t9Metrics = it }
            for (key in T9Layout.keys(
                view.t9Page,
                composing = view.chineseComposingActive,
                landscape = environment.isLandscape,
            )) {
                val left = t9.xPx(key.xRef)
                val right = left + t9.widthPx(key.widthRef)
                val top = t9.rowTopPx(key.row)
                val bottom = t9.rowBottomPx(key.row, key.rowSpan)
                result += KeyRect(key, RectF(left, top, right, bottom))
            }
            keyRects = result
            return
        }
        val effectivePlane = if (view.inputMode.isT9) {
            when (view.t9Page) {
                T9Page.SYMBOLS_SECONDARY -> Plane.SYMBOLS
                T9Page.SYMBOLS_PRIMARY -> Plane.NUMBERS
                else -> view.plane
            }
        } else {
            view.plane
        }
        val keyAreaTop = if (isPortraitT9) {
            val t9 = t9Metrics ?: T9Metrics.computePortrait(environment, view.suggestionBarVisible)
                .also { t9Metrics = it }
            // Center the 213pt QWERTY symbol block inside the 217pt T9 key area
            // (row 0 at 85pt, row 3 bottom at 298pt — exact match to iOS 18 符号页首页.PNG).
            t9.keyAreaTopPx + ((t9.keyAreaHeightPx - metrics.keyAreaHeightPx) * 0.5f).coerceAtLeast(0f)
        } else {
            metrics.keyAreaTopPx
        }
        // In non-Chinese numeric/phone/datetime fields, T9 symbol pages use the
        // ASCII English symbol tables so # @ ¥ / ( ) : * + stay half-width.
        val layoutMode = if (view.inputMode.isT9 && !view.chineseInputAllowed) {
            InputMode.ENGLISH
        } else {
            view.inputMode
        }
        for (row in KeyboardLayout.rows(effectivePlane, layoutMode, metrics.layout)) {
            for (key in row) {
                val drawn = when {
                    view.isChineseInputState() && key.type == KeyType.SPACE ->
                        key.copy(label = KeyboardStrings.SELECT_ZH)
                    view.inputMode.isT9 && !view.chineseInputAllowed && key.type == KeyType.SWITCH_ALPHA ->
                        key.copy(label = KeyboardStrings.NUMBERS)
                    view.inputMode.isT9 && !view.chineseInputAllowed && key.type == KeyType.SPACE ->
                        key.copy(label = KeyboardStrings.spaceLabel(chinese = true))
                    else -> key
                }
                val left = metrics.contentLeftPx + key.xRef * metrics.scaleX
                val right = metrics.contentLeftPx +
                    (key.xRef + key.widthRef) * metrics.scaleX
                val top = keyAreaTop + key.row * metrics.rowPitchPx
                val bottom = top + metrics.keyHeightPx
                result += KeyRect(drawn, RectF(left, top, right, bottom))
            }
        }

        // The bottom row includes the language (globe) key in the emoji slot;
        // the system draws the home indicator in the accessory area below it.
        keyRects = result
    }

    fun matchesCachedEnvironment(windowWidthPx: Int): Boolean {
        if (environmentDirty) return false
        if (windowWidthPx != environment.windowWidthPx) return false
        val effectiveBarVisible = view.suggestionBarVisible && !isLandscapeT9
        if (!view.isFullPageActive && metrics.suggestionBarVisible != effectiveBarVisible) return false
        if (!view.isFullPageActive && isT9Active != (t9Metrics != null)) return false
        if (!view.isFullPageActive && t9Metrics != null && t9Metrics?.isLandscape != environment.isLandscape) return false
        if (testEnvironmentOverride != null) return true
        val res = view.resources
        val rawDensity = res.displayMetrics.density
        val currentDensity = if (rawDensity.isFinite() && rawDensity > 0f) rawDensity else 1f
        if (currentDensity != environment.density) return false
        return when (res.configuration.orientation) {
            Configuration.ORIENTATION_LANDSCAPE -> environment.isLandscape
            Configuration.ORIENTATION_PORTRAIT -> !environment.isLandscape
            else -> true
        }
    }

    fun measuredHeightPx(): Int = when {
        view.isFullPageActive -> metrics.emojiPage.totalHeightPx
        isPortraitT9 -> t9Metrics?.totalHeightPx ?: metrics.totalHeightPx
        else -> metrics.totalHeightPx
    }

    /**
     * Never returns null inside the key area: a touch in the visual gap between
     * keys is assigned to the nearest key, so the whole key area is reachable.
     * The bottom accessory area (and the landscape T9 candidate/pinyin panel)
     * never snap to surrounding keys.
     */
    fun findKey(x: Float, y: Float): KeyRect? {
        if (isLandscapeT9Grid) {
            val panel = t9Metrics?.landscapePanel
            if (panel != null &&
                x >= panel.leftPx && x <= panel.rightPx &&
                y >= panel.topPx && y <= panel.bottomPx
            ) {
                return null
            }
        }
        for (item in keyRects) {
            if (item.rect.contains(x, y)) return item
        }

        val contentLeft = if (isT9Active) {
            t9Metrics?.contentLeftPx ?: metrics.contentLeftPx
        } else {
            metrics.contentLeftPx
        }
        val contentRight = contentLeft + if (isT9Active) {
            t9Metrics?.contentWidthPx ?: metrics.contentWidthPx
        } else {
            metrics.contentWidthPx
        }
        val keyAreaTop = if (isT9Active) {
            t9Metrics?.keyAreaTopPx ?: metrics.keyAreaTopPx
        } else {
            metrics.keyAreaTopPx
        }
        val keyAreaBottom = if (isT9Active) {
            t9Metrics?.bottomAreaTopPx ?: (metrics.keyAreaTopPx + metrics.keyAreaHeightPx)
        } else {
            metrics.keyAreaTopPx + metrics.keyAreaHeightPx
        }
        if (x < contentLeft || x > contentRight || y < keyAreaTop || y > keyAreaBottom) {
            return null
        }

        var best: KeyRect? = null
        var bestDistance = Float.MAX_VALUE
        for (item in keyRects) {
            val dx = when {
                x < item.rect.left -> item.rect.left - x
                x > item.rect.right -> x - item.rect.right
                else -> 0f
            }
            val dy = when {
                y < item.rect.top -> item.rect.top - y
                y > item.rect.bottom -> y - item.rect.bottom
                else -> 0f
            }
            val distance = dx * dx + dy * dy
            if (distance < bestDistance) {
                bestDistance = distance
                best = item
            }
        }
        return best
    }

    /**
     * Captures the closest adjacent lowercase letter key and directional
     * off-center bias for a QWERTY Chinese letter keystroke. Returns null
     * when pinyin correction is disabled, outside Chinese 26-key letters mode,
     * or for non-lowercase keys.
     */
    fun findLetterTapHint(x: Float, y: Float, primary: KeyRect): PinyinTapHint? {
        if (!settings.pinyinCorrectionEnabled ||
            isT9Active ||
            view.inputMode != InputMode.CHINESE_PINYIN ||
            view.plane != Plane.LETTERS
        ) {
            return null
        }
        if (primary.key.type != KeyType.CHAR) return null
        val label = view.labelOf(primary.key)
        if (label.length != 1) return null
        val primaryChar = label[0]
        if (primaryChar !in 'a'..'z') return null

        val invW = 1f / primary.rect.width().coerceAtLeast(1f)
        val invH = 1f / primary.rect.height().coerceAtLeast(1f)
        val cx1 = primary.rect.centerX()
        val cy1 = primary.rect.centerY()
        val dx1 = (x - cx1) * invW
        val dy1 = (y - cy1) * invH
        val d1Sq = dx1 * dx1 + dy1 * dy1

        var bestChar: Char? = null
        var bestD2Sq = Float.MAX_VALUE
        for (item in keyRects) {
            if (item.key.id == primary.key.id || item.key.type != KeyType.CHAR) continue
            val itemLabel = view.labelOf(item.key)
            if (itemLabel.length != 1) continue
            val ch = itemLabel[0]
            if (ch !in 'a'..'z' || ch == primaryChar) continue
            val cx2 = item.rect.centerX()
            val cy2 = item.rect.centerY()
            val cdx = (cx2 - cx1) * invW
            val cdy = (cy2 - cy1) * invH
            val centerDistSq = cdx * cdx + cdy * cdy
            if (centerDistSq > MAX_TAP_HINT_CENTER_DIST_SQ) continue
            val dx2 = (x - cx2) * invW
            val dy2 = (y - cy2) * invH
            val d2Sq = dx2 * dx2 + dy2 * dy2
            // Only treat a neighbor as approached when the touch moved toward it
            // relative to the primary key center (avoids false bias on outer bezels).
            if (d2Sq < centerDistSq && d2Sq < bestD2Sq) {
                bestD2Sq = d2Sq
                bestChar = ch
            }
        }
        if (bestChar == null || bestD2Sq > MAX_TAP_HINT_NEIGHBOR_DIST_SQ) {
            return PinyinTapHint(primaryChar)
        }
        val bias = when {
            bestD2Sq > 0f -> sqrt(d1Sq / bestD2Sq).coerceIn(0f, 1f)
            d1Sq > 0f -> 1f
            else -> 0f
        }
        return PinyinTapHint(primaryChar, bestChar, bias)
    }

    private companion object {
        const val MAX_TAP_HINT_CENTER_DIST = 1.75f
        const val MAX_TAP_HINT_NEIGHBOR_DIST = 1.65f
        const val MAX_TAP_HINT_CENTER_DIST_SQ = MAX_TAP_HINT_CENTER_DIST * MAX_TAP_HINT_CENTER_DIST
        const val MAX_TAP_HINT_NEIGHBOR_DIST_SQ = MAX_TAP_HINT_NEIGHBOR_DIST * MAX_TAP_HINT_NEIGHBOR_DIST
    }
}
