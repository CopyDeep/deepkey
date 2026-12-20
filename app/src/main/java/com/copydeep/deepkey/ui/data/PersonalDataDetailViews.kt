package com.copydeep.deepkey.ui.data

import android.content.Context
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextUtils
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import com.copydeep.deepkey.R
import com.copydeep.deepkey.core.text.GraphemeText
import com.copydeep.deepkey.core.model.ClipboardEntry
import com.copydeep.deepkey.ui.chrome.FlowChipLayout
import com.copydeep.deepkey.ui.chrome.IosScreenChrome

internal fun Context.dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

internal fun Context.dpF(value: Float): Float = value * resources.displayMetrics.density

/**
 * Reusable iOS 18 detail card building blocks (empty state card, metric pairs,
 * wrapping frequency chips, emoji grid, and clipboard entry cards) used by
 * [PersonalDataDetailDialog].
 */
internal object PersonalDataDetailViews {

    private const val EMOJI_GRID_COLUMNS = 5
    private const val MAX_CLIPBOARD_CARD_PREVIEW_CHARS = 512

    fun addEmptyStateCard(
        container: LinearLayout,
        glyph: String,
        headline: String,
        description: String,
    ) {
        val context = container.context
        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setBackgroundResource(R.drawable.bg_ios_detail_surface)
            setPadding(context.dp(20), context.dp(24), context.dp(20), context.dp(22))
        }

        val size = context.dp(48)
        card.addView(
            TextView(context).apply {
                text = glyph
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                setBackgroundResource(R.drawable.bg_ios_chip_accent)
                setTextColor(context.getColor(R.color.ios_accent))
                textSize = 20f
                typeface = IosScreenChrome.MEDIUM_TYPEFACE
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(size, size)
            },
        )
        card.addView(
            TextView(context).apply {
                text = headline
                setTextColor(context.getColor(R.color.ios_text_primary))
                textSize = 15f
                typeface = IosScreenChrome.MEDIUM_TYPEFACE
                gravity = Gravity.CENTER
                layoutParams = matchWrapParams(topMargin = context.dp(12))
            },
        )
        card.addView(
            TextView(context).apply {
                text = description
                setTextColor(context.getColor(R.color.ios_text_secondary))
                textSize = 13f
                gravity = Gravity.CENTER
                setLineSpacing(context.dpF(4f), 1f)
                layoutParams = matchWrapParams(topMargin = context.dp(8))
            },
        )
        container.addView(card)
    }

    fun addStatPairRow(
        container: LinearLayout,
        leftValue: String,
        leftLabel: String,
        rightValue: String,
        rightLabel: String,
    ) {
        val context = container.context
        val halfGap = context.dp(5)
        val row = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        row.addView(
            createStatTile(context, leftValue, leftLabel).apply {
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    .apply { marginEnd = halfGap }
            },
        )
        row.addView(
            createStatTile(context, rightValue, rightLabel).apply {
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    .apply { marginStart = halfGap }
            },
        )
        container.addView(row)
    }

    private fun createStatTile(
        context: Context,
        value: String,
        label: String,
    ): LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setBackgroundResource(R.drawable.bg_ios_detail_surface)
        setPadding(context.dp(14), context.dp(11), context.dp(14), context.dp(11))

        addView(
            TextView(context).apply {
                text = value
                setTextColor(context.getColor(R.color.ios_text_primary))
                textSize = 20f
                typeface = IosScreenChrome.MEDIUM_BOLD_TYPEFACE
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            },
        )
        addView(
            TextView(context).apply {
                text = label
                setTextColor(context.getColor(R.color.ios_text_secondary))
                textSize = 12f
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { topMargin = context.dp(2) }
            },
        )
    }

    fun addBlockTitle(container: LinearLayout, title: String) {
        val context = container.context
        container.addView(
            TextView(context).apply {
                text = title
                setTextColor(context.getColor(R.color.ios_text_secondary))
                textSize = 12f
                typeface = IosScreenChrome.MEDIUM_TYPEFACE
                layoutParams = matchWrapParams(
                    topMargin = context.dp(14),
                    bottomMargin = context.dp(8),
                )
            },
        )
    }

    fun addBlockFootnote(container: LinearLayout, note: String) {
        val context = container.context
        container.addView(
            TextView(context).apply {
                text = note
                setTextColor(context.getColor(R.color.ios_text_tertiary))
                textSize = 12f
                setLineSpacing(context.dpF(3f), 1f)
                layoutParams = matchWrapParams(topMargin = context.dp(8))
            },
        )
    }

    fun addChipSection(
        container: LinearLayout,
        title: String,
        chips: List<Pair<String, Int>>,
        accent: Boolean,
        truncatedNote: String?,
    ) {
        addBlockTitle(container, title)
        val chipGroup = FlowChipLayout(container.context)
        for ((label, count) in chips) {
            chipGroup.addView(
                createCountChip(
                    context = container.context,
                    primary = label,
                    count = count,
                    accent = accent,
                ),
            )
        }
        container.addView(chipGroup)
        if (truncatedNote != null) addBlockFootnote(container, truncatedNote)
    }

    private fun createCountChip(
        context: Context,
        primary: String,
        count: Int,
        accent: Boolean,
    ): TextView {
        val countText = " ${context.getString(R.string.data_emoji_count_badge, count)}"
        val span = SpannableStringBuilder(primary).apply {
            append(countText)
            setSpan(
                ForegroundColorSpan(
                    context.getColor(if (accent) R.color.ios_accent else R.color.ios_text_primary),
                ),
                0,
                primary.length,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
            )
            setSpan(
                ForegroundColorSpan(context.getColor(R.color.ios_text_secondary)),
                primary.length,
                length,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
            )
            setSpan(
                RelativeSizeSpan(0.86f),
                primary.length,
                length,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
            )
        }
        return TextView(context).apply {
            text = span
            setBackgroundResource(if (accent) R.drawable.bg_ios_chip_accent else R.drawable.bg_ios_chip)
            typeface = IosScreenChrome.MEDIUM_TYPEFACE
            textSize = 13f
            setPadding(context.dp(10), context.dp(5), context.dp(10), context.dp(5))
        }
    }

    fun addEmojiGrid(
        container: LinearLayout,
        items: List<Pair<String, Int>>,
    ) {
        val context = container.context
        val gap = context.dp(6)

        for (start in items.indices step EMOJI_GRID_COLUMNS) {
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = matchWrapParams(topMargin = if (start > 0) gap else 0)
            }
            for (col in 0 until EMOJI_GRID_COLUMNS) {
                val idx = start + col
                val cellParams = LinearLayout.LayoutParams(
                    0,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    1f,
                ).apply {
                    if (col < EMOJI_GRID_COLUMNS - 1) marginEnd = gap
                }
                if (idx < items.size) {
                    val (emoji, count) = items[idx]
                    val tile = LinearLayout(context).apply {
                        orientation = LinearLayout.VERTICAL
                        gravity = Gravity.CENTER_HORIZONTAL
                        setBackgroundResource(R.drawable.bg_ios_detail_surface)
                        setPadding(context.dp(4), context.dp(8), context.dp(4), context.dp(7))
                        addView(
                            TextView(context).apply {
                                text = emoji
                                textSize = 23f
                                gravity = Gravity.CENTER
                                maxLines = 1
                            },
                        )
                        addView(
                            TextView(context).apply {
                                text = context.getString(R.string.data_emoji_count_badge, count)
                                setTextColor(context.getColor(R.color.ios_text_secondary))
                                textSize = 11f
                                typeface = IosScreenChrome.MEDIUM_TYPEFACE
                                gravity = Gravity.CENTER
                                maxLines = 1
                                layoutParams = LinearLayout.LayoutParams(
                                    LinearLayout.LayoutParams.WRAP_CONTENT,
                                    LinearLayout.LayoutParams.WRAP_CONTENT,
                                ).apply { topMargin = context.dp(2) }
                            },
                        )
                    }
                    row.addView(tile, cellParams)
                } else {
                    row.addView(View(context).apply { visibility = View.INVISIBLE }, cellParams)
                }
            }
            container.addView(row)
        }
    }

    fun addClipboardEntryCard(
        container: LinearLayout,
        index: Int,
        entry: ClipboardEntry,
    ) {
        val context = container.context
        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.bg_ios_detail_surface)
            setPadding(context.dp(14), context.dp(11), context.dp(14), context.dp(12))
            layoutParams = matchWrapParams(topMargin = if (index > 0) context.dp(8) else 0)
        }

        val headerRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        headerRow.addView(
            TextView(context).apply {
                text = context.getString(R.string.data_clipboard_rank, index + 1)
                setBackgroundResource(R.drawable.bg_ios_chip)
                setTextColor(context.getColor(R.color.ios_text_secondary))
                textSize = 11f
                typeface = IosScreenChrome.MEDIUM_TYPEFACE
                setPadding(context.dp(7), context.dp(2), context.dp(7), context.dp(2))
            },
        )

        if (entry.favorite) {
            headerRow.addView(
                TextView(context).apply {
                    text = context.getString(R.string.data_clipboard_fixed_pill)
                    setBackgroundResource(R.drawable.bg_ios_chip_accent)
                    setTextColor(context.getColor(R.color.ios_accent))
                    textSize = 11f
                    typeface = IosScreenChrome.MEDIUM_TYPEFACE
                    setPadding(context.dp(8), context.dp(2), context.dp(8), context.dp(2))
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                    ).apply { marginStart = context.dp(6) }
                },
            )
        }

        headerRow.addView(View(context), LinearLayout.LayoutParams(0, 1, 1f))

        headerRow.addView(
            TextView(context).apply {
                text = PersonalDataFormatter.clipboardMeta(context, entry)
                setTextColor(context.getColor(R.color.ios_text_tertiary))
                textSize = 11f
            },
        )

        card.addView(headerRow)

        val rawBody = entry.text.trim().ifEmpty { entry.text }
        val bodyText = if (rawBody.length > MAX_CLIPBOARD_CARD_PREVIEW_CHARS) {
            val end = GraphemeText.floorClusterBoundary(rawBody, MAX_CLIPBOARD_CARD_PREVIEW_CHARS)
            if (end > 0) "${rawBody.substring(0, end)}…" else "…"
        } else {
            rawBody
        }
        card.addView(
            TextView(context).apply {
                text = bodyText
                setTextColor(context.getColor(R.color.ios_text_primary))
                textSize = 14f
                setLineSpacing(context.dpF(3f), 1f)
                maxLines = 4
                ellipsize = TextUtils.TruncateAt.END
                layoutParams = matchWrapParams(topMargin = context.dp(7))
            },
        )

        container.addView(card)
    }

    private fun matchWrapParams(topMargin: Int = 0, bottomMargin: Int = 0): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT,
        ).apply {
            this.topMargin = topMargin
            this.bottomMargin = bottomMargin
        }
}
