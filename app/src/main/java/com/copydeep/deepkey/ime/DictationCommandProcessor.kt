package com.copydeep.deepkey.ime

/**
 * Local post-processing for SpeechRecognizer text: iOS-style spoken
 * punctuation/emoji commands, "stop dictation", spelling and optional
 * sentence-final punctuation. Pure Kotlin so it is unit-testable.
 */
object DictationCommandProcessor {

    data class Result(val text: String, val stop: Boolean)

    private data class Command(
        val words: List<String>,
        val emoji: String? = null,
        val punctuation: String? = null,
        val stop: Boolean = false,
    )

    private val commands = listOf(
        Command(listOf("stop dictation", "stop listening", "停止听写", "结束听写", "停止语音输入"), stop = true),
        Command(listOf("heart emoji", "red heart emoji", "爱心表情", "心形表情", "红心表情"), emoji = "❤️"),
        Command(listOf("smiley face emoji", "smile emoji", "笑脸表情", "微笑表情"), emoji = "😀"),
        Command(listOf("thumbs up emoji", "点赞表情", "竖大拇指表情"), emoji = "👍"),
        Command(listOf("fire emoji", "火焰表情"), emoji = "🔥"),
        Command(listOf("laughing emoji", "tears of joy emoji", "笑哭表情", "大笑表情"), emoji = "😂"),
        Command(listOf("crying emoji", "哭脸表情"), emoji = "😢"),
        Command(listOf("wink emoji", "眨眼表情"), emoji = "😉"),
        Command(listOf("heart eyes emoji", "花痴表情", "爱心眼表情"), emoji = "😍"),
        Command(listOf("party emoji", "庆祝表情"), emoji = "🎉"),
        Command(listOf("pray emoji", "祈祷表情", "感谢表情"), emoji = "🙏"),
        Command(listOf("exclamation point", "exclamation mark", "感叹号"), punctuation = "!"),
        Command(listOf("question mark", "问号"), punctuation = "?"),
        Command(listOf("period", "full stop", "句号"), punctuation = "."),
        Command(listOf("comma", "逗号"), punctuation = ","),
        Command(listOf("colon", "冒号"), punctuation = ":"),
        Command(listOf("semicolon", "分号"), punctuation = ";"),
        Command(listOf("open parenthesis", "左括号"), punctuation = "("),
        Command(listOf("close parenthesis", "右括号"), punctuation = ")"),
        Command(listOf("new line", "newline", "换行"), punctuation = "\n"),
    )

    private val chinesePunctuation = mapOf(
        "!" to "！",
        "?" to "？",
        "." to "。",
        "," to "，",
        ":" to "：",
        ";" to "；",
        "(" to "（",
        ")" to "）",
    )

    fun process(
        raw: String,
        chinese: Boolean,
        autoPunctuation: Boolean = true,
    ): Result {
        var text = raw.trim()
        if (text.isEmpty()) return Result("", false)

        if (commands.any { command ->
                command.stop && command.words.any { word ->
                    if (chinese || word.any { it.code > 0x2E7F }) {
                        text.contains(word, ignoreCase = true)
                    } else {
                        containsWord(text, word)
                    }
                }
            }
        ) {
            return Result("", true)
        }

        val spell = Regex("^(?:spell|拼写)\\s*(.+)$", RegexOption.IGNORE_CASE).matchEntire(text)
        if (spell != null) {
            val letters = spell.groupValues[1].filter { it.isLetter() }
            if (letters.isNotEmpty()) {
                return Result(letters.lowercase(), false)
            }
        }

        for (command in commands) {
            if (command.emoji == null && command.punctuation == null) continue
            val replacement = command.emoji ?: run {
                val punctuation = command.punctuation.orEmpty()
                if (chinese && punctuation in chinesePunctuation) {
                    chinesePunctuation.getValue(punctuation)
                } else {
                    punctuation
                }
            }
            for (word in command.words) {
                text = if (chinese || word.any { it.code > 0x2E7F }) {
                    text.replace(word, replacement, ignoreCase = true)
                } else {
                    Regex(
                        "(?<![A-Za-z])" + Regex.escape(word) + "(?![A-Za-z])",
                        RegexOption.IGNORE_CASE,
                    ).replace(text, replacement)
                }
            }
        }

        text = text
            .replace(Regex("\\s+([,.!?;:，。！？；：])"), "$1")
            .trim()
        if (autoPunctuation && text.isNotEmpty() && shouldPunctuate(text)) {
            text += if (chinese) "。" else "."
        }
        return Result(text, false)
    }

    private fun containsWord(text: String, word: String): Boolean =
        Regex("(?<![A-Za-z])" + Regex.escape(word) + "(?![A-Za-z])", RegexOption.IGNORE_CASE)
            .containsMatchIn(text)

    private fun shouldPunctuate(text: String): Boolean {
        val last = text.last()
        if (last.isWhitespace() || last in ".,!?;:。，！？；：…") return false
        return last.isLetterOrDigit()
    }
}
