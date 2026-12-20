package com.copydeep.deepkey.keyboard.clipboard

import com.copydeep.deepkey.ime.GraphemeText
import com.copydeep.deepkey.ime.StoragePaths
import com.copydeep.deepkey.ime.clipboard.ClipboardTab
import com.copydeep.deepkey.keyboard.candidate.CellBounds
import com.copydeep.deepkey.keyboard.core.EmojiPageMetrics
import com.copydeep.deepkey.keyboard.style.ClipboardPageSpec
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Slot geometry for the two-page clipboard picker ([ClipboardTab.FAVORITES] on
 * the left and [ClipboardTab.RECENT] on the right). Each page holds up to six
 * snippets in two columns of three rows, sharing the emoji page's grid area so
 * full-page pickers keep the exact same IME window height.
 */
class ClipboardPageLayout(
    recentEntries: List<String>,
    favoriteEntries: List<String> = emptyList(),
    recentTimestamps: List<Long> = emptyList(),
    favoriteTimestamps: List<Long> = emptyList(),
    private val metrics: EmojiPageMetrics,
    columns: Int = DEFAULT_COLUMNS,
    maxEntries: Int = MAX_ENTRIES,
    val spec: ClipboardPageSpec = ClipboardPageSpec.Default,
) {

    val tabs: List<ClipboardTab> = ClipboardTab.entries

    val recentItems: List<String> = sanitize(recentEntries, maxEntries)

    val favoriteItems: List<String> = sanitize(favoriteEntries, min(MAX_FAVORITES, maxEntries))

    val columns: Int = max(1, columns)

    private val rows: Int = max(1, (maxEntries + this.columns - 1) / this.columns)

    private val recentDisplay: List<String> = recentItems.map(::formatSingleLine)

    private val favoriteDisplay: List<String> = favoriteItems.map(::formatSingleLine)

    private val recentTimes: List<Long> = timestampsFor(recentEntries, recentTimestamps, recentItems)
    private val favoriteTimes: List<Long> = timestampsFor(favoriteEntries, favoriteTimestamps, favoriteItems)

    fun itemsFor(tab: ClipboardTab): List<String> = when (tab) {
        ClipboardTab.FAVORITES -> favoriteItems
        ClipboardTab.RECENT -> recentItems
    }

    fun displayText(tab: ClipboardTab, index: Int): String = when (tab) {
        ClipboardTab.FAVORITES -> favoriteDisplay[index]
        ClipboardTab.RECENT -> recentDisplay[index]
    }

    fun hasItems(tab: ClipboardTab): Boolean = itemsFor(tab).isNotEmpty()

    /** Timestamp for a visible card, or 0 when the persisted metadata was unavailable. */
    fun timestampFor(tab: ClipboardTab, index: Int): Long = when (tab) {
        ClipboardTab.FAVORITES -> favoriteTimes.getOrElse(index) { 0L }
        ClipboardTab.RECENT -> recentTimes.getOrElse(index) { 0L }
    }

    fun indexOfItem(tab: ClipboardTab, text: String): Int = itemsFor(tab).indexOf(text)

    fun rowOf(index: Int): Int = index / columns

    val cellWidthPx: Float = metrics.gridWidthPx / this.columns

    val cellHeightPx: Float = metrics.gridHeightPx / rows

    private val insetXPx: Float = spec.cardInsetXPt * metrics.scale

    private val insetYPx: Float = spec.cardInsetYPt * metrics.scale

    val cardInsetXPx: Float = min(insetXPx, cellWidthPx * spec.maxCardInsetXRatio)

    val cardInsetYPx: Float = min(insetYPx, cellHeightPx * spec.maxCardInsetYRatio)

    val cardWidthPx: Float = max(0f, cellWidthPx - 2f * cardInsetXPx)

    val cardHeightPx: Float = max(0f, cellHeightPx - 2f * cardInsetYPx)

    /** Outer left border of the 2x3 card frame (shared by viewer, confirm bar & context menu). */
    val cardsLeftPx: Float = metrics.gridLeftPx + cardInsetXPx

    /** Outer top border of the 2x3 card frame (shared by viewer). */
    val cardsTopPx: Float = metrics.gridTopPx + cardInsetYPx

    /** Outer right border of the 2x3 card frame (shared by viewer, confirm bar & context menu). */
    val cardsRightPx: Float = metrics.gridLeftPx + metrics.gridWidthPx - cardInsetXPx

    /** Outer bottom border of the 2x3 card frame (shared by viewer). */
    val cardsBottomPx: Float = metrics.gridTopPx + metrics.gridHeightPx - cardInsetYPx

    /** Left visual edge of the inline confirm bar, aligned with the leftmost card border. */
    val confirmBarLeftPx: Float get() = cardsLeftPx

    /** Right visual edge of the inline confirm bar, aligned with the rightmost card border. */
    val confirmBarRightPx: Float get() = cardsRightPx

    fun cardLeft(index: Int): Float = metrics.gridLeftPx + (index % columns) * cellWidthPx + cardInsetXPx

    fun cardTop(index: Int): Float = metrics.gridTopPx + (index / columns) * cellHeightPx + cardInsetYPx

    /** Bounds of [index]'s card on [tab], inset so adjacent cards keep a visible gap. */
    fun cellBounds(tab: ClipboardTab, index: Int): CellBounds? {
        if (index !in itemsFor(tab).indices) return null
        val left = cardLeft(index)
        val top = cardTop(index)
        return CellBounds(
            left = left,
            top = top,
            right = left + cardWidthPx,
            bottom = top + cardHeightPx,
        )
    }

    /** Favorite-star hit target on the top-right corner of a card, or -1. */
    fun starIndexAt(tab: ClipboardTab, x: Float, y: Float): Int {
        // Card stars were removed in favor of long-press hold-and-slide menus.
        return -1
        @Suppress("UNREACHABLE_CODE")
        val radius = spec.starHitRadiusPt * metrics.scale
        if (radius <= 0f) return -1
        for (index in itemsFor(tab).indices) {
            val bounds = cellBounds(tab, index) ?: continue
            val cx = bounds.right - spec.starInsetPt * metrics.scale
            val cy = bounds.top + spec.starInsetPt * metrics.scale
            val dx = x - cx
            val dy = y - cy
            if (dx * dx + dy * dy <= radius * radius) return index
        }
        return -1
    }

    /** Full-grid card bounds used by the read-only full-text viewer. */
    fun viewerCardBounds(): CellBounds = CellBounds(
        left = cardsLeftPx,
        top = cardsTopPx,
        right = cardsRightPx,
        bottom = cardsBottomPx,
    )

    /** Card under ([x], [y]) on [tab], or -1 for an empty slot / outside the grid. */
    fun indexAt(tab: ClipboardTab, x: Float, y: Float): Int {
        if (cellWidthPx <= 0f || cellHeightPx <= 0f) return -1
        val relY = y - metrics.gridTopPx
        if (x < metrics.anchorLeftPx || x > metrics.anchorRightPx ||
            relY < 0f || relY >= metrics.gridHeightPx
        ) {
            return -1
        }
        val relX = (x - metrics.gridLeftPx).coerceIn(0f, max(0f, metrics.gridWidthPx - 1e-3f))
        val column = (relX / cellWidthPx).toInt().coerceIn(0, columns - 1)
        val row = (relY / cellHeightPx).toInt().coerceIn(0, rows - 1)
        val index = row * columns + column
        return if (index in itemsFor(tab).indices) index else -1
    }

    /** Center X of bottom tab icon [index] (centered in the bottom bar). */
    fun tabCenterX(index: Int): Float {
        val count = tabs.size
        val center = (metrics.categoryBarLeftPx + metrics.categoryBarRightPx) / 2f
        if (count <= 1) return center
        val maxSpan = max(0f, metrics.categoryBarRightPx - metrics.categoryBarLeftPx)
        val desiredPitch = spec.tabPitchPt * metrics.scale
        val pitch = min(desiredPitch, maxSpan / count)
        val start = center - (count - 1) * pitch / 2f
        return start + index * pitch
    }

    /** Tab index under ([x], [y]) in the bottom bar, or -1 if none. */
    fun tabIndexAt(x: Float, y: Float): Int {
        if (!metrics.isInControlBar(y)) return -1
        val radius = spec.tabHitRadiusPt * metrics.scale
        var best = -1
        var bestDist = Float.MAX_VALUE
        for (i in tabs.indices) {
            val dist = abs(x - tabCenterX(i))
            if (dist <= radius && dist < bestDist) {
                bestDist = dist
                best = i
            }
        }
        return best
    }

    /** Nearest tab index for [x] while scrubbing along the bottom tab bar. */
    fun tabIndexForX(x: Float): Int {
        if (tabs.isEmpty()) return -1
        var best = 0
        var bestDist = Float.MAX_VALUE
        for (i in tabs.indices) {
            val dist = abs(x - tabCenterX(i))
            if (dist < bestDist) {
                bestDist = dist
                best = i
            }
        }
        return best
    }

    /**
     * Inline bottom-bar confirmation button under ([x], [y]), or -1 if outside.
     * Left and right touch bands anchor inward from the outer card edges so
     * longer localized labels (e.g. `"Cancel"` / `"Confirm"`) stay comfortably
     * hittable without colliding with the centered prompt.
     */
    fun confirmBarButtonAt(x: Float, y: Float): Int {
        if (!metrics.isInControlBar(y)) return -1
        val barLeft = confirmBarLeftPx
        val barRight = confirmBarRightPx
        val barWidth = max(0f, barRight - barLeft)
        val hitWidth = min(spec.confirmHitWidthPt * metrics.scale, barWidth * spec.maxConfirmHitRatio)
        val outerLeft = metrics.anchorLeftPx
        val outerRight = metrics.anchorRightPx
        return when {
            x >= outerLeft && x <= barLeft + hitWidth -> CONFIRM_BUTTON_CANCEL
            x >= barRight - hitWidth && x <= outerRight -> CONFIRM_BUTTON_CONFIRM
            else -> -1
        }
    }

    companion object {
        const val CONFIRM_BUTTON_CANCEL = 0
        const val CONFIRM_BUTTON_CONFIRM = 1
        const val MAX_ENTRIES = StoragePaths.CLIPBOARD_MAX_ENTRIES
        const val MAX_FAVORITES = StoragePaths.CLIPBOARD_MAX_FAVORITES

        /** Portrait and landscape both use two columns of three rows. */
        const val DEFAULT_COLUMNS = 2

        /** Horizontal card-frame inset for the default 2-column clipboard grid. */
        fun defaultCardInsetXPx(
            metrics: EmojiPageMetrics,
            spec: ClipboardPageSpec = ClipboardPageSpec.Default,
        ): Float {
            val cellW = metrics.gridWidthPx / DEFAULT_COLUMNS
            return min(spec.cardInsetXPt * metrics.scale, cellW * spec.maxCardInsetXRatio)
        }
        private const val MAX_DISPLAY_CHARS = StoragePaths.CLIPBOARD_MAX_DISPLAY_CHARS
        /** Extra characters buffered past [MAX_DISPLAY_CHARS] so cluster boundaries stay intact. */
        private const val CLUSTER_LOOKAHEAD = 32

        private fun timestampsFor(
            rawEntries: List<String>,
            rawTimestamps: List<Long>,
            sanitized: List<String>,
        ): List<Long> {
            if (rawTimestamps.isEmpty()) return List(sanitized.size) { 0L }
            val byText = rawEntries.indices.associate { index ->
                rawEntries[index] to rawTimestamps.getOrElse(index) { 0L }
            }
            return sanitized.map { byText[it] ?: 0L }
        }

        private fun sanitize(entries: List<String>, limit: Int): List<String> = entries
            .asSequence()
            .filter { it.isNotBlank() }
            .distinct()
            .take(limit)
            .toList()

        /**
         * Collapses whitespace runs into single spaces and trims leading/trailing
         * space in one bounded pass so very long clips (up to 65K chars) never
         * run regex or allocate full-text copies just to render a 256-char preview.
         */
        internal fun formatSingleLine(text: String): String {
            val stopLength = MAX_DISPLAY_CHARS + CLUSTER_LOOKAHEAD
            val out = StringBuilder(min(text.length, stopLength))
            var pendingSpace = false
            for (i in text.indices) {
                val ch = text[i]
                if (ch.isWhitespace()) {
                    if (out.isNotEmpty()) pendingSpace = true
                } else {
                    if (pendingSpace) {
                        out.append(' ')
                        pendingSpace = false
                    }
                    out.append(ch)
                    if (out.length >= stopLength) break
                }
            }
            return if (out.length > MAX_DISPLAY_CHARS) {
                val boundary = GraphemeText.floorClusterBoundary(out, MAX_DISPLAY_CHARS)
                val end = if (boundary > 0) {
                    boundary
                } else if (Character.isHighSurrogate(out[MAX_DISPLAY_CHARS - 1])) {
                    MAX_DISPLAY_CHARS - 1
                } else {
                    MAX_DISPLAY_CHARS
                }
                out.substring(0, end)
            } else {
                out.toString()
            }
        }
    }
}
