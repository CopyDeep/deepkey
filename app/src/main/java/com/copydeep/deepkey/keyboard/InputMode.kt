package com.copydeep.deepkey.keyboard

import com.copydeep.deepkey.ime.chinese.ChineseSchema

/** Input-language mode; selects layouts, long-press rows and labels. */
enum class InputMode {
    ENGLISH,
    CHINESE_PINYIN,
    CHINESE_T9;

    /** True for any Chinese input layout (full-pinyin QWERTY or 9-key T9). */
    val isChinese: Boolean
        get() = this != ENGLISH

    /** True for the Chinese 9-key (T9) input layout. */
    val isT9: Boolean
        get() = this == CHINESE_T9

    /** Backing librime schema when [isChinese] is true. */
    val chineseSchema: ChineseSchema
        get() = if (this == CHINESE_T9) ChineseSchema.T9 else ChineseSchema.QWERTY
}
