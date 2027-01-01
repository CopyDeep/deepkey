package com.copydeep.deepkey.ime.phrase

import com.copydeep.deepkey.core.model.CustomPhrase
import com.copydeep.deepkey.ime.chinese.T9SyllableTable

/**
 * Immutable, thread-safe lookup index over user-defined [CustomPhrase] entries.
 *
 * Supports:
 * - Case-insensitive `O(1)` exact ASCII-letter matching for English QWERTY and
 *   Chinese 26-key full-pinyin ([matchExact]).
 * - Exact T9 sequence matching across `2`–`9` digits, flicked `a`–`z` letters,
 *   and locked pinyin syllables with `'` delimiters ([matchT9]).
 *
 * Pure Kotlin (no Android imports) so matching semantics run in fast JVM tests.
 */
class CustomPhraseIndex private constructor(
    /** All normalized entries sorted alphabetically by trigger. */
    val entries: List<CustomPhrase>,
    private val byTrigger: Map<String, String>,
    private val byT9Digits: Map<String, List<CustomPhrase>>,
) {
    val isEmpty: Boolean
        get() = entries.isEmpty()

    val size: Int
        get() = entries.size

    fun lookupByTrigger(trigger: String): CustomPhrase? {
        val normalized = CustomPhrase.normalizeTrigger(trigger) ?: return null
        val phrase = byTrigger[normalized] ?: return null
        return CustomPhrase(normalized, phrase)
    }

    /**
     * Returns the exact custom phrase whose trigger matches [query]
     * case-insensitively (pure ASCII letters only), or `null` on miss.
     * Preserves the stored phrase text verbatim (immune to AutoCaps / Shift).
     */
    fun matchExact(query: String): String? {
        if (isEmpty) return null
        val len = query.length
        if (len < CustomPhrase.MIN_TRIGGER_LENGTH || len > CustomPhrase.MAX_TRIGGER_LENGTH) {
            return null
        }
        var hasUpper = false
        for (i in 0 until len) {
            val ch = query[i]
            when (ch) {
                in 'a'..'z' -> Unit
                in 'A'..'Z' -> hasUpper = true
                else -> return null
            }
        }
        val key = if (!hasUpper) {
            query
        } else {
            val chars = CharArray(len)
            for (i in 0 until len) {
                val ch = query[i]
                chars[i] = if (ch in 'A'..'Z') (ch.code + 32).toChar() else ch
            }
            String(chars)
        }
        return byTrigger[key]
    }

    /**
     * Returns all custom phrases matching T9 [rimeInput] (digits `2`–`9`,
     * exact flicked/locked letters `a`–`z`, ignoring `'` syllable delimiters),
     * ordered alphabetically by trigger.
     *
     * Digits match any letter assigned to that T9 key; explicit letters in
     * [rimeInput] must match the trigger letter at that position identically.
     */
    fun matchT9(rimeInput: String): List<String> {
        if (isEmpty || rimeInput.isEmpty()) return emptyList()
        var tokenCount = 0
        for (i in 0 until rimeInput.length) {
            val ch = rimeInput[i]
            if (ch == '\'') continue
            if (ch !in '2'..'9' && ch !in 'a'..'z' && ch !in 'A'..'Z') return emptyList()
            tokenCount++
            if (tokenCount > CustomPhrase.MAX_TRIGGER_LENGTH) return emptyList()
        }
        if (tokenCount < CustomPhrase.MIN_TRIGGER_LENGTH) return emptyList()

        val digitChars = CharArray(tokenCount)
        var hasExactLetter = false
        var pos = 0
        for (i in 0 until rimeInput.length) {
            val ch = rimeInput[i]
            if (ch == '\'') continue
            if (ch in '2'..'9') {
                digitChars[pos++] = ch
            } else {
                val lower = if (ch in 'A'..'Z') (ch.code + 32).toChar() else ch
                val digit = T9SyllableTable.digitFor(lower) ?: return emptyList()
                digitChars[pos++] = digit
                hasExactLetter = true
            }
        }
        val bucket = byT9Digits[String(digitChars)] ?: return emptyList()
        if (!hasExactLetter) {
            if (bucket.size == 1) return listOf(bucket[0].phrase)
            val result = ArrayList<String>(bucket.size)
            for (i in bucket.indices) result.add(bucket[i].phrase)
            return result
        }
        var result: ArrayList<String>? = null
        for (i in bucket.indices) {
            val entry = bucket[i]
            if (matchesExactLetters(entry.trigger, rimeInput)) {
                if (result == null) result = ArrayList(bucket.size)
                result.add(entry.phrase)
            }
        }
        return result ?: emptyList()
    }

    private fun matchesExactLetters(trigger: String, rimeInput: String): Boolean {
        var idx = 0
        for (i in 0 until rimeInput.length) {
            val ch = rimeInput[i]
            if (ch == '\'') continue
            if (ch in 'a'..'z') {
                if (trigger[idx] != ch) return false
            } else if (ch in 'A'..'Z') {
                if (trigger[idx] != (ch.code + 32).toChar()) return false
            }
            idx++
        }
        return idx == trigger.length
    }

    override fun equals(other: Any?): Boolean =
        this === other || (other is CustomPhraseIndex && entries == other.entries)

    override fun hashCode(): Int = entries.hashCode()

    companion object {
        val EMPTY = CustomPhraseIndex(
            entries = emptyList(),
            byTrigger = emptyMap(),
            byT9Digits = emptyMap(),
        )

        /**
         * Builds an immutable [CustomPhraseIndex] from raw [items], normalizing
         * and deduplicating by trigger (later entries win) and sorting
         * alphabetically by trigger.
         */
        fun from(items: Iterable<CustomPhrase>): CustomPhraseIndex {
            val merged = LinkedHashMap<String, String>()
            for (item in items) {
                val trigger = CustomPhrase.normalizeTrigger(item.trigger) ?: continue
                val phrase = CustomPhrase.normalizePhrase(item.phrase) ?: continue
                merged[trigger] = phrase
            }
            if (merged.isEmpty()) return EMPTY
            val sortedTriggers = merged.keys.sorted()
            val cappedCount = sortedTriggers.size.coerceAtMost(CustomPhrase.MAX_ENTRIES)
            val entries = ArrayList<CustomPhrase>(cappedCount)
            val byTrigger = HashMap<String, String>(cappedCount * 2)
            val byT9 = HashMap<String, ArrayList<CustomPhrase>>(cappedCount * 2)
            for (i in 0 until cappedCount) {
                val trigger = sortedTriggers[i]
                val phrase = merged[trigger]!!
                val entry = CustomPhrase(trigger, phrase)
                entries.add(entry)
                byTrigger[trigger] = phrase
                val digits = triggerToT9Digits(trigger)
                if (digits != null) {
                    byT9.getOrPut(digits) { ArrayList(2) }.add(entry)
                }
            }
            return CustomPhraseIndex(
                entries = entries,
                byTrigger = byTrigger,
                byT9Digits = byT9,
            )
        }

        internal fun triggerToT9Digits(normalizedTrigger: String): String? {
            if (normalizedTrigger.isEmpty()) return null
            val out = CharArray(normalizedTrigger.length)
            for (i in 0 until normalizedTrigger.length) {
                val digit = T9SyllableTable.digitFor(normalizedTrigger[i]) ?: return null
                out[i] = digit
            }
            return String(out)
        }
    }
}
