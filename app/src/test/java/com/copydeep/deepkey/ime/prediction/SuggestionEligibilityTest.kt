package com.copydeep.deepkey.ime.prediction

import android.text.InputType
import android.view.inputmethod.EditorInfo
import com.copydeep.deepkey.keyboard.InputMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SuggestionEligibilityTest {

    @Test
    fun normalTextIsEligible() {
        assertTrue(
            SuggestionEligibility.showsSuggestions(
                InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES,
            ),
        )
        assertTrue(
            SuggestionEligibility.showsSuggestions(
                InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE,
            ),
        )
    }

    @Test
    fun passwordFieldsAreNotEligible() {
        assertFalse(
            SuggestionEligibility.showsSuggestions(
                InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD,
            ),
        )
        assertFalse(
            SuggestionEligibility.showsSuggestions(
                InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD,
            ),
        )
    }

    @Test
    fun addressFieldsAreNotEligible() {
        assertFalse(
            SuggestionEligibility.showsSuggestions(
                InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI,
            ),
        )
        assertFalse(
            SuggestionEligibility.showsSuggestions(
                InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS,
            ),
        )
    }

    @Test
    fun numericFieldsAreNotEligible() {
        assertFalse(SuggestionEligibility.showsSuggestions(InputType.TYPE_CLASS_NUMBER))
        assertFalse(SuggestionEligibility.showsSuggestions(InputType.TYPE_CLASS_PHONE))
    }

    @Test
    fun noSuggestionsFlagOnNormalTextKeepsEnglishAndChineseEligible() {
        val singleLine = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        val multiLineChat = InputType.TYPE_CLASS_TEXT or
            InputType.TYPE_TEXT_FLAG_MULTI_LINE or
            InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        assertTrue(SuggestionEligibility.showsSuggestions(singleLine))
        assertTrue(SuggestionEligibility.allowsChinese(singleLine))
        assertTrue(SuggestionEligibility.showsSuggestions(multiLineChat))
        assertTrue(SuggestionEligibility.allowsChinese(multiLineChat))

        // Excluded variations stay excluded even when combined with NO_SUGGESTIONS.
        val uriNoSuggestions = InputType.TYPE_CLASS_TEXT or
            InputType.TYPE_TEXT_VARIATION_URI or
            InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        val visiblePasswordNoSuggestions = InputType.TYPE_CLASS_TEXT or
            InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD or
            InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        assertFalse(SuggestionEligibility.showsSuggestions(uriNoSuggestions))
        assertFalse(SuggestionEligibility.showsSuggestions(visiblePasswordNoSuggestions))
    }

    @Test
    fun uriAndEmailFieldsStillAllowChinese() {
        val uri = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        val email = InputType.TYPE_CLASS_TEXT or
            InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
        assertFalse(SuggestionEligibility.showsSuggestions(uri))
        assertFalse(SuggestionEligibility.showsSuggestions(email))
        assertTrue(SuggestionEligibility.allowsChinese(uri))
        assertTrue(SuggestionEligibility.allowsChinese(email))
    }

    @Test
    fun passwordAndNumericFieldsDisallowChinese() {
        assertFalse(
            SuggestionEligibility.allowsChinese(
                InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD,
            ),
        )
        assertFalse(
            SuggestionEligibility.allowsChinese(
                InputType.TYPE_CLASS_TEXT or
                    InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD,
            ),
        )
        assertFalse(SuggestionEligibility.allowsChinese(InputType.TYPE_CLASS_NUMBER))
        assertFalse(SuggestionEligibility.allowsChinese(InputType.TYPE_CLASS_PHONE))
    }

    @Test
    fun typeNullIsTreatedAsGenericTextForChinese() {
        assertFalse(SuggestionEligibility.showsSuggestions(InputType.TYPE_NULL))
        assertTrue(SuggestionEligibility.allowsChinese(InputType.TYPE_NULL))
    }

    @Test
    fun personalizedLearningRespectsPasswordsAndIncognitoFlag() {
        val normal = InputType.TYPE_CLASS_TEXT
        val visiblePassword = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
        val numberPassword = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
        val noLearning = EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING

        assertTrue(SuggestionEligibility.allowsPersonalizedLearning(normal, 0))
        assertTrue(SuggestionEligibility.allowsEnglishLearning(normal, 0))

        assertFalse(SuggestionEligibility.allowsPersonalizedLearning(normal, noLearning))
        assertFalse(SuggestionEligibility.allowsEnglishLearning(normal, noLearning))

        assertFalse(SuggestionEligibility.allowsPersonalizedLearning(visiblePassword, 0))
        assertFalse(SuggestionEligibility.allowsEnglishLearning(visiblePassword, 0))

        assertFalse(SuggestionEligibility.allowsPersonalizedLearning(numberPassword, 0))
        assertFalse(SuggestionEligibility.allowsEnglishLearning(numberPassword, 0))

        val noSuggestions = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        assertTrue(SuggestionEligibility.allowsPersonalizedLearning(noSuggestions, 0))
        assertTrue(SuggestionEligibility.allowsEnglishLearning(noSuggestions, 0))
        assertFalse(SuggestionEligibility.allowsEnglishLearning(noSuggestions, noLearning))
    }

    @Test
    fun filterFieldsAllowEnglishQuickTypeWhilePhoneticStaysExcluded() {
        val filter = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_FILTER
        val filterNoSuggestions = filter or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        val phonetic = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PHONETIC

        assertTrue(SuggestionEligibility.showsSuggestions(filter))
        assertTrue(SuggestionEligibility.allowsEnglishLearning(filter, 0))
        assertTrue(SuggestionEligibility.allowsChinese(filter))

        assertTrue(SuggestionEligibility.showsSuggestions(filterNoSuggestions))
        assertTrue(SuggestionEligibility.allowsEnglishLearning(filterNoSuggestions, 0))
        assertFalse(
            SuggestionEligibility.allowsEnglishLearning(
                filterNoSuggestions,
                EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING,
            ),
        )

        assertFalse(SuggestionEligibility.showsSuggestions(phonetic))
        assertFalse(SuggestionEligibility.allowsEnglishLearning(phonetic, 0))
        assertTrue(SuggestionEligibility.allowsChinese(phonetic))
    }

    @Test
    fun forceAsciiAndClasslessCompatFieldsDisallowChineseAndRespectSensitivity() {
        val forceAscii = EditorInfo.IME_FLAG_FORCE_ASCII
        assertFalse(SuggestionEligibility.allowsChinese(InputType.TYPE_CLASS_TEXT, forceAscii))
        assertFalse(SuggestionEligibility.allowsChinese(InputType.TYPE_NULL, forceAscii))

        // Termux enforce-char-based-input omits TYPE_CLASS_* (0x00080090).
        val termuxCharBased =
            InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        assertTrue(SuggestionEligibility.isPasswordField(termuxCharBased))
        assertFalse(SuggestionEligibility.allowsPersonalizedLearning(termuxCharBased, 0))
        assertFalse(SuggestionEligibility.allowsChinese(termuxCharBased))

        // Unknown future InputType class safely disables Chinese and suggestions.
        val unknownClass = 0x0000000f
        assertFalse(SuggestionEligibility.showsSuggestions(unknownClass))
        assertFalse(SuggestionEligibility.allowsChinese(unknownClass))
    }

    @Test
    fun englishFallbackCoversAllOfficialInputTypesForBothChineseModes() {
        val textNormal = InputType.TYPE_CLASS_TEXT
        val textUri = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        val textEmail = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
        val webEmail = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS
        val textPassword = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        val visiblePassword = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
        val webPassword = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD
        val numNormal = InputType.TYPE_CLASS_NUMBER
        val numPassword = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
        val phone = InputType.TYPE_CLASS_PHONE
        val dateTime = InputType.TYPE_CLASS_DATETIME or InputType.TYPE_DATETIME_VARIATION_TIME
        val termuxCharBased =
            InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS

        // English mode never needs fallback.
        assertEquals(
            SuggestionEligibility.EnglishFallback.NONE,
            SuggestionEligibility.englishFallback(InputMode.ENGLISH, textPassword),
        )
        assertEquals(
            SuggestionEligibility.EnglishFallback.NONE,
            SuggestionEligibility.englishFallback(InputMode.ENGLISH, textEmail),
        )

        // Normal text, URI (browser address bar), and bare TYPE_NULL (Termux default) stay in Chinese.
        for (mode in listOf(InputMode.CHINESE_PINYIN, InputMode.CHINESE_T9)) {
            assertEquals(
                SuggestionEligibility.EnglishFallback.NONE,
                SuggestionEligibility.englishFallback(mode, textNormal),
            )
            assertEquals(
                SuggestionEligibility.EnglishFallback.NONE,
                SuggestionEligibility.englishFallback(mode, textUri),
            )
            assertEquals(
                SuggestionEligibility.EnglishFallback.NONE,
                SuggestionEligibility.englishFallback(mode, InputType.TYPE_NULL),
            )
        }

        // Email fields use SOFT fallback for both Chinese modes (allows manual Globe override).
        for (mode in listOf(InputMode.CHINESE_PINYIN, InputMode.CHINESE_T9)) {
            assertEquals(
                SuggestionEligibility.EnglishFallback.SOFT,
                SuggestionEligibility.englishFallback(mode, textEmail),
            )
            assertEquals(
                SuggestionEligibility.EnglishFallback.SOFT,
                SuggestionEligibility.englishFallback(mode, webEmail),
            )
        }

        // Text passwords, IME_FLAG_FORCE_ASCII, classless compat hacks, and unknown classes use HARD fallback for both.
        for (mode in listOf(InputMode.CHINESE_PINYIN, InputMode.CHINESE_T9)) {
            assertEquals(
                SuggestionEligibility.EnglishFallback.HARD,
                SuggestionEligibility.englishFallback(mode, textPassword),
            )
            assertEquals(
                SuggestionEligibility.EnglishFallback.HARD,
                SuggestionEligibility.englishFallback(mode, visiblePassword),
            )
            assertEquals(
                SuggestionEligibility.EnglishFallback.HARD,
                SuggestionEligibility.englishFallback(mode, webPassword),
            )
            assertEquals(
                SuggestionEligibility.EnglishFallback.HARD,
                SuggestionEligibility.englishFallback(mode, textNormal, EditorInfo.IME_FLAG_FORCE_ASCII),
            )
            assertEquals(
                SuggestionEligibility.EnglishFallback.HARD,
                SuggestionEligibility.englishFallback(mode, termuxCharBased),
            )
            assertEquals(
                SuggestionEligibility.EnglishFallback.HARD,
                SuggestionEligibility.englishFallback(mode, 0x0000000f),
            )
        }

        // Numeric / Phone / DateTime: Pinyin falls back HARD to ASCII English numbers; T9 keeps its 3x4 keypad (NONE).
        for (numericType in listOf(numNormal, numPassword, phone, dateTime)) {
            assertEquals(
                SuggestionEligibility.EnglishFallback.HARD,
                SuggestionEligibility.englishFallback(InputMode.CHINESE_PINYIN, numericType),
            )
            assertEquals(
                SuggestionEligibility.EnglishFallback.NONE,
                SuggestionEligibility.englishFallback(InputMode.CHINESE_T9, numericType),
            )
            // Explicit IME_FLAG_FORCE_ASCII forces English even on T9 numeric.
            assertEquals(
                SuggestionEligibility.EnglishFallback.HARD,
                SuggestionEligibility.englishFallback(
                    InputMode.CHINESE_T9,
                    numericType,
                    EditorInfo.IME_FLAG_FORCE_ASCII,
                ),
            )
        }
    }
}
