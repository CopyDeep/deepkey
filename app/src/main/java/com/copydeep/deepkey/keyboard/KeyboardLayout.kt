package com.copydeep.deepkey.keyboard

import com.copydeep.deepkey.keyboard.style.KeyboardStyles
import com.copydeep.deepkey.keyboard.style.LayoutSpec
import com.copydeep.deepkey.keyboard.tuning.KeyboardStrings

enum class Plane { LETTERS, NUMBERS, SYMBOLS }

enum class KeyType {
    CHAR,
    SHIFT,
    DELETE,
    SPACE,
    RETURN,
    SWITCH_NUMBERS,
    SWITCH_SYMBOLS,
    SWITCH_ALPHA,
    /** Toggles English and Chinese; occupies the iOS emoji-key slot. */
    LANGUAGE,
    /** Chinese symbols-page kaomoji key; opens the candidate strip. */
    KAOMOJI,
    /** T9 letter key (`ABC`..`WXYZ`): sends digit `2`–`9` to Rime T9 composing. */
    T9_LETTER,
    /** T9 punctuation cycling key (`,。?!` on letters, `.,:` on numbers). */
    T9_PUNCT_CYCLE,
    /** T9「选拼音」key: cycles locked first-syllable pinyin options. */
    T9_PINYIN_SELECT,
    /** T9「分隔」key (replaces `^^` while composing): sends `'` delimiter. */
    T9_DELIMITER,
    /** T9「更多」key on numbers page: toggles digits vs extra math/currency symbols. */
    T9_MORE,
}

/**
 * A key before layout. xRef/widthRef are in reference points at 440pt width,
 * measured from the iOS 18 reference screenshots.
 */
data class KeySpec(
    val id: String,
    val type: KeyType,
    /**
     * Display label. Required for keys without [chars]. CHAR keys normally
     * derive their face from [chars]; a non-empty label can still override it
     * for display without changing the committed value.
     */
    val label: String = "",
    val chars: List<String> = emptyList(),
    val xRef: Float,
    val widthRef: Float,
    val row: Int,
    /** Number of rows spanned vertically (`2` for T9 double-height Globe / Return). */
    val rowSpan: Int = 1,
    /** Optional cap-style override (e.g. T9 `^^` sits in the modifier column). */
    val modifierCap: Boolean? = null,
    /** Fixed candidate rows keyed by the exact base character (case-sensitive). */
    val accentRows: Map<String, AccentRow> = emptyMap(),
)

object KeyboardLayout {


    /**
     * Builds the keys in the style's reference space. Portrait uses 440pt
     * directly; landscape values are the measured 715pt content block mapped
     * into the same space so KeyboardView's scaleX math stays unchanged.
     */
    fun rows(
        plane: Plane,
        mode: InputMode = InputMode.ENGLISH,
        layout: LayoutSpec,
    ): List<List<KeySpec>> = when (plane) {
        Plane.LETTERS -> letterRows(layout, mode)
        Plane.NUMBERS -> if (mode == InputMode.ENGLISH) {
            englishNumberRows(layout)
        } else {
            chineseNumberRows(layout)
        }
        Plane.SYMBOLS -> if (mode == InputMode.ENGLISH) {
            englishSymbolRows(layout)
        } else {
            chineseSymbolRows(layout)
        }
    }

    /** Compatibility overload for callers that only know the orientation. */
    fun rows(
        plane: Plane,
        mode: InputMode = InputMode.ENGLISH,
        landscape: Boolean = false,
    ): List<List<KeySpec>> =
        rows(plane, mode, KeyboardStyles.forLandscape(landscape).layout)

    private fun accentRow(mode: InputMode, base: String): AccentRow? = when (mode) {
        InputMode.ENGLISH -> AccentRows.forBase(base)
        InputMode.CHINESE_PINYIN, InputMode.CHINESE_T9 -> ChineseAccentRows.forBase(base)
    }

    private fun letterKey(
        c: Char,
        x: Float,
        width: Float,
        row: Int,
        mode: InputMode,
    ): KeySpec {
        val lower = c.toString()
        val upper = c.uppercase()
        return KeySpec(
            id = "letter:$lower",
            type = KeyType.CHAR,
            chars = listOf(lower, upper),
            xRef = x,
            widthRef = width,
            row = row,
            accentRows = buildMap {
                accentRow(mode, lower)?.let { put(lower, it) }
                accentRow(mode, upper)?.let { put(upper, it) }
            },
        )
    }

    private fun charKey(
        base: String,
        x: Float,
        width: Float,
        row: Int,
        mode: InputMode,
    ): KeySpec = KeySpec(
        id = "char:$base:$row:$x",
        type = KeyType.CHAR,
        chars = listOf(base),
        xRef = x,
        widthRef = width,
        row = row,
        accentRows = accentRow(mode, base)?.let { mapOf(base to it) }.orEmpty(),
    )

    private fun letterRows(spec: LayoutSpec, mode: InputMode): List<List<KeySpec>> {
        val row1 = "qwertyuiop".mapIndexed { i, c ->
            letterKey(c, spec.outerMargin + i * spec.keyPitch, spec.keyWidth, 0, mode)
        }

        val row2 = "asdfghjkl".mapIndexed { i, c ->
            letterKey(c, spec.row2Side + i * spec.keyPitch, spec.keyWidth, 1, mode)
        }

        val row3 = mutableListOf<KeySpec>()
        row3 += KeySpec(
            id = "shift",
            type = KeyType.SHIFT,
            xRef = spec.outerMargin,
            widthRef = spec.wideModifier,
            row = 2,
        )
        "zxcvbnm".forEachIndexed { i, c ->
            row3 += letterKey(c, spec.row3LetterX + i * spec.row3LetterPitch, spec.keyWidth, 2, mode)
        }
        row3 += deleteKey(spec)

        return listOf(row1, row2, row3, bottomRow(Plane.LETTERS, mode, spec))
    }

    private fun englishNumberRows(spec: LayoutSpec): List<List<KeySpec>> {
        val row1 = "1234567890".mapIndexed { i, c ->
            charKey(c.toString(), spec.outerMargin + i * spec.keyPitch, spec.keyWidth, 0, InputMode.ENGLISH)
        }
        val row2Chars = listOf("-", "/", ":", ";", "(", ")", "$", "&", "@", "\"")
        val row2 = row2Chars.mapIndexed { i, c ->
            charKey(c, spec.outerMargin + i * spec.keyPitch, spec.keyWidth, 1, InputMode.ENGLISH)
        }

        val row3 = mutableListOf<KeySpec>()
        row3 += KeySpec(
            id = "switch_symbols",
            type = KeyType.SWITCH_SYMBOLS,
            label = KeyboardStrings.SYMBOLS_QWERTY,
            xRef = spec.outerMargin,
            widthRef = spec.wideModifier,
            row = 2,
        )
        val middle = listOf(".", ",", "?", "!", "'")
        middle.forEachIndexed { i, c ->
            row3 += charKey(
                c,
                spec.middleFiveX + i * spec.middleFivePitch,
                spec.middleFiveWidth,
                2,
                InputMode.ENGLISH,
            )
        }
        row3 += deleteKey(spec)

        return listOf(row1, row2, row3, bottomRow(Plane.NUMBERS, InputMode.ENGLISH, spec))
    }

    private fun chineseNumberRows(spec: LayoutSpec): List<List<KeySpec>> {
        val mode = InputMode.CHINESE_PINYIN
        val row1 = "1234567890".mapIndexed { i, c ->
            charKey(c.toString(), spec.outerMargin + i * spec.keyPitch, spec.keyWidth, 0, mode)
        }
        val row2Chars = listOf("-", "/", "：", "；", "（", "）", "¥", "@", "“", "”")
        val row2 = row2Chars.mapIndexed { i, c ->
            charKey(c, spec.outerMargin + i * spec.keyPitch, spec.keyWidth, 1, mode)
        }

        val row3 = mutableListOf<KeySpec>()
        row3 += KeySpec(
            id = "switch_symbols",
            type = KeyType.SWITCH_SYMBOLS,
            label = KeyboardStrings.SYMBOLS_QWERTY,
            xRef = spec.outerMargin,
            widthRef = spec.wideModifier,
            row = 2,
        )
        val middle = listOf("。", "，", "、", "？", "！", ".")
        middle.forEachIndexed { i, c ->
            row3 += charKey(
                c,
                spec.middleSixX + i * spec.middleSixPitch,
                spec.middleSixWidth,
                2,
                mode,
            )
        }
        row3 += deleteKey(spec)

        return listOf(row1, row2, row3, bottomRow(Plane.NUMBERS, mode, spec))
    }

    private fun englishSymbolRows(spec: LayoutSpec): List<List<KeySpec>> {
        val row1Chars = listOf("[", "]", "{", "}", "#", "%", "^", "*", "+", "=")
        val row1 = row1Chars.mapIndexed { i, c ->
            charKey(c, spec.outerMargin + i * spec.keyPitch, spec.keyWidth, 0, InputMode.ENGLISH)
        }
        val row2Chars = listOf("_", "\\", "|", "~", "<", ">", "€", "£", "¥", "•")
        val row2 = row2Chars.mapIndexed { i, c ->
            charKey(c, spec.outerMargin + i * spec.keyPitch, spec.keyWidth, 1, InputMode.ENGLISH)
        }

        val row3 = mutableListOf<KeySpec>()
        row3 += KeySpec(
            id = "switch_numbers",
            type = KeyType.SWITCH_NUMBERS,
            label = KeyboardStrings.NUMBERS,
            xRef = spec.outerMargin,
            widthRef = spec.wideModifier,
            row = 2,
        )
        val middle = listOf(".", ",", "?", "!", "'")
        middle.forEachIndexed { i, c ->
            row3 += charKey(
                c,
                spec.middleFiveX + i * spec.middleFivePitch,
                spec.middleFiveWidth,
                2,
                InputMode.ENGLISH,
            )
        }
        row3 += deleteKey(spec)

        return listOf(row1, row2, row3, bottomRow(Plane.SYMBOLS, InputMode.ENGLISH, spec))
    }

    private fun chineseSymbolRows(spec: LayoutSpec): List<List<KeySpec>> {
        val mode = InputMode.CHINESE_PINYIN
        val row1Chars = listOf("【", "】", "｛", "｝", "#", "%", "^", "*", "+", "=")
        val row1 = row1Chars.mapIndexed { i, c ->
            charKey(c, spec.outerMargin + i * spec.keyPitch, spec.keyWidth, 0, mode)
        }
        val row2Chars = listOf("_", "—", "\\", "｜", "～", "《", "》", "$", "&", "·")
        val row2 = row2Chars.mapIndexed { i, c ->
            charKey(c, spec.outerMargin + i * spec.keyPitch, spec.keyWidth, 1, mode)
        }

        val row3 = mutableListOf<KeySpec>()
        row3 += KeySpec(
            id = "switch_numbers",
            type = KeyType.SWITCH_NUMBERS,
            label = KeyboardStrings.NUMBERS,
            xRef = spec.outerMargin,
            widthRef = spec.wideModifier,
            row = 2,
        )
        val middle = listOf("…", "，", KeyboardStrings.KAOMOJI, "？", "！", "'")
        middle.forEachIndexed { i, c ->
            val x = spec.middleSixX + i * spec.middleSixPitch
            row3 += if (c == KeyboardStrings.KAOMOJI) {
                KeySpec(
                    id = "kaomoji",
                    type = KeyType.KAOMOJI,
                    label = c,
                    xRef = x,
                    widthRef = spec.middleSixWidth,
                    row = 2,
                )
            } else {
                charKey(c, x, spec.middleSixWidth, 2, mode)
            }
        }
        row3 += deleteKey(spec)

        return listOf(row1, row2, row3, bottomRow(Plane.SYMBOLS, mode, spec))
    }

    private fun deleteKey(spec: LayoutSpec) = KeySpec(
        id = "delete",
        type = KeyType.DELETE,
        xRef = spec.row3DeleteX,
        widthRef = spec.row3DeleteWidth,
        row = 2,
    )

    private fun bottomRow(plane: Plane, mode: InputMode, spec: LayoutSpec): List<KeySpec> {
        val chinese = mode.isChinese
        val left = when (plane) {
            Plane.LETTERS -> KeySpec(
                id = "switch_numbers",
                type = KeyType.SWITCH_NUMBERS,
                label = KeyboardStrings.NUMBERS,
                xRef = spec.outerMargin,
                widthRef = spec.bottomLeftWidth,
                row = 3,
            )
            Plane.NUMBERS, Plane.SYMBOLS -> KeySpec(
                id = "switch_alpha",
                type = KeyType.SWITCH_ALPHA,
                label = if (chinese) KeyboardStrings.PINYIN_ZH else KeyboardStrings.ABC,
                xRef = spec.outerMargin,
                widthRef = spec.bottomLeftWidth,
                row = 3,
            )
        }
        val language = KeySpec(
            id = "language",
            type = KeyType.LANGUAGE,
            xRef = spec.bottomLanguageX,
            widthRef = spec.bottomLanguageWidth,
            row = 3,
        )
        val space = KeySpec(
            id = "space",
            type = KeyType.SPACE,
            label = KeyboardStrings.spaceLabel(chinese),
            xRef = spec.bottomSpaceX,
            widthRef = spec.bottomSpaceWidth,
            row = 3,
        )
        val returnKey = KeySpec(
            id = "return",
            type = KeyType.RETURN,
            label = KeyboardStrings.returnLabel(chinese),
            xRef = spec.bottomReturnX,
            widthRef = spec.bottomReturnWidth,
            row = 3,
        )
        if (plane == Plane.LETTERS) {
            // Reference layout: the comma key sits directly left of Space and
            // the period key directly right of it. Chinese keyboards commit
            // full-width punctuation, English keyboards ASCII punctuation.
            return listOf(
                left,
                language,
                charKey(
                    base = if (chinese) "，" else ",",
                    x = spec.bottomCommaX,
                    width = spec.bottomCommaWidth,
                    row = 3,
                    mode = mode,
                ),
                space.copy(
                    xRef = spec.bottomPunctSpaceX,
                    widthRef = spec.bottomPunctSpaceWidth,
                ),
                charKey(
                    base = if (chinese) "。" else ".",
                    x = spec.bottomPeriodX,
                    width = spec.bottomPeriodWidth,
                    row = 3,
                    mode = mode,
                ),
                returnKey.copy(
                    xRef = spec.bottomPunctReturnX,
                    widthRef = spec.bottomPunctReturnWidth,
                ),
            )
        }
        return listOf(left, language, space, returnKey)
    }
}
