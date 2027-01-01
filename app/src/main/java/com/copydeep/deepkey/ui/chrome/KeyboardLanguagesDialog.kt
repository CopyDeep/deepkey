package com.copydeep.deepkey.ui.chrome

import android.app.Activity
import android.app.Dialog
import com.copydeep.deepkey.R
import com.copydeep.deepkey.ime.KeyboardSettingsStore
import com.copydeep.deepkey.keyboard.style.ChineseLayout

/**
 * Grouped modal sheet for built-in keyboard options:
 * - English QWERTY is always enabled so passwords, URLs, and Latin input stay available.
 * - Simplified Chinese QWERTY and 9-Key (T9) may be independently enabled (0–2)
 *   and cycled in fixed order with the Globe key.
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
                sectionTitleRes = R.string.keyboards_section_english,
                titleRes = R.string.english_keyboard_title,
                trailingLabelRes = R.string.english_keyboard_always_enabled,
                isChecked = { true },
                isEnabled = { false },
                onClick = { _, _ -> Unit },
            ),
            chineseLayoutOption(
                sectionTitleRes = R.string.keyboards_section_chinese,
                titleRes = R.string.chinese_qwerty_keyboard_title,
                layout = ChineseLayout.QWERTY,
                settingsStore = settingsStore,
                onChanged = onChanged,
            ),
            chineseLayoutOption(
                titleRes = R.string.chinese_t9_keyboard_title,
                layout = ChineseLayout.T9,
                settingsStore = settingsStore,
                onChanged = onChanged,
            ),
        ),
    )

    private fun chineseLayoutOption(
        titleRes: Int,
        layout: ChineseLayout,
        settingsStore: KeyboardSettingsStore,
        onChanged: () -> Unit,
        sectionTitleRes: Int? = null,
    ): IosOptionSheetDialog.OptionSpec = IosOptionSheetDialog.OptionSpec(
        sectionTitleRes = sectionTitleRes,
        titleRes = titleRes,
        isChecked = { layout in settingsStore.load().chineseLayouts },
        onClick = { _, sync ->
            val current = settingsStore.load().chineseLayouts
            val updated = if (layout in current) current - layout else current + layout
            settingsStore.saveChineseLayouts(updated)
            sync()
            onChanged()
        },
    )
}
