package com.copydeep.deepkey.core.model

/**
 * Spatial touch metadata captured for one QWERTY Chinese letter keystroke.
 */
data class PinyinTapHint(
    val primaryChar: Char,
    val secondaryChar: Char? = null,
    val edgeBias: Float = 0f,
)

/**
 * One contiguous segment inside a QWERTY mixed composing span, distinguishing
 * confirmed text (Hanzi, mixed English such as `iPhone`, or custom phrases such
 * as `alice@example.com`) from unresolved pinyin letters so rotation restore
 * preserves exact segment boundaries and casing.
 */
data class ComposingSegment(
    val text: String,
    val committed: Boolean,
    val tapHints: List<PinyinTapHint> = emptyList(),
)

/**
 * Immutable snapshot of one LIFO partial-selection undo entry inside a QWERTY
 * composing span so rotation restore preserves backspace-to-undo semantics
 * alongside original touch [PinyinTapHint]s.
 */
data class ComposingUndoEntry(
    val committedText: String,
    val originalPinyin: String,
    val originalHints: List<PinyinTapHint> = emptyList(),
    val startOffset: Int,
)

/**
 * Chinese composing state: readable composing [text] shown as marked text in
 * the editor, ordered [candidates] shown in the candidate bar, and T9-specific
 * first-syllable [pinyinOptions] / [selectedPinyinIndex].
 */
data class ComposingState(
    val text: String,
    val candidates: List<String>,
    val pinyinOptions: List<String> = emptyList(),
    val selectedPinyinIndex: Int = -1,
    val rawBuffer: String = text,
    val lockedPinyin: String? = pinyinOptions.getOrNull(selectedPinyinIndex),
    val hasMoreCandidates: Boolean = false,
    val caretIndex: Int = text.length,
    val segments: List<ComposingSegment> = emptyList(),
    val undoStack: List<ComposingUndoEntry> = emptyList(),
)

/**
 * Result of a backspace action against [ChineseEngine], distinguishing
 * non-composing passthrough, start-of-composing boundary clamps (no-op that
 * must not touch the editor), full clear, auto-commit of confirmed text when
 * no pinyin remains, and normal composing updates.
 */
sealed interface ComposingDeleteResult {
    data object NotComposing : ComposingDeleteResult
    data object BlockedAtStart : ComposingDeleteResult
    data object Cleared : ComposingDeleteResult
    data class AutoCommitted(val text: String) : ComposingDeleteResult
    data class Updated(val state: ComposingState) : ComposingDeleteResult
}

/**
 * Result of picking a candidate. [committed] is text to write now (possibly
 * empty); [state] is the remaining composition, or null when it finished.
 */
data class CandidateSelection(
    val committed: String,
    val state: ComposingState?,
)

/** Origin of a candidate produced by a Chinese candidate pipeline. */
sealed interface CandidateSource {
    data class RimeRaw(val originalIndex: Int) : CandidateSource
    data class RimeShadow(val originalIndex: Int, val shadowQuery: String) : CandidateSource
    /** Curated high-frequency short English word injected by the 26-key mixed-input catalog. */
    data object MixedEnglish : CandidateSource
    /** User-defined custom phrase matched cleanly in Kotlin without touching Rime userdb. */
    data object CustomPhrase : CandidateSource
}

/**
 * Strongly typed candidate entry replacing parallel raw arrays inside
 * RimeChineseEngine so raw Rime and shadow-corrected candidates share one
 * clean pipeline.
 */
data class ResolvedCandidate(
    val text: String,
    val consumedRawLength: Int,
    val source: CandidateSource,
)

/** Active Chinese librime schema backing [ChineseEngine]. */
enum class ChineseSchema(
    val schemaId: String,
    val exactSchemaId: String,
) {
    QWERTY(
        schemaId = "rime_ice",
        exactSchemaId = "rime_ice_exact",
    ),
    T9(
        schemaId = "t9",
        exactSchemaId = "t9_exact",
    ),
    ;

    /** Resolves the deployed librime schema id for the active fuzzy-pinyin mode. */
    fun resolveSchemaId(fuzzyPinyin: Boolean): String =
        if (fuzzyPinyin) schemaId else exactSchemaId
}

/**
 * Engine-neutral Chinese input front end.
 */
interface ChineseEngine {

    val schema: ChineseSchema
        get() = ChineseSchema.QWERTY

    val composing: ComposingState?

    /** True when the engine supports moving and editing the caret inside the active composing span. */
    val supportsInComposingCursor: Boolean
        get() = false

    /**
     * True when candidates currently represent a cursor-delimited prefix slice
     * `[0, caret)` inside a pinyin segment (so Space commits candidate 0 and
     * keeps the remaining tail in composing).
     */
    val isPrefixQueryActive: Boolean
        get() = false

    fun literalText(): String? = composing?.text

    fun setSchema(schema: ChineseSchema): Boolean = schema == ChineseSchema.QWERTY

    fun setFuzzyPinyinEnabled(enabled: Boolean): Boolean = true

    fun setPinyinCorrectionEnabled(enabled: Boolean): Boolean = true

    fun setMixedEnglishEnabled(enabled: Boolean): Boolean = true

    fun configure(
        schema: ChineseSchema,
        fuzzyPinyin: Boolean,
        pinyinCorrection: Boolean = true,
        mixedEnglish: Boolean = true,
    ): Boolean =
        setFuzzyPinyinEnabled(fuzzyPinyin) &&
            setPinyinCorrectionEnabled(pinyinCorrection) &&
            setMixedEnglishEnabled(mixedEnglish) &&
            setSchema(schema)

    fun input(letter: Char): ComposingState?

    fun input(letter: Char, tapHint: PinyinTapHint?): ComposingState? = input(letter)

    fun backspace(): ComposingState?

    fun backspace(deferQuery: Boolean): ComposingState? = backspace()

    /**
     * Structured backspace variant that distinguishes start-boundary clamp
     * ([ComposingDeleteResult.BlockedAtStart]) and auto-commit when the last
     * remaining pinyin character is removed while confirmed text remains.
     */
    fun backspaceWithResult(deferQuery: Boolean = false): ComposingDeleteResult {
        if (composing == null) return ComposingDeleteResult.NotComposing
        val next = backspace(deferQuery)
        return if (next == null || next.text.isEmpty()) {
            ComposingDeleteResult.Cleared
        } else {
            ComposingDeleteResult.Updated(next)
        }
    }

    /**
     * Steps the caret by one grapheme cluster inside the active composing text
     * during a spacebar trackpad drag without discarding selection-undo memory
     * or firing a Rime query until [finishTrackpadCursorMove]. Returns the new
     * caret offset in `0..text.length`, or `null` when clamped at a boundary or
     * unsupported.
     */
    fun moveComposingCaret(direction: Int): Int? = null

    /**
     * Finalizes a spacebar trackpad gesture as a single logical cursor move.
     * When net displacement is non-zero, discards selection-undo memory,
     * updates prefix-query mode, and refreshes candidates once; when net
     * displacement is zero, preserves state losslessly.
     */
    fun finishTrackpadCursorMove(): ComposingState? = composing

    /**
     * Finalizes a spacebar trackpad gesture using a host-verified caret offset
     * [verifiedCaret] (`0..text.length`) before settling net displacement.
     * Preserves selection-undo memory when [verifiedCaret] matches the
     * pre-drag anchor (e.g. when a hostile editor silently rejected
     * `InputConnection.setSelection`).
     */
    fun finishTrackpadCursorMoveAt(verifiedCaret: Int): ComposingState? {
        val current = composing ?: return null
        if (verifiedCaret != current.caretIndex) {
            return syncComposingCaret(verifiedCaret) ?: finishTrackpadCursorMove()
        }
        return finishTrackpadCursorMove()
    }

    /**
     * Synchronizes the caret offset after the user directly taps inside the
     * composing span in the host editor. Returns the updated state if the caret
     * actually changed, or `null` if unchanged or unsupported.
     */
    fun syncComposingCaret(caretIndex: Int): ComposingState? = null

    fun flushDeferredQuery(): ComposingState? = composing

    fun selectPinyin(index: Int): ComposingState? = composing

    fun cyclePinyin(): ComposingState? = composing

    /** Requests loading remaining candidates when the engine initially served a compact page. */
    fun expandCandidates(): ComposingState? = composing

    fun select(index: Int): CandidateSelection?

    fun commit(): String?

    fun restore(buffer: String, lockedPinyin: String? = null): ComposingState?

    /**
     * Segment-preserving variant of [restore] used when QWERTY composing
     * contains confirmed segments (such as mixed English or custom phrases)
     * whose boundaries and casing cannot be recovered from [buffer] alone.
     */
    fun restore(
        buffer: String,
        lockedPinyin: String?,
        segments: List<ComposingSegment>,
    ): ComposingState? = restore(buffer, lockedPinyin)

    /**
     * Undo-preserving variant of [restore] carrying both confirmed/pinyin
     * [segments] and LIFO partial-selection [undoStack] across rotation.
     */
    fun restore(
        buffer: String,
        lockedPinyin: String?,
        segments: List<ComposingSegment>,
        undoStack: List<ComposingUndoEntry>,
    ): ComposingState? = restore(buffer, lockedPinyin, segments)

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
