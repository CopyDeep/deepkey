package com.copydeep.deepkey.keyboard

import com.copydeep.deepkey.core.model.KeyPageId
import com.copydeep.deepkey.packs.enqwerty.EnQwertyPack
import com.copydeep.deepkey.packs.zhqwerty.ZhQwertyPack
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaneJumpRulesTest {

    @Test
    fun chineseNumbersPageReturnsForTheListedKeys() {
        listOf("；", "（", "）", "@", "“", "”", "。", "，", "、", "？", "！")
            .forEach { assertTrue(it, ZhQwertyPack.shouldCharJumpBack(KeyPageId.NUMBERS, it, true)) }
    }

    @Test
    fun chineseNumbersPageKeepsUnlistedKeys() {
        listOf("：", "¥", "-", "/", ".")
            .forEach { assertFalse(it, ZhQwertyPack.shouldCharJumpBack(KeyPageId.NUMBERS, it, true)) }
    }

    @Test
    fun chineseSymbolsPageReturnsForTheListedKeys() {
        listOf(
            "【", "】", "｛", "｝", "#", "%", "^", "*", "+", "=", "_", "\\",
            "｜", "《", "》", "&", "·", "，", "？", "！", "'",
        ).forEach { assertTrue(it, ZhQwertyPack.shouldCharJumpBack(KeyPageId.SYMBOLS, it, true)) }
    }

    @Test
    fun chineseSymbolsPageKeepsUnlistedKeys() {
        listOf("—", "～", "$", "…")
            .forEach { assertFalse(it, ZhQwertyPack.shouldCharJumpBack(KeyPageId.SYMBOLS, it, true)) }
    }

    @Test
    fun englishReturnsUnconditionallyOnlyForApostropheBaseKey() {
        assertTrue(EnQwertyPack.shouldCharJumpBack(KeyPageId.NUMBERS, "'", true))
        assertFalse(EnQwertyPack.shouldCharJumpBack(KeyPageId.NUMBERS, "’", true))
        assertFalse(EnQwertyPack.shouldCharJumpBack(KeyPageId.NUMBERS, "!", true))
        assertFalse(EnQwertyPack.shouldCharJumpBack(KeyPageId.NUMBERS, ".", true))
    }

    @Test
    fun spaceReturnsOnlyInChineseMode() {
        assertTrue(ZhQwertyPack.shouldSpaceJumpBack(KeyPageId.NUMBERS, composing = false, chineseInputAllowed = true))
        assertFalse(ZhQwertyPack.shouldSpaceJumpBack(KeyPageId.NUMBERS, composing = true, chineseInputAllowed = true))
        assertFalse(EnQwertyPack.shouldSpaceJumpBack(KeyPageId.NUMBERS, composing = false, chineseInputAllowed = true))
    }
}
