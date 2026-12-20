package com.copydeep.deepkey.ime.prediction

import android.content.Context
import com.copydeep.deepkey.keyboard.style.MixedLanguage

/** One word suggested by a secondary language model. */
data class MixedPrediction(
    val text: String,
    val language: MixedLanguage,
)

/**
 * iOS 18-style mixed-language completions for the Latin QWERTY keyboard.
 * Each configured language contributes at most one highest-ranked completion
 * for the current token; English completion remains the base model.
 */
class MixedPredictionEngine(
    private val lexicons: Map<MixedLanguage, Lexicon>,
) {
    val isReady: Boolean get() = lexicons.values.any { (it as? AssetLexicon)?.isEmpty == false }

    /** Exact lookup in one of the loaded mixed-language lexicons. */
    fun lookup(language: MixedLanguage, word: String): WordEntry? =
        lexicons[language]?.lookup(word)

    fun suggest(
        prefix: String,
        languages: Set<MixedLanguage>,
        limitPerLanguage: Int = 1,
    ): List<MixedPrediction> {
        if (prefix.isEmpty() || languages.isEmpty()) return emptyList()
        val out = ArrayList<MixedPrediction>(languages.size)
        for (language in MixedLanguage.entries) {
            if (language !in languages) continue
            val entry = lexicons[language]?.completions(prefix, limitPerLanguage)?.firstOrNull()
                ?: continue
            out += MixedPrediction(entry.display, language)
        }
        return out
    }

    companion object {
        fun load(context: Context): MixedPredictionEngine {
            val lexicons = MixedLanguage.entries.associateWith { language ->
                AssetLexicon.load(
                    context = context,
                    wordsAsset = assetFor(language),
                    bigramsAsset = null,
                )
            }
            return MixedPredictionEngine(lexicons)
        }

        private fun assetFor(language: MixedLanguage): String = when (language) {
            MixedLanguage.CHINESE_PINYIN -> "prediction/mixed_zh.tsv"
            MixedLanguage.SPANISH -> "prediction/mixed_es.tsv"
            MixedLanguage.FRENCH -> "prediction/mixed_fr.tsv"
        }
    }
}
