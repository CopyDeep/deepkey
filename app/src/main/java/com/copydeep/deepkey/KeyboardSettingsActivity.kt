package com.copydeep.deepkey

import android.content.Intent
import android.graphics.Typeface
import android.os.Bundle
import android.view.View
import android.widget.CheckBox
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.core.view.AccessibilityDelegateCompat
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import com.copydeep.deepkey.ime.KeyboardSettingsStore
import com.copydeep.deepkey.keyboard.style.KeyboardEnvironment
import com.copydeep.deepkey.keyboard.style.KeyboardSettings
import com.copydeep.deepkey.keyboard.style.LandscapeStyle
import com.copydeep.deepkey.keyboard.style.MixedLanguage
import com.copydeep.deepkey.keyboard.style.OneHandedMode
import com.copydeep.deepkey.keyboard.style.PortraitStyle
import com.copydeep.deepkey.ui.chrome.AppLocaleActivity
import com.copydeep.deepkey.ui.chrome.IosOptionSheetDialog
import com.copydeep.deepkey.ui.chrome.IosScreenChrome
import kotlin.math.roundToInt

/**
 * Secondary screen for keyboard settings (interaction toggles, portrait and
 * landscape bottom spacing, and key/candidate font sizes).
 */
class KeyboardSettingsActivity : AppLocaleActivity() {

    private lateinit var settingsStore: KeyboardSettingsStore
    private val settingsSyncs = mutableListOf<(KeyboardSettings) -> Unit>()
    private lateinit var resetAllRow: View
    private var isButtonNavigation = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_keyboard_settings)

        IosScreenChrome.bindSubpageTopBar(this, R.string.keyboard_settings_title)
        IosScreenChrome.applySubpageWindowInsets(
            root = findViewById(R.id.subpage_root),
            content = findViewById(R.id.settings_content),
        )

        settingsStore = KeyboardSettingsStore(this)
        isButtonNavigation = KeyboardEnvironment.isButtonNavigation(this)
        resetAllRow = findViewById(R.id.settings_reset_all_row)

        bindInteractionToggles()
        bindTypingAidRows()
        bindAllSettingsSliders()
        resetAllRow.setOnClickListener {
            val current = settingsStore.load()
            if (!IosScreenChrome.hasCustomizedKeyboardSettings(this, current, isButtonNavigation)) {
                return@setOnClickListener
            }
            showManagedDialog {
                IosScreenChrome.showIosConfirmDialog(
                    context = this,
                    titleRes = R.string.settings_reset_all,
                    messageRes = R.string.settings_reset_all_confirm,
                    positiveRes = R.string.settings_reset_all_positive,
                ) {
                    settingsStore.resetKeyboardSettings()
                    syncSettingsUi()
                    Toast.makeText(this, R.string.settings_reset_all_done, Toast.LENGTH_SHORT).show()
                }
            }
        }
        syncSettingsUi()
    }

    override fun onResume() {
        super.onResume()
        if (isRecreatingForLocale) return
        isButtonNavigation = KeyboardEnvironment.isButtonNavigation(this)
        syncSettingsUi()
    }

    private fun bindInteractionToggles() {
        bindToggleRow(
            rowId = R.id.setting_key_sound_row,
            titleId = R.id.setting_key_sound_title,
            checkId = R.id.setting_key_sound_check,
            read = { it.keySoundEnabled },
            save = { settingsStore.saveKeySoundEnabled(it) },
        )
        bindToggleRow(
            rowId = R.id.setting_haptic_feedback_row,
            titleId = R.id.setting_haptic_feedback_title,
            checkId = R.id.setting_haptic_feedback_check,
            read = { it.hapticFeedbackEnabled },
            save = { settingsStore.saveHapticFeedbackEnabled(it) },
        )
        bindToggleRow(
            rowId = R.id.setting_quick_paste_row,
            titleId = R.id.setting_quick_paste_title,
            checkId = R.id.setting_quick_paste_check,
            read = { it.clipboardCapsuleEnabled },
            save = { settingsStore.saveClipboardCapsuleEnabled(it) },
        )
        bindToggleRow(
            rowId = R.id.setting_fuzzy_pinyin_row,
            titleId = R.id.setting_fuzzy_pinyin_title,
            checkId = R.id.setting_fuzzy_pinyin_check,
            read = { it.fuzzyPinyinEnabled },
            save = { settingsStore.saveFuzzyPinyinEnabled(it) },
        )
        bindToggleRow(
            rowId = R.id.setting_pinyin_correction_row,
            titleId = R.id.setting_pinyin_correction_title,
            checkId = R.id.setting_pinyin_correction_check,
            read = { it.pinyinCorrectionEnabled },
            save = { settingsStore.savePinyinCorrectionEnabled(it) },
        )
        bindToggleRow(
            rowId = R.id.setting_autocorrect_row,
            titleId = R.id.setting_autocorrect_title,
            checkId = R.id.setting_autocorrect_check,
            read = { it.autoCorrectionEnabled },
            save = { settingsStore.saveAutoCorrectionEnabled(it) },
        )
        bindToggleRow(
            rowId = R.id.setting_smart_punctuation_row,
            titleId = R.id.setting_smart_punctuation_title,
            checkId = R.id.setting_smart_punctuation_check,
            read = { it.smartPunctuationEnabled },
            save = { settingsStore.saveSmartPunctuationEnabled(it) },
        )
        bindToggleRow(
            rowId = R.id.setting_period_shortcut_row,
            titleId = R.id.setting_period_shortcut_title,
            checkId = R.id.setting_period_shortcut_check,
            read = { it.periodShortcutEnabled },
            save = { settingsStore.savePeriodShortcutEnabled(it) },
        )
        bindToggleRow(
            rowId = R.id.setting_slide_to_type_row,
            titleId = R.id.setting_slide_to_type_title,
            checkId = R.id.setting_slide_to_type_check,
            read = { it.slideToTypeEnabled },
            save = { settingsStore.saveSlideToTypeEnabled(it) },
        )
    }

    private fun bindTypingAidRows() {
        val textReplacementRow = findViewById<View>(R.id.setting_text_replacement_row)
        val textReplacementValue = findViewById<TextView>(R.id.setting_text_replacement_value)
        textReplacementRow.setOnClickListener {
            startActivity(Intent(this, TextReplacementActivity::class.java))
        }
        settingsSyncs += {
            textReplacementValue.text = getString(
                R.string.setting_text_replacement_value,
                settingsStore.loadTextReplacements().size,
            )
        }

        val englishAidsRow = findViewById<View>(R.id.setting_english_aids_row)
        val englishAidsValue = findViewById<TextView>(R.id.setting_english_aids_value)
        val englishAidsCount = { settings: KeyboardSettings ->
            listOf(
                settings.predictiveTextEnabled,
                settings.inlinePredictionsEnabled,
                settings.spellCheckEnabled,
                settings.autoCapitalizationEnabled,
                settings.characterPreviewEnabled,
                settings.capsLockEnabled,
                settings.deleteSlideToTypeByWordEnabled,
                settings.pinyinEnglishSecondaryEnabled,
            ).count { it }
        }
        settingsSyncs += {
            englishAidsValue.text = getString(
                R.string.setting_english_aids_value,
                englishAidsCount(it),
            )
        }
        englishAidsRow.setOnClickListener {
            fun option(
                titleRes: Int,
                subtitleRes: Int,
                read: (KeyboardSettings) -> Boolean,
                save: (Boolean) -> Unit,
            ): IosOptionSheetDialog.OptionSpec = IosOptionSheetDialog.OptionSpec(
                titleRes = titleRes,
                subtitleRes = subtitleRes,
                isChecked = { read(settingsStore.load()) },
                onClick = { _, sync ->
                    val next = !read(settingsStore.load())
                    save(next)
                    val updated = settingsStore.load()
                    syncSettingsUi()
                    refreshResetAllState(updated)
                    sync()
                },
            )
            IosOptionSheetDialog.show(
                activity = this,
                titleRes = R.string.setting_english_aids_title,
                subtitleRes = R.string.setting_english_aids_sub,
                mode = IosOptionSheetDialog.SelectionMode.MULTI,
                options = listOf(
                    option(
                        R.string.setting_predictive_text_title,
                        R.string.setting_predictive_text_sub,
                        { it.predictiveTextEnabled },
                        settingsStore::savePredictiveTextEnabled,
                    ),
                    option(
                        R.string.setting_inline_predictions_title,
                        R.string.setting_inline_predictions_sub,
                        { it.inlinePredictionsEnabled },
                        settingsStore::saveInlinePredictionsEnabled,
                    ),
                    option(
                        R.string.setting_check_spelling_title,
                        R.string.setting_check_spelling_sub,
                        { it.spellCheckEnabled },
                        settingsStore::saveSpellCheckEnabled,
                    ),
                    option(
                        R.string.setting_auto_capitalization_title,
                        R.string.setting_auto_capitalization_sub,
                        { it.autoCapitalizationEnabled },
                        settingsStore::saveAutoCapitalizationEnabled,
                    ),
                    option(
                        R.string.setting_character_preview_title,
                        R.string.setting_character_preview_sub,
                        { it.characterPreviewEnabled },
                        settingsStore::saveCharacterPreviewEnabled,
                    ),
                    option(
                        R.string.setting_enable_caps_lock_title,
                        R.string.setting_enable_caps_lock_sub,
                        { it.capsLockEnabled },
                        settingsStore::saveCapsLockEnabled,
                    ),
                    option(
                        R.string.setting_delete_slide_word_title,
                        R.string.setting_delete_slide_word_sub,
                        { it.deleteSlideToTypeByWordEnabled },
                        settingsStore::saveDeleteSlideToTypeByWordEnabled,
                    ),
                    option(
                        R.string.setting_pinyin_english_title,
                        R.string.setting_pinyin_english_sub,
                        { it.pinyinEnglishSecondaryEnabled },
                        settingsStore::savePinyinEnglishSecondaryEnabled,
                    ),
                ),
            )
        }

        val oneHandedRow = findViewById<View>(R.id.setting_one_handed_row)
        val oneHandedValue = findViewById<TextView>(R.id.setting_one_handed_value)
        val oneHandedLabel = { mode: OneHandedMode ->
            getString(
                when (mode) {
                    OneHandedMode.OFF -> R.string.one_handed_off
                    OneHandedMode.LEFT -> R.string.one_handed_left
                    OneHandedMode.RIGHT -> R.string.one_handed_right
                },
            )
        }
        settingsSyncs += { oneHandedValue.text = oneHandedLabel(it.oneHandedMode) }
        oneHandedRow.setOnClickListener {
            val next = settingsStore.load().oneHandedMode.next()
            settingsStore.saveOneHandedMode(next)
            val updated = settingsStore.load()
            syncSettingsUi()
            refreshResetAllState(updated)
        }
        val mixedRow = findViewById<View>(R.id.setting_mixed_prediction_row)
        val mixedValue = findViewById<TextView>(R.id.setting_mixed_prediction_value)
        val languageNameRes = { language: MixedLanguage ->
            when (language) {
                MixedLanguage.CHINESE_PINYIN -> R.string.setting_mixed_prediction_zh
                MixedLanguage.SPANISH -> R.string.setting_mixed_prediction_es
                MixedLanguage.FRENCH -> R.string.setting_mixed_prediction_fr
            }
        }
        val mixedLabel = { languages: Set<MixedLanguage> ->
            if (languages.isEmpty()) {
                getString(R.string.setting_mixed_prediction_off)
            } else {
                MixedLanguage.entries.filter { it in languages }
                    .joinToString(" + ") { getString(languageNameRes(it)) }
            }
        }
        settingsSyncs += { mixedValue.text = mixedLabel(it.mixedPredictionLanguages) }
        mixedRow.setOnClickListener {
            val choices = listOf(
                R.string.setting_mixed_prediction_off to emptySet<MixedLanguage>(),
                R.string.setting_mixed_prediction_zh to setOf(MixedLanguage.CHINESE_PINYIN),
                R.string.setting_mixed_prediction_es to setOf(MixedLanguage.SPANISH),
                R.string.setting_mixed_prediction_fr to setOf(MixedLanguage.FRENCH),
                R.string.setting_mixed_prediction_zh_es to
                    setOf(MixedLanguage.CHINESE_PINYIN, MixedLanguage.SPANISH),
                R.string.setting_mixed_prediction_zh_fr to
                    setOf(MixedLanguage.CHINESE_PINYIN, MixedLanguage.FRENCH),
                R.string.setting_mixed_prediction_es_fr to
                    setOf(MixedLanguage.SPANISH, MixedLanguage.FRENCH),
            )
            IosOptionSheetDialog.show(
                activity = this,
                titleRes = R.string.setting_mixed_prediction_title,
                subtitleRes = R.string.setting_mixed_prediction_sub,
                mode = IosOptionSheetDialog.SelectionMode.SINGLE,
                options = choices.map { (titleRes, languages) ->
                    IosOptionSheetDialog.OptionSpec(
                        titleRes = titleRes,
                        isChecked = {
                            settingsStore.load().mixedPredictionLanguages == languages
                        },
                        onClick = { _, sync ->
                            settingsStore.saveMixedPredictionLanguages(languages)
                            val updated = settingsStore.load()
                            syncSettingsUi()
                            refreshResetAllState(updated)
                            sync()
                        },
                    )
                },
            )
        }
    }

    private fun bindToggleRow(
        rowId: Int,
        titleId: Int,
        checkId: Int,
        read: (KeyboardSettings) -> Boolean,
        save: (Boolean) -> Unit,
    ) {
        val row = findViewById<View>(rowId)
        val title = findViewById<TextView>(titleId)
        val check = findViewById<TextView>(checkId)
        var isChecked = false

        fun applyChecked(checked: Boolean) {
            isChecked = checked
            row.isSelected = checked
            title.typeface = if (checked) IosScreenChrome.MEDIUM_TYPEFACE else Typeface.DEFAULT
            title.setTextColor(getColor(if (checked) R.color.ios_accent else R.color.ios_text_primary))
            check.visibility = if (checked) View.VISIBLE else View.INVISIBLE
        }

        ViewCompat.setAccessibilityDelegate(
            row,
            object : AccessibilityDelegateCompat() {
                override fun onInitializeAccessibilityNodeInfo(
                    host: View,
                    info: AccessibilityNodeInfoCompat,
                ) {
                    super.onInitializeAccessibilityNodeInfo(host, info)
                    info.className = CheckBox::class.java.name
                    info.isCheckable = true
                    info.setChecked(
                        if (isChecked) {
                            AccessibilityNodeInfoCompat.CHECKED_STATE_TRUE
                        } else {
                            AccessibilityNodeInfoCompat.CHECKED_STATE_FALSE
                        },
                    )
                }
            },
        )

        val sync: (KeyboardSettings) -> Unit = { settings -> applyChecked(read(settings)) }
        settingsSyncs += sync

        row.setOnClickListener {
            save(!read(settingsStore.load()))
            val updated = settingsStore.load()
            sync(updated)
            refreshResetAllState(updated)
        }
    }

    private fun bindAllSettingsSliders() {
        bindBottomSpacingSlider(
            titleRes = R.string.bottom_spacing_title,
            valueId = R.id.bottom_spacing_value,
            seekBarId = R.id.bottom_spacing_seekbar,
            resetId = R.id.bottom_spacing_reset,
            maxProgress = KeyboardSettings.PORTRAIT_BOTTOM_PROGRESS_MAX,
            autoDefaultPt = { PortraitStyle.autoBottomAreaPt(isButtonNavigation) },
            readOverride = { it.portraitBottomAreaPt },
            toProgress = KeyboardSettings::portraitBottomPtToProgress,
            progressToPt = KeyboardSettings::portraitBottomProgressToPt,
            savePt = { settingsStore.savePortraitBottomAreaPt(it) },
            reset = { settingsStore.resetPortraitBottomAreaPt() },
        )

        bindBottomSpacingSlider(
            titleRes = R.string.landscape_bottom_spacing_title,
            valueId = R.id.landscape_bottom_spacing_value,
            seekBarId = R.id.landscape_bottom_spacing_seekbar,
            resetId = R.id.landscape_bottom_spacing_reset,
            maxProgress = KeyboardSettings.LANDSCAPE_BOTTOM_PROGRESS_MAX,
            autoDefaultPt = { LandscapeStyle.autoBottomAreaPt() },
            readOverride = { it.landscapeBottomAreaPt },
            toProgress = KeyboardSettings::landscapeBottomPtToProgress,
            progressToPt = KeyboardSettings::landscapeBottomProgressToPt,
            savePt = { settingsStore.saveLandscapeBottomAreaPt(it) },
            reset = { settingsStore.resetLandscapeBottomAreaPt() },
        )

        bindFontScaleSlider(
            titleRes = R.string.key_font_scale_title,
            valueId = R.id.key_font_scale_value,
            seekBarId = R.id.key_font_scale_seekbar,
            resetId = R.id.key_font_scale_reset,
            readOverride = { it.keyFontScale },
            saveScale = { settingsStore.saveKeyFontScale(it) },
            reset = { settingsStore.resetKeyFontScale() },
        )

        bindFontScaleSlider(
            titleRes = R.string.en_candidate_font_scale_title,
            valueId = R.id.en_candidate_font_scale_value,
            seekBarId = R.id.en_candidate_font_scale_seekbar,
            resetId = R.id.en_candidate_font_scale_reset,
            readOverride = { it.englishCandidateFontScale },
            saveScale = { settingsStore.saveEnglishCandidateFontScale(it) },
            reset = { settingsStore.resetEnglishCandidateFontScale() },
        )

        bindFontScaleSlider(
            titleRes = R.string.zh_candidate_font_scale_title,
            valueId = R.id.zh_candidate_font_scale_value,
            seekBarId = R.id.zh_candidate_font_scale_seekbar,
            resetId = R.id.zh_candidate_font_scale_reset,
            readOverride = { it.chineseCandidateFontScale },
            saveScale = { settingsStore.saveChineseCandidateFontScale(it) },
            reset = { settingsStore.resetChineseCandidateFontScale() },
        )
    }

    private fun bindBottomSpacingSlider(
        titleRes: Int,
        valueId: Int,
        seekBarId: Int,
        resetId: Int,
        maxProgress: Int,
        autoDefaultPt: () -> Float,
        readOverride: (KeyboardSettings) -> Float?,
        toProgress: (Float) -> Int,
        progressToPt: (Int) -> Int,
        savePt: (Float) -> Unit,
        reset: () -> Unit,
    ) {
        bindSlider(
            titleRes = titleRes,
            valueId = valueId,
            seekBarId = seekBarId,
            resetId = resetId,
            maxProgress = maxProgress,
            readOverride = readOverride,
            isDefault = { it.roundToInt() == autoDefaultPt().roundToInt() },
            toProgress = { override -> toProgress(override ?: autoDefaultPt()) },
            formatLabel = { override ->
                if (override == null) {
                    getString(R.string.bottom_spacing_auto, autoDefaultPt().roundToInt())
                } else {
                    getString(R.string.bottom_spacing_custom, override.roundToInt())
                }
            },
            progressToOverride = { progress ->
                val pt = progressToPt(progress)
                if (pt == autoDefaultPt().roundToInt()) null else pt.toFloat()
            },
            saveOverride = { override ->
                if (override == null) reset() else savePt(override)
            },
            reset = reset,
        )
    }

    private fun bindFontScaleSlider(
        titleRes: Int,
        valueId: Int,
        seekBarId: Int,
        resetId: Int,
        readOverride: (KeyboardSettings) -> Float?,
        saveScale: (Float) -> Unit,
        reset: () -> Unit,
    ) {
        bindSlider(
            titleRes = titleRes,
            valueId = valueId,
            seekBarId = seekBarId,
            resetId = resetId,
            maxProgress = KeyboardSettings.FONT_PROGRESS_MAX,
            readOverride = readOverride,
            isDefault = {
                KeyboardSettings.fontScaleToPercent(it) == KeyboardSettings.DEFAULT_FONT_PERCENT
            },
            toProgress = { override ->
                KeyboardSettings.fontScaleToProgress(override ?: KeyboardSettings.DEFAULT_FONT_SCALE)
            },
            formatLabel = { override ->
                if (override == null) {
                    getString(R.string.font_scale_default, KeyboardSettings.DEFAULT_FONT_PERCENT)
                } else {
                    getString(R.string.font_scale_custom, KeyboardSettings.fontScaleToPercent(override))
                }
            },
            progressToOverride = { progress ->
                val percent = KeyboardSettings.fontProgressToPercent(progress)
                if (percent == KeyboardSettings.DEFAULT_FONT_PERCENT) {
                    null
                } else {
                    KeyboardSettings.fontProgressToScale(progress)
                }
            },
            saveOverride = { override ->
                if (override == null) reset() else saveScale(override)
            },
            reset = reset,
        )
    }

    private fun bindSlider(
        titleRes: Int,
        valueId: Int,
        seekBarId: Int,
        resetId: Int,
        maxProgress: Int,
        readOverride: (KeyboardSettings) -> Float?,
        isDefault: (Float) -> Boolean,
        toProgress: (Float?) -> Int,
        formatLabel: (Float?) -> String,
        progressToOverride: (Int) -> Float?,
        saveOverride: (Float?) -> Unit,
        reset: () -> Unit,
    ) {
        val valueView = findViewById<TextView>(valueId)
        val seekBar = findViewById<SeekBar>(seekBarId)
        val resetAction = findViewById<View>(resetId)
        val titleText = getString(titleRes)
        seekBar.max = maxProgress
        seekBar.contentDescription = titleText
        resetAction.contentDescription = getString(R.string.settings_reset_item_a11y, titleText)

        fun updateLabel(override: Float?) {
            val effective = override?.takeUnless(isDefault)
            resetAction.isEnabled = effective != null
            valueView.text = formatLabel(effective)
        }

        val sync: (KeyboardSettings) -> Unit = { settings ->
            val override = readOverride(settings)?.takeUnless(isDefault)
            seekBar.progress = toProgress(override)
            updateLabel(override)
        }
        settingsSyncs += sync

        var tracking = false
        seekBar.setOnSeekBarChangeListener(
            object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(
                    seekBar: SeekBar,
                    progress: Int,
                    fromUser: Boolean,
                ) {
                    if (!fromUser) return
                    val override = progressToOverride(progress)
                    updateLabel(override)
                    if (!tracking) {
                        saveOverride(override)
                        refreshResetAllState(settingsStore.load())
                    }
                }

                override fun onStartTrackingTouch(seekBar: SeekBar) {
                    tracking = true
                }

                override fun onStopTrackingTouch(seekBar: SeekBar) {
                    tracking = false
                    val override = progressToOverride(seekBar.progress)
                    updateLabel(override)
                    saveOverride(override)
                    refreshResetAllState(settingsStore.load())
                }
            },
        )
        resetAction.setOnClickListener {
            reset()
            val updated = settingsStore.load()
            sync(updated)
            refreshResetAllState(updated)
        }
    }

    private fun syncSettingsUi() {
        val settings = settingsStore.load()
        for (sync in settingsSyncs) {
            sync(settings)
        }
        refreshResetAllState(settings)
    }

    private fun refreshResetAllState(settings: KeyboardSettings) {
        resetAllRow.isEnabled = IosScreenChrome.hasCustomizedKeyboardSettings(
            context = this,
            settings = settings,
            isButtonNavigation = isButtonNavigation,
        )
    }
}
