package com.copydeep.deepkey.keyboard.emoji

import android.graphics.RectF
import com.copydeep.deepkey.keyboard.core.EmojiPageMetrics
import kotlin.math.max
import kotlin.math.min

/** One key in the picker's search letter pad. */
data class EmojiSearchKey(
    val text: String,
    val rect: RectF,
    val delete: Boolean = false,
)

/** Render state for the persistent search field and the active search page. */
data class EmojiSearchUiState(
    val active: Boolean,
    val query: String,
    val hint: String,
    val cancelLabel: String,
    val emptyLabel: String,
    val pressedKey: Int,
)

/** Geometry shared by the emoji-page controller and painter. */
data class EmojiSearchGeometry(
    /** Regular emoji grid with the top search field reserved. */
    val contentMetrics: EmojiPageMetrics,
    val searchFieldRect: RectF,
    val cancelRect: RectF,
    /** Two result rows; the letter pad occupies the space below. */
    val resultsMetrics: EmojiPageMetrics,
    val letterKeys: List<EmojiSearchKey>,
    val padTopPx: Float,
    val padBottomPx: Float,
)

object EmojiSearchLayout {

    private const val SEARCH_BAR_PT = 34f
    private const val SEARCH_BAR_MAX_FRACTION = 0.20f
    private const val FIELD_MARGIN_PT = 4f
    private const val CANCEL_WIDTH_PT = 56f
    private const val PAD_SIDE_PT = 3f
    private const val PAD_KEY_GAP_PT = 2.5f
    private const val PAD_ROW_GAP_PT = 3f
    private const val PAD_BOTTOM_GAP_PT = 2f

    fun compute(base: EmojiPageMetrics): EmojiSearchGeometry {
        val scale = base.scale.coerceAtLeast(0.001f)
        val barHeight = min(SEARCH_BAR_PT * scale, base.gridHeightPx * SEARCH_BAR_MAX_FRACTION)
            .coerceAtLeast(1f)
        val gap = FIELD_MARGIN_PT * scale
        val margin = FIELD_MARGIN_PT * scale
        val fieldRect = RectF(
            base.gridLeftPx + margin,
            base.gridTopPx,
            base.gridLeftPx + base.gridWidthPx - margin,
            base.gridTopPx + barHeight,
        )
        val cancelWidth = min(CANCEL_WIDTH_PT * scale, fieldRect.width() * 0.25f)
        val cancelRect = RectF(
            fieldRect.right - cancelWidth,
            fieldRect.top,
            fieldRect.right,
            fieldRect.bottom,
        )

        val contentGridTop = base.gridTopPx + barHeight + gap
        val contentGridHeight = max(0f, base.gridHeightPx - barHeight - gap)
        val contentCellHeight = if (base.rows > 0) contentGridHeight / base.rows else 0f
        val contentGlyph = min(
            base.glyphSizePx,
            min(base.cellWidthPx, contentCellHeight) * 0.88f,
        )
        val contentMetrics = base.copy(
            gridTopPx = contentGridTop,
            gridHeightPx = contentGridHeight,
            cellHeightPx = contentCellHeight,
            glyphSizePx = contentGlyph,
        )

        val resultRows = 2
        val resultsHeight = min(contentMetrics.cellHeightPx * resultRows, contentMetrics.gridHeightPx)
        val resultCellHeight = if (resultRows > 0) resultsHeight / resultRows else 0f
        val resultsMetrics = contentMetrics.copy(
            rows = resultRows,
            gridHeightPx = resultsHeight,
            cellHeightPx = resultCellHeight,
            glyphSizePx = min(
                contentMetrics.glyphSizePx,
                min(contentMetrics.cellWidthPx, resultCellHeight) * 0.88f,
            ),
        )

        val padTop = contentMetrics.gridTopPx + resultsHeight + gap
        val padBottom = base.bottomAreaTopPx - PAD_BOTTOM_GAP_PT * scale
        val padHeight = max(1f, padBottom - padTop)
        val keyGap = PAD_KEY_GAP_PT * scale
        val rowGap = PAD_ROW_GAP_PT * scale
        val keyHeight = max(1f, (padHeight - rowGap * 2f) / 3f)
        val side = PAD_SIDE_PT * scale
        val rowWidth = max(1f, base.gridWidthPx - side * 2f)
        val rows = listOf("qwertyuiop", "asdfghjkl", "zxcvbnm")
        val keys = ArrayList<EmojiSearchKey>(29)
        for ((rowIndex, letters) in rows.withIndex()) {
            val count = letters.length + if (rowIndex == rows.lastIndex) 1 else 0
            val keyWidth = max(1f, (rowWidth - (count - 1) * keyGap) / count)
            val rowUsed = count * keyWidth + (count - 1) * keyGap
            var x = base.gridLeftPx + side + (rowWidth - rowUsed) / 2f
            val y = padTop + rowIndex * (keyHeight + rowGap)
            for (letter in letters) {
                keys += EmojiSearchKey(
                    text = letter.toString(),
                    rect = RectF(x, y, x + keyWidth, y + keyHeight),
                )
                x += keyWidth + keyGap
            }
            if (rowIndex == rows.lastIndex) {
                keys += EmojiSearchKey(
                    text = "",
                    rect = RectF(x, y, x + keyWidth, y + keyHeight),
                    delete = true,
                )
            }
        }

        return EmojiSearchGeometry(
            contentMetrics = contentMetrics,
            searchFieldRect = fieldRect,
            cancelRect = cancelRect,
            resultsMetrics = resultsMetrics,
            letterKeys = keys,
            padTopPx = padTop,
            padBottomPx = padBottom,
        )
    }
}
