package com.copydeep.deepkey.ime.prediction

/**
 * Scored entry returned by [UserHistory] for active-prefix word completions.
 * [count] is the raw integer occurrence count (used for `count >= 2` admission),
 * [score] is the time-decayed ranking weight, and [display] carries optional
 * AutoCaps-immune OOV casing (e.g. `DeepKey`, `ColorOS`, `LGTM`).
 */
data class EnglishHistoryEntry(
    val word: String,
    val count: Int,
    val score: Double = count.toDouble(),
    val display: String? = null,
)

/** Local, offline-only unigram word learning counts for active English typing. */
interface UserHistory {

    fun wordCount(word: String): Int

    /**
     * Batch-fetches `wordCount` for [entries] into [outWordCounts] so
     * synchronized implementations acquire their lock once per suggestion pass.
     */
    fun batchWordCounts(
        entries: List<WordEntry>,
        outWordCounts: IntArray,
    ) {
        for (i in entries.indices) {
            outWordCounts[i] = wordCount(entries[i].word)
        }
    }

    /**
     * Batch-fetches time-decayed effective word counts for [entries] so static
     * prefix-completion reranking reflects recency alongside frequency.
     * Defaults to raw [batchWordCounts] for lightweight test doubles.
     */
    fun batchDecayedWordCounts(
        entries: List<WordEntry>,
        outWordScores: DoubleArray,
    ) {
        val n = entries.size
        val wc = IntArray(n)
        batchWordCounts(entries, wc)
        for (i in 0 until n) {
            outWordScores[i] = wc[i].toDouble()
        }
    }

    /** Learned words starting with [lowerPrefix] having raw `count >= minCount`, ranked by decayed score. */
    fun completions(
        lowerPrefix: String,
        limit: Int,
        minCount: Int = 2,
    ): List<EnglishHistoryEntry> = emptyList()

    /** True when [lowerWord] has been learned at least [minCount] times. */
    fun isLearnedWord(
        lowerWord: String,
        minCount: Int = 2,
    ): Boolean = wordCount(lowerWord) >= minCount

    fun record(word: String)

    /**
     * Records a word occurrence with optional AutoCaps-immune OOV [display]
     * casing. When [clearNonCamelDisplay] is true and [display] is null, clears
     * any previously stored short ALL-CAPS display back to lowercase while
     * preserving camelCase / internal-uppercase forms (e.g. `DeepKey`).
     */
    fun record(
        word: String,
        display: String?,
        clearNonCamelDisplay: Boolean = false,
    ) {
        record(word)
    }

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

/**
 * True when [text] contains at least one lowercase letter and at least one
 * uppercase letter at index >= 1 (e.g. `DeepKey`, `ColorOS`, `macOS`,
 * `OpenAI`, `deÉp`). AutoCaps can never manufacture this shape.
 */
internal fun isCamelCaseDisplay(text: String): Boolean {
    if (text.length < 2) return false
    var hasLower = false
    var hasInternalUpper = false
    for (i in 0 until text.length) {
        val ch = text[i]
        if (ch.isLowerCase()) {
            hasLower = true
        } else if (ch.isUpperCase() && i >= 1) {
            hasInternalUpper = true
        }
    }
    return hasLower && hasInternalUpper
}

/**
 * True when [text] is a short (`2..6` chars) all-uppercase abbreviation with at
 * least 2 uppercase letters and no lowercase letters or digits (e.g. `LGTM`,
 * `JNI`, `SSOT`, `SDK`). Sentence/word AutoCaps never produce this shape; only
 * `CAP_CHARACTERS` does.
 */
internal fun isShortAllCapsDisplay(text: String): Boolean {
    if (text.length !in 2..6) return false
    var upperLetters = 0
    for (i in 0 until text.length) {
        val ch = text[i]
        when {
            ch.isUpperCase() -> upperLetters++
            ch.isLowerCase() || ch.isDigit() -> return false
        }
    }
    return upperLetters >= 2
}

/** True when [text] is an eligible Scheme-B AutoCaps-immune OOV display form. */
internal fun isEligibleOovDisplay(text: String, allowAllCaps: Boolean): Boolean =
    isCamelCaseDisplay(text) || (allowAllCaps && isShortAllCapsDisplay(text))

/** True when [text] contains at least one lowercase letter and zero uppercase letters. */
internal fun isAllLowerLetters(text: String): Boolean {
    var hasLower = false
    for (i in 0 until text.length) {
        val ch = text[i]
        if (ch.isUpperCase()) return false
        if (ch.isLowerCase()) hasLower = true
    }
    return hasLower
}
