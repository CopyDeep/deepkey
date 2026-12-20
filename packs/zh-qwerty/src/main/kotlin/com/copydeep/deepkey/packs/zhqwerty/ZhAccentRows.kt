package com.copydeep.deepkey.packs.zhqwerty

import com.copydeep.deepkey.core.model.AccentRow
import com.copydeep.deepkey.keyboard.kit.StandardSymbolAccents

/**
 * Simplified Chinese QWERTY tone-vowel letter accents paired with standard
 * Chinese number/punctuation variants from [StandardSymbolAccents].
 */
object ZhAccentRows {

    val letterAccents: Map<String, AccentRow> = mapOf(
        "e" to AccentRow(anchor = "ē", right = listOf("é", "ě", "è")),
        "E" to AccentRow(anchor = "Ē", right = listOf("É", "Ě", "È")),
        "u" to AccentRow(anchor = "ù", left = listOf("ū", "ú", "ǔ")),
        "U" to AccentRow(anchor = "Ù", left = listOf("Ū", "Ú", "Ǔ")),
        "i" to AccentRow(anchor = "ì", left = listOf("ī", "í", "ǐ")),
        "I" to AccentRow(anchor = "Ì", left = listOf("Ī", "Í", "Ǐ")),
        "o" to AccentRow(anchor = "ò", left = listOf("ō", "ó", "ǒ")),
        "O" to AccentRow(anchor = "Ò", left = listOf("Ō", "Ó", "Ǒ")),
        "a" to AccentRow(anchor = "ā", right = listOf("á", "ǎ", "à")),
        "A" to AccentRow(anchor = "Ā", right = listOf("Á", "Ǎ", "À")),
        "v" to AccentRow(anchor = "ü", right = listOf("ǖ", "ǘ", "ǚ", "ǜ")),
        "V" to AccentRow(anchor = "Ü", right = listOf("Ǖ", "Ǘ", "Ǚ", "Ǜ")),
    )

    val all: Map<String, AccentRow> = letterAccents + StandardSymbolAccents.chineseSymbols

    fun forBase(base: String): AccentRow? =
        letterAccents[base] ?: StandardSymbolAccents.chineseForBase(base)
}
