package com.copydeep.deepkey.keyboard.candidate

/**
 * Display and interaction mode of the top candidate strip.
 */
enum class StripMode {
    QUICKTYPE,
    CHINESE,
    CHINESE_PREDICTION,
    KAOMOJI,
    T9_PUNCTUATION,
    ;

    val isScrollable: Boolean
        get() = this == CHINESE ||
            this == CHINESE_PREDICTION ||
            this == KAOMOJI ||
            this == T9_PUNCTUATION
}
