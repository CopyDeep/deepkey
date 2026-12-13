package com.copydeep.deepkey.keyboard

import com.copydeep.deepkey.ime.clipboard.ClipboardTab
import com.copydeep.deepkey.ime.emoji.EmojiCategory
import com.copydeep.deepkey.keyboard.gesture.ShiftState
import com.copydeep.deepkey.keyboard.t9.T9Page

/** Full-page picker currently replacing the normal key layout. */
enum class KeyboardPage { EMOJI, CLIPBOARD }

/**
 * Navigation state preserved across a configuration change for the same
 * editor field. The plane, T9 page, full-page picker position, kaomoji strip
 * and Shift/Caps survive; the expanded candidate panel, candidate/strip scroll
 * positions and transient gestures are reset by the normal input-view start.
 */
data class KeyboardUiState(
    val plane: Plane,
    val page: KeyboardPage? = null,
    val emojiCategory: EmojiCategory = EmojiCategory.SMILEYS_PEOPLE,
    val emojiFirstIndex: Int = 0,
    val clipboardTab: ClipboardTab = ClipboardTab.RECENT,
    val kaomojiActive: Boolean = false,
    val shiftState: ShiftState = ShiftState.OFF,
    val shiftManual: Boolean = false,
    val t9Page: T9Page = T9Page.LETTERS,
)
