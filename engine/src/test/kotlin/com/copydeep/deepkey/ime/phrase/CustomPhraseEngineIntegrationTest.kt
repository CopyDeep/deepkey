package com.copydeep.deepkey.ime.phrase

import com.copydeep.deepkey.core.model.ChineseSchema
import com.copydeep.deepkey.core.model.CustomPhrase
import com.copydeep.deepkey.ime.InputSession
import com.copydeep.deepkey.ime.chinese.RimeChineseEngine
import com.copydeep.deepkey.ime.prediction.AssetLexicon
import com.copydeep.deepkey.ime.prediction.Capitalization
import com.copydeep.deepkey.ime.prediction.EnglishPredictor
import com.copydeep.deepkey.ime.prediction.SuggestionKind
import com.copydeep.deepkey.ime.prediction.WordEntry
import java.util.ArrayDeque
import java.util.concurrent.Executor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CustomPhraseEngineIntegrationTest {

    private class ManualExecutor : Executor {
        private val queue = ArrayDeque<Runnable>()

        override fun execute(command: Runnable) {
            queue.addLast(command)
        }

        fun drainAll() {
            while (queue.isNotEmpty()) queue.pollFirst()!!.run()
        }
    }

    private data class Row(
        val text: String,
        val end: Int,
        val comment: String? = null,
    )

    private class RecordingBridge(
        private val responses: MutableMap<String, List<Row>>,
    ) : RimeChineseEngine.NativeBridge {
        var currentInput = ""
        val setInputCalls = ArrayList<String>()
        val selectedPairs = ArrayList<Pair<String, Int>>()

        override fun selectSchema(session: Long, schemaId: String): Boolean = true
        override fun setOption(session: Long, option: String, value: Boolean) = Unit

        override fun setInput(session: Long, input: String): Boolean {
            currentInput = input
            setInputCalls.add(input)
            return true
        }

        override fun menu(
            session: Long,
            limit: Int,
            spans: IntArray,
            comments: Array<String?>?,
        ): Array<String> {
            val rows = responses[currentInput].orEmpty().take(limit)
            spans[0] = 0
            return Array(rows.size) { i ->
                spans[i + 1] = rows[i].end
                if (comments != null && i < comments.size) {
                    comments[i] = rows[i].comment
                }
                rows[i].text
            }
        }

        override fun select(session: Long, index: Int): String {
            selectedPairs.add(currentInput to index)
            val row = responses[currentInput]?.getOrNull(index) ?: return ""
            val consumed = row.end.coerceIn(0, currentInput.length)
            currentInput = currentInput.substring(consumed)
            return row.text
        }

        override fun clear(session: Long) {
            currentInput = ""
        }

        override fun destroySession(session: Long) = Unit
    }

    @Test
    fun englishPredictorSurfacesExactCustomPhraseInCenterSlotVerbatimWithoutTrailingSpace() {
        val lexicon = AssetLexicon.fromEntries(
            listOf(
                WordEntry("email", 10_000L, "email"),
                WordEntry("emails", 8_000L, "emails"),
                WordEntry("example", 9_000L, "example"),
                WordEntry("omw", 500L, "omw"),
            ),
        )
        val phrases = CustomPhraseIndex.from(
            listOf(
                CustomPhrase("yx", "alice@example.com"),
                CustomPhrase("omw", "On my way!"),
            ),
        )
        val predictor = EnglishPredictor(lexicon = lexicon, initialCustomPhrases = phrases)

        // Sentence-start AutoCaps (`Yx`) still matches lowercase trigger `yx`,
        // preserves exact phrase casing, sits in Slot 1, appends NO space, and does not learn.
        val autoCapsHit = predictor.suggest("Yx", limit = 3, capitalization = Capitalization.SHIFT)
        assertEquals(2, autoCapsHit.size)
        assertEquals(SuggestionKind.LITERAL, autoCapsHit[0].kind)
        assertEquals("“Yx”", autoCapsHit[0].label)
        assertEquals(SuggestionKind.CUSTOM_PHRASE, autoCapsHit[1].kind)
        assertEquals("alice@example.com", autoCapsHit[1].label)
        assertEquals("alice@example.com", autoCapsHit[1].commitText)
        assertEquals(2, autoCapsHit[1].replacePrefix)
        assertFalse(autoCapsHit[1].appendSpace)
        assertFalse(autoCapsHit[1].leadingSpace)
        assertNull(autoCapsHit[1].learnWord)

        // CAPS mode also leaves custom phrase text completely untouched.
        val capsHit = predictor.suggest("OMW", limit = 3, capitalization = Capitalization.CAPS)
        assertEquals(SuggestionKind.CUSTOM_PHRASE, capsHit[1].kind)
        assertEquals("On my way!", capsHit[1].commitText)
        assertFalse(capsHit[1].appendSpace)

        // Partial prefix (`y`) or longer string (`yxx`) never triggers custom phrase.
        assertTrue(predictor.suggest("y").none { it.kind == SuggestionKind.CUSTOM_PHRASE })
        assertTrue(predictor.suggest("yxx").none { it.kind == SuggestionKind.CUSTOM_PHRASE })

        // Dynamic update clears custom phrase immediately.
        predictor.setCustomPhrases(CustomPhraseIndex.EMPTY)
        assertTrue(predictor.suggest("yx").none { it.kind == SuggestionKind.CUSTOM_PHRASE })
    }

    @Test
    fun chineseQwertyPromotesCustomPhraseToSlot0OverRimeMixedEnglishAndCorrection() {
        val bridge = RecordingBridge(
            mutableMapOf(
                "yx" to listOf(Row("游戏", 2), Row("一下", 2)),
                "wifi" to listOf(Row("我", 1)),
                "nihso" to listOf(Row("你和是哦", 5)),
                "nihao" to listOf(Row("你好", 5)),
                "wodeyx" to listOf(Row("我的", 4)),
            ),
        )
        val phrases = CustomPhraseIndex.from(
            listOf(
                CustomPhrase("yx", "alice@example.com"),
                CustomPhrase("wifi", "MyHomeWiFi-5G"),
                CustomPhrase("nihso", "CustomTypoPhrase"),
            ),
        )
        val engine = RimeChineseEngine(
            session = 1L,
            initialSchema = ChineseSchema.QWERTY,
            initialPinyinCorrection = true,
            initialMixedEnglish = true,
            initialCustomPhrases = phrases,
            bridge = bridge,
        )

        // Exact trigger promotes to Slot 0 above Rime candidates and commits via Space without Rime learning.
        for (ch in "yx") engine.input(ch)
        assertEquals(listOf("alice@example.com", "游戏", "一下"), engine.composing!!.candidates)
        assertEquals("alice@example.com", engine.commit())
        assertNull(engine.composing)
        assertTrue("custom phrase must not call bridge.select()", bridge.selectedPairs.isEmpty())

        // Beats built-in MixedEnglish (`wifi` -> WiFi) while keeping WiFi as fallback.
        for (ch in "wifi") engine.input(ch)
        assertEquals(listOf("MyHomeWiFi-5G", "WiFi", "我"), engine.composing!!.candidates)
        engine.reset()

        // Beats ShadowCorrection (`nihso` -> 你好) while keeping correction at Slot 1.
        for (ch in "nihso") engine.input(ch)
        assertEquals(listOf("CustomTypoPhrase", "你好", "你和是哦"), engine.composing!!.candidates)
        engine.reset()

        // Still works when fuzzyPinyin, pinyinCorrection, and mixedEnglish are ALL disabled.
        assertTrue(engine.configure(ChineseSchema.QWERTY, fuzzyPinyin = false, pinyinCorrection = false, mixedEnglish = false))
        for (ch in "yx") engine.input(ch)
        assertEquals(listOf("alice@example.com", "游戏", "一下"), engine.composing!!.candidates)
        engine.reset()

        // Confirmed-prefix reuse: selecting "我的" from "wodeyx" surfaces custom phrase for remaining "yx"
        // without mutating the native Rime session.
        for (ch in "wodeyx") engine.input(ch)
        bridge.setInputCalls.clear()
        val prefixSel = engine.select(0)
        assertNotNull(prefixSel)
        assertEquals("", prefixSel!!.committed)
        assertEquals("我的yx", prefixSel.state!!.text)
        assertEquals(listOf("alice@example.com", "游戏", "一下"), prefixSel.state!!.candidates)
        assertFalse("prefix reuse should not call setInput('yx')", "yx" in bridge.setInputCalls)
        assertEquals("我的alice@example.com", engine.select(0)!!.committed)
        assertEquals(listOf("wodeyx" to 0), bridge.selectedPairs)
    }

    @Test
    fun chineseT9PlacesCustomPhrasesAtSlot1ProtectsSpaceAndSupportsFlickAndLockedPinyin() {
        val bridge = RecordingBridge(
            mutableMapOf(
                "99" to listOf(Row("游戏", 2, "you xi"), Row("一下", 2, "yi xia")),
                "y9" to listOf(Row("游戏", 2, "you xi"), Row("以下", 2, "yi xia")),
                "64426" to listOf(Row("你好", 5, "ni hao"), Row("米糕", 5, "mi gao")),
                "ni'426" to listOf(Row("你好", 6, "ni hao"), Row("拟好", 6, "ni hao")),
                "36245" to emptyList(),
            ),
        )
        val phrases = CustomPhraseIndex.from(
            listOf(
                CustomPhrase("yx", "alice@example.com"),     // 99
                CustomPhrase("zz", "北京市朝阳区"),            // 99
                CustomPhrase("nihao", "你好，很高兴认识你！"), // 64426
                CustomPhrase("migao", "米糕配方"),            // 64426
                CustomPhrase("email", "work@company.org"),   // 36245
            ),
        )
        val engine = RimeChineseEngine(
            session = 1L,
            initialSchema = ChineseSchema.T9,
            initialCustomPhrases = phrases,
            bridge = bridge,
        )

        // Pure T9 digits "99": Slot 0 stays Rime's "游戏", colliding phrases sit at Slot 1 & 2.
        engine.input('9')
        engine.input('9')
        assertEquals("you xi", engine.composing!!.text)
        assertEquals(
            listOf("游戏", "alice@example.com", "北京市朝阳区", "一下"),
            engine.composing!!.candidates,
        )
        // Space commits Slot 0 Chinese ("游戏"), NOT the custom phrase.
        assertEquals("游戏", engine.commit())
        assertEquals(listOf("99" to 0), bridge.selectedPairs)
        bridge.selectedPairs.clear()

        // Picking Slot 1 commits the custom phrase cleanly with zero Rime userdb writes.
        engine.input('9')
        engine.input('9')
        val pick = engine.select(1)
        assertEquals("alice@example.com", pick!!.committed)
        assertNull(pick.state)
        assertTrue(bridge.selectedPairs.isEmpty())

        // Flicked exact letter `y` + digit `9` narrows to only `yx`.
        engine.input('y')
        engine.input('9')
        assertEquals(listOf("游戏", "alice@example.com", "以下"), engine.composing!!.candidates)
        engine.reset()

        // Locked pinyin syllable `ni` on `64426` narrows to only `nihao`.
        for (ch in "64426") engine.input(ch)
        val niIdx = engine.composing!!.pinyinOptions.indexOf("ni")
        assertTrue("expected 'ni' in T9 pinyin options", niIdx >= 0)
        engine.selectPinyin(niIdx)
        assertEquals(
            listOf("你好", "你好，很高兴认识你！", "拟好"),
            engine.composing!!.candidates,
        )
        assertEquals("你好，很高兴认识你！", engine.select(1)!!.committed)
        assertNull(engine.composing)

        // Non-pinyin T9 digits with zero Rime candidates promote custom phrase to Slot 0.
        for (ch in "36245") engine.input(ch)
        assertEquals(listOf("work@company.org"), engine.composing!!.candidates)
        assertEquals("work@company.org", engine.commit())
        assertNull(engine.composing)
        assertTrue(bridge.selectedPairs.isEmpty())
    }

    @Test
    fun inputSessionSyncsLiveCustomPhraseUpdatesAcrossAsyncRimeAndEnglishPredictor() {
        val worker = ManualExecutor()
        val main = ManualExecutor()
        val bridge = RecordingBridge(
            mutableMapOf(
                "y" to listOf(Row("一", 1)),
                "yx" to listOf(Row("游戏", 2)),
            ),
        )
        val engine = RimeChineseEngine(
            session = 1L,
            initialSchema = ChineseSchema.QWERTY,
            queryExecutor = worker,
            mainExecutor = main,
            bridge = bridge,
        )
        val predictor = EnglishPredictor(
            lexicon = AssetLexicon.fromEntries(listOf(WordEntry("yes", 10_000L, "yes"))),
        )
        val session = InputSession(predictor = predictor, chinese = engine)

        for (ch in "yx") session.inputChinese(ch)
        worker.drainAll()
        main.drainAll()
        assertEquals(listOf("游戏"), session.chineseComposing!!.candidates)

        // Live phrase addition immediately refreshes active composing candidates.
        session.setCustomPhrases(CustomPhraseIndex.from(listOf(CustomPhrase("yx", "alice@example.com"))))
        worker.drainAll()
        main.drainAll()
        assertEquals(listOf("alice@example.com", "游戏"), session.chineseComposing!!.candidates)
        assertEquals("alice@example.com", predictor.suggest("yx")[1].commitText)
    }
}
