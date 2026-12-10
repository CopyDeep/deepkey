package com.copydeep.deepkey.keyboard

/** Input-language mode; selects layouts, long-press rows and labels. */
enum class InputMode {
    ENGLISH,
    CHINESE_PINYIN;

    /** True for any Chinese input layout (full pinyin now, additional layouts in the future). */
    val isChinese: Boolean
        get() = this != ENGLISH
}
