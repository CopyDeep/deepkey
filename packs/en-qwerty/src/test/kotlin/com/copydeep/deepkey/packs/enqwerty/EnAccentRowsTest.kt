package com.copydeep.deepkey.packs.enqwerty

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EnAccentRowsTest {

    private val lowercaseKeys = "wertyuioasdghklzcn"

    @Test
    fun everyRowHasAtLeastOneCandidate() {
        EnAccentRows.all.forEach { (base, row) ->
            assertTrue(
                "$base has no candidates",
                row.left.isNotEmpty() || row.right.isNotEmpty(),
            )
        }
    }

    @Test
    fun candidatesAreUniqueAndDoNotRepeatTheBase() {
        EnAccentRows.all.forEach { (base, row) ->
            val all = row.left + row.right
            assertEquals("duplicate candidate for $base", all.size, all.toSet().size)
            assertFalse(
                "$base repeats the base character",
                all.any { it == base },
            )
        }
    }

    @Test
    fun lowercaseAndUppercaseRowsHaveTheSameCellCount() {
        lowercaseKeys.forEach { lowerChar ->
            val lower = lowerChar.toString()
            val upper = lower.uppercase()
            val lowerRow = EnAccentRows.forBase(lower)
            val upperRow = EnAccentRows.forBase(upper)
            assertNotNull("missing lowercase row $lower", lowerRow)
            assertNotNull("missing uppercase row $upper", upperRow)
            assertEquals(
                "cell count differs for $lower/$upper",
                lowerRow!!.size,
                upperRow!!.size,
            )
        }
    }

    @Test
    fun measuredBasePositionsAreKept() {
        assertEquals(0, EnAccentRows.forBase("a")!!.left.size)
        assertEquals(0, EnAccentRows.forBase("c")!!.left.size)
        assertEquals(3, EnAccentRows.forBase("y")!!.left.size)
        assertEquals(2, EnAccentRows.forBase("e")!!.left.size)
        assertEquals(7, EnAccentRows.forBase("i")!!.left.size)
        assertEquals(8, EnAccentRows.forBase("u")!!.left.size)
        assertEquals(10, EnAccentRows.forBase("o")!!.left.size)
        assertEquals(1, EnAccentRows.forBase("k")!!.left.size)
        assertEquals(3, EnAccentRows.forBase("l")!!.left.size)
        assertEquals(4, EnAccentRows.forBase("n")!!.left.size)
    }

    @Test
    fun measuredPunctuationRowsAreKept() {
        assertEquals(listOf("°"), EnAccentRows.forBase("0")!!.left)
        assertEquals(listOf("–", "—", "•"), EnAccentRows.forBase("-")!!.right)
        assertEquals(listOf("\\"), EnAccentRows.forBase("/")!!.right)
        assertEquals(
            listOf("¢", "₽", "₩", "¥", "£", "€"),
            EnAccentRows.forBase("$")!!.left,
        )
        assertEquals(listOf("§"), EnAccentRows.forBase("&")!!.right)
        assertEquals(
            listOf("«", "»", "„", "“", "”"),
            EnAccentRows.forBase("\"")!!.left,
        )
        assertEquals(listOf("…"), EnAccentRows.forBase(".")!!.right)
        assertEquals(listOf("¿"), EnAccentRows.forBase("?")!!.right)
        assertEquals(listOf("¡"), EnAccentRows.forBase("!")!!.right)
        assertEquals(listOf("`", "‘", "’"), EnAccentRows.forBase("'")!!.left)
        assertEquals(listOf("‰"), EnAccentRows.forBase("%")!!.right)
        assertEquals(listOf("≈", "≠"), EnAccentRows.forBase("=")!!.left)
    }
}
