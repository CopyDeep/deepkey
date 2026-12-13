package com.copydeep.deepkey.keyboard.t9

/**
 * Active page within Chinese 9-key (T9) mode.
 *
 * Kept separate from QWERTY's 3-value [com.copydeep.deepkey.keyboard.Plane] so
 * T9's 4 logical pages (+ Numbers-More sub-state) never leak T9 branches into
 * QWERTY layout or snapshot code.
 */
enum class T9Page {
    LETTERS,
    NUMBERS,
    NUMBERS_MORE,
    SYMBOLS_PRIMARY,
    SYMBOLS_SECONDARY;

    /** True on the 4-row 5-column 9-key grid pages (letters, numbers, numbers-more). */
    val isGridPage: Boolean
        get() = this == LETTERS || this == NUMBERS || this == NUMBERS_MORE

    /** True when reusing the Chinese QWERTY numbers/symbols pages (no top pinyin bar). */
    val isSymbolPage: Boolean
        get() = this == SYMBOLS_PRIMARY || this == SYMBOLS_SECONDARY
}
