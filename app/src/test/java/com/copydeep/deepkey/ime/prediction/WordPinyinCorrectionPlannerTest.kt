package com.copydeep.deepkey.ime.prediction

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WordPinyinCorrectionPlannerTest {

    private val words = mapOf(
        "woxiang" to WordEntry("woxiang", 500589, "我想"),
        "aoxiang" to WordEntry("aoxiang", 12000, "翱翔"),
        "zhongguo" to WordEntry("zhongguo", 50000, "中国"),
    )

    private val planner = WordPinyinCorrectionPlanner()

    private fun correct(raw: String) = planner.correct(raw, lookup = { listOfNotNull(words[it]) })

    @Test
    fun correctsSingleAdjacentSubstitutionAndRanksBeforeTwoEdits() {
        val result = correct("woziang")
        assertEquals("我想", result.first().word)
        assertEquals("woxiang", result.first().query)
        assertEquals(1, result.first().editCount)
        assertTrue(result.none { it.word == "翱翔" && it.editCount == 1 })
    }

    @Test
    fun correctsDoubleAdjacentSubstitution() {
        val result = correct("eoziang")
        assertEquals("我想", result.first().word)
        assertEquals("woxiang", result.first().query)
        assertEquals(2, result.first().editCount)
    }

    @Test
    fun doesNotRewriteExactValidWordOrShortAbbreviation() {
        assertTrue(correct("woxiang").isEmpty())
        assertTrue(correct("wsm").isEmpty())
    }

    @Test
    fun correctsMissingAndDuplicatedLetters() {
        assertEquals("我想", correct("woxang").first().word)
        assertEquals("我想", correct("woxiangg").first().word)
    }

    @Test
    fun correctsTranspositionAndFuzzyInsertion() {
        assertEquals("我想", correct("woixang").first().word)
        assertEquals("中国", correct("zongguo").first().word)
    }

    @Test
    fun correctsDoubleMissingDoubleExtraAndDoubleTransposition() {
        assertEquals("我想", correct("woxng").first().word)
        assertEquals("我想", correct("woxxiangg").first().word)
        assertEquals("我想", correct("woixagn").first().word)
    }

    @Test
    fun usesAdditionalTopNWordsFromLookup() {
        val multi = mapOf(
            "woxiang" to listOf(
                WordEntry("woxiang", 500589, "我想"),
                WordEntry("woxiang", 120000, "我向"),
                WordEntry("woxiang", 90000, "我像"),
            ),
        )
        val result = planner.correct("woziang", lookup = { multi[it].orEmpty() }, limit = 3)
        assertEquals(listOf("我想", "我向", "我像"), result.map { it.word })
    }
}
