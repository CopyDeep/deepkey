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
import com.copydeep.deepkey.ui.chrome.AppLocaleActivity
import com.copydeep.deepkey.ui.chrome.IosScreenChrome
import com.copydeep.deepkey.ui.data.PersonalDataDetailDialog
import com.copydeep.deepkey.ui.data.PersonalDataFormatter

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
    private var dialogRequestSeq = 0
    private var clearInFlight = false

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
        if (isRecreatingForLocale) return
        refreshPersonalDataUi()
    }

    override fun onPause() {
        // Invalidate any in-flight async dialog open triggered before leaving foreground.
        dialogRequestSeq++
        super.onPause()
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
            if (clearInFlight) return@setOnClickListener
            val requestId = ++dialogRequestSeq
            refreshPersonalDataUi { summary ->
                if (clearInFlight || requestId != dialogRequestSeq || !canShowDialog) return@refreshPersonalDataUi
                if (!summary.hasAnyData) return@refreshPersonalDataUi
                showManagedDialog {
                    IosScreenChrome.showIosConfirmDialog(
                        context = this,
                        titleRes = R.string.data_clear_all_title,
                        messageRes = R.string.data_clear_all_confirm,
                    ) {
                        if (clearInFlight) return@showIosConfirmDialog
                        clearInFlight = true
                        dataClearAllRow.isEnabled = false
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
            if (clearInFlight) return@setOnClickListener
            val requestId = ++dialogRequestSeq
            refreshPersonalDataUi { summary ->
                if (clearInFlight || requestId != dialogRequestSeq || !canShowDialog) return@refreshPersonalDataUi
                showManagedDialog {
                    showDetail(this, summary) {
                        showManagedDialog {
                            IosScreenChrome.showIosConfirmDialog(
                                context = this,
                                titleRes = clearTitleRes,
                                messageRes = clearMessageRes,
                            ) {
                                if (clearInFlight) return@showIosConfirmDialog
                                clearInFlight = true
                                dataClearAllRow.isEnabled = false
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
        clearInFlight = false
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
        dataEnglishValue.text = PersonalDataFormatter.englishSummary(this, summary.english)
        dataChineseValue.text = PersonalDataFormatter.chineseSummary(this, summary)
        dataEmojiValue.text = PersonalDataFormatter.emojiSummary(this, summary.emoji.size)
        dataKaomojiValue.text = PersonalDataFormatter.kaomojiSummary(this, summary.kaomoji.size)
        dataClipboardValue.text = PersonalDataFormatter.clipboardSummary(this, summary.clipboard)
        dataClearAllRow.isEnabled = !clearInFlight && summary.hasAnyData
    }
}
