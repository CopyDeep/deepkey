package com.copydeep.deepkey

import android.app.Activity
import android.app.Dialog
import com.copydeep.deepkey.ime.KeyboardSettingsStore

/**
 * Multi-select modal sheet to toggle enabled built-in keyboards
 * (English / Chinese) while ensuring at least one remains active.
 */
internal object KeyboardLanguagesDialog {

    fun show(
        activity: Activity,
        settingsStore: KeyboardSettingsStore,
        onChanged: () -> Unit,
    ): Dialog = IosOptionSheetDialog.show(
        activity = activity,
        titleRes = R.string.keyboards_dialog_title,
        subtitleRes = R.string.keyboards_dialog_subtitle,
        mode = IosOptionSheetDialog.SelectionMode.MULTI,
        options = listOf(
            IosOptionSheetDialog.OptionSpec(
                titleRes = R.string.english_keyboard_title,
                isChecked = { settingsStore.load().englishEnabled },
                isEnabled = { settingsStore.load().chineseEnabled },
                onClick = { _, sync ->
                    val current = settingsStore.load()
                    if (!current.chineseEnabled && current.englishEnabled) return@OptionSpec
                    settingsStore.saveEnglishEnabled(!current.englishEnabled)
                    sync()
                    onChanged()
                },
            ),
            IosOptionSheetDialog.OptionSpec(
                titleRes = R.string.chinese_keyboard_title,
                isChecked = { settingsStore.load().chineseEnabled },
                isEnabled = { settingsStore.load().englishEnabled },
                onClick = { _, sync ->
                    val current = settingsStore.load()
                    if (!current.englishEnabled && current.chineseEnabled) return@OptionSpec
                    settingsStore.saveChineseEnabled(!current.chineseEnabled)
                    sync()
                    onChanged()
                },
            ),
        ),
    )
}
