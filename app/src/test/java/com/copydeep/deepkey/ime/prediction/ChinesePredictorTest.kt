package com.copydeep.deepkey.ime.prediction

import java.io.BufferedReader
import java.io.StringReader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChinesePredictorTest {

    private val sampleLexicon = ChineseAssetLexicon.fromData(
        starters = listOf("我", "你", "那", "好", "今天"),
        commaContinuations = listOf("但是", "不过", "然后", "所以"),
        table = mapOf(
            "我" to listOf("们", "的", "是", "想", "也", "在"),
            "今天" to listOf("晚上", "下午", "上午", "早上", "天气", "是", "有"),
            "天" to listOf("下", "堂", "使"),
            "为什么" to listOf("会", "要", "不"),
            "什么" to listOf("时候", "意思", "情况"),
            "稀" to listOf("有", "少"),
            "罕稀" to listOf("词"),
        ),
    )

    @Test
    fun parseReadsStartersCommaAndHeadEntriesCleanly() {
        val raw = """
            @START	我	你	好
            @COMMA	但是	不过
            今天	晚上	下午	天气
            	ignored_empty_head
            ignored_no_tab
            我	们	的
        """.trimIndent()

        val parsed = ChineseAssetLexicon.parse(BufferedReader(StringReader(raw)))
        assertFalse(parsed.isEmpty)
        assertEquals(listOf("我", "你", "好"), parsed.starters)
        assertEquals(listOf("但是", "不过"), parsed.commaContinuations)
        assertEquals(listOf("晚上", "下午", "天气"), parsed.continuations("今天"))
        assertEquals(listOf("们", "的"), parsed.continuations("我"))
        assertTrue(parsed.continuations("未知").isEmpty())

        // Identical tokens across rows share the same interned String instance.
        val dupeRaw = """
            @START	今天	我们
            我	今天	我们
            你	今天	我们
        """.trimIndent()
        val interned = ChineseAssetLexicon.parse(BufferedReader(StringReader(dupeRaw)))
        assertTrue(interned.starters[0] === interned.continuations("我")[0])
        assertTrue(interned.continuations("我")[0] === interned.continuations("你")[0])
    }

    @Test
    fun emptyNewlineTerminalPunctuationAndOpeningBracketsReturnStarters() {
        val predictor = ChinesePredictor(sampleLexicon)

        for (context in listOf(
            null,
            "",
            "   ",
            "你好\n",
            "你好\r\n",
            "你好。",
            "你好。 ",
            "真的吗？",
            "太好了！",
            "结束；",
            "他说：“",
            "（",
        )) {
            assertEquals(
                "Expected starters for context=${context.inspect()}",
                listOf("我", "你", "那", "好", "今天"),
                predictor.suggest(context),
            )
        }
    }

    @Test
    fun commaEnumerationCommaAndColonReturnClauseContinuations() {
        val predictor = ChinesePredictor(sampleLexicon)

        for (context in listOf("你好，", "你好， ", "苹果、", "注意：", "test,", "note: ")) {
            assertEquals(
                "Expected comma continuations for context=${context.inspect()}",
                listOf("但是", "不过", "然后", "所以"),
                predictor.suggest(context),
            )
        }
    }

    @Test
    fun cjkSuffixMatchingPrioritizesLongerContextAndAvoidsTailPollution() {
        val predictor = ChinesePredictor(sampleLexicon)

        // Single character returns full 1-char continuations.
        assertEquals(listOf("们", "的", "是", "想", "也", "在"), predictor.suggest("我"))

        // Rich 2-char word (>= 6 continuations) does NOT backfill unrelated 1-char tail "天".
        val afterToday = predictor.suggest("我今天")
        assertEquals(listOf("晚上", "下午", "上午", "早上", "天气", "是", "有"), afterToday)
        assertFalse("Unrelated tail-char '下' must not pollute 今天", afterToday.contains("下"))

        // 3-char context combines 3-char and 2-char continuations in order without duplicates.
        assertEquals(
            listOf("会", "要", "不", "时候", "意思", "情况"),
            predictor.suggest("为什么"),
        )

        // Sparse 2-char head (< 6 items) gracefully backfills from 1-char tail.
        assertEquals(listOf("词", "有", "少"), predictor.suggest("罕稀"))
    }

    @Test
    fun latinDigitsSymbolsEmojiAndSpacedCjkReturnBlank() {
        val predictor = ChinesePredictor(sampleLexicon)

        for (context in listOf(
            "hello",
            "hello ",
            "iOS18",
            "2026",
            "123 ",
            "你好 ",
            "https://",
            "😀",
            "test.",
        )) {
            assertTrue(
                "Expected empty predictions for context=${context.inspect()}",
                predictor.suggest(context).isEmpty(),
            )
        }
    }

    @Test
    fun tieredHistoryFusionPromotesRepeatedItemsAndPlacesSingleHitsGently() {
        val history = object : ChineseUserHistory {
            override fun starters(limit: Int): List<ChineseHistoryEntry> = listOf(
                ChineseHistoryEntry("报价", 2),
                ChineseHistoryEntry("我", 3),
                ChineseHistoryEntry("偶发", 1),
            )

            override fun continuations(head: String, limit: Int): List<ChineseHistoryEntry> =
                if (head == "今天") {
                    listOf(
                        ChineseHistoryEntry("加班", 2),
                        ChineseHistoryEntry("遛狗", 1),
                        ChineseHistoryEntry("晚上", 2),
                    )
                } else {
                    emptyList()
                }
        }
        val predictor = ChinesePredictor(sampleLexicon, history)

        // Starters: count >= 2 promoted to front and deduplicated; count == 1 does NOT hijack.
        assertEquals(listOf("报价", "我", "你", "那", "好", "今天"), predictor.suggest(""))

        // Pairs: count >= 2 promoted to front; count == 1 placed after top 2 static lead items.
        assertEquals(
            listOf("加班", "晚上", "下午", "上午", "遛狗", "早上", "天气", "是", "有"),
            predictor.suggest("今天"),
        )
    }

    @Test
    fun matchedHeadFindsLongestActiveSuffix() {
        val predictor = ChinesePredictor(sampleLexicon)
        assertEquals("今天", predictor.matchedHead("我今天"))
        assertEquals("为什么", predictor.matchedHead("他为什么"))
        assertEquals("我", predictor.matchedHead("我"))
        assertEquals(null, predictor.matchedHead("hello"))
        assertEquals(null, predictor.matchedHead(""))
    }

    @Test
    fun cjkExtensionBSurrogatePairsRecognizedAsHan() {
        val extB = "\uD842\uDFB7" // 𠮷 (U+20BB7, CJK Extension B, 2 UTF-16 chars)
        assertTrue(ChinesePredictor.isPureCjk(extB))
        assertTrue(ChinesePredictor.isPureCjk("你$extB"))
        assertEquals(ChinesePredictor.ContextKind.CJK, ChinesePredictor.classifyContext(extB))
        assertEquals(ChinesePredictor.ContextKind.CJK, ChinesePredictor.classifyContext("你好$extB"))

        val extLexicon = ChineseAssetLexicon.fromData(
            starters = emptyList(),
            commaContinuations = emptyList(),
            table = mapOf(
                extB to listOf("祥"),
                "你好$extB" to listOf("利"),
            ),
        )
        val predictor = ChinesePredictor(extLexicon)
        assertEquals(extB, predictor.matchedHead(extB))
        assertEquals("你好$extB", predictor.matchedHead("你好$extB"))
        assertEquals(listOf("祥"), predictor.suggest(extB))
        assertEquals(listOf("利", "祥"), predictor.suggest("你好$extB"))

        // Unmatched Ext-B character must fall back to the intact surrogate pair, never a lone low surrogate.
        val unknownExtB = "\uD840\uDC00"
        assertEquals(unknownExtB, predictor.matchedHead(unknownExtB))
        assertTrue(FileChineseUserHistory.isLearnableHead("你好$extB"))
        assertTrue(FileChineseUserHistory.isLearnableWord("你好${extB}祥"))
    }

    private fun CharSequence?.inspect(): String =
        if (this == null) "null" else "\"${toString().replace("\n", "\\n").replace("\r", "\\r")}\""
}
