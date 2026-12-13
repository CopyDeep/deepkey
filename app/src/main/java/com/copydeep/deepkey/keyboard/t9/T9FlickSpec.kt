package com.copydeep.deepkey.keyboard.t9

import com.copydeep.deepkey.keyboard.KeyType

/** Cardinal direction for T9 4-way flick bubbles and cross / inverted-T long-press popups. */
enum class T9FlickDirection {
    LEFT,
    UP,
    RIGHT,
    DOWN,
}

/**
 * Character mapped to one direction of a flickable T9 key.
 * [displayLabel] is drawn in the popup/bubble (uppercase for letters, exact
 * symbol for punctuation); [commitText] is dispatched on release (lowercase
 * `a`–`z` via `onT9Token` for letters, exact symbol via `onChar` for punctuation).
 */
data class T9FlickOption(
    val displayLabel: String,
    val commitText: String,
    val isLetterToken: Boolean,
)

/**
 * Directional mapping for a flickable T9 key (the 8 letter keys + `,。?!` + `.,:`).
 * 3-item keys leave [down] null (inverted-T popup, 3-way flick); 4-item keys
 * populate all 4 directions (full cross popup, 4-way flick).
 */
data class T9KeyDirections(
    val left: T9FlickOption,
    val up: T9FlickOption,
    val right: T9FlickOption,
    val down: T9FlickOption? = null,
) {
    operator fun get(direction: T9FlickDirection): T9FlickOption? = when (direction) {
        T9FlickDirection.LEFT -> left
        T9FlickDirection.UP -> up
        T9FlickDirection.RIGHT -> right
        T9FlickDirection.DOWN -> down
    }

    fun hasDirection(direction: T9FlickDirection): Boolean = get(direction) != null
}

/**
 * Single source of truth for T9 flick/cross-popup directional mappings and
 * key-role classification on portrait/landscape T9 grid pages.
 */
object T9FlickSpec {

    const val KEY_PUNCT_ZH = "t9:punct_zh"
    const val KEY_PUNCT_NUM = "t9:punct_num"

    fun letterKeyId(digit: Int): String = "t9:letter:$digit"

    val ZH_PUNCT_CYCLE: List<String> = listOf("，", "。", "？", "！")
    val NUM_PUNCT_CYCLE: List<String> = listOf(".", ",", ":")

    private fun letter3(a: Char, b: Char, c: Char) = T9KeyDirections(
        left = letterOption(a),
        up = letterOption(b),
        right = letterOption(c),
        down = null,
    )

    private fun letter4(a: Char, b: Char, c: Char, d: Char) = T9KeyDirections(
        left = letterOption(a),
        up = letterOption(b),
        right = letterOption(c),
        down = letterOption(d),
    )

    private fun letterOption(lower: Char) = T9FlickOption(
        displayLabel = lower.uppercaseChar().toString(),
        commitText = lower.toString(),
        isLetterToken = true,
    )

    private fun punctOption(symbol: String) = T9FlickOption(
        displayLabel = symbol,
        commitText = symbol,
        isLetterToken = false,
    )

    private val BY_KEY_ID: Map<String, T9KeyDirections> = mapOf(
        letterKeyId(2) to letter3('a', 'b', 'c'),
        letterKeyId(3) to letter3('d', 'e', 'f'),
        letterKeyId(4) to letter3('g', 'h', 'i'),
        letterKeyId(5) to letter3('j', 'k', 'l'),
        letterKeyId(6) to letter3('m', 'n', 'o'),
        letterKeyId(7) to letter4('p', 'q', 'r', 's'),
        letterKeyId(8) to letter3('t', 'u', 'v'),
        letterKeyId(9) to letter4('w', 'x', 'y', 'z'),
        KEY_PUNCT_ZH to T9KeyDirections(
            left = punctOption(ZH_PUNCT_CYCLE[0]),
            up = punctOption(ZH_PUNCT_CYCLE[1]),
            right = punctOption(ZH_PUNCT_CYCLE[2]),
            down = punctOption(ZH_PUNCT_CYCLE[3]),
        ),
        KEY_PUNCT_NUM to T9KeyDirections(
            left = punctOption(NUM_PUNCT_CYCLE[0]),
            up = punctOption(NUM_PUNCT_CYCLE[1]),
            right = punctOption(NUM_PUNCT_CYCLE[2]),
            down = null,
        ),
    )

    /** Returns the directional options for [keyId], or null if the key does not flick/long-press. */
    fun directionsFor(keyId: String): T9KeyDirections? = BY_KEY_ID[keyId]

    /**
     * True for T9 numeric / "More" character keys (`1`–`9`, `0`, and the 11
     * extra symbols) that lock on press, stay highlighted regardless of finger
     * travel, and always commit on release.
     */
    fun isLockOnPressKey(type: KeyType): Boolean = type == KeyType.CHAR

    /** True for keys governed by the 4-state T9 flick/cross-popup state machine. */
    fun isFlickableKey(type: KeyType, keyId: String): Boolean =
        (type == KeyType.T9_LETTER || type == KeyType.T9_PUNCT_CYCLE) && keyId in BY_KEY_ID
}
