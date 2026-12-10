package com.copydeep.deepkey

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.copydeep.deepkey.ime.prediction.AssetLexicon
import com.copydeep.deepkey.ime.prediction.ChineseAssetLexicon
import com.copydeep.deepkey.ime.prediction.ChinesePredictor
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Guards the packaged prediction assets and their plain-TSV format. */
@RunWith(AndroidJUnit4::class)
class PredictionAssetsTest {

    @Test
    fun packagedLexiconCompletesAndPredicts() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val lexicon = AssetLexicon.load(context)

        val completions = lexicon.completions("hel", 20).map { it.word }
        assertTrue("hello missing from $completions", completions.contains("hello"))

        val nextWords = lexicon.nextWords("i", 20).map { it.word }
        assertFalse("no bigrams for 'i'", nextWords.isEmpty())
        assertTrue("expected a common 'I ...' bigram in $nextWords", nextWords.contains("have"))
    }

    @Test
    fun packagedChineseLexiconPredictsStartersClausesAndContexts() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val lexicon = ChineseAssetLexicon.load(context)
        val predictor = ChinesePredictor(lexicon)

        assertTrue("zh_predict.tsv should load non-empty lexicon", predictor.isReady)

        val starters = predictor.suggest("")
        assertFalse("empty field starters missing", starters.isEmpty())
        assertTrue("expected common starter '我' in $starters", starters.contains("我"))

        val afterComma = predictor.suggest("你好，")
        assertFalse("comma continuations missing", afterComma.isEmpty())
        assertTrue("expected clause word '但是' in $afterComma", afterComma.contains("但是"))

        val afterToday = predictor.suggest("今天")
        assertTrue("expected '晚上' after '今天' in $afterToday", afterToday.contains("晚上"))

        val afterThanks = predictor.suggest("不好")
        assertTrue("expected '意思' after '不好' in $afterThanks", afterThanks.contains("意思"))

        assertTrue("digits should stay blank", predictor.suggest("2026").isEmpty())
        assertTrue("latin text should stay blank", predictor.suggest("hello").isEmpty())
    }
}
