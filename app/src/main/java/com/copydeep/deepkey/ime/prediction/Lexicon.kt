package com.copydeep.deepkey.ime.prediction

/** A lexicon entry. [display] preserves the source's spelling/casing. */
data class WordEntry(
    val word: String,
    val count: Long,
    val display: String = word,
)

/**
 * A spelling-correction candidate with a relative quality multiplier
 * ([penalty] in `(0.0, 1.0]`) reflecting the edit type and keyboard proximity.
 */
data class CorrectionEntry(
    val entry: WordEntry,
    val penalty: Double,
)

/**
 * Read-only word knowledge used by [EnglishPredictor]. Implementations are
 * expected to return entries sorted by descending frequency.
 */
interface Lexicon {

    /** Words that start with [prefix] (case-insensitive), excluding [prefix]. */
    fun completions(prefix: String, limit: Int): List<WordEntry>

    /** Words that most often follow [word] (case-insensitive). */
    fun nextWords(word: String, limit: Int): List<WordEntry>

    /** True when [word] (case-insensitive) is already a known exact lexicon word. */
    fun containsWord(word: String): Boolean = false

    /** Exact entry for [word] (case-insensitive), when the lexicon can provide one. */
    fun lookup(word: String): WordEntry? = null

    /**
     * Exact-word 1-edit spelling corrections for [token] (case-insensitive),
     * used only as fallback suggestions when exact prefix completions do not
     * fill the QuickType bar.
     */
    fun corrections(token: String, limit: Int): List<CorrectionEntry> = emptyList()

    /** Suggestions shown at the start of an empty field. */
    fun starters(limit: Int): List<String> = DEFAULT_STARTERS.take(limit)

    /**
     * Visits every lexicon entry once. Used by the offline Slide to Type
     * decoder; the default implementation exposes no words for lightweight
     * test lexicons that do not need glide typing.
     */
    fun forEachWord(block: (WordEntry) -> Unit) {}

    companion object {
        val DEFAULT_STARTERS = listOf("I", "The", "I'm")
    }
}
