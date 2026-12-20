package com.copydeep.deepkey.ui.data

import android.annotation.SuppressLint
import android.app.Dialog
import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import com.copydeep.deepkey.R
import com.copydeep.deepkey.ime.UserDataSummary
import com.copydeep.deepkey.ui.chrome.IosScreenChrome

/**
 * Coordinates structured iOS 18 detail cards for each personal data store,
 * delegating formatting to [PersonalDataFormatter] and view construction to
 * [PersonalDataDetailViews].
 */
internal object PersonalDataDetailDialog {

    private const val MAX_PREVIEW_WORDS = 40
    private const val MAX_PREVIEW_BIGRAMS = 24
    private const val MAX_PREVIEW_EMOJI = 60
    private const val MAX_PREVIEW_KAOMOJI = 40

    fun showEnglish(
        context: Context,
        summary: UserDataSummary,
        onClear: () -> Unit,
    ): Dialog {
        val snapshot = summary.english
        return showDetailCard(
            context = context,
            titleRes = R.string.data_english_title,
            subtitle = PersonalDataFormatter.englishDetailSubtitle(context, snapshot),
            clearLabelRes = if (snapshot.isEmpty) null else R.string.data_english_clear,
            onClearClicked = onClear,
        ) { body ->
            if (snapshot.isEmpty) {
                PersonalDataDetailViews.addEmptyStateCard(
                    container = body,
                    glyph = "Aa",
                    headline = context.getString(R.string.data_empty_headline),
                    description = context.getString(R.string.data_english_empty),
                )
                return@showDetailCard
            }

            PersonalDataDetailViews.addStatPairRow(
                container = body,
                leftValue = snapshot.words.size.toString(),
                leftLabel = context.getString(R.string.data_stat_en_words),
                rightValue = snapshot.bigrams.size.toString(),
                rightLabel = context.getString(R.string.data_stat_en_bigrams),
            )

            if (snapshot.words.isNotEmpty()) {
                PersonalDataDetailViews.addChipSection(
                    container = body,
                    title = context.getString(R.string.data_detail_en_words_header),
                    chips = snapshot.words.take(MAX_PREVIEW_WORDS),
                    accent = false,
                    truncatedNote = truncatedQuantityNote(
                        context,
                        R.plurals.data_detail_truncated_words,
                        MAX_PREVIEW_WORDS,
                        snapshot.words.size,
                    ),
                )
            }

            if (snapshot.bigrams.isNotEmpty()) {
                PersonalDataDetailViews.addChipSection(
                    container = body,
                    title = context.getString(R.string.data_detail_en_bigrams_header),
                    chips = snapshot.bigrams.take(MAX_PREVIEW_BIGRAMS).map { (prev, next, count) ->
                        "$prev $next" to count
                    },
                    accent = true,
                    truncatedNote = truncatedQuantityNote(
                        context,
                        R.plurals.data_detail_truncated_bigrams,
                        MAX_PREVIEW_BIGRAMS,
                        snapshot.bigrams.size,
                    ),
                )
            }
        }
    }

    fun showChinese(
        context: Context,
        summary: UserDataSummary,
        onClear: () -> Unit,
    ): Dialog {
        val bytes = summary.chineseUserDbBytes
        val history = summary.chineseHistory
        val hasDb = bytes > 0L
        val hasHistory = !history.isEmpty
        val hasData = hasDb || hasHistory
        val formattedSize = PersonalDataFormatter.formatBytes(bytes)
        return showDetailCard(
            context = context,
            titleRes = R.string.data_chinese_title,
            subtitle = PersonalDataFormatter.chineseDetailSubtitle(context, summary),
            clearLabelRes = if (!hasData) null else R.string.data_chinese_clear,
            onClearClicked = onClear,
        ) { body ->
            if (!hasData) {
                PersonalDataDetailViews.addEmptyStateCard(
                    container = body,
                    glyph = "拼",
                    headline = context.getString(R.string.data_empty_headline),
                    description = context.getString(R.string.data_chinese_empty),
                )
                return@showDetailCard
            }

            when {
                hasDb && hasHistory -> PersonalDataDetailViews.addStatPairRow(
                    container = body,
                    leftValue = formattedSize,
                    leftLabel = context.getString(R.string.data_stat_zh_size),
                    rightValue = history.totalEntries.toString(),
                    rightLabel = context.getString(R.string.data_stat_zh_predictions),
                )
                hasDb -> PersonalDataDetailViews.addStatPairRow(
                    container = body,
                    leftValue = formattedSize,
                    leftLabel = context.getString(R.string.data_stat_zh_size),
                    rightValue = "LevelDB",
                    rightLabel = context.getString(R.string.data_stat_zh_format),
                )
                else -> PersonalDataDetailViews.addStatPairRow(
                    container = body,
                    leftValue = history.starters.size.toString(),
                    leftLabel = context.getString(R.string.data_stat_zh_starters),
                    rightValue = history.bigrams.size.toString(),
                    rightLabel = context.getString(R.string.data_stat_en_bigrams),
                )
            }

            if (history.starters.isNotEmpty()) {
                PersonalDataDetailViews.addChipSection(
                    container = body,
                    title = context.getString(R.string.data_detail_zh_starters_header),
                    chips = history.starters.take(MAX_PREVIEW_WORDS),
                    accent = false,
                    truncatedNote = truncatedQuantityNote(
                        context,
                        R.plurals.data_detail_truncated_words,
                        MAX_PREVIEW_WORDS,
                        history.starters.size,
                    ),
                )
            }

            if (history.bigrams.isNotEmpty()) {
                PersonalDataDetailViews.addChipSection(
                    container = body,
                    title = context.getString(R.string.data_detail_zh_bigrams_header),
                    chips = history.bigrams.take(MAX_PREVIEW_BIGRAMS).map { (prev, next, count) ->
                        "$prev → $next" to count
                    },
                    accent = true,
                    truncatedNote = truncatedQuantityNote(
                        context,
                        R.plurals.data_detail_truncated_bigrams,
                        MAX_PREVIEW_BIGRAMS,
                        history.bigrams.size,
                    ),
                )
            }

            PersonalDataDetailViews.addBlockFootnote(body, context.getString(R.string.data_chinese_safe_note))
        }
    }

    fun showEmoji(
        context: Context,
        summary: UserDataSummary,
        onClear: () -> Unit,
    ): Dialog {
        val items = summary.emoji
        val totalTaps = items.sumOf { it.second.toLong() }
        return showDetailCard(
            context = context,
            titleRes = R.string.data_emoji_title,
            subtitle = PersonalDataFormatter.emojiDetailSubtitle(context, items.size),
            clearLabelRes = if (items.isEmpty()) null else R.string.data_emoji_clear,
            onClearClicked = onClear,
        ) { body ->
            if (items.isEmpty()) {
                PersonalDataDetailViews.addEmptyStateCard(
                    container = body,
                    glyph = "☺",
                    headline = context.getString(R.string.data_empty_headline),
                    description = context.getString(R.string.data_emoji_empty),
                )
                return@showDetailCard
            }

            PersonalDataDetailViews.addStatPairRow(
                container = body,
                leftValue = items.size.toString(),
                leftLabel = context.getString(R.string.data_stat_emoji_unique),
                rightValue = totalTaps.toString(),
                rightLabel = context.getString(R.string.data_stat_emoji_total),
            )

            PersonalDataDetailViews.addBlockTitle(body, context.getString(R.string.data_detail_emoji_grid_header))
            PersonalDataDetailViews.addEmojiGrid(body, items.take(MAX_PREVIEW_EMOJI))
            if (items.size > MAX_PREVIEW_EMOJI) {
                PersonalDataDetailViews.addBlockFootnote(
                    body,
                    context.getString(
                        R.string.data_detail_truncated_emoji,
                        MAX_PREVIEW_EMOJI,
                        items.size,
                    ),
                )
            }
        }
    }

    fun showKaomoji(
        context: Context,
        summary: UserDataSummary,
        onClear: () -> Unit,
    ): Dialog {
        val items = summary.kaomoji
        val totalTaps = items.sumOf { it.second.toLong() }
        return showDetailCard(
            context = context,
            titleRes = R.string.data_kaomoji_title,
            subtitle = PersonalDataFormatter.kaomojiDetailSubtitle(context, items.size),
            clearLabelRes = if (items.isEmpty()) null else R.string.data_kaomoji_clear,
            onClearClicked = onClear,
        ) { body ->
            if (items.isEmpty()) {
                PersonalDataDetailViews.addEmptyStateCard(
                    container = body,
                    glyph = "^_^",
                    headline = context.getString(R.string.data_empty_headline),
                    description = context.getString(R.string.data_kaomoji_empty),
                )
                return@showDetailCard
            }

            PersonalDataDetailViews.addStatPairRow(
                container = body,
                leftValue = items.size.toString(),
                leftLabel = context.getString(R.string.data_stat_kaomoji_unique),
                rightValue = totalTaps.toString(),
                rightLabel = context.getString(R.string.data_stat_kaomoji_total),
            )

            PersonalDataDetailViews.addChipSection(
                container = body,
                title = context.getString(R.string.data_detail_kaomoji_header),
                chips = items.take(MAX_PREVIEW_KAOMOJI),
                accent = false,
                truncatedNote = if (items.size > MAX_PREVIEW_KAOMOJI) {
                    context.getString(
                        R.string.data_detail_truncated_kaomoji,
                        MAX_PREVIEW_KAOMOJI,
                        items.size,
                    )
                } else {
                    null
                },
            )
        }
    }

    fun showClipboard(
        context: Context,
        summary: UserDataSummary,
        onClear: () -> Unit,
    ): Dialog {
        val items = summary.clipboard
        return showDetailCard(
            context = context,
            titleRes = R.string.data_clipboard_title,
            subtitle = PersonalDataFormatter.clipboardDetailSubtitle(context, items),
            clearLabelRes = if (items.isEmpty()) null else R.string.data_clipboard_clear,
            onClearClicked = onClear,
        ) { body ->
            if (items.isEmpty()) {
                PersonalDataDetailViews.addEmptyStateCard(
                    container = body,
                    glyph = "⎘",
                    headline = context.getString(R.string.data_empty_headline),
                    description = context.getString(R.string.data_clipboard_empty),
                )
                return@showDetailCard
            }

            items.forEachIndexed { index, entry ->
                PersonalDataDetailViews.addClipboardEntryCard(
                    container = body,
                    index = index,
                    entry = entry,
                )
            }
        }
    }

    private fun truncatedQuantityNote(
        context: Context,
        pluralRes: Int,
        limit: Int,
        total: Int,
    ): String? = if (total > limit) {
        context.resources.getQuantityString(pluralRes, total, limit, total)
    } else {
        null
    }

    @SuppressLint("InflateParams")
    private fun showDetailCard(
        context: Context,
        titleRes: Int,
        subtitle: String,
        clearLabelRes: Int?,
        onClearClicked: () -> Unit,
        populateBody: (LinearLayout) -> Unit,
    ): Dialog {
        val view = LayoutInflater.from(context).inflate(R.layout.dialog_personal_data_detail, null)
        val body = view.findViewById<LinearLayout>(R.id.detail_body)
        val footer = view.findViewById<View>(R.id.detail_footer)
        val clearButton = view.findViewById<TextView>(R.id.detail_clear_button)

        val dialog = IosScreenChrome.createIosCardDialog(
            context = context,
            contentView = view,
            maxWidthDp = 460,
            horizontalMarginDp = 16,
        )
        IosScreenChrome.bindSheetHeader(
            root = view,
            dialog = dialog,
            title = context.getString(titleRes),
            subtitle = subtitle,
        )

        populateBody(body)

        if (clearLabelRes != null) {
            footer.visibility = View.VISIBLE
            clearButton.setText(clearLabelRes)
            var clearClicked = false
            clearButton.setOnClickListener {
                if (clearClicked) return@setOnClickListener
                clearClicked = true
                clearButton.isEnabled = false
                dialog.dismiss()
                onClearClicked()
            }
        } else {
            footer.visibility = View.GONE
        }

        dialog.show()
        return dialog
    }
}
