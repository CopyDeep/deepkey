package com.copydeep.deepkey

import android.app.Dialog
import android.os.Bundle
import android.view.View
import android.widget.TextView
import android.widget.Toast
import androidx.annotation.IdRes
import androidx.annotation.StringRes
import com.copydeep.deepkey.ime.UserDataManager
import com.copydeep.deepkey.ime.UserDataSummary

/**
 * Secondary screen dedicated to inspecting and resetting on-device personal data
 * (English prediction dictionary, Chinese LevelDB userdb, emoji frequency history,
 * kaomoji frequency history, and local clipboard history).
 */
class PersonalDataActivity : AppLocaleActivity() {

    private lateinit var dataEnglishValue: TextView
    private lateinit var dataChineseValue: TextView
    private lateinit var dataEmojiValue: TextView
    private lateinit var dataKaomojiValue: TextView
    private lateinit var dataClipboardValue: TextView
    private lateinit var dataClearAllRow: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_personal_data)

        IosScreenChrome.bindSubpageTopBar(this, R.string.personal_data_title)
        IosScreenChrome.applySubpageWindowInsets(
            root = findViewById(R.id.subpage_root),
            content = findViewById(R.id.personal_data_content),
        )

        bindViews()
    }

    override fun onResume() {
        super.onResume()
        refreshPersonalDataUi()
    }

    private fun bindViews() {
        dataEnglishValue = findViewById(R.id.data_english_value)
        dataChineseValue = findViewById(R.id.data_chinese_value)
        dataEmojiValue = findViewById(R.id.data_emoji_value)
        dataKaomojiValue = findViewById(R.id.data_kaomoji_value)
        dataClipboardValue = findViewById(R.id.data_clipboard_value)
        dataClearAllRow = findViewById(R.id.data_clear_all_row)

        bindDataRow(
            rowId = R.id.data_english_row,
            showDetail = PersonalDataDetailDialog::showEnglish,
            clearTitleRes = R.string.data_english_clear,
            clearMessageRes = R.string.data_english_confirm,
            clearAction = UserDataManager::clearEnglish,
        )
        bindDataRow(
            rowId = R.id.data_chinese_row,
            showDetail = PersonalDataDetailDialog::showChinese,
            clearTitleRes = R.string.data_chinese_clear,
            clearMessageRes = R.string.data_chinese_confirm,
            clearAction = UserDataManager::clearChinese,
        )
        bindDataRow(
            rowId = R.id.data_emoji_row,
            showDetail = PersonalDataDetailDialog::showEmoji,
            clearTitleRes = R.string.data_emoji_clear,
            clearMessageRes = R.string.data_emoji_confirm,
            clearAction = UserDataManager::clearEmoji,
        )
        bindDataRow(
            rowId = R.id.data_kaomoji_row,
            showDetail = PersonalDataDetailDialog::showKaomoji,
            clearTitleRes = R.string.data_kaomoji_clear,
            clearMessageRes = R.string.data_kaomoji_confirm,
            clearAction = UserDataManager::clearKaomoji,
        )
        bindDataRow(
            rowId = R.id.data_clipboard_row,
            showDetail = PersonalDataDetailDialog::showClipboard,
            clearTitleRes = R.string.data_clipboard_clear,
            clearMessageRes = R.string.data_clipboard_confirm,
            clearAction = UserDataManager::clearClipboard,
        )

        dataClearAllRow.setOnClickListener {
            refreshPersonalDataUi { summary ->
                if (!summary.hasAnyData) return@refreshPersonalDataUi
                showManagedDialog {
                    IosScreenChrome.showIosConfirmDialog(
                        context = this,
                        titleRes = R.string.data_clear_all_title,
                        messageRes = R.string.data_clear_all_confirm,
                    ) {
                        UserDataManager.clearAll(this) { ok ->
                            onClearComplete(ok, R.string.data_clear_all_done)
                        }
                    }
                }
            }
        }
    }

    private fun bindDataRow(
        @IdRes rowId: Int,
        showDetail: (PersonalDataActivity, UserDataSummary, () -> Unit) -> Dialog,
        @StringRes clearTitleRes: Int,
        @StringRes clearMessageRes: Int,
        clearAction: (PersonalDataActivity, (Boolean) -> Unit) -> Unit,
    ) {
        findViewById<View>(rowId).setOnClickListener {
            refreshPersonalDataUi { summary ->
                showManagedDialog {
                    showDetail(this, summary) {
                        showManagedDialog {
                            IosScreenChrome.showIosConfirmDialog(
                                context = this,
                                titleRes = clearTitleRes,
                                messageRes = clearMessageRes,
                            ) {
                                clearAction(this) { ok ->
                                    onClearComplete(ok, R.string.data_dialog_cleared)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    private fun onClearComplete(ok: Boolean, successToastRes: Int) {
        if (isDestroyed || isFinishing) return
        refreshPersonalDataUi()
        val toastRes = if (ok) successToastRes else R.string.data_dialog_clear_failed
        Toast.makeText(this, toastRes, Toast.LENGTH_SHORT).show()
    }

    private fun refreshPersonalDataUi(onReady: ((UserDataSummary) -> Unit)? = null) {
        UserDataManager.inspectAsync(this) { summary ->
            if (isDestroyed || isFinishing) return@inspectAsync
            renderPersonalDataSummary(summary)
            onReady?.invoke(summary)
        }
    }

    private fun renderPersonalDataSummary(summary: UserDataSummary) {
        val empty = getString(R.string.data_empty_badge)

        dataEnglishValue.text = if (summary.english.isEmpty) {
            empty
        } else {
            getString(
                R.string.data_english_summary,
                resources.getQuantityString(
                    R.plurals.data_count_words,
                    summary.english.words.size,
                    summary.english.words.size,
                ),
                resources.getQuantityString(
                    R.plurals.data_count_pairs,
                    summary.english.bigrams.size,
                    summary.english.bigrams.size,
                ),
            )
        }

        dataChineseValue.text = formatChineseSummary(summary) ?: empty

        dataEmojiValue.text = if (summary.emoji.isEmpty()) {
            empty
        } else {
            getString(R.string.data_emoji_summary, summary.emoji.size)
        }

        dataKaomojiValue.text = if (summary.kaomoji.isEmpty()) {
            empty
        } else {
            getString(R.string.data_kaomoji_summary, summary.kaomoji.size)
        }

        dataClipboardValue.text = if (summary.clipboard.isEmpty()) {
            empty
        } else {
            val favoriteCount = summary.clipboard.count { it.favorite }
            if (favoriteCount > 0) {
                resources.getQuantityString(
                    R.plurals.data_clipboard_summary_fixed,
                    summary.clipboard.size,
                    summary.clipboard.size,
                    favoriteCount,
                )
            } else {
                resources.getQuantityString(
                    R.plurals.data_clipboard_summary,
                    summary.clipboard.size,
                    summary.clipboard.size,
                )
            }
        }

        dataClearAllRow.isEnabled = summary.hasAnyData
    }

    private fun formatChineseSummary(summary: UserDataSummary): String? {
        val hasDb = summary.chineseUserDbBytes > 0L
        val predCount = summary.chineseHistory.totalEntries
        if (!hasDb && predCount <= 0) return null
        val predText = if (predCount > 0) {
            resources.getQuantityString(R.plurals.data_count_predictions, predCount, predCount)
        } else {
            null
        }
        return when {
            hasDb && predText != null -> getString(
                R.string.data_chinese_summary_both,
                PersonalDataDetailDialog.formatBytes(summary.chineseUserDbBytes),
                predText,
            )
            hasDb -> getString(
                R.string.data_chinese_summary,
                PersonalDataDetailDialog.formatBytes(summary.chineseUserDbBytes),
            )
            else -> predText
        }
    }
}
