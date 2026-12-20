package com.copydeep.deepkey.packs.zhqwerty

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ZhAccentRowsTest {

    @Test
    fun everyRowHasAnAnchorInsideTheRow() {
        ZhAccentRows.all.forEach { (base, row) ->
            assertTrue("$base has no anchor", row.anchor.isNotEmpty())
            val rowItems = row.left + row.anchor + row.right
            assertEquals("$base size", rowItems.size, row.size)
            assertEquals("$base anchor list", rowItems[row.left.size], row.anchor)
        }
    }

    @Test
    fun lowercaseAndUppercaseToneRowsMatch() {
        assertEquals(4, ZhAccentRows.forBase("u")!!.size)
        assertEquals(5, ZhAccentRows.forBase("v")!!.size)

        val e = ZhAccentRows.forBase("e")!!
        assertEquals("ē", e.anchor)
        assertEquals(emptyList<String>(), e.left)
        assertEquals(listOf("é", "ě", "è"), e.right)

        val u = ZhAccentRows.forBase("u")!!
        assertEquals("ù", u.anchor)
        assertEquals(listOf("ū", "ú", "ǔ"), u.left)

        val v = ZhAccentRows.forBase("v")!!
        assertEquals("ü", v.anchor)
        assertEquals(listOf("ǖ", "ǘ", "ǚ", "ǜ"), v.right)

        assertEquals("Ē", ZhAccentRows.forBase("E")!!.anchor)
        assertEquals("Ù", ZhAccentRows.forBase("U")!!.anchor)
        assertEquals("Ü", ZhAccentRows.forBase("V")!!.anchor)
    }

    @Test
    fun numberRowsKeepTheirMeasuredAnchors() {
        val four = ZhAccentRows.forBase("4")!!
        assertEquals("4", four.anchor)
        assertEquals(listOf("⒋", "④", "肆"), four.left)
        assertEquals("㈣", four.right.last())

        val closeParen = ZhAccentRows.forBase("）")!!
        assertEquals(listOf(")"), closeParen.left)
        assertEquals("）", closeParen.anchor)

        val yen = ZhAccentRows.forBase("¥")!!
        assertEquals(6, yen.left.size)
        assertEquals("¥", yen.anchor)
        assertEquals(listOf("￥"), yen.right)

        assertEquals("“", ZhAccentRows.forBase("“")!!.anchor)
        assertEquals("。", ZhAccentRows.forBase("。")!!.anchor)
    }

    @Test
    fun plainKeysHaveNoLongPressRows() {
        assertNull(ZhAccentRows.forBase("、"))
        assertNull(ZhAccentRows.forBase("—"))
        assertNull(ZhAccentRows.forBase("$"))
    }

    @Test
    fun symbolRowsKeepTheirAnchors() {
        assertEquals("【", ZhAccentRows.forBase("【")!!.anchor)
        assertEquals(listOf("|"), ZhAccentRows.forBase("｜")!!.right)
        assertEquals("'", ZhAccentRows.forBase("'")!!.anchor)
        assertEquals(
            listOf("`", "‘", "’", "＇"),
            ZhAccentRows.forBase("'")!!.left,
        )
        assertNull(ZhAccentRows.forBase("‘"))
    }

    @Test
    fun widthBadgeIsOnlyUsedByPunctuationRows() {
        assertTrue(ZhAccentRows.forBase("？")!!.showWidthBadge)
        assertTrue(ZhAccentRows.forBase("'")!!.showWidthBadge)
        assertFalse(ZhAccentRows.forBase("e")!!.showWidthBadge)
        assertFalse(ZhAccentRows.forBase("4")!!.showWidthBadge)
        assertFalse(ZhAccentRows.forBase("…")!!.showWidthBadge)
        assertFalse(ZhAccentRows.forBase("·")!!.showWidthBadge)
    }
}
