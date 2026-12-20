package com.copydeep.deepkey.packs.zht9

import com.copydeep.deepkey.core.model.T9Page

import com.copydeep.deepkey.core.model.KeyType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class T9LayoutTest {

    @Test
    fun letterPageContainsExpected17KeysWithDoubleHeightGlobeAndReturn() {
        val idle = T9Layout.keys(T9Page.LETTERS, composing = false)
        assertEquals(17, idle.size)

        val letters = idle.filter { it.type == KeyType.T9_LETTER }
        assertEquals(
            listOf("2" to "ABC", "3" to "DEF", "4" to "GHI", "5" to "JKL", "6" to "MNO", "7" to "PQRS", "8" to "TUV", "9" to "WXYZ"),
            letters.map { it.chars.first() to it.label },
        )

        val globe = idle.first { it.type == KeyType.LANGUAGE }
        assertEquals(2, globe.row)
        assertEquals(2, globe.rowSpan)

        val ret = idle.first { it.type == KeyType.RETURN }
        assertEquals(2, ret.row)
        assertEquals(2, ret.rowSpan)

        val space = idle.first { it.type == KeyType.SPACE }
        assertEquals("空格", space.label)
        assertEquals(T9Metrics.DOUBLE_COL_WIDTH_PT, space.widthRef, 0.001f)

        val kaomoji = idle.first { it.type == KeyType.KAOMOJI }
        assertEquals("^_^", kaomoji.label)
        assertEquals(true, kaomoji.modifierCap)

        // Composing switches ^_^ -> 分隔 and 空格 -> 选定.
        val composing = T9Layout.keys(T9Page.LETTERS, composing = true)
        assertEquals(17, composing.size)
        assertEquals("分隔", composing.first { it.type == KeyType.T9_DELIMITER }.label)
        assertEquals("选定", composing.first { it.type == KeyType.SPACE }.label)
        assertTrue(composing.none { it.type == KeyType.KAOMOJI })
    }

    @Test
    fun numbersAndMorePagesContainExpectedKeysWithin440PtGrid() {
        val numbers = T9Layout.keys(T9Page.NUMBERS, composing = false)
        assertEquals(18, numbers.size)
        assertEquals("拼音", numbers.first { it.type == KeyType.SWITCH_ALPHA }.label)
        assertEquals("#@¥", numbers.first { it.type == KeyType.SWITCH_SYMBOLS }.label)
        assertEquals("更多", numbers.first { it.type == KeyType.T9_MORE }.label)
        assertEquals(".,:", numbers.first { it.type == KeyType.T9_PUNCT_CYCLE }.label)
        assertEquals(
            listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "0"),
            numbers.filter { it.type == KeyType.CHAR }.map { it.chars.first() },
        )

        val more = T9Layout.keys(T9Page.NUMBERS_MORE, composing = true)
        assertEquals(18, more.size)
        // Celsius must stay single-char U+2103 ("℃"), verified on iOS 18 Chinese T9.
        assertEquals(
            listOf("¥", "℃", "%", ",", "+", "-", ":", "/", "=", ".", "_"),
            more.filter { it.type == KeyType.CHAR }.map { it.chars.first() },
        )
        assertEquals("选定", more.first { it.type == KeyType.SPACE }.label)

        // Every key across all T9 grid pages stays inside [3, 437] and rows [0..3].
        for (page in listOf(T9Page.LETTERS, T9Page.NUMBERS, T9Page.NUMBERS_MORE)) {
            val keys = T9Layout.keys(page, composing = false)
            for (k in keys) {
                assertTrue("${k.id} left >= 3", k.xRef >= 3f - 0.01f)
                assertTrue("${k.id} right <= 437", k.xRef + k.widthRef <= 437f + 0.01f)
                assertTrue("${k.id} rows within 0..4", k.row >= 0 && k.row + k.rowSpan <= 4)
            }
        }
    }

    @Test
    fun landscapeKeysMatchPortraitRosterAndReserveMiddleLeftPanel() {
        val panelLeft = T9Metrics.LANDSCAPE_PANEL_X_PT
        val panelRight = panelLeft + T9Metrics.LANDSCAPE_PANEL_WIDTH_PT
        for (page in listOf(T9Page.LETTERS, T9Page.NUMBERS, T9Page.NUMBERS_MORE)) {
            for (composing in listOf(false, true)) {
                val portrait = T9Layout.keys(page, composing = composing, landscape = false)
                val landscape = T9Layout.keys(page, composing = composing, landscape = true)
                assertEquals(portrait.map { it.id }, landscape.map { it.id })
                assertEquals(portrait.map { it.type }, landscape.map { it.type })
                assertEquals(portrait.map { it.row to it.rowSpan }, landscape.map { it.row to it.rowSpan })

                for (k in landscape) {
                    val left = k.xRef
                    val right = k.xRef + k.widthRef
                    assertTrue("${k.id} left >= 0", left >= -0.01f)
                    assertTrue("${k.id} right <= 715", right <= T9Metrics.LANDSCAPE_REFERENCE_WIDTH_PT + 0.01f)
                    // No key may overlap the middle-left candidate+pinyin panel [81.2, 390.2].
                    val overlapsPanel = left < panelRight - 0.01f && right > panelLeft + 0.01f
                    assertTrue("${k.id} [$left, $right] must not overlap panel [$panelLeft, $panelRight]", !overlapsPanel)
                }
            }
        }
        val letterSpace = T9Layout.keys(T9Page.LETTERS, composing = false, landscape = true)
            .first { it.type == KeyType.SPACE }
        assertEquals(T9Metrics.LANDSCAPE_DOUBLE_COL_WIDTH_PT, letterSpace.widthRef, 0.001f)
    }
}
