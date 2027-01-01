package com.copydeep.deepkey.ime

import android.view.inputmethod.EditorInfo
import com.copydeep.deepkey.core.model.CandidateSelection
import com.copydeep.deepkey.core.model.ChineseEngine
import com.copydeep.deepkey.core.model.ChineseSchema
import com.copydeep.deepkey.core.model.ComposingDeleteResult
import com.copydeep.deepkey.core.model.ComposingSegment
import com.copydeep.deepkey.core.model.ComposingState
import com.copydeep.deepkey.core.model.ComposingUndoEntry
import com.copydeep.deepkey.core.model.PinyinTapHint
import com.copydeep.deepkey.ime.chinese.RimeChineseEngine
import com.copydeep.deepkey.ime.phrase.CustomPhraseIndex
import com.copydeep.deepkey.ime.prediction.Capitalization
import com.copydeep.deepkey.ime.prediction.EnglishPredictor
import com.copydeep.deepkey.ime.prediction.Suggestion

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
    private var englishUseHistory = false
    private var englishAllCapsField = false
    private var chineseLearningAllowed = false
    private var customPhrases: CustomPhraseIndex = CustomPhraseIndex.EMPTY

    init {
        syncFallbackEnglishLexicon()
        syncCustomPhrases()
    }

    val hasEnglishPredictor: Boolean
        get() = predictor != null

    fun setPredictor(englishPredictor: EnglishPredictor) {
        predictor = englishPredictor
        syncFallbackEnglishLexicon()
        syncCustomPhrases()
    }

    fun setCustomPhrases(index: CustomPhraseIndex) {
        if (customPhrases === index || customPhrases == index) return
        customPhrases = index
        syncCustomPhrases()
    }

    var suggestions: List<Suggestion> = emptyList()
        private set

    /** Current Chinese composing state, or null when not composing. */
    val chineseComposing: ComposingState?
        get() = chinese.composing

    /** True when the active Chinese engine supports moving/editing the caret inside composing. */
    val supportsChineseInComposingCursor: Boolean
        get() = chinese.supportsInComposingCursor

    /** True when candidates are currently scoped to `[0, caret)` prefix of the active pinyin segment. */
    val isChinesePrefixQueryActive: Boolean
        get() = chinese.isPrefixQueryActive

    /** Full literal reading to commit when ending Chinese composing without picking a candidate. */
    fun chineseLiteralText(): String? = chinese.literalText()

    fun updateEditorPolicy(info: EditorInfo) =
        updateEditorPolicy(EditorFieldProfile.from(info))

    fun updateEditorPolicy(profile: EditorFieldProfile) {
        eligible = profile.showsEnglishSuggestions
        if (!eligible) suggestions = emptyList()
        englishLearningAllowed = profile.allowsEnglishLearning
        englishUseHistory = profile.usesEnglishPersonalHistory
        englishAllCapsField = profile.isAllCaps
        chineseLearningAllowed = profile.allowsPersonalizedLearning
        chinese.setLearningEnabled(chineseLearningAllowed)
    }

    fun updateContext(
        before: CharSequence?,
        capitalization: Capitalization,
    ) {
        val activePredictor = predictor
        suggestions = if (eligible && activePredictor != null) {
            activePredictor.suggest(
                before = before,
                capitalization = capitalization,
                useHistory = englishUseHistory,
            )
        } else {
            emptyList()
        }
    }

    fun takeSuggestion(index: Int): Suggestion? = suggestions.getOrNull(index)

    fun recordCommitted(text: String, displayText: String? = null) {
        if (!englishLearningAllowed) return
        predictor?.recordCommitted(
            text = text,
            allowAllCapsDisplay = !englishAllCapsField,
            displayText = displayText,
        )
    }

    fun recordWordBefore(before: CharSequence?) {
        if (!englishLearningAllowed) return
        predictor?.recordWordBefore(before, allowAllCapsDisplay = !englishAllCapsField)
    }

    val chineseSchema: ChineseSchema
        get() = chinese.schema

    fun setChineseSchema(schema: ChineseSchema): Boolean = chinese.setSchema(schema)

    fun configureChinese(
        schema: ChineseSchema,
        fuzzyPinyin: Boolean,
        pinyinCorrection: Boolean = true,
        mixedEnglish: Boolean = true,
    ): Boolean = chinese.configure(schema, fuzzyPinyin, pinyinCorrection, mixedEnglish)

    fun inputChinese(letter: Char, tapHint: PinyinTapHint? = null): ComposingState? =
        chinese.input(letter, tapHint)

    fun deleteChinese(deferQuery: Boolean = false): ComposingState? =
        chinese.backspace(deferQuery)

    fun deleteChineseWithResult(deferQuery: Boolean = false): ComposingDeleteResult =
        chinese.backspaceWithResult(deferQuery)

    fun moveChineseComposingCaret(direction: Int): Int? =
        chinese.moveComposingCaret(direction)

    fun finishChineseTrackpadMove(verifiedCaret: Int? = null): ComposingState? =
        if (verifiedCaret == null) {
            chinese.finishTrackpadCursorMove()
        } else {
            chinese.finishTrackpadCursorMoveAt(verifiedCaret)
        }

    fun syncChineseComposingCaret(caretIndex: Int): ComposingState? =
        chinese.syncComposingCaret(caretIndex)

    fun flushChineseDelete(): ComposingState? = chinese.flushDeferredQuery()

    fun selectChinesePinyin(index: Int): ComposingState? = chinese.selectPinyin(index)

    fun cycleChinesePinyin(): ComposingState? = chinese.cyclePinyin()

    fun expandChineseCandidates(): ComposingState? = chinese.expandCandidates()

    fun selectChineseCandidate(index: Int): CandidateSelection? = chinese.select(index)

    fun commitChinese(): String? = chinese.commit()

    /** Rebuilds a composition after the input view was recreated. */
    fun restoreChinese(
        buffer: String,
        lockedPinyin: String? = null,
        segments: List<ComposingSegment> = emptyList(),
        undoStack: List<ComposingUndoEntry> = emptyList(),
    ): ComposingState? = when {
        undoStack.isNotEmpty() -> chinese.restore(buffer, lockedPinyin, segments, undoStack)
        segments.isNotEmpty() -> chinese.restore(buffer, lockedPinyin, segments)
        else -> chinese.restore(buffer, lockedPinyin)
    }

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
        syncFallbackEnglishLexicon()
        syncCustomPhrases()
    }

    fun close() {
        (chinese as? RimeChineseEngine)?.setFallbackEnglishLexicon(null)
        (chinese as? RimeChineseEngine)?.setCustomPhrases(CustomPhraseIndex.EMPTY)
        predictor?.setCustomPhrases(CustomPhraseIndex.EMPTY)
        predictor = null
        suggestions = emptyList()
    }

    private fun syncFallbackEnglishLexicon() {
        (chinese as? RimeChineseEngine)?.setFallbackEnglishLexicon(predictor?.wordLexicon)
    }

    private fun syncCustomPhrases() {
        predictor?.setCustomPhrases(customPhrases)
        (chinese as? RimeChineseEngine)?.setCustomPhrases(customPhrases)
    }
}
