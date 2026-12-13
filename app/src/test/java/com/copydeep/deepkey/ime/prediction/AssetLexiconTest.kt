package com.copydeep.deepkey.ime.prediction

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AssetLexiconTest {

    @Test
    fun completionsReturnsTopKDescendingByCount() {
        val lexicon = AssetLexicon.fromData(
            words = mapOf(
                "start" to 100L,
                "state" to 500L,
                "stay" to 300L,
                "stand" to 400L,
                "star" to 200L,
                "apple" to 999L,
                "zebra" to 999L,
            ),
        )

        val top3 = lexicon.completions("ST", limit = 3)
        assertEquals(listOf("state", "stand", "stay"), top3.map { it.word })
        assertEquals(listOf(500L, 400L, 300L), top3.map { it.count })

        assertTrue(lexicon.completions("xyz", limit = 5).isEmpty())
        assertTrue(lexicon.completions("", limit = 5).isEmpty())
        assertTrue(lexicon.completions("st", limit = 0).isEmpty())
    }

    @Test
    fun nextWordsRespectsLimitAndCase() {
        val lexicon = AssetLexicon.fromData(
            words = emptyMap(),
            bigrams = mapOf(
                "thank" to listOf(
                    WordEntry("you", 1000L, "you"),
                    WordEntry("goodness", 100L, "goodness"),
                ),
            ),
        )
        assertEquals(listOf("you"), lexicon.nextWords("THANK", 1).map { it.word })
        assertEquals(listOf("you", "goodness"), lexicon.nextWords("thank", 5).map { it.word })
        assertTrue(lexicon.nextWords("missing", 3).isEmpty())
    }

    @Test
    fun apostropheFreeLookupSuggestsContractionsWithoutPollutingPlurals() {
        val lexicon = AssetLexicon.fromEntries(
            words = listOf(
                WordEntry("i'm", 2000L, "I'm"),
                WordEntry("don't", 3000L, "don't"),
                WordEntry("it's", 1800L, "it's"),
                WordEntry("let's", 1200L, "let's"),
                WordEntry("important", 500L, "important"),
                WordEntry("days", 900L, "days"),
                WordEntry("day's", 400L, "day's"),
            ),
        )

        val im = lexicon.completions("im", limit = 3)
        assertEquals(listOf("I'm", "important"), im.map { it.display })

        val dont = lexicon.completions("dont", limit = 3)
        assertEquals(listOf("don't"), dont.map { it.display })

        val its = lexicon.completions("its", limit = 3)
        assertEquals(listOf("it's"), its.map { it.display })

        val lets = lexicon.completions("lets", limit = 3)
        assertEquals(listOf("let's"), lets.map { it.display })

        // Possessives such as day's must not pollute plural lookups like days.
        val days = lexicon.completions("days", limit = 3)
        assertEquals(listOf("days"), days.map { it.display })
    }
}
