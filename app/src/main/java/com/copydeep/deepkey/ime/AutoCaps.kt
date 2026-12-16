package com.copydeep.deepkey.ime

import android.text.InputType

/**
 * Auto-capitalization rules matching iOS' "Auto-Capitalization" behaviour:
 * sentence mode capitalizes only the first letter of a sentence, word mode
 * capitalizes every word. The decision is made from the editor's text instead
 * of tracking keys, so deletions and cursor moves are handled as well.
 */
object AutoCaps {

    /** Closing punctuation that may follow a sentence terminator. */
    private const val CLOSERS = "\"'’”)]}>"

    private const val CAP_FLAGS =
        InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS or
            InputType.TYPE_TEXT_FLAG_CAP_WORDS or
            InputType.TYPE_TEXT_FLAG_CAP_SENTENCES

    /**
     * True when [inputType] is a non-secret, non-address text field requesting
     * any auto-capitalization mode. Passwords, URIs, and email addresses never
     * auto-capitalize even if an app attaches a cap flag.
     */
    fun isEligible(inputType: Int): Boolean {
        if ((inputType and InputType.TYPE_MASK_CLASS) != InputType.TYPE_CLASS_TEXT) return false
        if ((inputType and CAP_FLAGS) == 0) return false
        return when (inputType and InputType.TYPE_MASK_VARIATION) {
            InputType.TYPE_TEXT_VARIATION_PASSWORD,
            InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD,
            InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD,
            InputType.TYPE_TEXT_VARIATION_URI,
            InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS,
            InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS,
            -> false
            else -> true
        }
    }

    fun shouldCapitalize(inputType: Int, textBeforeCursor: CharSequence?): Boolean {
        if (!isEligible(inputType)) return false
        if (inputType and InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS != 0) return true

        val text = textBeforeCursor ?: return false
        val words = inputType and InputType.TYPE_TEXT_FLAG_CAP_WORDS != 0
        val sentences = inputType and InputType.TYPE_TEXT_FLAG_CAP_SENTENCES != 0
        return (words && isWordStart(text)) || (sentences && isSentenceStart(text))
    }

    /**
     * True when [text] ends at a sentence boundary.
     *
     * Matches iOS 18 Auto-Capitalization by default ([requireSpaceAfterTerminator] = true):
     * `.`, `!`, and `?` only capitalize after following whitespace (or newline) so
     * domains and abbreviations like `github.com` or `e.g.` stay lowercase. Next-word
     * prediction (which inserts a leading space after punctuation) passes `false`.
     */
    internal fun isSentenceStart(
        text: CharSequence,
        requireSpaceAfterTerminator: Boolean = true,
    ): Boolean {
        var i = text.length - 1
        var sawWhitespace = false
        while (i >= 0) {
            val c = text[i]
            if (c == '\n' || c == '\r') return true
            if (!c.isWhitespace()) break
            sawWhitespace = true
            i--
        }
        if (i < 0) return true
        if (requireSpaceAfterTerminator && !sawWhitespace) return false

        while (i >= 0 && text[i] in CLOSERS) i--
        if (i < 0) return false
        return text[i] == '.' || text[i] == '!' || text[i] == '?'
    }

    private fun isWordStart(text: CharSequence): Boolean {
        if (text.isEmpty()) return true
        return text.last().isWhitespace()
    }
}
