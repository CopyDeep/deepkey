package com.copydeep.deepkey.packs.zht9

import com.copydeep.deepkey.core.model.KeyPageId
import com.copydeep.deepkey.core.model.KeyType
import com.copydeep.deepkey.core.model.KeyboardPackId
import com.copydeep.deepkey.core.model.Plane
import com.copydeep.deepkey.core.spi.KeyboardFieldConfig
import com.copydeep.deepkey.core.spi.PageSwitchRequest
import com.copydeep.deepkey.core.tuning.KeyboardStrings
import com.copydeep.deepkey.keyboard.KeyboardMetrics
import com.copydeep.deepkey.keyboard.pack.HostPageBuildContext
import com.copydeep.deepkey.keyboard.style.KeyboardEnvironment
import com.copydeep.deepkey.keyboard.style.KeyboardOrientation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ZhT9PackTest {

    private fun env(landscape: Boolean): KeyboardEnvironment = KeyboardEnvironment(
        windowWidthPx = if (landscape) 2400 else 1080,
        displayWidthPx = if (landscape) 2400 else 1080,
        displayHeightPx = if (landscape) 1080 else 2400,
        density = 3.0f,
        windowLeftPx = 0f,
        orientation = if (landscape) KeyboardOrientation.LANDSCAPE else KeyboardOrientation.PORTRAIT,
        isButtonNavigation = false,
    )

    @Test
    fun capabilitiesPageTransitionsAndNumericFieldFallbackMatchContract() {
        assertEquals(KeyboardPackId.ZH_T9, ZhT9Pack.id)
        assertTrue(ZhT9Pack.capabilities.usesT9Grid)
        assertTrue(ZhT9Pack.capabilities.usesComposingEngine)
        assertFalse(ZhT9Pack.capabilities.isAsciiSafe)
        assertTrue(ZhT9Pack.usesTopSuggestionBar(env(landscape = false)))
        assertFalse(ZhT9Pack.usesTopSuggestionBar(env(landscape = true)))

        assertEquals(KeyPageId.LETTERS, ZhT9Pack.resolveInitialPage(KeyboardFieldConfig()))
        assertEquals(KeyPageId.NUMBERS, ZhT9Pack.resolveInitialPage(KeyboardFieldConfig(initialPlane = Plane.NUMBERS)))

        assertEquals(KeyPageId.NUMBERS_MORE, ZhT9Pack.resolvePageSwitch(KeyPageId.NUMBERS, PageSwitchRequest.ToggleMore))
        assertEquals(KeyPageId.NUMBERS, ZhT9Pack.resolvePageSwitch(KeyPageId.NUMBERS_MORE, PageSwitchRequest.ToggleMore))
        assertEquals(KeyPageId.SYMBOLS_PRIMARY, ZhT9Pack.resolvePageSwitch(KeyPageId.LETTERS, PageSwitchRequest.ToSymbols))
        assertEquals(KeyPageId.SYMBOLS_SECONDARY, ZhT9Pack.resolvePageSwitch(KeyPageId.SYMBOLS_PRIMARY, PageSwitchRequest.ToSymbols))
        assertEquals(KeyPageId.SYMBOLS_PRIMARY, ZhT9Pack.resolvePageSwitch(KeyPageId.SYMBOLS_SECONDARY, PageSwitchRequest.ToNumbers))

        // Numeric field (!chineseInputAllowed): alpha switch from symbols returns to NUMBERS, never LETTERS.
        assertEquals(
            KeyPageId.NUMBERS,
            ZhT9Pack.resolvePageSwitch(KeyPageId.SYMBOLS_PRIMARY, PageSwitchRequest.ToLetters, chineseInputAllowed = false),
        )
        assertNull(
            ZhT9Pack.resolvePageSwitch(KeyPageId.NUMBERS, PageSwitchRequest.ToLetters, chineseInputAllowed = false),
        )
        assertEquals(KeyPageId.NUMBERS, ZhT9Pack.returnPageId(chineseInputAllowed = false))
        assertEquals(KeyPageId.LETTERS, ZhT9Pack.returnPageId(chineseInputAllowed = true))
    }

    @Test
    fun symbolPageFallsBackToAsciiTablesWhenChineseDisallowed() {
        val portrait = env(landscape = false)
        val metrics = KeyboardMetrics.compute(portrait, suggestionBarVisible = true)

        val zhSymKeys = ZhT9Pack.buildKeyRects(
            pageId = KeyPageId.SYMBOLS_PRIMARY,
            context = HostPageBuildContext(portrait, metrics, composing = false, chineseInputAllowed = true, suggestionBarVisible = true),
            extension = null,
        )
        assertEquals(KeyboardStrings.PINYIN_ZH, zhSymKeys.first { it.key.type == KeyType.SWITCH_ALPHA }.key.label)
        assertTrue(zhSymKeys.any { it.key.chars.firstOrNull() == "。" })

        val asciiSymKeys = ZhT9Pack.buildKeyRects(
            pageId = KeyPageId.SYMBOLS_PRIMARY,
            context = HostPageBuildContext(portrait, metrics, composing = false, chineseInputAllowed = false, suggestionBarVisible = true),
            extension = null,
        )
        assertEquals(KeyboardStrings.NUMBERS, asciiSymKeys.first { it.key.type == KeyType.SWITCH_ALPHA }.key.label)
        assertEquals(KeyboardStrings.SPACE_ZH, asciiSymKeys.first { it.key.type == KeyType.SPACE }.key.label)
        assertTrue(asciiSymKeys.any { it.key.chars.firstOrNull() == ":" })
        assertFalse(asciiSymKeys.any { it.key.chars.firstOrNull() == "。" })
    }
}
