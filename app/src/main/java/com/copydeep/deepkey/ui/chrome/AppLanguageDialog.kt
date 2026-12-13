package com.copydeep.deepkey.ui.chrome

import android.app.Activity
import android.app.Dialog
import com.copydeep.deepkey.R

/**
 * Displays an iOS-styled modal selection sheet allowing the user to keep the
 * app UI aligned with the system language or override it explicitly.
 */
internal object AppLanguageDialog {

    private val OPTIONS = listOf(
        AppLanguage.FOLLOW_SYSTEM,
        AppLanguage.CHINESE,
        AppLanguage.ENGLISH,
    )

    fun show(
        activity: Activity,
        onLanguageApplied: (() -> Unit)? = null,
    ): Dialog {
        val current = AppLanguageManager.getSelected(activity)
        return IosOptionSheetDialog.show(
            activity = activity,
            titleRes = R.string.app_language_dialog_title,
            subtitleRes = R.string.app_language_dialog_subtitle,
            mode = IosOptionSheetDialog.SelectionMode.SINGLE,
            options = OPTIONS.map { option ->
                IosOptionSheetDialog.OptionSpec(
                    titleRes = option.titleRes,
                    isChecked = { option == current },
                    onClick = { dialog, _ ->
                        dialog.dismiss()
                        AppLanguageManager.setSelected(activity, option, onLanguageApplied)
                    },
                )
            },
        )
    }
}
