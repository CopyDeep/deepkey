package com.copydeep.deepkey.ui.data

import android.content.Context
import com.copydeep.deepkey.R
import com.copydeep.deepkey.ime.UserDataSummary
import com.copydeep.deepkey.core.model.ClipboardEntry
import com.copydeep.deepkey.core.text.GraphemeText
import com.copydeep.deepkey.ime.prediction.EnglishHistorySnapshot
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * Shared text, byte-size, and timestamp formatting for [PersonalDataActivity]
 * summary rows and [PersonalDataDetailDialog] detail sheets.
 */
internal object PersonalDataFormatter {

    fun formatBytes(bytes: Long): String {
        val safeBytes = bytes.coerceAtLeast(0L)
        if (safeBytes < 1024L) return "$safeBytes B"
        val kbTenths = (safeBytes * 10L + 512L) / 1024L
        return if (kbTenths < 10_240L) {
            String.format(Locale.US, "%.1f KB", kbTenths / 10.0)
        } else {
            String.format(Locale.US, "%.2f MB", safeBytes / (1024.0 * 1024.0))
        }
    }

    fun englishSummary(context: Context, snapshot: EnglishHistorySnapshot): String {
        if (snapshot.isEmpty) return context.getString(R.string.data_empty_badge)
        return formatEnglishCounts(context, R.string.data_english_summary, snapshot)
    }

    fun englishDetailSubtitle(context: Context, snapshot: EnglishHistorySnapshot): String {
        if (snapshot.isEmpty) return context.getString(R.string.data_detail_empty_badge)
        return formatEnglishCounts(context, R.string.data_detail_english_subtitle, snapshot)
    }

    private fun formatEnglishCounts(
        context: Context,
        formatRes: Int,
        snapshot: EnglishHistorySnapshot,
    ): String = context.getString(
        formatRes,
        context.resources.getQuantityString(
            R.plurals.data_count_words,
            snapshot.words.size,
            snapshot.words.size,
        ),
        context.resources.getQuantityString(
            R.plurals.data_count_pairs,
            snapshot.bigrams.size,
            snapshot.bigrams.size,
        ),
    )

    fun chineseSummary(context: Context, summary: UserDataSummary): String =
        formatChineseCounts(context, summary, R.string.data_chinese_summary)
            ?: context.getString(R.string.data_empty_badge)

    fun chineseDetailSubtitle(context: Context, summary: UserDataSummary): String =
        formatChineseCounts(context, summary, R.string.data_detail_chinese_subtitle)
            ?: context.getString(R.string.data_detail_empty_badge)

    private fun formatChineseCounts(
        context: Context,
        summary: UserDataSummary,
        dbOnlyFormatRes: Int,
    ): String? {
        val hasDb = summary.chineseUserDbBytes > 0L
        val predCount = summary.chineseHistory.totalEntries
        if (!hasDb && predCount <= 0) return null
        val predText = if (predCount > 0) {
            context.resources.getQuantityString(R.plurals.data_count_predictions, predCount, predCount)
        } else {
            null
        }
        return when {
            hasDb && predText != null -> context.getString(
                R.string.data_chinese_summary_both,
                formatBytes(summary.chineseUserDbBytes),
                predText,
            )
            hasDb -> context.getString(dbOnlyFormatRes, formatBytes(summary.chineseUserDbBytes))
            else -> predText
        }
    }

    fun emojiSummary(context: Context, count: Int): String =
        if (count <= 0) {
            context.getString(R.string.data_empty_badge)
        } else {
            context.getString(R.string.data_emoji_summary, count)
        }

    fun emojiDetailSubtitle(context: Context, count: Int): String =
        if (count <= 0) {
            context.getString(R.string.data_detail_empty_badge)
        } else {
            context.getString(R.string.data_detail_emoji_subtitle, count)
        }

    fun kaomojiSummary(context: Context, count: Int): String =
        if (count <= 0) {
            context.getString(R.string.data_empty_badge)
        } else {
            context.getString(R.string.data_kaomoji_summary, count)
        }

    fun kaomojiDetailSubtitle(context: Context, count: Int): String =
        if (count <= 0) {
            context.getString(R.string.data_detail_empty_badge)
        } else {
            context.getString(R.string.data_detail_kaomoji_subtitle, count)
        }

    fun clipboardSummary(context: Context, items: List<ClipboardEntry>): String {
        if (items.isEmpty()) return context.getString(R.string.data_empty_badge)
        return formatClipboardCounts(
            context = context,
            items = items,
            clipsPluralRes = R.plurals.data_clipboard_summary,
        )
    }

    fun clipboardDetailSubtitle(context: Context, items: List<ClipboardEntry>): String {
        if (items.isEmpty()) return context.getString(R.string.data_detail_empty_badge)
        return formatClipboardCounts(
            context = context,
            items = items,
            clipsPluralRes = R.plurals.data_detail_clipboard_subtitle,
        )
    }

    private fun formatClipboardCounts(
        context: Context,
        items: List<ClipboardEntry>,
        clipsPluralRes: Int,
    ): String {
        val clipsText = context.resources.getQuantityString(clipsPluralRes, items.size, items.size)
        val favoriteCount = items.count { it.favorite }
        if (favoriteCount <= 0) return clipsText
        val favoritesText = context.resources.getQuantityString(
            R.plurals.data_count_favorites,
            favoriteCount,
            favoriteCount,
        )
        return context.getString(R.string.data_clipboard_with_favorites, clipsText, favoritesText)
    }

    fun clipboardMeta(context: Context, entry: ClipboardEntry): String {
        val charCount = GraphemeText.clusterCount(entry.text)
        val charCountText = context.resources.getQuantityString(
            R.plurals.data_clipboard_char_count,
            charCount,
            charCount,
        )
        val timeText = formatTimestamp(context, entry.timestamp)
        return if (timeText.isEmpty()) {
            charCountText
        } else {
            context.getString(R.string.data_clipboard_meta_format, timeText, charCountText)
        }
    }

    fun formatTimestamp(context: Context, timestampMs: Long): String {
        if (timestampMs <= 0L) return ""
        val now = System.currentTimeMillis()
        val diff = now - timestampMs
        if (diff < 60_000L && diff >= 0L) {
            return context.getString(R.string.data_clipboard_time_just_now)
        }
        if (diff < 3_600_000L && diff > 0L) {
            return context.getString(R.string.data_clipboard_time_minutes_ago, (diff / 60_000L).toInt())
        }
        val today = Calendar.getInstance()
        val itemCal = Calendar.getInstance().apply { timeInMillis = timestampMs }
        val sameDay = today.get(Calendar.YEAR) == itemCal.get(Calendar.YEAR) &&
            today.get(Calendar.DAY_OF_YEAR) == itemCal.get(Calendar.DAY_OF_YEAR)
        val pattern = if (sameDay) "HH:mm" else "MM-dd HH:mm"
        val locale = context.resources.configuration.locales[0] ?: Locale.getDefault()
        return SimpleDateFormat(pattern, locale).format(Date(timestampMs))
    }
}
