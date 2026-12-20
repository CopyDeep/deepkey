package com.copydeep.deepkey

import android.app.Dialog
import android.content.Intent
import android.os.Bundle
import android.text.InputFilter
import android.view.LayoutInflater
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.copydeep.deepkey.ime.KeyboardSettingsStore
import com.copydeep.deepkey.ime.TextReplacement
import com.copydeep.deepkey.ime.TextReplacementEngine
import com.copydeep.deepkey.ui.chrome.AppLocaleActivity
import com.copydeep.deepkey.ui.chrome.IosScreenChrome

/**
 * iOS-style Text Replacement manager (Settings > General > Keyboard > Text
 * Replacement): tap a row to edit, long-press to delete, or add a new
 * shortcut/phrase pair. Stored only in local SharedPreferences.
 */
class TextReplacementActivity : AppLocaleActivity() {

    private lateinit var settingsStore: KeyboardSettingsStore
    private lateinit var listContainer: LinearLayout
    private lateinit var emptyView: TextView
    private var editorDialog: Dialog? = null

    private companion object {
        const val REQUEST_EXPORT = 4101
        const val REQUEST_IMPORT = 4102
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_text_replacement)

        IosScreenChrome.bindSubpageTopBar(this, R.string.text_replacement_title)
        IosScreenChrome.applySubpageWindowInsets(
            root = findViewById(R.id.subpage_root),
            content = findViewById(R.id.text_replacement_content),
        )
        settingsStore = KeyboardSettingsStore(this)
        listContainer = findViewById(R.id.text_replacement_list)
        emptyView = findViewById(R.id.text_replacement_empty)
        findViewById<View>(R.id.text_replacement_add_row).setOnClickListener {
            showEditor(existing = null)
        }
        findViewById<View>(R.id.text_replacement_export_row).setOnClickListener {
            exportShortcuts()
        }
        findViewById<View>(R.id.text_replacement_import_row).setOnClickListener {
            importShortcuts()
        }
    }

    private fun exportShortcuts() {
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "text/tab-separated-values"
            putExtra(Intent.EXTRA_TITLE, "deepkey-text-replacements.tsv")
        }
        startActivityForResult(intent, REQUEST_EXPORT)
    }

    private fun importShortcuts() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "text/*"
        }
        startActivityForResult(intent, REQUEST_IMPORT)
    }

    @Suppress("DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        when (requestCode) {
            REQUEST_EXPORT -> try {
                val entries = settingsStore.loadTextReplacements()
                val stream = contentResolver.openOutputStream(uri)
                    ?: throw IllegalStateException("no output stream")
                stream.bufferedWriter(Charsets.UTF_8).use { writer ->
                    writer.write(TextReplacementEngine.encode(entries))
                }
                Toast.makeText(
                    this,
                    getString(R.string.text_replacement_export_done, entries.size),
                    Toast.LENGTH_SHORT,
                ).show()
            } catch (_: Exception) {
                Toast.makeText(this, R.string.text_replacement_export_failed, Toast.LENGTH_SHORT).show()
            }
            REQUEST_IMPORT -> try {
                val stream = contentResolver.openInputStream(uri)
                    ?: throw IllegalStateException("no input stream")
                val raw = stream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                val incoming = TextReplacementEngine.decode(raw)
                val merged = TextReplacementEngine.sanitize(
                    settingsStore.loadTextReplacements() + incoming,
                )
                settingsStore.saveTextReplacements(merged)
                renderList()
                Toast.makeText(
                    this,
                    getString(R.string.text_replacement_import_done, incoming.size),
                    Toast.LENGTH_SHORT,
                ).show()
            } catch (_: Exception) {
                Toast.makeText(this, R.string.text_replacement_import_failed, Toast.LENGTH_SHORT).show()
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (isRecreatingForLocale) return
        renderList()
    }

    private fun renderList() {
        val entries = settingsStore.loadTextReplacements()
        listContainer.removeAllViews()
        emptyView.visibility = if (entries.isEmpty()) View.VISIBLE else View.GONE
        listContainer.visibility = if (entries.isEmpty()) View.GONE else View.VISIBLE
        val inflater = LayoutInflater.from(this)
        for ((index, entry) in entries.withIndex()) {
            val row = inflater.inflate(R.layout.item_text_replacement_row, listContainer, false)
            row.setBackgroundResource(IosScreenChrome.rowRippleRes(index, entries.size))
            row.findViewById<TextView>(R.id.text_replacement_item_shortcut).text =
                entry.shortcut.ifEmpty { getString(R.string.text_replacement_no_shortcut) }
            row.findViewById<TextView>(R.id.text_replacement_item_phrase).text = entry.phrase
            row.setOnClickListener { showEditor(existing = entry) }
            row.setOnLongClickListener {
                IosScreenChrome.showIosConfirmDialog(
                    context = this,
                    titleRes = R.string.text_replacement_delete_confirm_title,
                    messageRes = R.string.text_replacement_delete_message,
                    positiveRes = R.string.text_replacement_delete_action,
                    onConfirm = {
                        settingsStore.saveTextReplacements(
                            settingsStore.loadTextReplacements().filterNot { it == entry },
                        )
                        renderList()
                    },
                )
                true
            }
            listContainer.addView(row)
        }
    }

    /** Opens the add/edit card dialog. [existing] is null when adding a new entry. */
    private fun showEditor(existing: TextReplacement?) {
        editorDialog?.dismiss()
        val view = LayoutInflater.from(this).inflate(R.layout.dialog_text_replacement, null)
        val dialog = IosScreenChrome.createIosCardDialog(this, view, maxWidthDp = 380, horizontalMarginDp = 20)
        IosScreenChrome.bindSheetHeader(
            root = view,
            dialog = dialog,
            title = getString(
                if (existing == null) R.string.text_replacement_add_title else R.string.text_replacement_edit_title,
            ),
        )
        val shortcutInput = view.findViewById<EditText>(R.id.text_replacement_shortcut_input)
        val phraseInput = view.findViewById<EditText>(R.id.text_replacement_phrase_input)
        shortcutInput.filters = arrayOf(
            InputFilter.LengthFilter(TextReplacementEngine.MAX_SHORTCUT_CODE_POINTS),
        )
        phraseInput.filters = arrayOf(
            InputFilter.LengthFilter(TextReplacementEngine.MAX_PHRASE_CODE_POINTS),
        )
        if (existing != null) {
            shortcutInput.setText(existing.shortcut)
            phraseInput.setText(existing.phrase)
            shortcutInput.setSelection(existing.shortcut.length)
        }
        view.findViewById<View>(R.id.text_replacement_cancel).setOnClickListener { dialog.dismiss() }
        view.findViewById<View>(R.id.text_replacement_save).setOnClickListener {
            val shortcut = shortcutInput.text.toString().trim()
            val phrase = phraseInput.text.toString()
            if (shortcut.isNotEmpty() && !TextReplacementEngine.isValidShortcut(shortcut)) {
                Toast.makeText(this, R.string.text_replacement_invalid_shortcut, Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            if (!TextReplacementEngine.isValidPhrase(phrase)) {
                Toast.makeText(this, R.string.text_replacement_invalid_phrase, Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val entries = settingsStore.loadTextReplacements()
                .filterNot { entry ->
                    if (existing != null) entry == existing
                    else shortcut.isNotEmpty() && entry.shortcut == shortcut
                }
                .toMutableList()
            entries.add(TextReplacement(shortcut, phrase))
            settingsStore.saveTextReplacements(entries)
            dialog.dismiss()
            renderList()
        }
        editorDialog = dialog
        dialog.setOnDismissListener { if (editorDialog === dialog) editorDialog = null }
        dialog.show()
    }
}
