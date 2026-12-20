package com.copydeep.deepkey

import com.copydeep.deepkey.core.model.FullPageId
import com.copydeep.deepkey.core.model.KeyPageId
import com.copydeep.deepkey.core.model.Plane
import com.copydeep.deepkey.keyboard.KeyboardUiState
import com.copydeep.deepkey.keyboard.KeyboardView
import com.copydeep.deepkey.packs.enqwerty.EnQwertyPack
import com.copydeep.deepkey.packs.zht9.ZhT9Pack
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class KeyboardRestorePageIdTest {

    @Test
    fun restoreUiStateNeverInjectsInvalidSymbolsPageIdIntoZhT9Pack() {
        val legacySymbolsState = KeyboardUiState(
            plane = Plane.SYMBOLS,
            page = FullPageId.EMOJI,
            pageId = null,
        )
        val resolvedT9 = KeyboardView.resolveRestoredPageId(
            state = legacySymbolsState,
            pack = ZhT9Pack,
            chineseInputAllowed = true,
        )
        assertTrue("resolved pageId must exist in ZhT9Pack.pages", resolvedT9 in ZhT9Pack.pages)
        assertEquals(KeyPageId.SYMBOLS_PRIMARY, resolvedT9)

        // Invalid explicit pageId for ZhT9Pack is also rejected and mapped safely.
        val invalidExplicit = legacySymbolsState.copy(pageId = KeyPageId.SYMBOLS)
        assertEquals(
            KeyPageId.SYMBOLS_PRIMARY,
            KeyboardView.resolveRestoredPageId(invalidExplicit, ZhT9Pack, chineseInputAllowed = true),
        )

        // QWERTY pack still maps Plane.SYMBOLS cleanly to KeyPageId.SYMBOLS.
        assertEquals(
            KeyPageId.SYMBOLS,
            KeyboardView.resolveRestoredPageId(legacySymbolsState, EnQwertyPack, chineseInputAllowed = false),
        )
    }
}
