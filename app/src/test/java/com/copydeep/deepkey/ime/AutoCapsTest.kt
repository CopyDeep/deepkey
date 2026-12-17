package com.copydeep.deepkey.ime

import android.text.InputType
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoCapsTest {

    private val sentences =
        InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
    private val words =
        InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS
    private val characters =
        InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
    private val plain = InputType.TYPE_CLASS_TEXT

    private fun capsSentences(text: String?) = AutoCaps.shouldCapitalize(sentences, text)

    @Test
    fun emptyFieldStartsASentence() {
        assertTrue(capsSentences(""))
        assertTrue(capsSentences("   "))
        assertTrue(capsSentences("\n"))
    }

    @Test
    fun midSentenceIsLowercase() {
        assertFalse(capsSentences("Hello"))
        assertFalse(capsSentences("Hello "))
        assertFalse(capsSentences("Hello wor"))
    }

    @Test
    fun afterSentenceTerminatorRequiresWhitespaceOrNewline() {
        assertFalse(capsSentences("Hello."))
        assertFalse(capsSentences("github."))
        assertFalse(capsSentences("Hello?"))
        assertFalse(capsSentences("Hello!"))
        assertFalse(capsSentences("Hello..."))
        assertTrue(capsSentences("Hello. "))
        assertTrue(capsSentences("Hello! "))
        assertTrue(capsSentences("Hello? "))
        assertTrue(capsSentences("Hello.\n"))
    }

    @Test
    fun combinedSentenceAndWordFlagsHonorBoth() {
        val combined = sentences or InputType.TYPE_TEXT_FLAG_CAP_WORDS
        assertTrue(AutoCaps.shouldCapitalize(combined, "Hello "))
        assertFalse(AutoCaps.shouldCapitalize(combined, "Hello"))
    }

    @Test
    fun afterNewlineIsUppercase() {
        assertTrue(capsSentences("Hello\n"))
        assertTrue(capsSentences("Hello\r\n"))
    }

    @Test
    fun closingQuoteAfterTerminatorIsUppercase() {
        assertTrue(capsSentences("\"Hi.\" "))
        assertFalse(capsSentences("\"Hi\" "))
    }

    @Test
    fun wordModeCapitalizesAfterWhitespace() {
        assertTrue(AutoCaps.shouldCapitalize(words, ""))
        assertTrue(AutoCaps.shouldCapitalize(words, "Hello "))
        assertFalse(AutoCaps.shouldCapitalize(words, "Hello"))
    }

    @Test
    fun characterModeAlwaysCapitalizes() {
        assertTrue(AutoCaps.shouldCapitalize(characters, "Hello"))
    }

    @Test
    fun noFlagDoesNotCapitalize() {
        assertFalse(AutoCaps.shouldCapitalize(plain, ""))
        assertFalse(AutoCaps.shouldCapitalize(plain, "Hello. "))
    }

    @Test
    fun missingTextDoesNotCapitalize() {
        assertFalse(capsSentences(null))
    }

    @Test
    fun numericFlagsSharingTextCapBitsDoNotCapitalize() {
        val signedNumber = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_SIGNED
        val decimalNumber = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
        assertFalse(AutoCaps.shouldCapitalize(signedNumber, ""))
        assertFalse(AutoCaps.shouldCapitalize(signedNumber, "123"))
        assertFalse(AutoCaps.shouldCapitalize(decimalNumber, ""))
        assertFalse(AutoCaps.shouldCapitalize(decimalNumber, "12 "))
    }

    @Test
    fun isEligibleRequiresTextClassAndAtLeastOneCapFlag() {
        assertTrue(AutoCaps.isEligible(sentences))
        assertTrue(AutoCaps.isEligible(words))
        assertTrue(AutoCaps.isEligible(characters))
        // Implicit text with text-exclusive CAP_SENTENCES flag is eligible; ambiguous classless bits are not.
        assertTrue(AutoCaps.isEligible(InputType.TYPE_TEXT_FLAG_CAP_SENTENCES))
        assertFalse(AutoCaps.isEligible(InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS))
        assertFalse(AutoCaps.isEligible(InputType.TYPE_TEXT_FLAG_CAP_WORDS))
        assertFalse(AutoCaps.isEligible(InputType.TYPE_TEXT_FLAG_MULTI_LINE))

        assertFalse(AutoCaps.isEligible(plain))
        assertFalse(AutoCaps.isEligible(InputType.TYPE_NULL))
        assertFalse(
            AutoCaps.isEligible(
                InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS,
            ),
        )
        assertFalse(
            AutoCaps.isEligible(InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_SIGNED),
        )
    }

    @Test
    fun passwordsUriAndEmailNeverAutoCapitalizeEvenWithCapFlags() {
        val suppressedVariations = listOf(
            InputType.TYPE_TEXT_VARIATION_PASSWORD,
            InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD,
            InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD,
            InputType.TYPE_TEXT_VARIATION_URI,
            InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS,
            InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS,
        )
        val capFlags = listOf(
            InputType.TYPE_TEXT_FLAG_CAP_SENTENCES,
            InputType.TYPE_TEXT_FLAG_CAP_WORDS,
            InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS,
        )
        for (variation in suppressedVariations) {
            for (flag in capFlags) {
                val inputType = InputType.TYPE_CLASS_TEXT or variation or flag
                assertFalse("Expected AutoCaps disabled for 0x${inputType.toString(16)}", AutoCaps.isEligible(inputType))
                assertFalse(AutoCaps.shouldCapitalize(inputType, ""))
            }
        }
    }
}
