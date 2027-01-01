package com.copydeep.deepkey.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CustomPhraseTest {

    @Test
    fun validateTriggerEnforcesAsciiLettersAndLengthBounds() {
        assertEquals(
            CustomPhrase.TriggerValidation.Valid("yx"),
            CustomPhrase.validateTrigger("YX"),
        )
        assertEquals(
            CustomPhrase.TriggerValidation.Valid("myemail"),
            CustomPhrase.validateTrigger("  MyEmail  "),
        )
        assertEquals(
            CustomPhrase.TriggerValidation.Valid("a".repeat(CustomPhrase.MAX_TRIGGER_LENGTH)),
            CustomPhrase.validateTrigger("A".repeat(CustomPhrase.MAX_TRIGGER_LENGTH)),
        )

        assertEquals(
            CustomPhrase.TriggerValidation.Invalid(CustomPhrase.TriggerError.EMPTY),
            CustomPhrase.validateTrigger("   "),
        )
        assertEquals(
            CustomPhrase.TriggerValidation.Invalid(CustomPhrase.TriggerError.TOO_SHORT),
            CustomPhrase.validateTrigger("a"),
        )
        assertEquals(
            CustomPhrase.TriggerValidation.Invalid(CustomPhrase.TriggerError.TOO_LONG),
            CustomPhrase.validateTrigger("a".repeat(CustomPhrase.MAX_TRIGGER_LENGTH + 1)),
        )
        for (bad in listOf("ab1", "a-b", ";addr", "a b", "邮箱", "café", "a_b")) {
            assertEquals(
                "expected invalid chars for '$bad'",
                CustomPhrase.TriggerValidation.Invalid(CustomPhrase.TriggerError.INVALID_CHARACTERS),
                CustomPhrase.validateTrigger(bad),
            )
            assertNull(CustomPhrase.normalizeTrigger(bad))
        }
    }

    @Test
    fun validatePhraseEnforcesSingleLineNonBlankAndMaxLength() {
        assertEquals(
            CustomPhrase.PhraseValidation.Valid("alice@example.com"),
            CustomPhrase.validatePhrase("  alice@example.com  "),
        )
        assertEquals(
            CustomPhrase.PhraseValidation.Valid("北京市朝阳区建国门外大街 1 号 🏠"),
            CustomPhrase.validatePhrase("北京市朝阳区建国门外大街 1 号 🏠"),
        )
        assertEquals(
            CustomPhrase.PhraseValidation.Invalid(CustomPhrase.PhraseError.EMPTY),
            CustomPhrase.validatePhrase("   "),
        )
        assertEquals(
            CustomPhrase.PhraseValidation.Invalid(CustomPhrase.PhraseError.CONTAINS_LINE_BREAK),
            CustomPhrase.validatePhrase("line1\nline2"),
        )
        assertEquals(
            CustomPhrase.PhraseValidation.Invalid(CustomPhrase.PhraseError.CONTAINS_LINE_BREAK),
            CustomPhrase.validatePhrase("line1\rline2"),
        )
        assertEquals(
            CustomPhrase.PhraseValidation.Invalid(CustomPhrase.PhraseError.CONTAINS_LINE_BREAK),
            CustomPhrase.validatePhrase("col1\tcol2"),
        )
        assertEquals(
            CustomPhrase.PhraseValidation.Invalid(CustomPhrase.PhraseError.TOO_LONG),
            CustomPhrase.validatePhrase("x".repeat(CustomPhrase.MAX_PHRASE_LENGTH + 1)),
        )
    }
}
