package com.copydeep.deepkey.ime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DictationCommandProcessorTest {

    @Test
    fun replacesSpokenEmojiAndPunctuation() {
        assertEquals(
            "I love you ❤️!",
            DictationCommandProcessor.process("I love you heart emoji exclamation point", chinese = false).text,
        )
        assertEquals(
            "你好！",
            DictationCommandProcessor.process("你好 感叹号", chinese = true).text,
        )
    }

    @Test
    fun stopCommandDoesNotCommitText() {
        assertTrue(DictationCommandProcessor.process("停止听写", chinese = true).stop)
        assertTrue(DictationCommandProcessor.process("stop dictation", chinese = false).stop)
    }

    @Test
    fun autoPunctuationAndSpellingCommandsWork() {
        assertEquals("hello.", DictationCommandProcessor.process("hello", chinese = false).text)
        assertEquals("你好。", DictationCommandProcessor.process("你好", chinese = true).text)
        assertEquals("hello", DictationCommandProcessor.process("spell h e l l o", chinese = false).text)
    }
}
