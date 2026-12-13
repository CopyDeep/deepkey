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

        val im = lexicon.completions("im", 10).map { it.display }
        assertTrue("I'm missing from 'im' completions: $im", im.contains("I'm"))

        val dont = lexicon.completions("dont", 10).map { it.display }
        assertTrue("don't missing from 'dont' completions: $dont", dont.contains("don't"))

        val ok = lexicon.completions("ok", 10).map { it.display }
        assertTrue("OK missing from 'ok' completions: $ok", ok.contains("OK"))

        val nextAfterI = lexicon.nextWords("i", 20).map { it.word }
        assertFalse("no bigrams for 'i'", nextAfterI.isEmpty())
        assertTrue("expected 'don't' after 'i' in $nextAfterI", nextAfterI.contains("don't"))
        assertTrue("expected 'have' after 'i' in $nextAfterI", nextAfterI.contains("have"))

        val nextAfterIm = lexicon.nextWords("i'm", 20).map { it.word }
        assertTrue("expected 'not' after \"i'm\" in $nextAfterIm", nextAfterIm.contains("not"))
        assertTrue("expected 'sorry' after \"i'm\" in $nextAfterIm", nextAfterIm.contains("sorry"))

        val nextAfterDont = lexicon.nextWords("don't", 20).map { it.word }
        assertTrue("expected 'know' after \"don't\" in $nextAfterDont", nextAfterDont.contains("know"))
        assertTrue("expected 'think' after \"don't\" in $nextAfterDont", nextAfterDont.contains("think"))

        val nextAfterLets = lexicon.nextWords("let's", 20).map { it.word }
        assertTrue("expected 'go' after \"let's\" in $nextAfterLets", nextAfterLets.contains("go"))

        val nextAfterSee = lexicon.nextWords("see", 20).map { it.word }
        assertTrue("expected 'you' after 'see' in $nextAfterSee", nextAfterSee.contains("you"))
        assertFalse("proper noun bias 'tom' leaked into 'see': $nextAfterSee", nextAfterSee.contains("tom"))

        val nextAfterThanks = lexicon.nextWords("thanks", 20).map { it.word }
        assertTrue("expected 'for' after 'thanks' in $nextAfterThanks", nextAfterThanks.contains("for"))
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
