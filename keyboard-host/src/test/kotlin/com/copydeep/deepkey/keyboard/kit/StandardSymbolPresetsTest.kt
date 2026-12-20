package com.copydeep.deepkey.keyboard.kit

import com.copydeep.deepkey.core.model.KeyType
import com.copydeep.deepkey.core.tuning.KeyboardStrings
import com.copydeep.deepkey.keyboard.style.KeyboardStyles
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StandardSymbolPresetsTest {

    @Test
    fun chineseSymbolKitBuildsSixKeyMiddleRowsAndKaomoji() {
        val layout = KeyboardStyles.forLandscape(false).layout
        val numbers = QwertySymbolKit.chineseNumberRows(layout)
        val symbols = QwertySymbolKit.chineseSymbolRows(layout)

        // Row 3 has switch + 6 middle keys + delete = 8 keys.
        assertEquals(8, numbers[2].size)
        assertEquals(8, symbols[2].size)
        assertEquals(KeyboardStrings.PINYIN_ZH, numbers[3][0].label)
        assertEquals(KeyType.KAOMOJI, symbols[2][3].type)
        assertEquals(KeyboardStrings.KAOMOJI, symbols[2][3].label)
    }

    @Test
    fun symbolAccentsPopulateAsciiAnchorAndChineseWidthBadges() {
        val dollar = StandardSymbolAccents.asciiForBase("$")
        assertNotNull(dollar)
        assertEquals("$", dollar!!.anchor)
        assertTrue(dollar.left.contains("€"))
        assertNull(StandardSymbolAccents.asciiForBase("e"))

        val colon = StandardSymbolAccents.chineseForBase("：")
        assertNotNull(colon)
        assertEquals("：", colon!!.anchor)
        assertTrue(colon.showWidthBadge)
        assertNull(StandardSymbolAccents.chineseForBase("v"))
    }

    @Test
    fun symbolJumpRulesMatchAsciiAndChineseDefaults() {
        assertTrue(StandardSymbolJumpRules.charReturnsToLetters(chinese = false, baseKey = "'"))
        assertFalse(StandardSymbolJumpRules.charReturnsToLetters(chinese = false, baseKey = "."))
        assertFalse(StandardSymbolJumpRules.spaceReturnsToLetters(chinese = false))

        assertTrue(StandardSymbolJumpRules.charReturnsToLetters(chinese = true, baseKey = "。"))
        assertTrue(StandardSymbolJumpRules.charReturnsToLetters(chinese = true, baseKey = "【"))
        assertFalse(StandardSymbolJumpRules.charReturnsToLetters(chinese = true, baseKey = "1"))
        assertTrue(StandardSymbolJumpRules.spaceReturnsToLetters(chinese = true))
    }
}
