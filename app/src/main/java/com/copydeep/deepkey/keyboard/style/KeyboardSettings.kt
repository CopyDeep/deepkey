package com.copydeep.deepkey.keyboard.style

import com.copydeep.deepkey.keyboard.InputMode
import kotlin.math.roundToInt

/**
 * User-adjustable haptic and audio feedback preferences. Pure Kotlin so the
 * feedback dispatcher can be unit-tested on the JVM.
 */
data class FeedbackSettings(
    /** Whether key-press sound effects are enabled (default off). */
    val keySoundEnabled: Boolean = DEFAULT_KEY_SOUND_ENABLED,
    /** Whether key-press haptic feedback is enabled (default on). */
    val hapticFeedbackEnabled: Boolean = DEFAULT_HAPTIC_FEEDBACK_ENABLED,
) {
    companion object {
        const val DEFAULT_KEY_SOUND_ENABLED = false
        const val DEFAULT_HAPTIC_FEEDBACK_ENABLED = true

        val Default = FeedbackSettings()
    }
}

/** Simplified Chinese keyboard layout selected alongside English (mutually exclusive). */
enum class ChineseLayout {
    QWERTY,
    T9;

    val inputMode: InputMode
        get() = when (this) {
            QWERTY -> InputMode.CHINESE_PINYIN
            T9 -> InputMode.CHINESE_T9
        }
}

/**
 * One-handed keyboard placement, mirroring the iPhone keyboard's left/right
 * shift layouts. The keyboard keeps its full height and scales horizontally
 * so the keys move closer to the thumb; a tap on the empty side recentres it.
 */
enum class OneHandedMode {
    OFF,
    LEFT,
    RIGHT;

    /** Globe-menu cycle: Off → Left → Right → Off. */
    fun next(): OneHandedMode = when (this) {
        OFF -> LEFT
        LEFT -> RIGHT
        RIGHT -> OFF
    }
}

/**
 * User-adjustable keyboard preferences. Null appearance fields use the built-in
 * default (or automatic policy for bottom blank areas) so "reset to default"
 * and future default tuning stay exact.
 *
 * English QWERTY is always enabled; Simplified Chinese is 0–1 mutually
 * exclusive between [ChineseLayout.QWERTY] and [ChineseLayout.T9] (null = off).
 *
 * Pure Kotlin (no Android imports) so clamping and SeekBar step conversions
 * can be unit-tested on the JVM.
 */
data class KeyboardSettings(
    /** Selected Simplified Chinese layout (QWERTY or T9), or null when Chinese is disabled. */
    val chineseLayout: ChineseLayout? = ChineseLayout.QWERTY,
    /** Portrait bottom blank area in reference pt (0..96); null = automatic. */
    val portraitBottomAreaPt: Float? = null,
    /** Landscape bottom blank area in reference pt (0..44); null = automatic. */
    val landscapeBottomAreaPt: Float? = null,
    /** Key cap, callout, accent and function-key text scale (0.80..1.20); null = 1.0. */
    val keyFontScale: Float? = null,
    /** English QuickType candidate strip text scale (0.80..1.20); null = 1.0. */
    val englishCandidateFontScale: Float? = null,
    /** Chinese and kaomoji candidate strip/panel text scale (0.80..1.20); null = 1.0. */
    val chineseCandidateFontScale: Float? = null,
    /** Whether key-press sound effects are enabled (default off). */
    val keySoundEnabled: Boolean = FeedbackSettings.DEFAULT_KEY_SOUND_ENABLED,
    /** Whether key-press haptic feedback is enabled (default on). */
    val hapticFeedbackEnabled: Boolean = FeedbackSettings.DEFAULT_HAPTIC_FEEDBACK_ENABLED,
    /** Whether the floating quick-paste clipboard capsule is enabled (default on). */
    val clipboardCapsuleEnabled: Boolean = DEFAULT_CLIPBOARD_CAPSULE_ENABLED,
    /** Whether bidirectional Chinese fuzzy pinyin matching is enabled (default on). */
    val fuzzyPinyinEnabled: Boolean = DEFAULT_FUZZY_PINYIN_ENABLED,
    /** Whether 26-key Chinese fallback pinyin typo correction is enabled (default on). */
    val pinyinCorrectionEnabled: Boolean = DEFAULT_PINYIN_CORRECTION_ENABLED,
    /** Whether iOS-style Auto-Correction applies the best spelling on space/punctuation. */
    val autoCorrectionEnabled: Boolean = DEFAULT_AUTO_CORRECTION_ENABLED,
    /** Whether Smart Punctuation substitutes curly quotes, em dashes and ellipses. */
    val smartPunctuationEnabled: Boolean = DEFAULT_SMART_PUNCTUATION_ENABLED,
    /** Whether double-tapping Space inserts a period and a space. */
    val periodShortcutEnabled: Boolean = DEFAULT_PERIOD_SHORTCUT_ENABLED,
    /** Whether Slide to Type (glide typing) is enabled on the English QWERTY letters plane. */
    val slideToTypeEnabled: Boolean = DEFAULT_SLIDE_TO_TYPE_ENABLED,
    /** Whether user-defined Text Replacement shortcuts expand on space/punctuation. */
    val textReplacementEnabled: Boolean = DEFAULT_TEXT_REPLACEMENT_ENABLED,
    /** Whether QuickType English predictions and completions are shown. */
    val predictiveTextEnabled: Boolean = DEFAULT_PREDICTIVE_TEXT_ENABLED,
    /** Whether inline English predictions are shown as composing text. */
    val inlinePredictionsEnabled: Boolean = DEFAULT_INLINE_PREDICTIONS_ENABLED,
    /** Whether spelling errors and correction candidates are shown. */
    val spellCheckEnabled: Boolean = DEFAULT_SPELL_CHECK_ENABLED,
    /** Whether sentence-start Auto-Capitalization is applied. */
    val autoCapitalizationEnabled: Boolean = DEFAULT_AUTO_CAPITALIZATION_ENABLED,
    /** Whether the character callout bubble is shown while a key is pressed. */
    val characterPreviewEnabled: Boolean = DEFAULT_CHARACTER_PREVIEW_ENABLED,
    /** Whether double-tapping Shift locks Caps Lock. */
    val capsLockEnabled: Boolean = DEFAULT_CAPS_LOCK_ENABLED,
    /** Whether the first Delete after Slide to Type removes the whole word. */
    val deleteSlideToTypeByWordEnabled: Boolean = DEFAULT_DELETE_SLIDE_TO_TYPE_BY_WORD_ENABLED,
    /** Whether pinyin composition also offers a secondary English word candidate. */
    val pinyinEnglishSecondaryEnabled: Boolean = DEFAULT_PINYIN_ENGLISH_SECONDARY_ENABLED,
    /** One-handed placement of the keyboard. */
    val oneHandedMode: OneHandedMode = OneHandedMode.OFF,
    /**
     * Up to two secondary prediction languages used together with English on
     * the Latin QWERTY keyboard. Empty means mixed prediction is off.
     */
    val mixedPredictionLanguages: Set<MixedLanguage> = emptySet(),
) {
    /** English QWERTY is always enabled so passwords, URLs, and Latin input stay reliable. */
    val englishEnabled: Boolean
        get() = true

    /** True when either Chinese QWERTY or Chinese T9 is enabled. */
    val chineseEnabled: Boolean
        get() = chineseLayout != null

    /** Active Chinese [InputMode] when Chinese is enabled, or null when disabled. */
    val activeChineseMode: InputMode?
        get() = chineseLayout?.inputMode

    val canSwitchLanguage: Boolean
        get() = chineseLayout != null

    /**
     * Resolves [current] against the active language set: keeps English as-is,
     * and maps any Chinese mode to the currently selected Chinese layout (or
     * falls back to English when Chinese is disabled).
     */
    fun resolveInputMode(current: InputMode): InputMode = when (current) {
        InputMode.ENGLISH -> InputMode.ENGLISH
        InputMode.CHINESE_PINYIN, InputMode.CHINESE_T9 -> activeChineseMode ?: InputMode.ENGLISH
    }

    /** Returns the toggled language mode when Chinese is enabled, or null when English-only. */
    fun toggledInputMode(current: InputMode): InputMode? {
        val chineseMode = activeChineseMode ?: return null
        return if (current == InputMode.ENGLISH) chineseMode else InputMode.ENGLISH
    }

    val effectiveKeyFontScale: Float
        get() = clampFontScale(keyFontScale ?: DEFAULT_FONT_SCALE)

    val effectiveEnglishCandidateFontScale: Float
        get() = clampFontScale(englishCandidateFontScale ?: DEFAULT_FONT_SCALE)

    val effectiveChineseCandidateFontScale: Float
        get() = clampFontScale(chineseCandidateFontScale ?: DEFAULT_FONT_SCALE)

    val feedbackSettings: FeedbackSettings
        get() = FeedbackSettings(
            keySoundEnabled = keySoundEnabled,
            hapticFeedbackEnabled = hapticFeedbackEnabled,
        )

    /**
     * True when all geometry- and typography-affecting fields match [other].
     * Toggling language or feedback preferences alone does not require a
     * metrics recompute or view relayout.
     */
    fun hasSameAppearance(other: KeyboardSettings): Boolean =
        portraitBottomAreaPt == other.portraitBottomAreaPt &&
            landscapeBottomAreaPt == other.landscapeBottomAreaPt &&
            keyFontScale == other.keyFontScale &&
            englishCandidateFontScale == other.englishCandidateFontScale &&
            chineseCandidateFontScale == other.chineseCandidateFontScale

    /** True when either key-press feedback toggle differs from its built-in default. */
    fun hasCustomizedFeedback(): Boolean =
        keySoundEnabled != FeedbackSettings.DEFAULT_KEY_SOUND_ENABLED ||
            hapticFeedbackEnabled != FeedbackSettings.DEFAULT_HAPTIC_FEEDBACK_ENABLED

    /** True when any feature toggle differs from its default. */
    fun hasCustomizedFeatures(): Boolean =
        clipboardCapsuleEnabled != DEFAULT_CLIPBOARD_CAPSULE_ENABLED ||
            fuzzyPinyinEnabled != DEFAULT_FUZZY_PINYIN_ENABLED ||
            pinyinCorrectionEnabled != DEFAULT_PINYIN_CORRECTION_ENABLED ||
            autoCorrectionEnabled != DEFAULT_AUTO_CORRECTION_ENABLED ||
            smartPunctuationEnabled != DEFAULT_SMART_PUNCTUATION_ENABLED ||
            periodShortcutEnabled != DEFAULT_PERIOD_SHORTCUT_ENABLED ||
            slideToTypeEnabled != DEFAULT_SLIDE_TO_TYPE_ENABLED ||
            textReplacementEnabled != DEFAULT_TEXT_REPLACEMENT_ENABLED ||
            predictiveTextEnabled != DEFAULT_PREDICTIVE_TEXT_ENABLED ||
            inlinePredictionsEnabled != DEFAULT_INLINE_PREDICTIONS_ENABLED ||
            spellCheckEnabled != DEFAULT_SPELL_CHECK_ENABLED ||
            autoCapitalizationEnabled != DEFAULT_AUTO_CAPITALIZATION_ENABLED ||
            characterPreviewEnabled != DEFAULT_CHARACTER_PREVIEW_ENABLED ||
            capsLockEnabled != DEFAULT_CAPS_LOCK_ENABLED ||
            deleteSlideToTypeByWordEnabled != DEFAULT_DELETE_SLIDE_TO_TYPE_BY_WORD_ENABLED ||
            pinyinEnglishSecondaryEnabled != DEFAULT_PINYIN_ENGLISH_SECONDARY_ENABLED ||
            oneHandedMode != OneHandedMode.OFF ||
            mixedPredictionLanguages.isNotEmpty()

    /** True when any feedback or feature toggle differs from its default. */
    fun hasCustomizedInteraction(): Boolean =
        hasCustomizedFeedback() || hasCustomizedFeatures()

    /** True when any setting managed by `KeyboardSettingsActivity` differs from its default. */
    fun hasCustomizedSettings(isButtonNavigation: Boolean): Boolean =
        hasCustomizedInteraction() || hasCustomizedAppearance(isButtonNavigation)

    /**
     * Returns true when any appearance preference differs from its effective
     * built-in default (values manually dragged back to default count as default).
     */
    fun hasCustomizedAppearance(isButtonNavigation: Boolean): Boolean {
        val portraitDefaultPt = PortraitStyle.autoBottomAreaPt(isButtonNavigation).roundToInt()
        val landscapeDefaultPt = LandscapeStyle.autoBottomAreaPt().roundToInt()
        val portraitCustom = portraitBottomAreaPt?.roundToInt()?.let { it != portraitDefaultPt } == true
        val landscapeCustom = landscapeBottomAreaPt?.roundToInt()?.let { it != landscapeDefaultPt } == true
        val keyFontCustom = keyFontScale?.let {
            fontScaleToPercent(it) != DEFAULT_FONT_PERCENT
        } == true
        val enFontCustom = englishCandidateFontScale?.let {
            fontScaleToPercent(it) != DEFAULT_FONT_PERCENT
        } == true
        val zhFontCustom = chineseCandidateFontScale?.let {
            fontScaleToPercent(it) != DEFAULT_FONT_PERCENT
        } == true
        return portraitCustom || landscapeCustom || keyFontCustom || enFontCustom || zhFontCustom
    }

    fun sanitized(): KeyboardSettings = copy(
        portraitBottomAreaPt = portraitBottomAreaPt?.takeIf { it.isFinite() }?.let(::clampPortraitBottomPt),
        landscapeBottomAreaPt = landscapeBottomAreaPt?.takeIf { it.isFinite() }?.let(::clampLandscapeBottomPt),
        keyFontScale = keyFontScale?.takeIf { it.isFinite() }?.let(::clampFontScale),
        englishCandidateFontScale = englishCandidateFontScale?.takeIf { it.isFinite() }?.let(::clampFontScale),
        chineseCandidateFontScale = chineseCandidateFontScale?.takeIf { it.isFinite() }?.let(::clampFontScale),
        mixedPredictionLanguages = MixedLanguage.entries
            .filter { it in mixedPredictionLanguages }
            .take(2)
            .toSet(),
    )

    companion object {
        const val DEFAULT_CLIPBOARD_CAPSULE_ENABLED = true
        const val DEFAULT_FUZZY_PINYIN_ENABLED = true
        const val DEFAULT_PINYIN_CORRECTION_ENABLED = true
        const val DEFAULT_AUTO_CORRECTION_ENABLED = true
        const val DEFAULT_SMART_PUNCTUATION_ENABLED = true
        const val DEFAULT_PERIOD_SHORTCUT_ENABLED = true
        const val DEFAULT_SLIDE_TO_TYPE_ENABLED = true
        const val DEFAULT_TEXT_REPLACEMENT_ENABLED = true
        const val DEFAULT_PREDICTIVE_TEXT_ENABLED = true
        const val DEFAULT_INLINE_PREDICTIONS_ENABLED = true
        const val DEFAULT_SPELL_CHECK_ENABLED = true
        const val DEFAULT_AUTO_CAPITALIZATION_ENABLED = true
        const val DEFAULT_CHARACTER_PREVIEW_ENABLED = true
        const val DEFAULT_CAPS_LOCK_ENABLED = true
        const val DEFAULT_DELETE_SLIDE_TO_TYPE_BY_WORD_ENABLED = true
        const val DEFAULT_PINYIN_ENGLISH_SECONDARY_ENABLED = true

        val Default = KeyboardSettings()

        // Unified bottom blank area in reference pt (step 2 pt).
        const val MIN_BOTTOM_PT = 0
        const val STEP_BOTTOM_PT = 2
        const val MAX_PORTRAIT_BOTTOM_PT = AdaptivePolicy.MAX_PORTRAIT_BOTTOM_AREA_PT.toInt()
        const val MAX_LANDSCAPE_BOTTOM_PT = AdaptivePolicy.MAX_LANDSCAPE_BOTTOM_AREA_PT.toInt()
        const val PORTRAIT_BOTTOM_PROGRESS_MAX =
            (MAX_PORTRAIT_BOTTOM_PT - MIN_BOTTOM_PT) / STEP_BOTTOM_PT
        const val LANDSCAPE_BOTTOM_PROGRESS_MAX =
            (MAX_LANDSCAPE_BOTTOM_PT - MIN_BOTTOM_PT) / STEP_BOTTOM_PT

        // Relative typography scale (80%..120%, 5% step).
        const val MIN_FONT_PERCENT = 80
        const val MAX_FONT_PERCENT = 120
        const val STEP_FONT_PERCENT = 5
        const val DEFAULT_FONT_PERCENT = 100
        const val MIN_FONT_SCALE = MIN_FONT_PERCENT / 100f
        const val MAX_FONT_SCALE = MAX_FONT_PERCENT / 100f
        const val DEFAULT_FONT_SCALE = DEFAULT_FONT_PERCENT / 100f
        const val FONT_PROGRESS_MAX = (MAX_FONT_PERCENT - MIN_FONT_PERCENT) / STEP_FONT_PERCENT

        fun clampBottomPt(pt: Float, maxPt: Int): Float {
            if (!pt.isFinite()) return MIN_BOTTOM_PT.toFloat()
            return pt.coerceIn(MIN_BOTTOM_PT.toFloat(), maxPt.toFloat())
        }

        fun clampPortraitBottomPt(pt: Float): Float = clampBottomPt(pt, MAX_PORTRAIT_BOTTOM_PT)

        fun clampLandscapeBottomPt(pt: Float): Float = clampBottomPt(pt, MAX_LANDSCAPE_BOTTOM_PT)

        fun clampFontScale(scale: Float): Float {
            if (!scale.isFinite()) return DEFAULT_FONT_SCALE
            return scale.coerceIn(MIN_FONT_SCALE, MAX_FONT_SCALE)
        }

        /** Converts a bottom-spacing SeekBar progress to reference pt within `[0, maxPt]`. */
        fun bottomProgressToPt(progress: Int, maxPt: Int): Int =
            (MIN_BOTTOM_PT + progress * STEP_BOTTOM_PT).coerceIn(MIN_BOTTOM_PT, maxPt)

        /** Converts a bottom-spacing pt value to the nearest SeekBar progress. */
        fun bottomPtToProgress(pt: Float, maxPt: Int): Int {
            val maxProgress = (maxPt - MIN_BOTTOM_PT) / STEP_BOTTOM_PT
            return ((clampBottomPt(pt, maxPt) - MIN_BOTTOM_PT + STEP_BOTTOM_PT / 2f) / STEP_BOTTOM_PT)
                .toInt()
                .coerceIn(0, maxProgress)
        }

        fun portraitBottomProgressToPt(progress: Int): Int =
            bottomProgressToPt(progress, MAX_PORTRAIT_BOTTOM_PT)

        fun portraitBottomPtToProgress(pt: Float): Int =
            bottomPtToProgress(pt, MAX_PORTRAIT_BOTTOM_PT)

        fun landscapeBottomProgressToPt(progress: Int): Int =
            bottomProgressToPt(progress, MAX_LANDSCAPE_BOTTOM_PT)

        fun landscapeBottomPtToProgress(pt: Float): Int =
            bottomPtToProgress(pt, MAX_LANDSCAPE_BOTTOM_PT)

        /** Converts a font-scale SeekBar progress (0..8) to a scale factor (0.80..1.20). */
        fun fontProgressToScale(progress: Int): Float =
            fontProgressToPercent(progress) / 100f

        /** Converts a font-scale SeekBar progress (0..8) to a percentage (80..120). */
        fun fontProgressToPercent(progress: Int): Int =
            (MIN_FONT_PERCENT + progress * STEP_FONT_PERCENT)
                .coerceIn(MIN_FONT_PERCENT, MAX_FONT_PERCENT)

        /** Converts a font scale factor to the nearest SeekBar progress. */
        fun fontScaleToProgress(scale: Float): Int {
            val percent = fontScaleToPercent(scale)
            return ((percent - MIN_FONT_PERCENT + STEP_FONT_PERCENT / 2) / STEP_FONT_PERCENT)
                .coerceIn(0, FONT_PROGRESS_MAX)
        }

        /** Converts a font scale factor to a rounded percentage (80..120). */
        fun fontScaleToPercent(scale: Float): Int =
            (clampFontScale(scale) * 100f).roundToInt()
                .coerceIn(MIN_FONT_PERCENT, MAX_FONT_PERCENT)
    }
}
