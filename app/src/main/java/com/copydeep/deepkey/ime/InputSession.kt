package com.copydeep.deepkey.ime

import android.view.inputmethod.EditorInfo
import com.copydeep.deepkey.ime.chinese.CandidateSelection
import com.copydeep.deepkey.ime.chinese.ChineseEngine
import com.copydeep.deepkey.ime.chinese.ChineseSchema
import com.copydeep.deepkey.ime.chinese.ComposingState
import com.copydeep.deepkey.ime.chinese.PinyinTapHint
import com.copydeep.deepkey.ime.prediction.Capitalization
import com.copydeep.deepkey.ime.prediction.EnglishPredictor
import com.copydeep.deepkey.ime.prediction.GlideResult
import com.copydeep.deepkey.ime.prediction.GlideTrace
import com.copydeep.deepkey.ime.prediction.Suggestion
import com.copydeep.deepkey.ime.prediction.SuggestionKind

/**
 * Engine-neutral coordinator between the IME service and the prediction /
 * Chinese engines. The keyboard only sees plain suggestion and candidate
 * strings; composing text is forwarded to the editor by the service.
 */
class InputSession(
    private var predictor: EnglishPredictor? = null,
    private var chinese: ChineseEngine,
) {

    private var eligible = false
    private var englishLearningAllowed = false
    private var chineseLearningAllowed = false

    val hasEnglishPredictor: Boolean
        get() = predictor != null

    fun setPredictor(englishPredictor: EnglishPredictor) {
        predictor = englishPredictor
    }

    var suggestions: List<Suggestion> = emptyList()
        private set

    /**
     * iOS-style "undo autocorrect" cell: after an automatic correction the
     * originally typed spelling stays available as the first QuickType cell
     * until the user types, deletes, moves the cursor or switches language.
     */
    private var correctionUndo: Suggestion? = null

    /** Slide to Type alternatives for the word just committed, shown instead of next-word predictions. */
    private var alternativeSuggestions: List<Suggestion>? = null

    fun setCorrectionUndo(suggestion: Suggestion) {
        correctionUndo = suggestion
    }

    fun clearCorrectionUndo() {
        correctionUndo = null
    }

    fun setAlternativeSuggestions(suggestions: List<Suggestion>) {
        alternativeSuggestions = suggestions.takeIf { it.isNotEmpty() }
    }

    /** True while an undo-autocorrect or glide-alternative cell is being shown. */
    val hasTransientSuggestions: Boolean
        get() = correctionUndo != null || alternativeSuggestions != null

    /** Clears every transient cell (undo-autocorrect and glide alternatives). */
    fun clearTransientSuggestions() {
        correctionUndo = null
        alternativeSuggestions = null
    }

    /** Best Auto-Correction for the current English token, or null when disabled/ineligible. */
    fun autocorrect(before: CharSequence?, capitalization: Capitalization): Suggestion? {
        if (!eligible) return null
        return predictor?.autocorrect(before, capitalization)
    }

    /** Secondary English words for a Chinese pinyin prefix, when field policy allows them. */
    fun currentChineseTapHints(): List<PinyinTapHint> =
        if (eligible) chinese.currentTapHints() else emptyList()

    fun secondaryEnglishCandidates(prefix: String, limit: Int = 2): List<String> {
        if (!eligible) return emptyList()
        return predictor?.secondaryCandidates(prefix, limit).orEmpty()
    }

    /** Offline Slide to Type decoding for the current English field. */
    fun decodeGlide(trace: GlideTrace, limit: Int = 3): List<GlideResult> {
        if (!eligible) return emptyList()
        return predictor?.decodeGlide(trace, limit).orEmpty()
    }

    /** Current Chinese composing state, or null when not composing. */
    val chineseComposing: ComposingState?
        get() = chinese.composing

    /** Full literal reading to commit when ending Chinese composing without picking a candidate. */
    fun chineseLiteralText(): String? = chinese.literalText()

    fun updateEditorPolicy(info: EditorInfo) {
        val profile = EditorFieldProfile.from(info)
        eligible = profile.showsEnglishSuggestions
        englishLearningAllowed = profile.allowsEnglishLearning
        chineseLearningAllowed = profile.allowsPersonalizedLearning
        chinese.setLearningEnabled(chineseLearningAllowed)
    }

    fun updateContext(
        before: CharSequence?,
        capitalization: Capitalization,
        sentenceCase: Boolean = true,
    ) {
        val activePredictor = predictor
        val alternatives = alternativeSuggestions
        val predicted = if (!eligible) {
            emptyList()
        } else if (alternatives != null) {
            alternatives
        } else if (activePredictor != null) {
            activePredictor.suggest(
                before,
                capitalization = capitalization,
                sentenceCase = sentenceCase,
            )
        } else {
            emptyList()
        }
        val undo = correctionUndo
        suggestions = if (undo != null) {
            ArrayList<Suggestion>(predicted.size + 1).apply {
                add(undo)
                addAll(predicted)
                if (size > SUGGESTION_LIMIT) subList(SUGGESTION_LIMIT, size).clear()
            }
        } else {
            predicted
        }
    }

    fun takeSuggestion(index: Int): Suggestion? = suggestions.getOrNull(index)

    /** Replaces the tail of the QuickType row with contextual emoji suggestions. */
    fun setEmojiSuggestions(emojis: List<String>, leadingSpace: Boolean = false) {
        if (emojis.isEmpty()) return
        val emojiSuggestions = emojis.take(1).map { emoji ->
            Suggestion(
                label = emoji,
                commitText = emoji,
                kind = SuggestionKind.EMOJI,
                replacePrefix = 0,
                leadingSpace = leadingSpace,
                appendSpace = leadingSpace,
            )
        }
        val keep = (SUGGESTION_LIMIT - emojiSuggestions.size).coerceAtLeast(0)
        suggestions = suggestions.take(keep) + emojiSuggestions
    }

    /** Adds secondary-language completions while keeping the QuickType row at three cells. */
    fun addMixedSuggestions(extra: List<Suggestion>) {
        if (extra.isEmpty()) return
        val out = ArrayList<Suggestion>(SUGGESTION_LIMIT)
        for (candidate in suggestions.filter { it.kind != SuggestionKind.LITERAL && it.kind != SuggestionKind.EMOJI } +
            extra) {
            if (out.size >= SUGGESTION_LIMIT) break
            if (out.none { it.label == candidate.label }) out += candidate
        }
        suggestions = out
    }

    /** True when the current English token is not in the lexicon and has no completion. */
    fun hasSpellingError(before: CharSequence?): Boolean =
        eligible && predictor?.hasSpellingError(before) == true

    fun recordCommitted(text: String, previousWord: String?) {
        if (!englishLearningAllowed) return
        predictor?.recordCommitted(text, previousWord)
    }

    fun recordWordBefore(before: CharSequence?) {
        if (!englishLearningAllowed) return
        predictor?.recordWordBefore(before)
    }

    val chineseSchema: ChineseSchema
        get() = chinese.schema

    fun setChineseSchema(schema: ChineseSchema): Boolean = chinese.setSchema(schema)

    fun setFuzzyPinyinEnabled(enabled: Boolean): Boolean = chinese.setFuzzyPinyinEnabled(enabled)

    fun setPinyinCorrectionEnabled(enabled: Boolean): Boolean = chinese.setPinyinCorrectionEnabled(enabled)

    fun configureChinese(
        schema: ChineseSchema,
        fuzzyPinyin: Boolean,
        pinyinCorrection: Boolean = true,
    ): Boolean = chinese.configure(schema, fuzzyPinyin, pinyinCorrection)

    fun inputChinese(letter: Char, tapHint: PinyinTapHint? = null): ComposingState? =
        chinese.input(letter, tapHint)

    fun deleteChinese(deferQuery: Boolean = false): ComposingState? =
        chinese.backspace(deferQuery)

    fun flushChineseDelete(): ComposingState? = chinese.flushDeferredQuery()

    fun selectChinesePinyin(index: Int): ComposingState? = chinese.selectPinyin(index)

    fun cycleChinesePinyin(): ComposingState? = chinese.cyclePinyin()

    fun selectChineseCandidate(index: Int): CandidateSelection? = chinese.select(index)

    fun commitChinese(): String? = chinese.commit()

    /** Rebuilds a composition after the input view was recreated. */
    fun restoreChinese(buffer: String, lockedPinyin: String? = null): ComposingState? =
        chinese.restore(buffer, lockedPinyin)

    fun resetChinese() {
        chinese.reset()
    }

    /**
     * Swaps in a Chinese engine (librime once deployed, or placeholder during
     * reset). [RimeController] exclusively owns native session teardown.
     */
    fun replaceChineseEngine(engine: ChineseEngine) {
        if (chinese === engine) return
        chinese = engine
        chinese.setLearningEnabled(chineseLearningAllowed)
    }

    fun close() {
        predictor = null
        correctionUndo = null
        alternativeSuggestions = null
    }

    private companion object {
        const val SUGGESTION_LIMIT = 3
    }
}
