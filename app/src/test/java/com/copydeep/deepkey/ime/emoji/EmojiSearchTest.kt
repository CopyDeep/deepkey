package com.copydeep.deepkey.ime.emoji

import org.junit.Assert.assertEquals
import org.junit.Test

class EmojiSearchTest {

    private val entries = listOf(
        EmojiSearchEntry("😀", listOf("smile", "smiling", "xiaolian", "xiao")),
        EmojiSearchEntry("❤️", listOf("heart", "love", "hongxin", "爱心", "aixin")),
    )

    @Test
    fun matchesEnglishKeywordsAndPinyinPrefixes() {
        assertEquals(listOf("😀"), EmojiSearch.search(entries, "smil"))
        assertEquals(listOf("😀"), EmojiSearch.search(entries, "xiao"))
        assertEquals(listOf("❤️"), EmojiSearch.search(entries, "hong"))
        assertEquals(emptyList<String>(), EmojiSearch.search(entries, ""))
        assertEquals(emptyList<String>(), EmojiSearch.search(entries, "zzzz"))
    }

    @Test
    fun matchesChineseKeywordsAndPinyinFullWords() {
        assertEquals(listOf("❤️"), EmojiSearch.search(entries, "爱心"))
        assertEquals(listOf("❤️"), EmojiSearch.search(entries, "aixin"))
    }
}
