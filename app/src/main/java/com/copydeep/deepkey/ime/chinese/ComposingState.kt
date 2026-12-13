package com.copydeep.deepkey.ime.chinese

/**
 * Chinese composing state: the readable composing [text] shown as marked text
 * in the editor, the ordered [candidates] shown in the candidate bar, and
 * T9-specific first-syllable [pinyinOptions] / [selectedPinyinIndex].
 *
 * [rawBuffer] holds the raw input tokens needed to restore the composition
 * across a configuration change or cold-start engine handoff (identical to
 * [text] in QWERTY; raw digits/letters/delimiters in T9).
 */
data class ComposingState(
    val text: String,
    val candidates: List<String>,
    val pinyinOptions: List<String> = emptyList(),
    val selectedPinyinIndex: Int = -1,
    val rawBuffer: String = text,
    /**
     * Encoded locked T9 syllable prefix (`"mi"`, `"mi'gao"`, or trailing `"~mi"`
     * for an active「选拼音」cycled highlight), or null when unlocked / QWERTY.
     */
    val lockedPinyin: String? = pinyinOptions.getOrNull(selectedPinyinIndex),
)
