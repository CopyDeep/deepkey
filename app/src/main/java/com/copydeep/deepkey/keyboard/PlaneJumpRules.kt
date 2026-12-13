package com.copydeep.deepkey.keyboard

/**
 * iOS auto-return rules for keys on the numbers and symbols planes.
 *
 * Any character key that returns to the letters page on tap also returns when
 * one of its long-press variants is chosen (matched by the source base key).
 * Space returns only in Chinese mode when idle (never after a trackpad cursor
 * drag, and never when composing where Space acts as 选定 and stays on the page).
 */
object PlaneJumpRules {

    /** Characters that return to the Chinese letters page after a tap or accent selection. */
    private val CHINESE_JUMP_CHARS = setOf(
        // Numbers page.
        "；", "（", "）", "@", "“", "”", "。", "，", "、", "？", "！",
        // Symbols page.
        "【", "】", "｛", "｝", "#", "%", "^", "*", "+", "=", "_", "\\",
        "｜", "《", "》", "&", "·", "'",
    )

    /** The apostrophe key's raw value and long-press base key (both EN and ZH). */
    const val APOSTROPHE_KEY = "'"

    fun charReturnsToLetters(mode: InputMode, baseKey: String): Boolean =
        if (mode.isChinese) {
            baseKey in CHINESE_JUMP_CHARS
        } else {
            baseKey == APOSTROPHE_KEY
        }

    fun spaceReturnsToLetters(mode: InputMode): Boolean =
        mode.isChinese
}
