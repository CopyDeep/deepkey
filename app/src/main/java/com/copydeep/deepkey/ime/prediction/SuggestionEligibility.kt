package com.copydeep.deepkey.ime.prediction

import android.text.InputType
import android.view.inputmethod.EditorInfo
import com.copydeep.deepkey.keyboard.InputMode

/**
 * Single source of truth for official Android `InputType` / `EditorInfo`
 * field eligibility across QuickType, Chinese composing, local personalized
 * learning, and temporary English QWERTY fallback.
 *
 * QuickType is a prediction feature and stays out of passwords, numeric,
 * URI, email, and phonetic fields. `TYPE_TEXT_FLAG_NO_SUGGESTIONS` and
 * `TYPE_TEXT_VARIATION_FILTER` are intentionally allowed because DeepKey never
 * performs automatic text replacement or composing-span mutation in English
 * mode, while many chat/search editors attach them only to suppress
 * spellchecker underlines. Chinese composing stays available on
 * search/URI/email/filter/phonetic fields (and raw `TYPE_NULL` terminals),
 * while fields disallowing Chinese composing or requesting ASCII input fall
 * back cleanly to existing English layouts.
 */
object SuggestionEligibility {

    /**
     * Temporary English QWERTY fallback policy when the user's active keyboard
     * mode is Chinese:
     * - [NONE]: stay in the current Chinese mode.
     * - [HARD]: switch temporarily to English QWERTY, block Globe from
     *   switching back to Chinese in this field, and restore on leave.
     * - [SOFT]: switch temporarily to English QWERTY on field entry, allow
     *   manual Globe switching back to Chinese, and restore on leave.
     */
    enum class EnglishFallback {
        NONE,
        HARD,
        SOFT,
    }

    /** True for any text, numeric, or classless-compat password field. */
    fun isPasswordField(inputType: Int): Boolean {
        val inputClass = inputType and InputType.TYPE_MASK_CLASS
        val variation = inputType and InputType.TYPE_MASK_VARIATION
        return when (inputClass) {
            InputType.TYPE_CLASS_TEXT,
            InputType.TYPE_NULL,
            -> variation == InputType.TYPE_TEXT_VARIATION_PASSWORD ||
                variation == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD ||
                variation == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD
            InputType.TYPE_CLASS_NUMBER -> variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD
            else -> false
        }
    }

    /** True for native or web email address fields. */
    fun isEmailField(inputType: Int): Boolean {
        if ((inputType and InputType.TYPE_MASK_CLASS) != InputType.TYPE_CLASS_TEXT) return false
        val variation = inputType and InputType.TYPE_MASK_VARIATION
        return variation == InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS ||
            variation == InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS
    }

    /** True for URI / browser address fields. */
    fun isUriField(inputType: Int): Boolean =
        (inputType and InputType.TYPE_MASK_CLASS) == InputType.TYPE_CLASS_TEXT &&
            (inputType and InputType.TYPE_MASK_VARIATION) == InputType.TYPE_TEXT_VARIATION_URI

    /** True for numeric, phone, and date/time input classes. */
    fun isNumericClass(inputType: Int): Boolean = when (inputType and InputType.TYPE_MASK_CLASS) {
        InputType.TYPE_CLASS_NUMBER,
        InputType.TYPE_CLASS_PHONE,
        InputType.TYPE_CLASS_DATETIME,
        -> true
        else -> false
    }

    /** True when the editor explicitly requests ASCII input capability. */
    fun isForceAscii(imeOptions: Int): Boolean =
        (imeOptions and EditorInfo.IME_FLAG_FORCE_ASCII) != 0

    /**
     * True when the IME may record local usage history (emoji frequency,
     * RIME user dictionary, etc.) for this field. Respects both password
     * input types and [EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING].
     */
    fun allowsPersonalizedLearning(inputType: Int, imeOptions: Int): Boolean {
        if (imeOptions and EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING != 0) {
            return false
        }
        return !isPasswordField(inputType)
    }

    /**
     * True when English word/bigram history may learn from this field: it must
     * both allow QuickType suggestions (excluding passwords, email, URI,
     * phonetic, and non-text fields) and allow personalized learning.
     */
    fun allowsEnglishLearning(inputType: Int, imeOptions: Int): Boolean =
        showsSuggestions(inputType) && allowsPersonalizedLearning(inputType, imeOptions)

    fun showsSuggestions(inputType: Int): Boolean {
        if (inputType and InputType.TYPE_MASK_CLASS != InputType.TYPE_CLASS_TEXT) {
            return false
        }
        return when (inputType and InputType.TYPE_MASK_VARIATION) {
            InputType.TYPE_TEXT_VARIATION_PASSWORD,
            InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD,
            InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD,
            InputType.TYPE_TEXT_VARIATION_URI,
            InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS,
            InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS,
            InputType.TYPE_TEXT_VARIATION_PHONETIC,
            -> false
            else -> true
        }
    }

    /**
     * Resolves whether [mode] should temporarily fall back to English QWERTY
     * for a field with ([inputType], [imeOptions]):
     * - Fields that disallow Chinese composing (passwords, `IME_FLAG_FORCE_ASCII`,
     *   classless compat hacks such as Termux `0x00080090`, unknown classes, and
     *   numeric/phone/datetime fields in Chinese Pinyin mode) use [EnglishFallback.HARD]
     *   so ASCII keys and symbols are always directly reachable.
     * - Chinese T9 in numeric/phone/datetime fields keeps its own 3×4 numeric
     *   keypad ([EnglishFallback.NONE]), paired with non-Chinese alpha/symbol guards.
     * - Native/web email fields use [EnglishFallback.SOFT] for both Chinese modes,
     *   defaulting to English QWERTY while still permitting manual Globe switching.
     */
    fun englishFallback(
        mode: InputMode,
        inputType: Int,
        imeOptions: Int = 0,
    ): EnglishFallback {
        if (!mode.isChinese) return EnglishFallback.NONE
        if (!allowsChinese(inputType, imeOptions)) {
            if (mode.isT9 && isNumericClass(inputType) && !isForceAscii(imeOptions)) {
                return EnglishFallback.NONE
            }
            return EnglishFallback.HARD
        }
        if (isEmailField(inputType)) return EnglishFallback.SOFT
        return EnglishFallback.NONE
    }

    /**
     * Chinese composing and candidates. Password, `IME_FLAG_FORCE_ASCII`,
     * numeric/phone/datetime, classless non-zero compat hacks, and unknown
     * classes are excluded; URI/email/search/filter/phonetic fields and bare
     * `TYPE_NULL` terminals remain eligible.
     */
    fun allowsChinese(inputType: Int, imeOptions: Int = 0): Boolean {
        if (isForceAscii(imeOptions)) return false
        if (inputType == InputType.TYPE_NULL) return true
        val inputClass = inputType and InputType.TYPE_MASK_CLASS
        if (inputClass != InputType.TYPE_CLASS_TEXT) return false
        return !isPasswordField(inputType)
    }
}
