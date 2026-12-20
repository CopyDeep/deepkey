package com.copydeep.deepkey.ime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SmartPunctuationTest {

    private fun transform(input: String, before: String) =
        SmartPunctuation.transform(input, before)

    @Test
    fun doubleQuoteOpensAtStartAndAfterSpace() {
        assertEquals("“", transform("\"", "")?.text)
        assertEquals("“", transform("\"", "hello ")?.text)
        assertEquals("“", transform("\"", "(")?.text)
    }

    @Test
    fun doubleQuoteClosesAfterText() {
        assertEquals("”", transform("\"", "hello")?.text)
        assertEquals("”", transform("\"", "hello.")?.text)
    }

    @Test
    fun apostropheCurvesInsideWords() {
        assertEquals("’", transform("'", "don")?.text)
        assertEquals("‘", transform("'", " ")?.text)
        assertEquals("’", transform("'", "don’t")?.text)
    }

    @Test
    fun doubleHyphenBecomesEmDash() {
        val replacement = transform("-", "well-")
        assertEquals("—", replacement?.text)
        assertEquals(1, replacement?.deleteBeforeCodePoints)
        assertNull(transform("-", "well"))
        assertEquals("—", transform("-", "-")?.text)
    }

    @Test
    fun thirdDotBecomesEllipsis() {
        val replacement = transform(".", "wait..")
        assertEquals("…", replacement?.text)
        assertEquals(2, replacement?.deleteBeforeCodePoints)
        assertNull(transform(".", "wait."))
    }

    @Test
    fun otherCharactersAreUntouched() {
        assertNull(transform("a", "x"))
        assertNull(transform("?", "x"))
        assertNull(transform(",", "x"))
    }
}
