package com.copydeep.deepkey.ime.prediction

/**
 * Lightweight offline Simplified Chinese next-word predictor for idle (non-composing)
 * candidate strips, backed purely by the static offline [ChineseLexicon].
 *
 * Context rules:
 * - Empty field, newline, terminal punctuation (`。！？；!?;`), or opening quote/bracket
 *   -> static sentence starters.
 * - Clause punctuation (`，、：,:`) -> static clause continuations.
 * - Contiguous trailing Han characters -> longest-suffix lookup (3 -> 2 -> 1 char)
 *   from the static continuation table.
 * - Trailing Latin letters, digits, symbols, emoji, or spaces after non-punctuation -> empty.
 */
class ChinesePredictor(
    private val lexicon: ChineseLexicon,
) {

    val isReady: Boolean get() = !lexicon.isEmpty

    fun suggest(
        before: CharSequence?,
        limit: Int = DEFAULT_LIMIT,
    ): List<String> {
        if (limit <= 0 || lexicon.isEmpty) return emptyList()
        return when (classifyContext(before)) {
            ContextKind.START -> collectUnique(lexicon.starters, limit)
            ContextKind.COMMA -> collectUnique(lexicon.commaContinuations, limit)
            ContextKind.CJK -> collectCjkContinuations(before!!, limit)
            ContextKind.NONE -> emptyList()
        }
    }

    private fun collectCjkContinuations(before: CharSequence, limit: Int): List<String> {
        val starts = IntArray(MAX_HEAD_LENGTH)
        val count = trailingCjkStartOffsets(before, starts)
        if (count <= 0) return emptyList()

        val out = ArrayList<String>(limit)
        val seen = HashSet<String>(limit * 2)

        for (len in count downTo 2) {
            if (out.size >= limit) break
            val head = before.subSequence(starts[len - 1], before.length).toString()
            appendUnique(out, seen, lexicon.continuations(head), limit)
        }

        // Use the single-character suffix directly for 1-char context, or only as a
        // backfill when longer suffixes had sparse coverage (prevents unrelated tail-char
        // compounds from polluting rich 2-char phrases like 今天 / 手机).
        if (out.size < limit && (count == 1 || out.size < SINGLE_CHAR_BACKFILL_THRESHOLD)) {
            val head1 = before.subSequence(starts[0], before.length).toString()
            appendUnique(out, seen, lexicon.continuations(head1), limit)
        }
        return out
    }

    /**
     * Records the UTF-16 start offsets of the last `1..starts.size` contiguous
     * Han code points into [starts] (so `starts[k - 1]` begins the `k`-character
     * Han suffix, never splitting non-BMP CJK Extension B+ surrogate pairs).
     */
    private fun trailingCjkStartOffsets(before: CharSequence, starts: IntArray): Int {
        var index = before.length
        var count = 0
        while (index > 0 && count < starts.size) {
            val cp = Character.codePointBefore(before, index)
            if (!isHanCodePoint(cp)) break
            index -= Character.charCount(cp)
            starts[count++] = index
        }
        return count
    }

    private fun collectUnique(items: List<String>, limit: Int): List<String> {
        if (items.isEmpty()) return emptyList()
        val out = ArrayList<String>(minOf(items.size, limit))
        val seen = HashSet<String>(minOf(items.size, limit) * 2)
        appendUnique(out, seen, items, limit)
        return out
    }

    private fun appendUnique(
        out: MutableList<String>,
        seen: MutableSet<String>,
        items: List<String>,
        limit: Int,
    ) {
        for (item in items) {
            if (out.size >= limit) return
            if (item.isNotEmpty() && seen.add(item)) {
                out.add(item)
            }
        }
    }

    enum class ContextKind {
        START,
        COMMA,
        CJK,
        NONE,
    }

    companion object {
        const val DEFAULT_LIMIT = 24
        const val CONTEXT_CHARS = 32
        private const val MAX_HEAD_LENGTH = 3
        private const val SINGLE_CHAR_BACKFILL_THRESHOLD = 6

        private const val TERMINAL_PUNCTUATION = "。！？；!?;"
        private const val CLAUSE_PUNCTUATION = "，、：,:"
        private const val OPENING_BRACKETS = "“‘「『（《【("

        fun classifyContext(before: CharSequence?): ContextKind {
            if (before.isNullOrEmpty()) return ContextKind.START
            val lastRaw = before[before.length - 1]
            if (lastRaw == '\n' || lastRaw == '\r') return ContextKind.START
            if (isHanCodePoint(Character.codePointBefore(before, before.length))) {
                return ContextKind.CJK
            }

            var end = before.length - 1
            while (end >= 0 && isHorizontalSpace(before[end])) {
                end--
            }
            if (end < 0) return ContextKind.START
            val anchor = before[end]
            return when {
                anchor == '\n' || anchor == '\r' -> ContextKind.START
                anchor in TERMINAL_PUNCTUATION || anchor in OPENING_BRACKETS -> ContextKind.START
                anchor in CLAUSE_PUNCTUATION -> ContextKind.COMMA
                else -> ContextKind.NONE
            }
        }

        private fun isHorizontalSpace(ch: Char): Boolean =
            ch == ' ' || ch == '\t' || ch == '\u3000'

        internal fun isHanCodePoint(codePoint: Int): Boolean =
            Character.UnicodeScript.of(codePoint) == Character.UnicodeScript.HAN
    }
}
