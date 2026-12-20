package com.copydeep.deepkey.keyboard

/**
 * Characters shown in small grey type above the 26 QWERTY letter keys.
 * Sliding up from a letter commits the secondary character directly into the
 * editor instead of the letter.
 *
 * The mapping follows the reference keyboard layouts:
 *  - row 1: 1 2 3 4 5 6 7 8 9 0
 *  - row 2 (English): ~ ! @ # % ' & * ?
 *  - row 2 (Chinese): ~ ! @ # % “ ” * ?
 *  - row 3: ( ) - _ : ; /
 */
object SecondaryKeyLabels {

    private val ENGLISH: Map<Char, String> = mapOf(
        'q' to "1", 'w' to "2", 'e' to "3", 'r' to "4", 't' to "5",
        'y' to "6", 'u' to "7", 'i' to "8", 'o' to "9", 'p' to "0",
        'a' to "~", 's' to "!", 'd' to "@", 'f' to "#", 'g' to "%",
        'h' to "'", 'j' to "&", 'k' to "*", 'l' to "?",
        'z' to "(", 'x' to ")", 'c' to "-", 'v' to "_", 'b' to ":",
        'n' to ";", 'm' to "/",
    )

    /** The Chinese layout differs on H/J: curly quotation marks instead of ' and &. */
    private val CHINESE: Map<Char, String> = ENGLISH + mapOf(
        'h' to "“",
        'j' to "”",
    )

    /**
     * Secondary character for a single letter, or null when none is defined.
     * [chineseKeyboard] selects the Chinese QWERTY row-2 punctuation.
     */
    fun forLetter(letter: Char, chineseKeyboard: Boolean = false): String? =
        (if (chineseKeyboard) CHINESE else ENGLISH)[letter.lowercaseChar()]

    /**
     * Secondary character painted on / committed from [key] on [plane].
     * Only the 26 QWERTY letter keys of the LETTERS plane have one.
     */
    fun forKey(plane: Plane, key: KeySpec, chineseKeyboard: Boolean = false): String? {
        if (plane != Plane.LETTERS) return null
        if (key.type != KeyType.CHAR) return null
        if (!key.id.startsWith(LETTER_KEY_ID_PREFIX)) return null
        val base = key.chars.firstOrNull()?.firstOrNull() ?: return null
        return forLetter(base, chineseKeyboard)
    }

    private const val LETTER_KEY_ID_PREFIX = "letter:"
}
