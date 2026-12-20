package com.copydeep.deepkey.ime.chinese

/**
 * Result of picking a candidate. [committed] is text to write now (possibly
 * empty); [state] is the remaining composition, or null when it finished.
 */
data class CandidateSelection(
    val committed: String,
    val state: ComposingState?,
)

/** Active Chinese librime schema backing [ChineseEngine]. */
enum class ChineseSchema(
    val schemaId: String,
    val exactSchemaId: String,
    val noCorrectionSchemaId: String = schemaId,
    val exactNoCorrectionSchemaId: String = exactSchemaId,
) {
    QWERTY(
        schemaId = "rime_ice",
        exactSchemaId = "rime_ice_exact",
        noCorrectionSchemaId = "rime_ice_no_corr",
        exactNoCorrectionSchemaId = "rime_ice_exact_no_corr",
    ),
    T9(
        schemaId = "t9",
        exactSchemaId = "t9_exact",
    ),
    ;

    /** Resolves the deployed librime schema id for fuzzy pinyin and 26-key correction modes. */
    fun resolveSchemaId(
        fuzzyPinyin: Boolean,
        pinyinCorrection: Boolean = true,
    ): String = when {
        fuzzyPinyin && pinyinCorrection -> schemaId
        !fuzzyPinyin && pinyinCorrection -> exactSchemaId
        fuzzyPinyin -> noCorrectionSchemaId
        else -> exactNoCorrectionSchemaId
    }
}

/**
 * Engine-neutral Chinese input front end. [RimeChineseEngine] is the
 * librime-backed production engine and [PendingChineseEngine] buffers raw
 * input during cold start.
 */
interface ChineseEngine {

    /** Active schema (full-pinyin QWERTY vs 9-key T9). */
    val schema: ChineseSchema
        get() = ChineseSchema.QWERTY

    /** Current composing state, or null when not composing. */
    val composing: ComposingState?

    /** Current per-character QWERTY tap hints, for optional correction scoring. */
    fun currentTapHints(): List<PinyinTapHint> = emptyList()

    /**
     * Full literal reading to keep in the editor when the user ends composing
     * without choosing a candidate (Return/确认, language switch, uppercase).
     * Defaults to [composing]?.text; async T9 overrides this to include any
     * buffered keystroke not yet echoed into the provisional display text.
     */
    fun literalText(): String? = composing?.text

    /** Switches the active schema and resets any in-progress composition. */
    fun setSchema(schema: ChineseSchema): Boolean = schema == ChineseSchema.QWERTY

    /** Toggles fuzzy pinyin matching (switching between fuzzy and exact compiled prisms). */
    fun setFuzzyPinyinEnabled(enabled: Boolean): Boolean = true

    /** Toggles QWERTY 26-key pinyin correction (Rime transposition algebra + Kotlin fallback; no-op in T9). */
    fun setPinyinCorrectionEnabled(enabled: Boolean): Boolean = true

    /** Applies schema, fuzzy-pinyin, and 26-key correction mode together in a single switch when supported. */
    fun configure(
        schema: ChineseSchema,
        fuzzyPinyin: Boolean,
        pinyinCorrection: Boolean = true,
    ): Boolean =
        setFuzzyPinyinEnabled(fuzzyPinyin) &&
            setPinyinCorrectionEnabled(pinyinCorrection) &&
            setSchema(schema)

    /** Appends an input character (QWERTY: `a`–`z`; T9: `2`–`9`, `a`–`z`, `'`). */
    fun input(letter: Char): ComposingState?

    /**
     * Appends an input character with optional spatial [tapHint] from a QWERTY
     * keystroke. Defaults to [input] for engines that do not consume touch hints.
     */
    fun input(letter: Char, tapHint: PinyinTapHint?): ComposingState? = input(letter)

    /** Removes the last input token; returns null when the buffer is empty. */
    fun backspace(): ComposingState?

    /**
     * Removes the last input token. When [deferQuery] is true (during
     * press-and-hold delete repeat), keeps the candidate list frozen until
     * [flushDeferredQuery] runs on release (matching iOS 18's two-update contract).
     */
    fun backspace(deferQuery: Boolean): ComposingState? = backspace()

    /** Dispatches the final candidate refresh after deferred delete-repeat ticks. */
    fun flushDeferredQuery(): ComposingState? = composing

    /** Toggles locking the T9 first-syllable pinyin option at [index] (no-op in QWERTY). */
    fun selectPinyin(index: Int): ComposingState? = composing

    /** Cycles T9 first-syllable pinyin options (no-op in QWERTY). */
    fun cyclePinyin(): ComposingState? = composing

    /** Commits candidate [index], possibly leaving a prefix of the input. */
    fun select(index: Int): CandidateSelection?

    /** Commits the default candidate, or the raw buffer when none matches. */
    fun commit(): String?

    /** Rebuilds the composition for [buffer] (and optional T9 [lockedPinyin]). */
    fun restore(buffer: String, lockedPinyin: String? = null): ComposingState?

    /** Enables or disables persisting selections into the user dictionary. */
    fun setLearningEnabled(enabled: Boolean) {}

    fun reset()

    fun close() {}

    companion object {
        const val MAX_BUFFER = 64

        /** Keeps only lowercase ASCII pinyin letters, capped at [MAX_BUFFER]. */
        fun sanitizePinyinBuffer(buffer: String): String =
            buildString(buffer.length.coerceAtMost(MAX_BUFFER)) {
                for (ch in buffer) {
                    val lower = ch.lowercaseChar()
                    if (lower in 'a'..'z' && length < MAX_BUFFER) append(lower)
                }
            }
    }
}
