package com.copydeep.deepkey.ime.prediction

/** Local, offline-only learning counts. */
interface UserHistory {

    fun wordCount(word: String): Int

    fun bigramCount(previousWord: String, word: String): Int

    /**
     * Batch-fetches `(wordCount, bigramCount)` for [entries] into [outWordCounts]
     * and [outBigramCounts] so synchronized implementations acquire their lock
     * once per suggestion pass instead of twice per candidate.
     */
    fun batchCounts(
        lowerPreviousWord: String?,
        entries: List<WordEntry>,
        outWordCounts: IntArray,
        outBigramCounts: IntArray,
    ) {
        val hasPrev = !lowerPreviousWord.isNullOrEmpty()
        for (i in entries.indices) {
            val word = entries[i].word
            outWordCounts[i] = wordCount(word)
            outBigramCounts[i] = if (hasPrev) bigramCount(lowerPreviousWord!!, word) else 0
        }
    }

    fun record(previousWord: String?, word: String)

    fun clear() {}

    fun clearAndConfirm(): Boolean {
        clear()
        return true
    }

    fun snapshot(): EnglishHistorySnapshot? = null

    fun close() {}
}

/**
 * Returns [text] unchanged (zero allocation) when already lowercase ASCII,
 * avoiding `String.lowercase(Locale.ROOT)` overhead on normalized lexicon keys.
 */
internal fun asciiLower(text: String): String {
    for (i in 0 until text.length) {
        val c = text[i]
        if (c in 'A'..'Z' || c.code >= 0x80) {
            return text.lowercase(java.util.Locale.ROOT)
        }
    }
    return text
}
