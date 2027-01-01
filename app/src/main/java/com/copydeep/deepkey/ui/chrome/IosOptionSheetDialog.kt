package com.copydeep.deepkey.ui.chrome

import android.annotation.SuppressLint
import android.app.Activity
import android.app.Dialog
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.widget.CheckBox
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.TextView
import androidx.annotation.StringRes
import androidx.core.view.AccessibilityDelegateCompat
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import com.copydeep.deepkey.R

/**
 * Shared iOS 18 inset-grouped modal option sheet supporting both single-select
 * ([SelectionMode.SINGLE], blue vector checkmark, RadioButton a11y semantics)
 * and multi-select ([SelectionMode.MULTI], circular check indicator, CheckBox
 * a11y semantics) option lists.
 *
 * Used by [AppLanguageDialog] and [KeyboardLanguagesDialog].
 */
internal object IosOptionSheetDialog {

    enum class SelectionMode { SINGLE, MULTI }

    class OptionSpec(
        @param:StringRes val titleRes: Int,
        val isChecked: () -> Boolean,
        val isEnabled: () -> Boolean = { true },
        @param:StringRes val sectionTitleRes: Int? = null,
        @param:StringRes val subtitleRes: Int? = null,
        @param:StringRes val trailingLabelRes: Int? = null,
        val onClick: (Dialog, sync: () -> Unit) -> Unit,
    )

    private class SectionGroup(
        @param:StringRes val headerRes: Int?,
        val entries: MutableList<Pair<Int, OptionSpec>>,
    )

    private class OptionViews(
        val row: LinearLayout,
        val indicator: ImageView?,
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

        val groups = groupOptions(options)
        val rows = arrayOfNulls<OptionViews>(options.size)

        groups.forEachIndexed { groupIdx, group ->
            group.headerRes?.let { headerRes ->
                container.addView(
                    createSectionHeader(
                        activity = activity,
                        titleRes = headerRes,
                        topGap = groupIdx > 0,
                    ),
                )
            }
            val card = createGroupCard(
                activity = activity,
                topGap = groupIdx > 0 && group.headerRes == null,
            )
            group.entries.forEachIndexed { itemIdx, (globalIdx, spec) ->
                if (itemIdx > 0) {
                    card.addView(createSheetDivider(activity))
                }
                val optionViews = createOptionRow(
                    activity = activity,
                    spec = spec,
                    mode = mode,
                    rippleRes = sheetRowRippleRes(itemIdx, group.entries.size),
                    roleClassName = roleClassName,
                )
                rows[globalIdx] = optionViews
                card.addView(optionViews.row)
            }
            container.addView(card)
        }

        fun sync() {
            for (i in options.indices) {
                applyOptionState(
                    option = rows[i] ?: continue,
                    mode = mode,
                    checked = options[i].isChecked(),
                    enabled = options[i].isEnabled(),
                )
            }
        }

        for (i in options.indices) {
            val spec = options[i]
            val row = rows[i]?.row ?: continue
            if (spec.isEnabled()) {
                row.setOnClickListener {
                    spec.onClick(dialog, ::sync)
                }
            }
        }

        sync()
        dialog.show()
        return dialog
    }

    private fun groupOptions(options: List<OptionSpec>): List<SectionGroup> {
        val groups = mutableListOf<SectionGroup>()
        for ((index, spec) in options.withIndex()) {
            if (groups.isEmpty() || spec.sectionTitleRes != null) {
                groups += SectionGroup(
                    headerRes = spec.sectionTitleRes,
                    entries = mutableListOf(index to spec),
                )
            } else {
                groups.last().entries += index to spec
            }
        }
        return groups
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
            setPadding((14 * dp).toInt(), 0, (14 * dp).toInt(), (6 * dp).toInt())
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                if (topGap) topMargin = (14 * dp).toInt()
            }
        }
    }

    private fun createGroupCard(
        activity: Activity,
        topGap: Boolean,
    ): LinearLayout {
        val dp = activity.resources.displayMetrics.density
        return LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.bg_ios_detail_surface)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                if (topGap) topMargin = (12 * dp).toInt()
            }
        }
    }

    private fun createSheetDivider(activity: Activity): View {
        val dp = activity.resources.displayMetrics.density
        return View(activity).apply {
            setBackgroundColor(activity.getColor(R.color.ios_sheet_divider))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                1,
            ).apply {
                marginStart = (16 * dp).toInt()
            }
        }
    }

    private fun sheetRowRippleRes(index: Int, total: Int): Int = when {
        total <= 1 -> R.drawable.bg_ios_sheet_card_single_ripple
        index == 0 -> R.drawable.bg_ios_sheet_card_top_ripple
        index == total - 1 -> R.drawable.bg_ios_sheet_card_bottom_ripple
        else -> R.drawable.bg_ios_sheet_card_middle_ripple
    }

    private fun createOptionRow(
        activity: Activity,
        spec: OptionSpec,
        mode: SelectionMode,
        rippleRes: Int,
        roleClassName: String,
    ): OptionViews {
        val dp = activity.resources.displayMetrics.density
        val interactive = spec.isEnabled()
        val row = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = interactive
            isFocusable = interactive
            minimumHeight = (50 * dp).toInt()
            setPadding((16 * dp).toInt(), (13 * dp).toInt(), (16 * dp).toInt(), (13 * dp).toInt())
            if (interactive) {
                setBackgroundResource(rippleRes)
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            )
        }

        val textColumn = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                0,
                LinearLayout.LayoutParams.WRAP_CONTENT,
                1f,
            ).apply { marginEnd = (12 * dp).toInt() }
        }
        val title = TextView(activity).apply {
            setText(spec.titleRes)
            textSize = 15f
            setTextColor(activity.getColor(R.color.ios_text_primary))
        }
        textColumn.addView(title)
        if (spec.subtitleRes != null) {
            val subtitle = TextView(activity).apply {
                setText(spec.subtitleRes)
                textSize = 12f
                setTextColor(activity.getColor(R.color.ios_text_secondary))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { topMargin = (2 * dp).toInt() }
            }
            textColumn.addView(subtitle)
        }
        row.addView(textColumn)

        val indicator: ImageView?
        if (spec.trailingLabelRes != null) {
            indicator = null
            row.addView(
                TextView(activity).apply {
                    setText(spec.trailingLabelRes)
                    textSize = 14f
                    setTextColor(activity.getColor(R.color.ios_text_secondary))
                },
            )
        } else {
            val iconSizePx = when (mode) {
                SelectionMode.MULTI -> (22 * dp).toInt()
                SelectionMode.SINGLE -> (20 * dp).toInt()
            }
            indicator = ImageView(activity).apply {
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                scaleType = ImageView.ScaleType.CENTER_INSIDE
                layoutParams = LinearLayout.LayoutParams(iconSizePx, iconSizePx)
                if (mode == SelectionMode.SINGLE) {
                    setImageResource(R.drawable.ic_ios_checkmark)
                }
            }
            row.addView(indicator)
        }

        val option = OptionViews(row = row, indicator = indicator)
        if (interactive) {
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
        }
        return option
    }

    private fun applyOptionState(
        option: OptionViews,
        mode: SelectionMode,
        checked: Boolean,
        enabled: Boolean,
    ) {
        option.checked = checked
        option.row.isSelected = checked
        option.row.isEnabled = enabled
        val indicator = option.indicator ?: return
        when (mode) {
            SelectionMode.MULTI -> {
                indicator.setImageResource(
                    if (checked) R.drawable.ic_ios_toggle_on else R.drawable.ic_ios_toggle_off,
                )
                indicator.visibility = View.VISIBLE
            }
            SelectionMode.SINGLE -> {
                indicator.visibility = if (checked) View.VISIBLE else View.INVISIBLE
            }
        }
    }
}
