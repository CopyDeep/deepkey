package com.copydeep.deepkey.ime

/**
 * iOS-style Smart Punctuation for the English keyboard: straight quotes become
 * typographic quotes, `--` becomes an em dash and `...` becomes an ellipsis.
 *
 * The IME commits each character as it is tapped, so these rules run before
 * the current character is committed and may delete characters that were
 * already committed (the leading `-` or the first two dots).
 */
object SmartPunctuation {

    data class Replacement(
        /** Number of code points before the cursor to delete before committing [text]. */
        val deleteBeforeCodePoints: Int,
        val text: String,
    )

    fun transform(input: String, before: CharSequence?): Replacement? {
        if (input.length != 1) return null
        val previous = before?.let { if (it.isEmpty()) null else it[it.length - 1] }
        return when (input[0]) {
            '"' -> Replacement(0, if (isOpeningContext(previous)) "“" else "”")
            '\'' -> Replacement(
                0,
                when {
                    previous != null && (previous.isLetterOrDigit() || previous in CLOSING_PUNCTUATION) -> "’"
                    isOpeningContext(previous) -> "‘"
                    else -> "’"
                },
            )
            '-' -> if (before != null && before.endsWith("-")) {
                Replacement(1, "—")
            } else {
                null
            }
            '.' -> if (before != null && before.endsWith("..")) {
                Replacement(2, "…")
            } else {
                null
            }
            else -> null
        }
    }

    private fun isOpeningContext(previous: Char?): Boolean =
        previous == null || previous.isWhitespace() || previous in OPENING_CONTEXT

    private val OPENING_CONTEXT = setOf('(', '[', '{', '<', '“', '‘', '—', '–')

    private val CLOSING_PUNCTUATION = setOf('.', ',', '!', '?', ')', ']', '}', '”', '’', '…')
}
