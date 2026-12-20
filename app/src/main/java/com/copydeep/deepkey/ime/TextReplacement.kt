package com.copydeep.deepkey.ime

/**
 * One user-defined Text Replacement entry, matching iOS General > Keyboard >
 * Text Replacement: typing [shortcut] and then a word delimiter (space,
 * punctuation or Return) replaces it with [phrase].
 */
data class TextReplacement(
    val shortcut: String,
    val phrase: String,
)

/**
 * Pure-Kotlin Text Replacement store codec and matching engine.
 *
 * The persisted form is a plain TSV string (one entry per line, `\t` inside a
 * field escaped as `\t`, newlines as `\n`, backslash as `\\`) so the engine
 * stays unit-testable without Android classes or JSON parsing.
 */
class TextReplacementEngine(entries: List<TextReplacement> = emptyList()) {

    private val byShortcut: Map<String, TextReplacement> =
        entries.filter { it.shortcut.isNotEmpty() }.associateBy { it.shortcut }
    private val dictionaryPhrases: List<String> =
        entries.filter { it.shortcut.isEmpty() }.map { it.phrase }.distinct()

    /** Phrases added to the personal dictionary (empty shortcut) matching [prefix]. */
    fun dictionaryMatches(prefix: String, limit: Int = 3): List<String> {
        if (prefix.length < 2 || limit <= 0) return emptyList()
        val folded = prefix.lowercase()
        return dictionaryPhrases
            .asSequence()
            .filter { it.lowercase().startsWith(folded) }
            .take(limit)
            .toList()
    }

    /** Trailing non-whitespace token before the cursor, without the delimiter being typed. */
    fun trailingToken(before: CharSequence?): String? {
        val text = before?.toString() ?: return null
        var index = text.length
        while (index > 0 && !text[index - 1].isWhitespace()) index--
        if (index == text.length) return null
        // Only inspect a bounded tail: shortcuts are capped at MAX_SHORTCUT_CODE_POINTS.
        val tokenStart = maxOf(index, text.length - MAX_LOOKUP_CHARS)
        val token = text.substring(tokenStart)
        if (token.length > MAX_LOOKUP_CHARS) return null
        return token
    }

    /**
     * Returns the replacement whose shortcut equals the trailing token exactly,
     * or null. iOS shortcuts are case-sensitive, so no case folding is done.
     */
    fun match(before: CharSequence?): Match? {
        val token = trailingToken(before) ?: return null
        if (token.isEmpty() || token.any { it == '\n' || it == '\r' || it == '\t' }) return null
        val replacement = byShortcut[token] ?: return null
        return Match(
            replacement = replacement,
            shortcutCodePoints = Character.codePointCount(token, 0, token.length),
        )
    }

    data class Match(
        val replacement: TextReplacement,
        val shortcutCodePoints: Int,
    )

    companion object {
        const val MAX_ENTRIES = 300
        const val MAX_SHORTCUT_CODE_POINTS = 32
        const val MAX_PHRASE_CODE_POINTS = 1_000
        private const val MAX_LOOKUP_CHARS = 128

        /**
         * Keeps the last entry for a duplicated shortcut, drops invalid entries,
         * caps the list. An empty shortcut is allowed and makes the phrase a
         * personal-dictionary word (shown as a QuickType suggestion).
         */
        fun sanitize(entries: List<TextReplacement>): List<TextReplacement> {
            val ordered = ArrayList<TextReplacement>()
            for (entry in entries) {
                if (entry.shortcut.isNotEmpty() && !isValidShortcut(entry.shortcut)) continue
                if (!isValidPhrase(entry.phrase)) continue
                val duplicate = if (entry.shortcut.isEmpty()) {
                    { other: TextReplacement -> other.shortcut.isEmpty() && other.phrase == entry.phrase }
                } else {
                    { other: TextReplacement -> other.shortcut == entry.shortcut }
                }
                ordered.removeAll(duplicate)
                ordered += entry
                if (ordered.size > MAX_ENTRIES) ordered.removeAt(0)
            }
            return ordered
        }

        fun isValidShortcut(shortcut: String): Boolean {
            if (shortcut.isEmpty()) return false
            if (shortcut.any { it.isWhitespace() || it == '\u0000' }) return false
            val codePoints = shortcut.codePointCount(0, shortcut.length)
            return codePoints in 1..MAX_SHORTCUT_CODE_POINTS
        }

        fun isValidPhrase(phrase: String): Boolean {
            if (phrase.isEmpty()) return false
            return phrase.codePointCount(0, phrase.length) <= MAX_PHRASE_CODE_POINTS
        }

        fun encode(entries: List<TextReplacement>): String {
            val sb = StringBuilder()
            for (entry in sanitize(entries)) {
                if (sb.isNotEmpty()) sb.append('\n')
                sb.append(escape(entry.shortcut)).append('\t').append(escape(entry.phrase))
            }
            return sb.toString()
        }

        fun decode(raw: String?): List<TextReplacement> {
            if (raw.isNullOrEmpty()) return emptyList()
            val entries = ArrayList<TextReplacement>()
            for (line in raw.split('\n')) {
                if (line.isEmpty()) continue
                val tab = line.indexOf('\t')
                if (tab < 0) continue
                val shortcut = unescape(line.substring(0, tab))
                val phrase = unescape(line.substring(tab + 1))
                entries += TextReplacement(shortcut, phrase)
            }
            return sanitize(entries)
        }

        internal fun escape(value: String): String {
            val sb = StringBuilder(value.length + 8)
            for (ch in value) {
                when (ch) {
                    '\\' -> sb.append("\\\\")
                    '\n' -> sb.append("\\n")
                    '\r' -> sb.append("\\r")
                    '\t' -> sb.append("\\t")
                    else -> sb.append(ch)
                }
            }
            return sb.toString()
        }

        internal fun unescape(value: String): String {
            val sb = StringBuilder(value.length)
            var i = 0
            while (i < value.length) {
                val ch = value[i]
                if (ch == '\\' && i + 1 < value.length) {
                    when (val next = value[i + 1]) {
                        '\\' -> { sb.append('\\'); i += 2; continue }
                        'n' -> { sb.append('\n'); i += 2; continue }
                        'r' -> { sb.append('\r'); i += 2; continue }
                        't' -> { sb.append('\t'); i += 2; continue }
                        else -> { sb.append(next); i += 2; continue }
                    }
                }
                sb.append(ch)
                i++
            }
            return sb.toString()
        }
    }
}
