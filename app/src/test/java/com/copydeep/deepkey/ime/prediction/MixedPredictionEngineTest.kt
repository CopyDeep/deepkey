package com.copydeep.deepkey.ime.prediction

import com.copydeep.deepkey.keyboard.style.MixedLanguage
import org.junit.Assert.assertEquals
import org.junit.Test

class MixedPredictionEngineTest {

    private class FakeLexicon(private val entries: Map<String, String>) : Lexicon {
        override fun completions(prefix: String, limit: Int): List<WordEntry> =
            entries.entries.filter { it.key.startsWith(prefix.lowercase()) }
                .take(limit)
                .map { WordEntry(it.key, 100, it.value) }

        override fun nextWords(word: String, limit: Int): List<WordEntry> = emptyList()
    }

    @Test
    fun bilingualSuggestionTakesOneEntryFromEachLanguage() {
        val engine = MixedPredictionEngine(
            mapOf(
                MixedLanguage.CHINESE_PINYIN to FakeLexicon(mapOf("xiao" to "笑")),
                MixedLanguage.SPANISH to FakeLexicon(mapOf("xiao" to "xiao")),
            ),
        )
        assertEquals(
            listOf(
                MixedPrediction("笑", MixedLanguage.CHINESE_PINYIN),
                MixedPrediction("xiao", MixedLanguage.SPANISH),
            ),
            engine.suggest("xiao", setOf(MixedLanguage.CHINESE_PINYIN, MixedLanguage.SPANISH)),
        )
    }

    @Test
    fun trilingualSuggestionRespectsSelectedLanguages() {
        val engine = MixedPredictionEngine(
            mapOf(
                MixedLanguage.CHINESE_PINYIN to FakeLexicon(mapOf("hola" to "你好")),
                MixedLanguage.SPANISH to FakeLexicon(mapOf("hola" to "hola")),
                MixedLanguage.FRENCH to FakeLexicon(mapOf("hola" to "hola")),
            ),
        )
        assertEquals(
            listOf(
                MixedPrediction("你好", MixedLanguage.CHINESE_PINYIN),
                MixedPrediction("hola", MixedLanguage.SPANISH),
                MixedPrediction("hola", MixedLanguage.FRENCH),
            ),
            engine.suggest("hola", MixedLanguage.entries.toSet()),
        )
    }
}
