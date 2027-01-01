package com.copydeep.deepkey.ui.phrase

import android.annotation.SuppressLint
import android.app.Dialog
import android.content.Context
import android.os.Build
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.TextView
import com.copydeep.deepkey.R
import com.copydeep.deepkey.core.model.CustomPhrase
import com.copydeep.deepkey.ime.phrase.CustomPhraseStore
import com.copydeep.deepkey.ui.chrome.IosScreenChrome

/**
 * iOS-styled modal dialog for adding, editing, or deleting a [CustomPhrase].
 */
internal object CustomPhraseEditorDialog {

    @SuppressLint("InflateParams")
    fun show(
        context: Context,
        store: CustomPhraseStore,
        existing: CustomPhrase? = null,
        onRequestDeleteConfirm: (CustomPhrase, onConfirmed: () -> Unit) -> Unit = { _, onConfirmed -> onConfirmed() },
    ): Dialog {
        val view = LayoutInflater.from(context).inflate(R.layout.dialog_custom_phrase_editor, null)
        val phraseInput = view.findViewById<EditText>(R.id.custom_phrase_input_phrase)
        val triggerInput = view.findViewById<EditText>(R.id.custom_phrase_input_trigger)
        val errorView = view.findViewById<TextView>(R.id.custom_phrase_editor_error)
        val deleteButton = view.findViewById<TextView>(R.id.custom_phrase_editor_delete)
        val saveButton = view.findViewById<TextView>(R.id.custom_phrase_editor_save)

        if (existing != null) {
            phraseInput.setText(existing.phrase)
            phraseInput.setSelection(existing.phrase.length)
            triggerInput.setText(existing.trigger)
            triggerInput.setSelection(existing.trigger.length)
            deleteButton.visibility = View.VISIBLE
        } else {
            deleteButton.visibility = View.GONE
        }

        val dialog = IosScreenChrome.createIosCardDialog(
            context = context,
            contentView = view,
            maxWidthDp = 420,
            horizontalMarginDp = 20,
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        } else {
            @Suppress("DEPRECATION")
            dialog.window?.setSoftInputMode(
                WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE or
                    WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE,
            )
        }

        val title = context.getString(
            if (existing == null) R.string.custom_phrase_add_title else R.string.custom_phrase_edit_title,
        )
        IosScreenChrome.bindSheetHeader(root = view, dialog = dialog, title = title)

        fun showError(message: String, focusTarget: View? = null) {
            errorView.text = message
            errorView.visibility = View.VISIBLE
            focusTarget?.requestFocus()
        }

        val clearErrorWatcher = object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                if (errorView.visibility == View.VISIBLE) {
                    errorView.visibility = View.GONE
                }
            }
            override fun afterTextChanged(s: Editable?) = Unit
        }
        phraseInput.addTextChangedListener(clearErrorWatcher)
        triggerInput.addTextChangedListener(clearErrorWatcher)

        fun attemptSave() {
            val rawPhrase = phraseInput.text?.toString().orEmpty()
            val rawTrigger = triggerInput.text?.toString().orEmpty()
            when (val result = store.save(rawTrigger, rawPhrase, editingTrigger = existing?.trigger)) {
                is CustomPhraseStore.SaveResult.Saved -> {
                    dialog.dismiss()
                }
                is CustomPhraseStore.SaveResult.PhraseInvalid -> {
                    val msg = when (result.error) {
                        CustomPhrase.PhraseError.EMPTY ->
                            context.getString(R.string.custom_phrase_error_phrase_empty)
                        CustomPhrase.PhraseError.CONTAINS_LINE_BREAK ->
                            context.getString(R.string.custom_phrase_error_phrase_multiline)
                        CustomPhrase.PhraseError.TOO_LONG ->
                            context.getString(
                                R.string.custom_phrase_error_phrase_too_long,
                                CustomPhrase.MAX_PHRASE_LENGTH,
                            )
                    }
                    showError(msg, phraseInput)
                }
                is CustomPhraseStore.SaveResult.TriggerInvalid -> {
                    val msg = when (result.error) {
                        CustomPhrase.TriggerError.EMPTY ->
                            context.getString(R.string.custom_phrase_error_trigger_empty)
                        CustomPhrase.TriggerError.TOO_SHORT ->
                            context.getString(
                                R.string.custom_phrase_error_trigger_too_short,
                                CustomPhrase.MIN_TRIGGER_LENGTH,
                            )
                        CustomPhrase.TriggerError.TOO_LONG ->
                            context.getString(
                                R.string.custom_phrase_error_trigger_too_long,
                                CustomPhrase.MAX_TRIGGER_LENGTH,
                            )
                        CustomPhrase.TriggerError.INVALID_CHARACTERS ->
                            context.getString(R.string.custom_phrase_error_trigger_chars)
                    }
                    showError(msg, triggerInput)
                }
                CustomPhraseStore.SaveResult.DuplicateTrigger -> {
                    showError(
                        context.getString(R.string.custom_phrase_error_duplicate),
                        triggerInput,
                    )
                }
                CustomPhraseStore.SaveResult.LimitReached -> {
                    showError(
                        context.getString(
                            R.string.custom_phrase_error_limit,
                            CustomPhrase.MAX_ENTRIES,
                        ),
                    )
                }
            }
        }

        saveButton.setOnClickListener { attemptSave() }
        triggerInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                attemptSave()
                true
            } else {
                false
            }
        }

        if (existing != null) {
            deleteButton.setOnClickListener {
                onRequestDeleteConfirm(existing) {
                    store.delete(existing.trigger)
                    if (dialog.isShowing) dialog.dismiss()
                }
            }
        }

        dialog.show()
        phraseInput.requestFocus()
        return dialog
    }
}
