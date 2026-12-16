package com.copydeep.deepkey.ime.prediction

/** Scored entry returned by [ChineseUserHistory] for tiered fusion. */
data class ChineseHistoryEntry(
    val text: String,
    val count: Int,
)

/**
 * Optional local-learning hook for [ChinesePredictor], kept parallel to
 * [UserHistory].
 */
interface ChineseUserHistory {
    fun starters(limit: Int): List<ChineseHistoryEntry> = emptyList()
    fun continuations(head: String, limit: Int): List<ChineseHistoryEntry> = emptyList()
    fun hasContinuations(head: String): Boolean = continuations(head, 1).isNotEmpty()
    fun recordStarter(word: String) {}
    fun recordPair(previous: String, next: String) {}
}

/**
 * Lightweight offline Simplified Chinese next-word predictor for idle (non-composing)
 * candidate strips.
 *
 * Context rules:
 * - Empty field, newline, terminal punctuation (`。！？；!?;`), or opening quote/bracket
 *   -> sentence starters (learned starters with count >= 2 promoted to front, capped).
 * - Clause punctuation (`，、：,:`) -> natural clause continuations.
 * - Contiguous trailing Han characters -> longest-suffix lookup (3 -> 2 -> 1 char),
 *   fusing learned pairs gently: count >= 2 promoted to front (capped), count == 1
 *   inserted after the top 2 static candidates so core associations stay stable.
 * - Trailing Latin letters, digits, symbols, emoji, or spaces after non-punctuation -> empty.
 */
class ChinesePredictor(
    private val lexicon: ChineseLexicon,
    private val history: ChineseUserHistory? = null,
) {

    val isReady: Boolean get() = !lexicon.isEmpty

    fun suggest(
        before: CharSequence?,
        limit: Int = DEFAULT_LIMIT,
    ): List<String> {
        if (limit <= 0 || lexicon.isEmpty) return emptyList()
        return when (classifyContext(before)) {
            ContextKind.START -> collectStarters(limit)
            ContextKind.COMMA -> collectUnique(lexicon.commaContinuations, limit)
            ContextKind.CJK -> collectCjkContinuations(before!!, limit)
            ContextKind.NONE -> emptyList()
        }
    }

    /**
     * Returns the longest 1..3-character trailing Han head in [before] that has
     * predictions in either local history or the static lexicon, or null if
     * [before] does not end with Han characters. Used when a user taps a
     * prediction after moving the cursor without a prior tracked commit.
     */
    fun matchedHead(before: CharSequence?): String? {
        if (before.isNullOrEmpty() || classifyContext(before) != ContextKind.CJK) return null
        val starts = IntArray(MAX_HEAD_LENGTH)
        val count = trailingCjkStartOffsets(before, starts)
        if (count <= 0) return null
        for (len in count downTo 1) {
            val head = before.subSequence(starts[len - 1], before.length).toString()
            if (history?.hasContinuations(head) == true ||
                lexicon.continuations(head).isNotEmpty()
            ) {
                return head
            }
        }
        return before.subSequence(starts[0], before.length).toString()
    }

    private fun collectStarters(limit: Int): List<String> {
        val out = ArrayList<String>(limit)
        val seen = HashSet<String>(limit * 2)
        val promotedLimit = minOf(limit, MAX_HISTORY_TOP_SLOTS)
        history?.starters(promotedLimit * 2)?.let { entries ->
            var promoted = 0
            for (entry in entries) {
                if (promoted >= promotedLimit || out.size >= limit) break
                if (entry.count >= STARTER_PROMOTE_MIN_COUNT &&
                    entry.text.isNotEmpty() &&
                    seen.add(entry.text)
                ) {
                    out.add(entry.text)
                    promoted++
                }
            }
        }
        appendUnique(out, seen, lexicon.starters, limit)
        return out
    }

    private fun collectCjkContinuations(before: CharSequence, limit: Int): List<String> {
        val starts = IntArray(MAX_HEAD_LENGTH)
        val count = trailingCjkStartOffsets(before, starts)
        if (count <= 0) return emptyList()

        val out = ArrayList<String>(limit)
        val seen = HashSet<String>(limit * 2)
        var promotedUsed = 0

        for (len in count downTo 2) {
            if (out.size >= limit) break
            val head = before.subSequence(starts[len - 1], before.length).toString()
            promotedUsed += appendTieredHead(head, out, seen, limit, MAX_HISTORY_TOP_SLOTS - promotedUsed)
        }

        // Use the single-character suffix directly for 1-char context, or only as a
        // backfill when longer suffixes had sparse coverage (prevents unrelated tail-char
        // compounds from polluting rich 2-char phrases like 今天 / 手机).
        if (out.size < limit && (count == 1 || out.size < SINGLE_CHAR_BACKFILL_THRESHOLD)) {
            val head1 = before.subSequence(starts[0], before.length).toString()
            appendTieredHead(head1, out, seen, limit, MAX_HISTORY_TOP_SLOTS - promotedUsed)
        }
        return out
    }

    /**
     * Merges history and static continuations for one [head]:
     *   1. Strong learned pairs (`count >= 2`) up to [remainingTopSlots].
     *   2. Top [STATIC_LEAD_BEFORE_SINGLE_HIT] static items.
     *   3. Single-hit learned pairs (`count == 1`) so newly taught words surface quickly.
     *   4. Remaining static items.
     */
    private fun appendTieredHead(
        head: String,
        out: MutableList<String>,
        seen: MutableSet<String>,
        limit: Int,
        remainingTopSlots: Int,
    ): Int {
        val learned = history?.continuations(head, limit).orEmpty()
        val staticItems = lexicon.continuations(head)
        if (learned.isEmpty()) {
            appendUnique(out, seen, staticItems, limit)
            return 0
        }

        var promoted = 0
        val topCap = remainingTopSlots.coerceAtLeast(0)
        for (entry in learned) {
            if (out.size >= limit || promoted >= topCap) break
            if (entry.count >= PAIR_PROMOTE_MIN_COUNT &&
                entry.text.isNotEmpty() &&
                seen.add(entry.text)
            ) {
                out.add(entry.text)
                promoted++
            }
        }

        var staticIndex = 0
        var staticLeadAdded = 0
        while (staticIndex < staticItems.size &&
            staticLeadAdded < STATIC_LEAD_BEFORE_SINGLE_HIT &&
            out.size < limit
        ) {
            val item = staticItems[staticIndex++]
            if (item.isNotEmpty() && seen.add(item)) {
                out.add(item)
                staticLeadAdded++
            }
        }

        // Remaining learned items (single-hit entries plus any strong items past topCap).
        for (entry in learned) {
            if (out.size >= limit) break
            if (entry.count >= 1 && entry.text.isNotEmpty() && seen.add(entry.text)) {
                out.add(entry.text)
            }
        }

        while (staticIndex < staticItems.size && out.size < limit) {
            val item = staticItems[staticIndex++]
            if (item.isNotEmpty() && seen.add(item)) {
                out.add(item)
            }
        }
        return promoted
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

    internal enum class ContextKind {
        START,
        COMMA,
        CJK,
        NONE,
    }

    internal companion object {
        const val DEFAULT_LIMIT = 24
        const val CONTEXT_CHARS = 32
        private const val MAX_HEAD_LENGTH = 3
        private const val SINGLE_CHAR_BACKFILL_THRESHOLD = 6
        private const val STARTER_PROMOTE_MIN_COUNT = 2
        private const val PAIR_PROMOTE_MIN_COUNT = 2
        private const val MAX_HISTORY_TOP_SLOTS = 4
        private const val STATIC_LEAD_BEFORE_SINGLE_HIT = 2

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

        fun isSentenceStartContext(before: CharSequence?): Boolean =
            classifyContext(before) == ContextKind.START

        private fun isHorizontalSpace(ch: Char): Boolean =
            ch == ' ' || ch == '\t' || ch == '\u3000'

        internal fun isHanCodePoint(codePoint: Int): Boolean =
            Character.UnicodeScript.of(codePoint) == Character.UnicodeScript.HAN

        internal fun isPureCjk(text: CharSequence): Boolean {
            if (text.isEmpty()) return false
            var index = 0
            while (index < text.length) {
                val cp = Character.codePointAt(text, index)
                if (!isHanCodePoint(cp)) return false
                index += Character.charCount(cp)
            }
            return true
        }
    }
}
