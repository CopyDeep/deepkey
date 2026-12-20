package com.copydeep.deepkey.ime

import android.content.Context
import android.content.SharedPreferences
import com.copydeep.deepkey.keyboard.style.ChineseLayout
import com.copydeep.deepkey.keyboard.style.FeedbackSettings
import com.copydeep.deepkey.keyboard.style.KeyboardSettings
import com.copydeep.deepkey.keyboard.style.MixedLanguage
import com.copydeep.deepkey.keyboard.style.OneHandedMode

/**
 * Local-only persistence for [KeyboardSettings]. Shares the `keyboard`
 * SharedPreferences file so preference changes push live to [DeepKeyService].
 */
class KeyboardSettingsStore(context: Context) {

    private val preferences: SharedPreferences =
        StoragePaths.keyboardPreferences(context)

    fun load(): KeyboardSettings = KeyboardSettings(
        chineseLayout = loadChineseLayout(),
        portraitBottomAreaPt = loadOptionalFloat(KEY_PORTRAIT_BOTTOM_PT),
        landscapeBottomAreaPt = loadOptionalFloat(KEY_LANDSCAPE_BOTTOM_PT),
        keyFontScale = loadOptionalFloat(KEY_FONT_SCALE),
        englishCandidateFontScale = loadOptionalFloat(KEY_ENGLISH_CANDIDATE_FONT_SCALE),
        chineseCandidateFontScale = loadOptionalFloat(KEY_CHINESE_CANDIDATE_FONT_SCALE),
        keySoundEnabled = loadBoolean(KEY_SOUND_ENABLED, FeedbackSettings.DEFAULT_KEY_SOUND_ENABLED),
        hapticFeedbackEnabled = loadBoolean(
            KEY_HAPTIC_FEEDBACK_ENABLED,
            FeedbackSettings.DEFAULT_HAPTIC_FEEDBACK_ENABLED,
        ),
        clipboardCapsuleEnabled = loadBoolean(
            KEY_CLIPBOARD_CAPSULE_ENABLED,
            KeyboardSettings.DEFAULT_CLIPBOARD_CAPSULE_ENABLED,
        ),
        fuzzyPinyinEnabled = loadBoolean(
            KEY_FUZZY_PINYIN_ENABLED,
            KeyboardSettings.DEFAULT_FUZZY_PINYIN_ENABLED,
        ),
        pinyinCorrectionEnabled = loadBoolean(
            KEY_PINYIN_CORRECTION_ENABLED,
            KeyboardSettings.DEFAULT_PINYIN_CORRECTION_ENABLED,
        ),
        autoCorrectionEnabled = loadBoolean(
            KEY_AUTO_CORRECTION_ENABLED,
            KeyboardSettings.DEFAULT_AUTO_CORRECTION_ENABLED,
        ),
        smartPunctuationEnabled = loadBoolean(
            KEY_SMART_PUNCTUATION_ENABLED,
            KeyboardSettings.DEFAULT_SMART_PUNCTUATION_ENABLED,
        ),
        periodShortcutEnabled = loadBoolean(
            KEY_PERIOD_SHORTCUT_ENABLED,
            KeyboardSettings.DEFAULT_PERIOD_SHORTCUT_ENABLED,
        ),
        slideToTypeEnabled = loadBoolean(
            KEY_SLIDE_TO_TYPE_ENABLED,
            KeyboardSettings.DEFAULT_SLIDE_TO_TYPE_ENABLED,
        ),
        textReplacementEnabled = loadBoolean(
            KEY_TEXT_REPLACEMENT_ENABLED,
            KeyboardSettings.DEFAULT_TEXT_REPLACEMENT_ENABLED,
        ),
        predictiveTextEnabled = loadBoolean(
            KEY_PREDICTIVE_TEXT_ENABLED,
            KeyboardSettings.DEFAULT_PREDICTIVE_TEXT_ENABLED,
        ),
        inlinePredictionsEnabled = loadBoolean(
            KEY_INLINE_PREDICTIONS_ENABLED,
            KeyboardSettings.DEFAULT_INLINE_PREDICTIONS_ENABLED,
        ),
        spellCheckEnabled = loadBoolean(
            KEY_SPELL_CHECK_ENABLED,
            KeyboardSettings.DEFAULT_SPELL_CHECK_ENABLED,
        ),
        autoCapitalizationEnabled = loadBoolean(
            KEY_AUTO_CAPITALIZATION_ENABLED,
            KeyboardSettings.DEFAULT_AUTO_CAPITALIZATION_ENABLED,
        ),
        characterPreviewEnabled = loadBoolean(
            KEY_CHARACTER_PREVIEW_ENABLED,
            KeyboardSettings.DEFAULT_CHARACTER_PREVIEW_ENABLED,
        ),
        capsLockEnabled = loadBoolean(
            KEY_CAPS_LOCK_ENABLED,
            KeyboardSettings.DEFAULT_CAPS_LOCK_ENABLED,
        ),
        deleteSlideToTypeByWordEnabled = loadBoolean(
            KEY_DELETE_SLIDE_TO_TYPE_BY_WORD_ENABLED,
            KeyboardSettings.DEFAULT_DELETE_SLIDE_TO_TYPE_BY_WORD_ENABLED,
        ),
        pinyinEnglishSecondaryEnabled = loadBoolean(
            KEY_PINYIN_ENGLISH_SECONDARY_ENABLED,
            KeyboardSettings.DEFAULT_PINYIN_ENGLISH_SECONDARY_ENABLED,
        ),
        oneHandedMode = parseOneHandedMode(
            runCatching { preferences.getString(KEY_ONE_HANDED_MODE, null) }.getOrNull(),
        ),
        mixedPredictionLanguages = loadMixedPredictionLanguages(),
    ).sanitized()

    fun saveChineseLayout(layout: ChineseLayout?) {
        preferences.edit()
            .putString(KEY_CHINESE_LAYOUT, layout?.name ?: VALUE_CHINESE_NONE)
            .putBoolean(KEY_CHINESE_ENABLED, layout != null)
            .apply()
    }

    fun resetLanguageSettings() {
        preferences.edit().apply {
            for (key in LANGUAGE_KEYS) remove(key)
            remove(LEGACY_KEY_ENGLISH_ENABLED)
        }.apply()
    }

    /** Resets all feedback, feature, spacing, and typography settings to defaults, keeping keyboard layouts intact. */
    fun resetKeyboardSettings() {
        preferences.edit().apply {
            for (key in APPEARANCE_KEYS) remove(key)
            for (key in FEEDBACK_KEYS) remove(key)
            for (key in FEATURE_KEYS) remove(key)
            for (key in LEGACY_KEYS) remove(key)
        }.apply()
    }

    fun savePortraitBottomAreaPt(pt: Float) {
        if (!pt.isFinite()) return
        saveFloat(KEY_PORTRAIT_BOTTOM_PT, KeyboardSettings.clampPortraitBottomPt(pt))
    }

    fun resetPortraitBottomAreaPt() = removeKey(KEY_PORTRAIT_BOTTOM_PT)

    fun saveLandscapeBottomAreaPt(pt: Float) {
        if (!pt.isFinite()) return
        saveFloat(KEY_LANDSCAPE_BOTTOM_PT, KeyboardSettings.clampLandscapeBottomPt(pt))
    }

    fun resetLandscapeBottomAreaPt() = removeKey(KEY_LANDSCAPE_BOTTOM_PT)

    fun saveKeyFontScale(scale: Float) {
        if (!scale.isFinite()) return
        saveFloat(KEY_FONT_SCALE, KeyboardSettings.clampFontScale(scale))
    }

    fun resetKeyFontScale() = removeKey(KEY_FONT_SCALE)

    fun saveEnglishCandidateFontScale(scale: Float) {
        if (!scale.isFinite()) return
        saveFloat(KEY_ENGLISH_CANDIDATE_FONT_SCALE, KeyboardSettings.clampFontScale(scale))
    }

    fun resetEnglishCandidateFontScale() = removeKey(KEY_ENGLISH_CANDIDATE_FONT_SCALE)

    fun saveChineseCandidateFontScale(scale: Float) {
        if (!scale.isFinite()) return
        saveFloat(KEY_CHINESE_CANDIDATE_FONT_SCALE, KeyboardSettings.clampFontScale(scale))
    }

    fun resetChineseCandidateFontScale() = removeKey(KEY_CHINESE_CANDIDATE_FONT_SCALE)

    fun saveKeySoundEnabled(enabled: Boolean) {
        saveBoolean(KEY_SOUND_ENABLED, enabled)
    }

    fun saveHapticFeedbackEnabled(enabled: Boolean) {
        saveBoolean(KEY_HAPTIC_FEEDBACK_ENABLED, enabled)
    }

    fun saveClipboardCapsuleEnabled(enabled: Boolean) {
        saveBoolean(KEY_CLIPBOARD_CAPSULE_ENABLED, enabled)
    }

    fun saveFuzzyPinyinEnabled(enabled: Boolean) {
        saveBoolean(KEY_FUZZY_PINYIN_ENABLED, enabled)
    }

    fun savePinyinCorrectionEnabled(enabled: Boolean) {
        saveBoolean(KEY_PINYIN_CORRECTION_ENABLED, enabled)
    }

    fun saveAutoCorrectionEnabled(enabled: Boolean) {
        saveBoolean(KEY_AUTO_CORRECTION_ENABLED, enabled)
    }

    fun saveSmartPunctuationEnabled(enabled: Boolean) {
        saveBoolean(KEY_SMART_PUNCTUATION_ENABLED, enabled)
    }

    fun savePeriodShortcutEnabled(enabled: Boolean) {
        saveBoolean(KEY_PERIOD_SHORTCUT_ENABLED, enabled)
    }

    fun saveSlideToTypeEnabled(enabled: Boolean) {
        saveBoolean(KEY_SLIDE_TO_TYPE_ENABLED, enabled)
    }

    fun saveTextReplacementEnabled(enabled: Boolean) {
        saveBoolean(KEY_TEXT_REPLACEMENT_ENABLED, enabled)
    }

    fun savePredictiveTextEnabled(enabled: Boolean) {
        saveBoolean(KEY_PREDICTIVE_TEXT_ENABLED, enabled)
    }

    fun saveInlinePredictionsEnabled(enabled: Boolean) {
        saveBoolean(KEY_INLINE_PREDICTIONS_ENABLED, enabled)
    }

    fun saveSpellCheckEnabled(enabled: Boolean) {
        saveBoolean(KEY_SPELL_CHECK_ENABLED, enabled)
    }

    fun saveAutoCapitalizationEnabled(enabled: Boolean) {
        saveBoolean(KEY_AUTO_CAPITALIZATION_ENABLED, enabled)
    }

    fun saveCharacterPreviewEnabled(enabled: Boolean) {
        saveBoolean(KEY_CHARACTER_PREVIEW_ENABLED, enabled)
    }

    fun saveCapsLockEnabled(enabled: Boolean) {
        saveBoolean(KEY_CAPS_LOCK_ENABLED, enabled)
    }

    fun saveDeleteSlideToTypeByWordEnabled(enabled: Boolean) {
        saveBoolean(KEY_DELETE_SLIDE_TO_TYPE_BY_WORD_ENABLED, enabled)
    }

    fun savePinyinEnglishSecondaryEnabled(enabled: Boolean) {
        saveBoolean(KEY_PINYIN_ENGLISH_SECONDARY_ENABLED, enabled)
    }

    fun saveOneHandedMode(mode: OneHandedMode) {
        preferences.edit().putString(KEY_ONE_HANDED_MODE, mode.name).apply()
    }

    fun saveMixedPredictionLanguages(languages: Set<MixedLanguage>) {
        preferences.edit()
            .putStringSet(
                KEY_MIXED_PREDICTION_LANGUAGES,
                MixedLanguage.entries.filter { it in languages }.take(2).map { it.name }.toSet(),
            )
            .apply()
    }

    private fun loadMixedPredictionLanguages(): Set<MixedLanguage> {
        val stored = runCatching {
            preferences.getStringSet(KEY_MIXED_PREDICTION_LANGUAGES, emptySet())
        }.getOrNull().orEmpty()
        return MixedLanguage.entries.filter { it.name in stored }.take(2).toSet()
    }

    fun loadTextReplacements(): List<TextReplacement> =
        TextReplacementEngine.decode(
            runCatching { preferences.getString(KEY_TEXT_REPLACEMENTS, null) }.getOrNull(),
        )

    fun saveTextReplacements(entries: List<TextReplacement>) {
        preferences.edit()
            .putString(KEY_TEXT_REPLACEMENTS, TextReplacementEngine.encode(entries))
            .apply()
    }

    fun registerListener(listener: SharedPreferences.OnSharedPreferenceChangeListener) {
        preferences.registerOnSharedPreferenceChangeListener(listener)
    }

    fun unregisterListener(listener: SharedPreferences.OnSharedPreferenceChangeListener) {
        preferences.unregisterOnSharedPreferenceChangeListener(listener)
    }

    private fun loadChineseLayout(): ChineseLayout? {
        if (preferences.contains(KEY_CHINESE_LAYOUT)) {
            return parseChineseLayout(
                runCatching { preferences.getString(KEY_CHINESE_LAYOUT, null) }.getOrNull(),
            )
        }
        // Migrate legacy v1.1.x preference: chinese_enabled=true -> QWERTY, false -> off.
        val legacyEnabled = loadBoolean(KEY_CHINESE_ENABLED, true)
        return if (legacyEnabled) ChineseLayout.QWERTY else null
    }

    private fun loadBoolean(key: String, default: Boolean): Boolean =
        runCatching { preferences.getBoolean(key, default) }.getOrDefault(default)

    private fun loadOptionalFloat(key: String): Float? {
        if (!preferences.contains(key)) return null
        val value = runCatching { preferences.getFloat(key, Float.NaN) }.getOrDefault(Float.NaN)
        return value.takeIf { it.isFinite() && it >= 0f }
    }

    private fun saveFloat(key: String, value: Float) {
        preferences.edit().putFloat(key, value).apply()
    }

    private fun saveBoolean(key: String, value: Boolean) {
        preferences.edit().putBoolean(key, value).apply()
    }

    private fun removeKey(key: String) {
        preferences.edit().remove(key).apply()
    }

    companion object {
        private const val LEGACY_KEY_ENGLISH_ENABLED = "english_enabled"
        const val KEY_CHINESE_ENABLED = "chinese_enabled"
        const val KEY_CHINESE_LAYOUT = "chinese_layout"
        const val VALUE_CHINESE_NONE = "NONE"
        const val KEY_PORTRAIT_BOTTOM_PT = "portrait_bottom_area_pt"
        const val KEY_LANDSCAPE_BOTTOM_PT = "landscape_bottom_area_pt"
        private const val LEGACY_KEY_PORTRAIT_BOTTOM_DP = "portrait_bottom_area_dp"
        const val KEY_FONT_SCALE = "key_font_scale"
        const val KEY_ENGLISH_CANDIDATE_FONT_SCALE = "english_candidate_font_scale"
        const val KEY_CHINESE_CANDIDATE_FONT_SCALE = "chinese_candidate_font_scale"
        const val KEY_SOUND_ENABLED = "key_sound_enabled"
        const val KEY_HAPTIC_FEEDBACK_ENABLED = "haptic_feedback_enabled"
        const val KEY_CLIPBOARD_CAPSULE_ENABLED = "clipboard_capsule_enabled"
        const val KEY_FUZZY_PINYIN_ENABLED = "fuzzy_pinyin_enabled"
        const val KEY_PINYIN_CORRECTION_ENABLED = "pinyin_correction_enabled"
        const val KEY_AUTO_CORRECTION_ENABLED = "auto_correction_enabled"
        const val KEY_SMART_PUNCTUATION_ENABLED = "smart_punctuation_enabled"
        const val KEY_PERIOD_SHORTCUT_ENABLED = "period_shortcut_enabled"
        const val KEY_SLIDE_TO_TYPE_ENABLED = "slide_to_type_enabled"
        const val KEY_TEXT_REPLACEMENT_ENABLED = "text_replacement_enabled"
        const val KEY_PREDICTIVE_TEXT_ENABLED = "predictive_text_enabled"
        const val KEY_INLINE_PREDICTIONS_ENABLED = "inline_predictions_enabled"
        const val KEY_SPELL_CHECK_ENABLED = "spell_check_enabled"
        const val KEY_AUTO_CAPITALIZATION_ENABLED = "auto_capitalization_enabled"
        const val KEY_CHARACTER_PREVIEW_ENABLED = "character_preview_enabled"
        const val KEY_CAPS_LOCK_ENABLED = "caps_lock_enabled"
        const val KEY_DELETE_SLIDE_TO_TYPE_BY_WORD_ENABLED = "delete_slide_to_type_by_word_enabled"
        const val KEY_PINYIN_ENGLISH_SECONDARY_ENABLED = "pinyin_english_secondary_enabled"
        const val KEY_ONE_HANDED_MODE = "one_handed_mode"
        const val KEY_MIXED_PREDICTION_LANGUAGES = "mixed_prediction_languages"
        const val KEY_TEXT_REPLACEMENTS = "text_replacements"

        internal fun parseOneHandedMode(stored: String?): OneHandedMode = when (stored) {
            OneHandedMode.LEFT.name -> OneHandedMode.LEFT
            OneHandedMode.RIGHT.name -> OneHandedMode.RIGHT
            else -> OneHandedMode.OFF
        }

        internal fun parseChineseLayout(stored: String?): ChineseLayout? = when (stored) {
            VALUE_CHINESE_NONE -> null
            ChineseLayout.T9.name -> ChineseLayout.T9
            ChineseLayout.QWERTY.name, null -> ChineseLayout.QWERTY
            else -> ChineseLayout.QWERTY
        }

        private val LEGACY_KEYS = setOf(
            LEGACY_KEY_PORTRAIT_BOTTOM_DP,
            "portrait_trackpad_step_dp",
            "landscape_trackpad_step_dp",
        )

        private val LANGUAGE_KEYS = setOf(
            KEY_CHINESE_ENABLED,
            KEY_CHINESE_LAYOUT,
        )

        private val APPEARANCE_KEYS = setOf(
            KEY_PORTRAIT_BOTTOM_PT,
            KEY_LANDSCAPE_BOTTOM_PT,
            KEY_FONT_SCALE,
            KEY_ENGLISH_CANDIDATE_FONT_SCALE,
            KEY_CHINESE_CANDIDATE_FONT_SCALE,
        )

        private val FEEDBACK_KEYS = setOf(
            KEY_SOUND_ENABLED,
            KEY_HAPTIC_FEEDBACK_ENABLED,
        )

        private val FEATURE_KEYS = setOf(
            KEY_CLIPBOARD_CAPSULE_ENABLED,
            KEY_FUZZY_PINYIN_ENABLED,
            KEY_PINYIN_CORRECTION_ENABLED,
            KEY_AUTO_CORRECTION_ENABLED,
            KEY_SMART_PUNCTUATION_ENABLED,
            KEY_PERIOD_SHORTCUT_ENABLED,
            KEY_SLIDE_TO_TYPE_ENABLED,
            KEY_TEXT_REPLACEMENT_ENABLED,
            KEY_PREDICTIVE_TEXT_ENABLED,
            KEY_INLINE_PREDICTIONS_ENABLED,
            KEY_SPELL_CHECK_ENABLED,
            KEY_AUTO_CAPITALIZATION_ENABLED,
            KEY_CHARACTER_PREVIEW_ENABLED,
            KEY_CAPS_LOCK_ENABLED,
            KEY_DELETE_SLIDE_TO_TYPE_BY_WORD_ENABLED,
            KEY_PINYIN_ENGLISH_SECONDARY_ENABLED,
            KEY_ONE_HANDED_MODE,
            KEY_MIXED_PREDICTION_LANGUAGES,
        )

        /** User data (not reset with preferences) that still refreshes the running IME. */
        private val DATA_KEYS = setOf(KEY_TEXT_REPLACEMENTS)

        private val ALL_KEYS =
            LANGUAGE_KEYS + APPEARANCE_KEYS + FEEDBACK_KEYS + FEATURE_KEYS + DATA_KEYS

        /** True when [key] belongs to this store (or prefs were cleared). */
        fun isSettingsKey(key: String?): Boolean = key == null || key in ALL_KEYS
    }
}
