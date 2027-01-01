package com.copydeep.deepkey

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.CheckBox
import android.widget.ImageView
import android.widget.SeekBar
import android.widget.TextView
import androidx.core.view.AccessibilityDelegateCompat
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import com.copydeep.deepkey.ime.KeyboardSettingsStore
import com.copydeep.deepkey.keyboard.style.KeyboardEnvironment
import com.copydeep.deepkey.keyboard.style.KeyboardSettings
import com.copydeep.deepkey.keyboard.style.LandscapeStyle
import com.copydeep.deepkey.keyboard.style.PercentScaleSpec
import com.copydeep.deepkey.keyboard.style.PortraitStyle
import com.copydeep.deepkey.ui.chrome.AppLocaleActivity
import com.copydeep.deepkey.ui.chrome.IosScreenChrome
import kotlin.math.roundToInt

/**
 * Secondary screen for keyboard preferences (interaction toggles, Pinyin input,
 * custom phrases entry, portrait key height, bottom spacing, and font sizes).
 */
class KeyboardSettingsActivity : AppLocaleActivity() {

    private lateinit var settingsStore: KeyboardSettingsStore
    private val settingsSyncs = mutableListOf<(KeyboardSettings) -> Unit>()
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

        bindInteractionToggles()
        findViewById<View>(R.id.setting_custom_phrases_row).setOnClickListener {
            startActivity(Intent(this, CustomPhrasesActivity::class.java))
        }
        bindAllSettingsSliders()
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
            checkId = R.id.setting_key_sound_check,
            read = { it.keySoundEnabled },
            save = { settingsStore.saveKeySoundEnabled(it) },
        )
        bindToggleRow(
            rowId = R.id.setting_haptic_feedback_row,
            checkId = R.id.setting_haptic_feedback_check,
            read = { it.hapticFeedbackEnabled },
            save = { settingsStore.saveHapticFeedbackEnabled(it) },
        )
        bindToggleRow(
            rowId = R.id.setting_quick_paste_row,
            checkId = R.id.setting_quick_paste_check,
            read = { it.clipboardCapsuleEnabled },
            save = { settingsStore.saveClipboardCapsuleEnabled(it) },
        )
        bindToggleRow(
            rowId = R.id.setting_fuzzy_pinyin_row,
            checkId = R.id.setting_fuzzy_pinyin_check,
            read = { it.fuzzyPinyinEnabled },
            save = { settingsStore.saveFuzzyPinyinEnabled(it) },
        )
        bindToggleRow(
            rowId = R.id.setting_pinyin_correction_row,
            checkId = R.id.setting_pinyin_correction_check,
            read = { it.pinyinCorrectionEnabled },
            save = { settingsStore.savePinyinCorrectionEnabled(it) },
        )
        bindToggleRow(
            rowId = R.id.setting_mixed_english_row,
            checkId = R.id.setting_mixed_english_check,
            read = { it.mixedEnglishEnabled },
            save = { settingsStore.saveMixedEnglishEnabled(it) },
        )
    }

    private fun bindToggleRow(
        rowId: Int,
        checkId: Int,
        read: (KeyboardSettings) -> Boolean,
        save: (Boolean) -> Unit,
    ) {
        val row = findViewById<View>(rowId)
        val check = findViewById<ImageView>(checkId)
        var isChecked = false

        fun applyChecked(checked: Boolean) {
            isChecked = checked
            row.isSelected = checked
            check.setImageResource(
                if (checked) R.drawable.ic_ios_toggle_on else R.drawable.ic_ios_toggle_off,
            )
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
            sync(settingsStore.load())
        }
    }

    private fun bindAllSettingsSliders() {
        bindPercentScaleSlider(
            titleRes = R.string.portrait_key_height_title,
            subtitleRes = R.string.portrait_key_height_sub,
            valueId = R.id.portrait_key_height_value,
            seekBarId = R.id.portrait_key_height_seekbar,
            resetId = R.id.portrait_key_height_reset,
            spec = KeyboardSettings.PORTRAIT_KEY_HEIGHT_SCALE_SPEC,
            readOverride = { it.portraitKeyHeightScale },
            saveScale = { settingsStore.savePortraitKeyHeightScale(it) },
            reset = { settingsStore.resetPortraitKeyHeightScale() },
        )

        bindBottomSpacingSlider(
            titleRes = R.string.portrait_bottom_spacing_title,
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

        bindPercentScaleSlider(
            titleRes = R.string.key_font_scale_title,
            valueId = R.id.key_font_scale_value,
            seekBarId = R.id.key_font_scale_seekbar,
            resetId = R.id.key_font_scale_reset,
            spec = KeyboardSettings.FONT_SCALE_SPEC,
            readOverride = { it.keyFontScale },
            saveScale = { settingsStore.saveKeyFontScale(it) },
            reset = { settingsStore.resetKeyFontScale() },
        )

        bindPercentScaleSlider(
            titleRes = R.string.en_candidate_font_scale_title,
            valueId = R.id.en_candidate_font_scale_value,
            seekBarId = R.id.en_candidate_font_scale_seekbar,
            resetId = R.id.en_candidate_font_scale_reset,
            spec = KeyboardSettings.FONT_SCALE_SPEC,
            readOverride = { it.englishCandidateFontScale },
            saveScale = { settingsStore.saveEnglishCandidateFontScale(it) },
            reset = { settingsStore.resetEnglishCandidateFontScale() },
        )

        bindPercentScaleSlider(
            titleRes = R.string.zh_candidate_font_scale_title,
            valueId = R.id.zh_candidate_font_scale_value,
            seekBarId = R.id.zh_candidate_font_scale_seekbar,
            resetId = R.id.zh_candidate_font_scale_reset,
            spec = KeyboardSettings.FONT_SCALE_SPEC,
            readOverride = { it.chineseCandidateFontScale },
            saveScale = { settingsStore.saveChineseCandidateFontScale(it) },
            reset = { settingsStore.resetChineseCandidateFontScale() },
        )
    }

    private fun bindBottomSpacingSlider(
        titleRes: Int,
        subtitleRes: Int? = null,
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
            subtitleRes = subtitleRes,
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

    private fun bindPercentScaleSlider(
        titleRes: Int,
        subtitleRes: Int? = null,
        valueId: Int,
        seekBarId: Int,
        resetId: Int,
        spec: PercentScaleSpec,
        readOverride: (KeyboardSettings) -> Float?,
        saveScale: (Float) -> Unit,
        reset: () -> Unit,
    ) {
        bindSlider(
            titleRes = titleRes,
            subtitleRes = subtitleRes,
            valueId = valueId,
            seekBarId = seekBarId,
            resetId = resetId,
            maxProgress = spec.progressMax,
            readOverride = readOverride,
            isDefault = { spec.scaleToPercent(it) == spec.defaultPercent },
            toProgress = { override -> spec.scaleToProgress(override ?: spec.defaultScale) },
            formatLabel = { override ->
                if (override == null) {
                    getString(R.string.font_scale_default, spec.defaultPercent)
                } else {
                    getString(R.string.font_scale_custom, spec.scaleToPercent(override))
                }
            },
            progressToOverride = { progress ->
                val percent = spec.progressToPercent(progress)
                if (percent == spec.defaultPercent) null else spec.progressToScale(progress)
            },
            saveOverride = { override ->
                if (override == null) reset() else saveScale(override)
            },
            reset = reset,
        )
    }

    private fun bindSlider(
        titleRes: Int,
        subtitleRes: Int? = null,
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
        val baseTitle = getString(titleRes)
        val a11yLabel = if (subtitleRes != null) {
            "$baseTitle · ${getString(subtitleRes)}"
        } else {
            baseTitle
        }
        seekBar.max = maxProgress
        seekBar.contentDescription = a11yLabel
        resetAction.contentDescription = getString(R.string.settings_reset_item_a11y, a11yLabel)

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
                }
            },
        )
        resetAction.setOnClickListener {
            reset()
            sync(settingsStore.load())
        }
    }

    private fun syncSettingsUi() {
        val settings = settingsStore.load()
        for (sync in settingsSyncs) {
            sync(settings)
        }
    }
}
