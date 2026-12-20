package com.copydeep.deepkey.ime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TextReplacementEngineTest {

    private val engine = TextReplacementEngine(
        listOf(
            TextReplacement("omw", "On my way!"),
            TextReplacement("addr", "221B Baker Street"),
            TextReplacement("multi", "line one\nline two\twith tab"),
        ),
    )

    @Test
    fun matchesExactTrailingToken() {
        val match = engine.match("I am omw")
        assertNotNull(match)
        assertEquals("On my way!", match!!.replacement.phrase)
        assertEquals(3, match.shortcutCodePoints)
    }

    @Test
    fun shortcutIsCaseSensitiveAndTokenBounded() {
        assertNull(engine.match("I am OMW"))
        assertNull(engine.match("I am awesome"))
        assertNull(engine.match("I am omw "))
        assertNull(engine.match("omwx"))
    }

    @Test
    fun unicodeShortcutCountsCodePoints() {
        val emojiEngine = TextReplacementEngine(listOf(TextReplacement("😀", "grin")))
        val match = emojiEngine.match("hi 😀")
        assertEquals(1, match?.shortcutCodePoints)
    }

    @Test
    fun sanitizeRejectsInvalidAndDeduplicatesKeepingLast() {
        val entries = TextReplacementEngine.sanitize(
            listOf(
                TextReplacement("", "x"),
                TextReplacement("has space", "x"),
                TextReplacement("ok", "first"),
                TextReplacement("ok", "second"),
                TextReplacement("bad", ""),
                TextReplacement("x".repeat(33), "too long"),
            ),
        )
        assertEquals(
            listOf(TextReplacement("", "x"), TextReplacement("ok", "second")),
            entries,
        )
    }

    @Test
    fun codecRoundTripsEscapedCharacters() {
        val original = listOf(
            TextReplacement("sig", "Alice\nline\ttab\\slash"),
            TextReplacement("omw", "On my way!"),
        )
        val decoded = TextReplacementEngine.decode(TextReplacementEngine.encode(original))
        assertEquals(original, decoded)
    }

    @Test
    fun decodeSkipsMalformedLines() {
        val decoded = TextReplacementEngine.decode("good\tPhrase\nno-tab-line\n\tDictionary word\n")
        assertEquals(
            listOf(TextReplacement("good", "Phrase"), TextReplacement("", "Dictionary word")),
            decoded,
        )
    }

    @Test
    fun blankShortcutPhrasesWorkAsDictionaryWords() {
        val dictionary = TextReplacementEngine(
            listOf(
                TextReplacement("", "DeepKey"),
                TextReplacement("", "Dictionary"),
            ),
        )
        assertEquals(listOf("DeepKey"), dictionary.dictionaryMatches("deep"))
        assertEquals(listOf("DeepKey"), dictionary.dictionaryMatches("Deep"))
        assertEquals(emptyList<String>(), dictionary.dictionaryMatches("d"))
        assertNull(dictionary.match("DeepKey"))
    }

    @Test
    fun validationBounds() {
        assertTrue(TextReplacementEngine.isValidShortcut("k"))
        assertFalse(TextReplacementEngine.isValidShortcut("k".repeat(33)))
        assertFalse(TextReplacementEngine.isValidPhrase(""))
        assertTrue(TextReplacementEngine.isValidPhrase("x"))
    }
}
