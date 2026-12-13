package com.copydeep.deepkey.ime

import android.view.inputmethod.EditorInfo
import com.copydeep.deepkey.ime.chinese.CandidateSelection
import com.copydeep.deepkey.ime.chinese.ChineseEngine
import com.copydeep.deepkey.ime.chinese.ChineseSchema
import com.copydeep.deepkey.ime.chinese.ComposingState
import com.copydeep.deepkey.ime.prediction.Capitalization
import com.copydeep.deepkey.ime.prediction.EnglishHistorySnapshot
import com.copydeep.deepkey.ime.prediction.EnglishPredictor
import com.copydeep.deepkey.ime.prediction.Suggestion
import com.copydeep.deepkey.ime.prediction.SuggestionEligibility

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

    /** Current Chinese composing state, or null when not composing. */
    var chineseComposing: ComposingState? = null
        private set

    fun updateEditorPolicy(info: EditorInfo) {
        eligible = SuggestionEligibility.showsSuggestions(info.inputType)
        englishLearningAllowed = SuggestionEligibility.allowsEnglishLearning(
            info.inputType,
            info.imeOptions,
        )
        chineseLearningAllowed = SuggestionEligibility.allowsPersonalizedLearning(
            info.inputType,
            info.imeOptions,
        )
        chinese.setLearningEnabled(chineseLearningAllowed)
    }

    fun updateContext(
        before: CharSequence?,
        capitalization: Capitalization,
    ) {
        val activePredictor = predictor
        suggestions = if (eligible && activePredictor != null) {
            activePredictor.suggest(before, capitalization = capitalization)
        } else {
            emptyList()
        }
    }

    fun takeSuggestion(index: Int): Suggestion? = suggestions.getOrNull(index)

    fun recordCommitted(text: String, previousWord: String?) {
        if (!englishLearningAllowed) return
        predictor?.recordCommitted(text, previousWord)
    }

    fun recordWordBefore(before: CharSequence?) {
        if (!englishLearningAllowed) return
        predictor?.recordWordBefore(before)
    }

    fun clearEnglishHistory(): Boolean = predictor?.clearHistory() ?: false

    fun englishHistorySnapshot(): EnglishHistorySnapshot? =
        predictor?.historySnapshot()

    val chineseSchema: ChineseSchema
        get() = chinese.schema

    fun setChineseSchema(schema: ChineseSchema): Boolean {
        val ok = chinese.setSchema(schema)
        chineseComposing = chinese.composing
        return ok
    }

    fun inputChinese(letter: Char): ComposingState? {
        chineseComposing = chinese.input(letter)
        return chineseComposing
    }

    fun deleteChinese(): ComposingState? {
        chineseComposing = chinese.backspace()
        return chineseComposing
    }

    fun selectChinesePinyin(index: Int): ComposingState? {
        chineseComposing = chinese.selectPinyin(index)
        return chineseComposing
    }

    fun cycleChinesePinyin(): ComposingState? {
        chineseComposing = chinese.cyclePinyin()
        return chineseComposing
    }

    fun selectChineseCandidate(index: Int): CandidateSelection? {
        val selection = chinese.select(index) ?: return null
        chineseComposing = selection.state
        return selection
    }

    fun commitChinese(): String? {
        val text = chinese.commit() ?: return null
        chineseComposing = null
        return text
    }

    /** Rebuilds a composition after the input view was recreated. */
    fun restoreChinese(buffer: String, lockedPinyin: String? = null): ComposingState? {
        chineseComposing = chinese.restore(buffer, lockedPinyin)
        return chineseComposing
    }

    fun resetChinese() {
        chinese.reset()
        chineseComposing = null
    }

    /**
     * Swaps in a Chinese engine (librime once deployed, or placeholder during
     * reset). [RimeController] exclusively owns native session teardown.
     */
    fun replaceChineseEngine(engine: ChineseEngine) {
        if (chinese === engine) return
        chinese = engine
        chinese.setLearningEnabled(chineseLearningAllowed)
        chineseComposing = null
    }

    fun close() {
        predictor?.close()
        predictor = null
    }
}
