package com.copydeep.deepkey.keyboard

import com.copydeep.deepkey.core.model.ClipboardTab
import com.copydeep.deepkey.core.model.EmojiCategory
import com.copydeep.deepkey.core.model.FullPageId
import com.copydeep.deepkey.core.model.KeyPageId
import com.copydeep.deepkey.core.model.Plane
import com.copydeep.deepkey.core.model.ShiftState

/** Full-page picker currently replacing the normal key layout. */
typealias KeyboardPage = FullPageId

/**
 * Navigation state preserved across a configuration change for the same
 * editor field. The active page, full-page picker position, kaomoji strip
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
    val pageId: KeyPageId? = null,
)
