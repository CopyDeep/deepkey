package com.copydeep.deepkey.ui.chrome

import android.app.Activity
import android.app.Dialog
import com.copydeep.deepkey.R
import com.copydeep.deepkey.ime.KeyboardSettingsStore

/**
 * Multi-select modal sheet to toggle keyboard sound and haptic feedback
 * independently (including turning both off).
 */
internal object KeyboardFeedbackDialog {

    fun show(
        activity: Activity,
        settingsStore: KeyboardSettingsStore,
        onChanged: () -> Unit,
    ): Dialog = IosOptionSheetDialog.show(
        activity = activity,
        titleRes = R.string.keyboard_feedback_dialog_title,
        subtitleRes = R.string.keyboard_feedback_dialog_subtitle,
        mode = IosOptionSheetDialog.SelectionMode.MULTI,
        options = listOf(
            IosOptionSheetDialog.OptionSpec(
                titleRes = R.string.keyboard_feedback_sound_title,
                isChecked = { settingsStore.load().keySoundEnabled },
                onClick = { _, sync ->
                    val current = settingsStore.load()
                    settingsStore.saveKeySoundEnabled(!current.keySoundEnabled)
                    sync()
                    onChanged()
                },
            ),
            IosOptionSheetDialog.OptionSpec(
                titleRes = R.string.keyboard_feedback_haptic_title,
                isChecked = { settingsStore.load().hapticFeedbackEnabled },
                onClick = { _, sync ->
                    val current = settingsStore.load()
                    settingsStore.saveHapticFeedbackEnabled(!current.hapticFeedbackEnabled)
                    sync()
                    onChanged()
                },
            ),
        ),
    )
}
