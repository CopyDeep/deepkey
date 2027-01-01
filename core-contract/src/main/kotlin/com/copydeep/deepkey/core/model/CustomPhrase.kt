package com.copydeep.deepkey.core.model

/**
 * User-defined custom phrase (text replacement): typing exact ASCII-letter
 * [trigger] surfaces single-line [phrase] in the candidate bar across English,
 * Chinese QWERTY, and Chinese T9 keyboards.
 *
 * Pure JVM model (zero Android imports) so validation rules stay single-sourced
 * across `:engine`, `:app`, and unit tests.
 */
data class CustomPhrase(
    val trigger: String,
    val phrase: String,
) {
    enum class TriggerError {
        EMPTY,
        TOO_SHORT,
        TOO_LONG,
        INVALID_CHARACTERS,
    }

    enum class PhraseError {
        EMPTY,
        CONTAINS_LINE_BREAK,
        TOO_LONG,
    }

    sealed interface TriggerValidation {
        data class Valid(val normalized: String) : TriggerValidation
        data class Invalid(val error: TriggerError) : TriggerValidation
    }

    sealed interface PhraseValidation {
        data class Valid(val normalized: String) : PhraseValidation
        data class Invalid(val error: PhraseError) : PhraseValidation
    }

    companion object {
        const val MIN_TRIGGER_LENGTH = 2
        const val MAX_TRIGGER_LENGTH = 32
        const val MAX_PHRASE_LENGTH = 2_000
        const val MAX_ENTRIES = 500

        /**
         * Validates and normalizes [raw] into a lowercase ASCII-letter trigger
         * (`a`–`z`, length [MIN_TRIGGER_LENGTH]..[MAX_TRIGGER_LENGTH]).
         */
        fun validateTrigger(raw: String): TriggerValidation {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return TriggerValidation.Invalid(TriggerError.EMPTY)
            val sb = StringBuilder(trimmed.length)
            for (i in 0 until trimmed.length) {
                val ch = trimmed[i]
                val lower = when (ch) {
                    in 'a'..'z' -> ch
                    in 'A'..'Z' -> (ch.code + 32).toChar()
                    else -> return TriggerValidation.Invalid(TriggerError.INVALID_CHARACTERS)
                }
                sb.append(lower)
            }
            if (sb.length < MIN_TRIGGER_LENGTH) {
                return TriggerValidation.Invalid(TriggerError.TOO_SHORT)
            }
            if (sb.length > MAX_TRIGGER_LENGTH) {
                return TriggerValidation.Invalid(TriggerError.TOO_LONG)
            }
            return TriggerValidation.Valid(sb.toString())
        }

        fun normalizeTrigger(raw: String): String? =
            (validateTrigger(raw) as? TriggerValidation.Valid)?.normalized

        /**
         * Validates and normalizes [raw] into a single-line non-blank phrase
         * containing no CR/LF/TAB characters and within [MAX_PHRASE_LENGTH].
         */
        fun validatePhrase(raw: String): PhraseValidation {
            for (i in 0 until raw.length) {
                val ch = raw[i]
                if (ch == '\n' || ch == '\r' || ch == '\t') {
                    return PhraseValidation.Invalid(PhraseError.CONTAINS_LINE_BREAK)
                }
            }
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return PhraseValidation.Invalid(PhraseError.EMPTY)
            if (trimmed.length > MAX_PHRASE_LENGTH) {
                return PhraseValidation.Invalid(PhraseError.TOO_LONG)
            }
            return PhraseValidation.Valid(trimmed)
        }

        fun normalizePhrase(raw: String): String? =
            (validatePhrase(raw) as? PhraseValidation.Valid)?.normalized
    }
}
