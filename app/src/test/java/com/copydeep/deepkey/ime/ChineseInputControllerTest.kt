package com.copydeep.deepkey.ime

import com.copydeep.deepkey.ime.ChineseInputController.InputAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class ChineseInputControllerTest {

    @Test
    fun lowercaseAsciiLettersComposePinyin() {
        for (ch in 'a'..'z') {
            assertEquals(
                "lowercase '$ch' should compose pinyin",
                InputAction.PINYIN_LETTER,
                ChineseInputController.classifyInput(ch.toString()),
            )
        }
    }

    @Test
    fun uppercaseAsciiLettersCommitAsLiteralCharacters() {
        for (ch in 'A'..'Z') {
            assertEquals(
                "uppercase '$ch' should commit directly",
                InputAction.UPPERCASE_LITERAL,
                ChineseInputController.classifyInput(ch.toString()),
            )
        }
    }

    @Test
    fun digitsPunctuationAndMultiCharStringsAreNonLetters() {
        for (sample in listOf("", "0", "9", "，", "。", "?", "AB", "ni", "Ā", "ü")) {
            assertEquals(
                "sample '$sample' should classify as non-letter",
                InputAction.NON_LETTER,
                ChineseInputController.classifyInput(sample),
            )
        }
    }

    @Test
    fun extractContextBeforeCommitStripsTrailingComposingForPrefixSelections() {
        assertEquals(
            "今天",
            ChineseInputController.extractContextBeforeCommit(
                after = "今天你hao",
                committed = "你",
                trailingComposing = "hao",
            )?.toString(),
        )
        assertEquals(
            "",
            ChineseInputController.extractContextBeforeCommit(
                after = "你hao",
                committed = "你",
                trailingComposing = "hao",
            )?.toString(),
        )
        assertEquals(
            "今天",
            ChineseInputController.extractContextBeforeCommit(
                after = "今天你好",
                committed = "你好",
            )?.toString(),
        )
    }

    @Test
    fun editorFieldKeyDistinguishesImeOptionsAndFieldName() {
        val a = EditorFieldKey("com.app", 1, 0, null, imeOptions = 2, fieldName = "user")
        val b = EditorFieldKey("com.app", 1, 0, null, imeOptions = 6, fieldName = "user")
        val c = EditorFieldKey("com.app", 1, 0, null, imeOptions = 2, fieldName = "email")
        assertNotEquals(a, b)
        assertNotEquals(a, c)
    }
}
