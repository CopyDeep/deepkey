package com.copydeep.deepkey.keyboard

import com.copydeep.deepkey.core.model.KeyPageId
import com.copydeep.deepkey.core.model.KeySpec
import com.copydeep.deepkey.core.model.KeyType
import com.copydeep.deepkey.core.model.KeyboardPackId
import com.copydeep.deepkey.core.model.Plane
import com.copydeep.deepkey.core.model.ShiftState
import com.copydeep.deepkey.keyboard.render.KeyLabels
import com.copydeep.deepkey.keyboard.style.KeyboardStyles
import com.copydeep.deepkey.packs.enqwerty.EnQwertyPack
import com.copydeep.deepkey.packs.zhqwerty.ZhQwertyPack
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class KeyboardLayoutTest {

    private fun rows(
        plane: Plane,
        packId: KeyboardPackId = KeyboardPackId.EN_QWERTY,
        landscape: Boolean = false,
    ): List<List<KeySpec>> {
        val pageId = when (plane) {
            Plane.LETTERS -> KeyPageId.LETTERS
            Plane.NUMBERS -> KeyPageId.NUMBERS
            Plane.SYMBOLS -> KeyPageId.SYMBOLS
        }
        val spec = KeyboardStyles.forLandscape(landscape).layout
        return if (packId == KeyboardPackId.EN_QWERTY) {
            EnQwertyPack.rows(pageId, spec)
        } else {
            ZhQwertyPack.rows(pageId, spec)
        }
    }

    private fun chars(row: List<KeySpec>): List<String> =
        row.mapNotNull { it.chars.firstOrNull() }

    @Test
    fun englishLayoutIsUnchanged() {
        val numbers = rows(Plane.NUMBERS, KeyboardPackId.EN_QWERTY)
        assertEquals(
            listOf("-", "/", ":", ";", "(", ")", "$", "&", "@", "\""),
            chars(numbers[1]),
        )
        assertEquals(listOf(".", ",", "?", "!", "'"), chars(numbers[2]))
        val bottom = rows(Plane.LETTERS, KeyboardPackId.EN_QWERTY)[3]
        assertEquals("123", bottom[0].label)
        assertEquals(KeyType.LANGUAGE, bottom[1].type)
        assertEquals("space", bottom[2].label)
        assertEquals("return", bottom[3].label)
    }

    @Test
    fun englishApostropheUsesTheStraightKeyFaceAndValue() {
        for (plane in listOf(Plane.NUMBERS, Plane.SYMBOLS)) {
            val key = rows(plane, KeyboardPackId.EN_QWERTY)
                .flatten()
                .first { it.chars.firstOrNull() == "'" }

            assertEquals("'", key.chars.first())
            assertEquals("'", KeyLabels.labelOf(key, plane, ShiftState.OFF))
            assertEquals("'", KeyLabels.displayLabelOf(key, plane, ShiftState.OFF))
        }
    }

    @Test
    fun languageKeyOccupiesTheOldEmojiSlotOnEveryPlaneAndMode() {
        for (packId in listOf(KeyboardPackId.EN_QWERTY, KeyboardPackId.ZH_QWERTY, KeyboardPackId.ZH_T9)) {
            for (plane in Plane.entries) {
                val bottom = rows(plane, packId)[3]
                assertEquals("bottom row size for $plane/$packId", 4, bottom.size)
                assertEquals(KeyType.LANGUAGE, bottom[1].type)
                assertEquals("language", bottom[1].id)
            }
        }
    }

    @Test
    fun chineseLettersReuseTheEnglishPositionsButLocalizeTheBottomRow() {
        val letterRows = rows(Plane.LETTERS, KeyboardPackId.ZH_QWERTY)
        assertEquals(4, letterRows.size)
        val e = letterRows[0].first { it.id == "letter:e" }
        assertEquals("e", e.chars[0])
        assertEquals("ē", e.accentRows["e"]!!.anchor)
        assertEquals("Ē", e.accentRows["E"]!!.anchor)

        val bottom = letterRows[3]
        assertEquals("123", bottom[0].label)
        assertEquals(KeyType.LANGUAGE, bottom[1].type)
        assertEquals("空格", bottom[2].label)
        assertEquals("换行", bottom[3].label)
    }

    @Test
    fun chineseNumberPlaneHasSixMiddleKeysAndTheIdeographicComma() {
        val numberRows = rows(Plane.NUMBERS, KeyboardPackId.ZH_QWERTY)
        assertEquals(
            listOf("-", "/", "：", "；", "（", "）", "¥", "@", "“", "”"),
            chars(numberRows[1]),
        )
        assertEquals(
            listOf("。", "，", "、", "？", "！", "."),
            chars(numberRows[2]),
        )
        val ideographicComma = numberRows[2].first { it.chars.firstOrNull() == "、" }
        assertTrue(ideographicComma.accentRows.isEmpty())
        assertTrue(numberRows[2].first { it.chars.firstOrNull() == "？" }.accentRows.isNotEmpty())
        assertEquals("拼音", numberRows[3][0].label)
        assertEquals("空格", numberRows[3][2].label)
        assertEquals("换行", numberRows[3][3].label)
    }

    @Test
    fun chineseApostropheUsesTheStraightKeyFaceAndValue() {
        val key = rows(Plane.SYMBOLS, KeyboardPackId.ZH_QWERTY)
            .flatten()
            .first { it.chars.firstOrNull() == "'" }

        assertEquals("'", key.chars.first())
        assertEquals("'", KeyLabels.labelOf(key, Plane.SYMBOLS, ShiftState.OFF))
        assertEquals("'", KeyLabels.displayLabelOf(key, Plane.SYMBOLS, ShiftState.OFF))
        assertTrue(key.accentRows.containsKey("'"))
    }

    @Test
    fun chineseSymbolPlaneHasTheKaomojiKey() {
        val symbolRows = rows(Plane.SYMBOLS, KeyboardPackId.ZH_QWERTY)
        assertEquals(
            listOf("【", "】", "｛", "｝", "#", "%", "^", "*", "+", "="),
            chars(symbolRows[0]),
        )
        assertEquals(
            listOf("_", "—", "\\", "｜", "～", "《", "》", "$", "&", "·"),
            chars(symbolRows[1]),
        )
        assertEquals(
            listOf("…", "，", "？", "！", "'"),
            chars(symbolRows[2]),
        )
        val kaomoji = symbolRows[2].first { it.id == "kaomoji" }
        assertEquals(KeyType.KAOMOJI, kaomoji.type)
        assertEquals("^_^", kaomoji.label)
        assertTrue(symbolRows[1].first { it.chars.firstOrNull() == "\$" }.accentRows.isEmpty())
        assertTrue(symbolRows[1].first { it.chars.firstOrNull() == "—" }.accentRows.isEmpty())
        assertTrue(symbolRows[2].first { it.chars.firstOrNull() == "'" }.accentRows.isNotEmpty())
    }

    @Test
    fun portraitChineseMiddleSixKeysSpanBetweenShiftAndDelete() {
        val numberRows = rows(Plane.NUMBERS, KeyboardPackId.ZH_QWERTY)
        val middle = numberRows[2].filter { it.type == KeyType.CHAR }
        assertEquals(6, middle.size)
        assertEquals(62.8f, middle.first().xRef, 0.01f)
        assertEquals(47.4f, middle.first().widthRef, 0.01f)
        assertEquals(53.4f, middle[1].xRef - middle[0].xRef, 0.01f)

        val left = numberRows[2].first()
        val delete = numberRows[2].first { it.type == KeyType.DELETE }
        assertEquals(KeyType.SWITCH_SYMBOLS, left.type)
        assertTrue(middle.first().xRef > left.xRef + left.widthRef)
        assertTrue(middle.last().xRef + middle.last().widthRef < delete.xRef)
        assertEquals(
            "the six keys stay evenly centered between the page switch and Delete",
            middle.first().xRef - (left.xRef + left.widthRef),
            delete.xRef - (middle.last().xRef + middle.last().widthRef),
            0.1f,
        )
    }

    @Test
    fun landscapeUsesTheMeasuredReferenceGeometry() {
        val letters = rows(Plane.LETTERS, KeyboardPackId.EN_QWERTY, landscape = true)
        val top = letters[0]
        assertEquals(10, top.size)
        assertEquals(0f, top.first().xRef, 0.001f)
        assertEquals(41.04f, top.first().widthRef, 0.001f)
        assertEquals(44.328f, top[1].xRef - top[0].xRef, 0.001f)
        assertTrue(top.last().xRef + top.last().widthRef <= 440f)

        val shift = letters[2].first { it.type == KeyType.SHIFT }
        val delete = letters[2].first { it.type == KeyType.DELETE }
        assertEquals(53.97f, shift.widthRef, 0.001f)
        assertEquals(54.58f, delete.widthRef, 0.001f)

        val englishNumbers = rows(Plane.NUMBERS, KeyboardPackId.EN_QWERTY, landscape = true)
        val englishMiddle = englishNumbers[2].filter { it.type == KeyType.CHAR }
        assertEquals(5, englishMiddle.size)
        assertEquals(66.46f, englishMiddle.first().xRef, 0.001f)
        assertEquals(58.58f, englishMiddle.first().widthRef, 0.001f)

        val chineseNumbers = rows(Plane.NUMBERS, KeyboardPackId.ZH_QWERTY, landscape = true)
        val chineseMiddle = chineseNumbers[2].filter { it.type == KeyType.CHAR }
        assertEquals(6, chineseMiddle.size)
        assertEquals(61.78f, chineseMiddle.first().xRef, 0.001f)
        assertEquals(49.91f, chineseMiddle.first().widthRef, 0.001f)

        val bottom = letters[3]
        assertEquals(39.81f, bottom[0].widthRef, 0.001f)
        assertEquals(39.81f, bottom[1].widthRef, 0.001f)
        assertEquals(262.77f, bottom[2].widthRef, 0.001f)
        assertEquals(84.3f, bottom[3].widthRef, 0.001f)
        assertTrue(bottom.last().xRef + bottom.last().widthRef <= 440f)
    }
}
