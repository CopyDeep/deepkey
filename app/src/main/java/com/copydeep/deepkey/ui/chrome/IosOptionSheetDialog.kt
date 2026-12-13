package com.copydeep.deepkey.ui.chrome

import android.annotation.SuppressLint
import android.app.Activity
import android.app.Dialog
import android.graphics.Typeface
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.TextView
import androidx.annotation.StringRes
import androidx.core.view.AccessibilityDelegateCompat
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import com.copydeep.deepkey.R
import com.copydeep.deepkey.ui.data.dp

/**
 * Shared iOS-styled modal option sheet supporting both single-select
 * ([SelectionMode.SINGLE], RadioButton a11y semantics) and multi-select
 * ([SelectionMode.MULTI], CheckBox a11y semantics) option lists.
 *
 * Used by [AppLanguageDialog], [KeyboardLanguagesDialog], and
 * [KeyboardFeedbackDialog].
 */
internal object IosOptionSheetDialog {

    enum class SelectionMode { SINGLE, MULTI }

    class OptionSpec(
        @param:StringRes val titleRes: Int,
        val isChecked: () -> Boolean,
        val isEnabled: () -> Boolean = { true },
        @param:StringRes val sectionTitleRes: Int? = null,
        @param:StringRes val subtitleRes: Int? = null,
        val onClick: (Dialog, sync: () -> Unit) -> Unit,
    )

    private class OptionViews(
        val row: LinearLayout,
        val title: TextView,
        val check: TextView,
        var checked: Boolean = false,
    )

    @SuppressLint("InflateParams")
    fun show(
        activity: Activity,
        @StringRes titleRes: Int,
        @StringRes subtitleRes: Int,
        mode: SelectionMode,
        options: List<OptionSpec>,
    ): Dialog {
        val view = LayoutInflater.from(activity).inflate(R.layout.dialog_ios_option_sheet, null)
        val container = view.findViewById<LinearLayout>(R.id.option_sheet_options_container)
        val dialog = IosScreenChrome.createIosCardDialog(
            context = activity,
            contentView = view,
            maxWidthDp = 420,
            horizontalMarginDp = 20,
        )
        IosScreenChrome.bindSheetHeader(
            root = view,
            dialog = dialog,
            title = activity.getString(titleRes),
            subtitle = activity.getString(subtitleRes),
        )

        val roleClassName = when (mode) {
            SelectionMode.SINGLE -> RadioButton::class.java.name
            SelectionMode.MULTI -> CheckBox::class.java.name
        }
        val rows = options.mapIndexed { index, spec ->
            spec.sectionTitleRes?.let { headerRes ->
                container.addView(
                    createSectionHeader(
                        activity = activity,
                        titleRes = headerRes,
                        topGap = index > 0,
                    ),
                )
            }
            createOptionRow(
                activity = activity,
                titleRes = spec.titleRes,
                subtitleRes = spec.subtitleRes,
                topGap = index > 0 && spec.sectionTitleRes == null,
                roleClassName = roleClassName,
            ).also { container.addView(it.row) }
        }

        fun sync() {
            for (i in options.indices) {
                applyOptionState(
                    activity = activity,
                    option = rows[i],
                    checked = options[i].isChecked(),
                    enabled = options[i].isEnabled(),
                )
            }
        }

        for (i in options.indices) {
            val spec = options[i]
            rows[i].row.setOnClickListener {
                spec.onClick(dialog, ::sync)
            }
        }

        sync()
        dialog.show()
        return dialog
    }

    private fun createSectionHeader(
        activity: Activity,
        @StringRes titleRes: Int,
        topGap: Boolean,
    ): TextView {
        val dp = activity.resources.displayMetrics.density
        return TextView(activity).apply {
            setText(titleRes)
            textSize = 12f
            typeface = IosScreenChrome.MEDIUM_TYPEFACE
            setTextColor(activity.getColor(R.color.ios_text_secondary))
            setPadding((4 * dp).toInt(), 0, (4 * dp).toInt(), (6 * dp).toInt())
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                if (topGap) topMargin = (14 * dp).toInt()
            }
        }
    }

    private fun createOptionRow(
        activity: Activity,
        @StringRes titleRes: Int,
        @StringRes subtitleRes: Int?,
        topGap: Boolean,
        roleClassName: String,
    ): OptionViews {
        val dp = activity.resources.displayMetrics.density
        val row = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
            isFocusable = true
            minimumHeight = (48 * dp).toInt()
            setPadding((14 * dp).toInt(), (12 * dp).toInt(), (14 * dp).toInt(), (12 * dp).toInt())
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                if (topGap) topMargin = (8 * dp).toInt()
            }
        }

        val textColumn = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                0,
                LinearLayout.LayoutParams.WRAP_CONTENT,
                1f,
            ).apply { marginEnd = (10 * dp).toInt() }
        }
        val title = TextView(activity).apply {
            setText(titleRes)
            textSize = 15f
        }
        textColumn.addView(title)
        if (subtitleRes != null) {
            val subtitle = TextView(activity).apply {
                setText(subtitleRes)
                textSize = 12f
                setTextColor(activity.getColor(R.color.ios_text_secondary))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { topMargin = (2 * dp).toInt() }
            }
            textColumn.addView(subtitle)
        }
        val check = TextView(activity).apply {
            text = "✓"
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            textSize = 16f
            typeface = IosScreenChrome.MEDIUM_TYPEFACE
            setTextColor(activity.getColor(R.color.ios_accent))
        }
        row.addView(textColumn)
        row.addView(check)

        val option = OptionViews(row = row, title = title, check = check)
        ViewCompat.setAccessibilityDelegate(
            row,
            object : AccessibilityDelegateCompat() {
                override fun onInitializeAccessibilityNodeInfo(
                    host: View,
                    info: AccessibilityNodeInfoCompat,
                ) {
                    super.onInitializeAccessibilityNodeInfo(host, info)
                    info.className = roleClassName
                    info.isCheckable = true
                    info.setChecked(
                        if (option.checked) {
                            AccessibilityNodeInfoCompat.CHECKED_STATE_TRUE
                        } else {
                            AccessibilityNodeInfoCompat.CHECKED_STATE_FALSE
                        },
                    )
                }
            },
        )
        return option
    }

    private fun applyOptionState(
        activity: Activity,
        option: OptionViews,
        checked: Boolean,
        enabled: Boolean,
    ) {
        option.checked = checked
        option.row.isSelected = checked
        option.row.isEnabled = enabled
        option.row.alpha = if (enabled) 1f else 0.72f
        option.row.setBackgroundResource(
            if (checked) {
                R.drawable.bg_ios_detail_surface_accent_ripple
            } else {
                R.drawable.bg_ios_detail_surface_ripple
            },
        )
        option.title.typeface = if (checked) IosScreenChrome.MEDIUM_TYPEFACE else Typeface.DEFAULT
        option.title.setTextColor(
            activity.getColor(if (checked) R.color.ios_accent else R.color.ios_text_primary),
        )
        option.check.visibility = if (checked) View.VISIBLE else View.INVISIBLE
    }
}
