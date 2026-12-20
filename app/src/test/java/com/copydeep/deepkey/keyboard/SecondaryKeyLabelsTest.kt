package com.copydeep.deepkey.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class SecondaryKeyLabelsTest {

    private fun letterKey(letter: Char) = KeySpec(
        id = "letter:$letter",
        type = KeyType.CHAR,
        chars = listOf(letter.toString(), letter.uppercase()),
        xRef = 0f,
        widthRef = 1f,
        row = 0,
    )

    @Test
    fun matchesTheEnglishKeyboardSuperscripts() {
        val expected = mapOf(
            'q' to "1", 'w' to "2", 'e' to "3", 'r' to "4", 't' to "5",
            'y' to "6", 'u' to "7", 'i' to "8", 'o' to "9", 'p' to "0",
            'a' to "~", 's' to "!", 'd' to "@", 'f' to "#", 'g' to "%",
            'h' to "'", 'j' to "&", 'k' to "*", 'l' to "?",
            'z' to "(", 'x' to ")", 'c' to "-", 'v' to "_", 'b' to ":",
            'n' to ";", 'm' to "/",
        )
        assertEquals(26, expected.size)
        for ((letter, symbol) in expected) {
            assertEquals(symbol, SecondaryKeyLabels.forLetter(letter))
            assertEquals(symbol, SecondaryKeyLabels.forKey(Plane.LETTERS, letterKey(letter)))
        }
    }

    @Test
    fun chineseKeyboardUsesCurlyQuotesOnHAndJ() {
        assertEquals("“", SecondaryKeyLabels.forLetter('h', chineseKeyboard = true))
        assertEquals("”", SecondaryKeyLabels.forLetter('j', chineseKeyboard = true))
        assertEquals("“", SecondaryKeyLabels.forKey(Plane.LETTERS, letterKey('h'), chineseKeyboard = true))
        assertEquals("”", SecondaryKeyLabels.forKey(Plane.LETTERS, letterKey('j'), chineseKeyboard = true))
        // Other keys keep the shared mapping.
        assertEquals("1", SecondaryKeyLabels.forLetter('q', chineseKeyboard = true))
        assertEquals("/", SecondaryKeyLabels.forLetter('m', chineseKeyboard = true))
    }

    @Test
    fun lookupIsCaseInsensitiveForShiftedLetters() {
        assertEquals("1", SecondaryKeyLabels.forLetter('Q'))
        assertEquals("!", SecondaryKeyLabels.forKey(Plane.LETTERS, letterKey('S')))
    }

    @Test
    fun nonLetterKeysAndOtherPlanesHaveNoSecondaryCharacter() {
        val digitKey = KeySpec(
            id = "char:1:0:0",
            type = KeyType.CHAR,
            chars = listOf("1"),
            xRef = 0f,
            widthRef = 1f,
            row = 0,
        )
        assertNull(SecondaryKeyLabels.forKey(Plane.LETTERS, digitKey))
        assertNull(SecondaryKeyLabels.forKey(Plane.NUMBERS, letterKey('q')))
        assertNull(SecondaryKeyLabels.forKey(Plane.SYMBOLS, letterKey('q')))
        assertNull(SecondaryKeyLabels.forLetter('!'))
        assertNotNull(SecondaryKeyLabels.forLetter('m'))
    }
}
