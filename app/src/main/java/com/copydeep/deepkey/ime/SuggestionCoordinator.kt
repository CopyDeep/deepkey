package com.copydeep.deepkey.ime

import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import com.copydeep.deepkey.ime.prediction.Capitalization
import com.copydeep.deepkey.ime.prediction.ChinesePredictor
import com.copydeep.deepkey.ime.prediction.Suggestion
import com.copydeep.deepkey.ime.prediction.SuggestionKind
import com.copydeep.deepkey.keyboard.InputMode
import com.copydeep.deepkey.keyboard.KeyboardView
import com.copydeep.deepkey.keyboard.gesture.ShiftState
import com.copydeep.deepkey.keyboard.style.KeyboardSettings
import com.copydeep.deepkey.keyboard.tuning.InputTuning

/**
 * Keeps the keyboard's QuickType/Chinese candidate bar, Return key and
 * auto-capitalization in sync with the editor. The service forwards lifecycle
 * and input events; this coordinator owns the field/suggestion rules.
 */
class SuggestionCoordinator private constructor(
    private val targetProvider: () -> Target?,
    private val sessionProvider: () -> InputSession?,
    private val editorInfoProvider: () -> EditorInfo?,
    private val inputModeProvider: () -> InputMode,
    private val connectionProvider: () -> InputConnection?,
    private val inputTuning: InputTuning,
    private val chinesePredictorProvider: () -> ChinesePredictor?,
    private val emojiSuggestionProvider: (String) -> List<String>,
    private val mixedSuggestionProvider: (String) -> List<Suggestion>,
    private val dictionarySuggestionProvider: (String) -> List<Suggestion>,
    private val chineseEnglishSecondaryProvider: (String) -> List<String>,
    private val chineseWordCorrectionProvider: (String) -> List<String>,
    private val selectionStartProvider: () -> Int,
    private val selectionFreshProvider: () -> Boolean,
    private val settingsProvider: () -> KeyboardSettings,
    @Suppress("UNUSED_PARAMETER") marker: Unit,
) {

    private var inlinePredictionActive = false
    private var inlinePredictionObserved = false
    private var annotationStart = -1
    private var annotationEnd = -1
    private var annotationCandidates: List<Suggestion> = emptyList()
    private var annotationShown = false
    private var annotationSettling = false

    internal interface Target {
        val isEmojiPageActive: Boolean
        val isClipboardPageActive: Boolean
        val isTrackpadActive: Boolean
        val isDeleteRepeating: Boolean
        val shiftState: ShiftState
        fun isChineseInputState(): Boolean
        fun showsChinesePredictions(): Boolean
        fun setSuggestionBarVisible(visible: Boolean)
        fun setAutoCaps(on: Boolean)
        fun setChineseComposing(active: Boolean)
        fun setReturnKey(label: String, active: Boolean)
        fun setT9PinyinOptions(options: List<String>, selectedIndex: Int)
        fun setChineseCandidates(list: List<String>)
        fun setChineseCandidates(primary: List<String>, secondary: List<String>) =
            setChineseCandidates(primary + secondary)
        fun setChinesePredictions(list: List<String>)
        fun setSuggestions(list: List<String>)
        fun setSpellCheckError(error: Boolean)
    }

    private class KeyboardViewTarget(private val view: KeyboardView) : Target {
        override val isEmojiPageActive: Boolean get() = view.isEmojiPageActive
        override val isClipboardPageActive: Boolean get() = view.isClipboardPageActive
        override val isTrackpadActive: Boolean get() = view.isTrackpadActive
        override val isDeleteRepeating: Boolean get() = view.isDeleteRepeating
        override val shiftState: ShiftState get() = view.shiftState
        override fun isChineseInputState(): Boolean = view.isChineseInputState()
        override fun showsChinesePredictions(): Boolean = view.showsChinesePredictions()
        override fun setSuggestionBarVisible(visible: Boolean) = view.setSuggestionBarVisible(visible)
        override fun setAutoCaps(on: Boolean) = view.setAutoCaps(on)
        override fun setChineseComposing(active: Boolean) = view.setChineseComposing(active)
        override fun setReturnKey(label: String, active: Boolean) = view.setReturnKey(label, active)
        override fun setT9PinyinOptions(options: List<String>, selectedIndex: Int) =
            view.setT9PinyinOptions(options, selectedIndex)
        override fun setChineseCandidates(list: List<String>) = view.setChineseCandidates(list)
        override fun setChineseCandidates(primary: List<String>, secondary: List<String>) =
            view.setChineseCandidates(primary, secondary)
        override fun setChinesePredictions(list: List<String>) = view.setChinesePredictions(list)
        override fun setSuggestions(list: List<String>) = view.setSuggestions(list)
        override fun setSpellCheckError(error: Boolean) = view.setSpellCheckError(error)
    }

    constructor(
        viewProvider: () -> KeyboardView?,
        sessionProvider: () -> InputSession?,
        editorInfoProvider: () -> EditorInfo?,
        inputModeProvider: () -> InputMode,
        connectionProvider: () -> InputConnection?,
        inputTuning: InputTuning = InputTuning(),
        chinesePredictorProvider: () -> ChinesePredictor? = { null },
        emojiSuggestionProvider: (String) -> List<String> = { emptyList() },
        mixedSuggestionProvider: (String) -> List<Suggestion> = { emptyList() },
        dictionarySuggestionProvider: (String) -> List<Suggestion> = { emptyList() },
        chineseEnglishSecondaryProvider: (String) -> List<String> = { emptyList() },
        chineseWordCorrectionProvider: (String) -> List<String> = { emptyList() },
        selectionStartProvider: () -> Int = { -1 },
        selectionFreshProvider: () -> Boolean = { false },
        settingsProvider: () -> KeyboardSettings = { KeyboardSettings.Default },
    ) : this(
        targetProvider = { viewProvider()?.let(::KeyboardViewTarget) },
        sessionProvider = sessionProvider,
        editorInfoProvider = editorInfoProvider,
        inputModeProvider = inputModeProvider,
        connectionProvider = connectionProvider,
        inputTuning = inputTuning,
        chinesePredictorProvider = chinesePredictorProvider,
        emojiSuggestionProvider = emojiSuggestionProvider,
        mixedSuggestionProvider = mixedSuggestionProvider,
        dictionarySuggestionProvider = dictionarySuggestionProvider,
        chineseEnglishSecondaryProvider = chineseEnglishSecondaryProvider,
        chineseWordCorrectionProvider = chineseWordCorrectionProvider,
        selectionStartProvider = selectionStartProvider,
        selectionFreshProvider = selectionFreshProvider,
        settingsProvider = settingsProvider,
        marker = Unit,
    )

    internal companion object {
        fun forTarget(
            targetProvider: () -> Target?,
            sessionProvider: () -> InputSession?,
            editorInfoProvider: () -> EditorInfo?,
            inputModeProvider: () -> InputMode,
            connectionProvider: () -> InputConnection?,
            inputTuning: InputTuning = InputTuning(),
            chinesePredictorProvider: () -> ChinesePredictor? = { null },
            emojiSuggestionProvider: (String) -> List<String> = { emptyList() },
            mixedSuggestionProvider: (String) -> List<Suggestion> = { emptyList() },
            dictionarySuggestionProvider: (String) -> List<Suggestion> = { emptyList() },
            chineseEnglishSecondaryProvider: (String) -> List<String> = { emptyList() },
            chineseWordCorrectionProvider: (String) -> List<String> = { emptyList() },
            selectionStartProvider: () -> Int = { -1 },
            selectionFreshProvider: () -> Boolean = { false },
            settingsProvider: () -> KeyboardSettings = { KeyboardSettings.Default },
        ): SuggestionCoordinator = SuggestionCoordinator(
            targetProvider = targetProvider,
            sessionProvider = sessionProvider,
            editorInfoProvider = editorInfoProvider,
            inputModeProvider = inputModeProvider,
            connectionProvider = connectionProvider,
            inputTuning = inputTuning,
            chinesePredictorProvider = chinesePredictorProvider,
            emojiSuggestionProvider = emojiSuggestionProvider,
            mixedSuggestionProvider = mixedSuggestionProvider,
            dictionarySuggestionProvider = dictionarySuggestionProvider,
            chineseEnglishSecondaryProvider = chineseEnglishSecondaryProvider,
            chineseWordCorrectionProvider = chineseWordCorrectionProvider,
            selectionStartProvider = selectionStartProvider,
            selectionFreshProvider = selectionFreshProvider,
            settingsProvider = settingsProvider,
            marker = Unit,
        )
    }

    fun onEditorInfoChanged(info: EditorInfo) {
        sessionProvider()?.updateEditorPolicy(info)
        val view = targetProvider() ?: return
        view.setSuggestionBarVisible(isSuggestionBarEligible(info))
    }

    fun refresh(refreshAutoCaps: Boolean = true) {
        val view = targetProvider() ?: return
        clearInlinePrediction()
        // A full-page picker (emoji or clipboard) owns the whole keyboard;
        // update the strip/Return key again when the page closes.
        if (view.isEmojiPageActive || view.isClipboardPageActive) return
        val info = editorInfoProvider()
        val session = sessionProvider()
        val settings = settingsProvider()
        val chinese = inputModeProvider().isChinese

        // While the spacebar trackpad is active, freeze AutoCaps and defer all
        // candidate prediction until release (onTrackpadEnded) so the strip
        // fades quietly and avoids per-step IPCs. Still sync composing/Return
        // state in case cursor movement just committed pending pinyin.
        if (view.isTrackpadActive) {
            val composing = chinese && info != null && session?.chineseComposing != null
            view.setChineseComposing(composing)
            updateReturnKey(info, view)
            return
        }

        // During press-and-hold delete repeat, freeze candidate predictions,
        // QuickType, and AutoCaps across both Chinese and English until release
        // (iOS 18 two-update contract), avoiding per-tick IPCs and stale taps.
        if (view.isDeleteRepeating) {
            val composingState = if (chinese && info != null) session?.chineseComposing else null
            val composing = composingState != null
            val wasComposing = view.isChineseInputState()
            view.setChineseComposing(composing)
            updateReturnKey(info, view)
            if (chinese) {
                view.setT9PinyinOptions(
                    options = composingState?.pinyinOptions.orEmpty(),
                    selectedIndex = composingState?.selectedPinyinIndex ?: -1,
                )
                if (wasComposing && !composing) {
                    // Composing buffer just emptied mid-repeat: clear stale
                    // composing candidates without fetching idle predictions yet.
                    view.setChinesePredictions(emptyList())
                }
            }
            return
        }

        // Fetch text-before-cursor at most once per refresh and share it
        // between AutoCaps and English QuickType (halving per-keystroke IPCs).
        val profile = info?.let(EditorFieldProfile::from)
        val englishEligible = !chinese && profile?.showsEnglishSuggestions == true
        val autoCapsEligible = !chinese &&
            profile?.allowsAutoCaps == true &&
            settings.autoCapitalizationEnabled
        val needAutoCapsContext = refreshAutoCaps && autoCapsEligible && profile?.isAllCaps == false
        val needEnglishContext = englishEligible && session?.hasEnglishPredictor == true
        val sharedBefore: CharSequence? = if (needAutoCapsContext || needEnglishContext) {
            val chars = when {
                needAutoCapsContext && needEnglishContext ->
                    maxOf(inputTuning.beforeContextChars, inputTuning.autoCapsContextChars)
                needEnglishContext -> inputTuning.beforeContextChars
                else -> inputTuning.autoCapsContextChars
            }
            connectionProvider()?.getTextBeforeCursor(chars, 0)
        } else {
            null
        }

        if (refreshAutoCaps) {
            when {
                chinese || !autoCapsEligible -> view.setAutoCaps(false)
                !needAutoCapsContext -> view.setAutoCaps(true)
                sharedBefore != null -> view.setAutoCaps(AutoCaps.shouldCapitalize(info!!.inputType, sharedBefore))
            }
        }

        val composing = chinese && info != null && session?.chineseComposing != null
        // Set Chinese composing before the Return label so 确认 overrides the
        // field's action label across all planes while composing.
        view.setChineseComposing(composing)
        updateReturnKey(info, view)
        if (profile == null) {
            if (chinese) {
                view.setT9PinyinOptions(emptyList(), -1)
                view.setChineseCandidates(emptyList())
            } else {
                view.setSuggestions(emptyList())
            }
            view.setSpellCheckError(false)
            return
        }

        if (chinese) {
            view.setSpellCheckError(false)
            val eligible = profile.allowsChinese
            view.setSuggestionBarVisible(eligible)
            if (!eligible) {
                view.setT9PinyinOptions(emptyList(), -1)
                view.setChineseCandidates(emptyList())
                return
            }
            val composingState = session?.chineseComposing
            view.setT9PinyinOptions(
                options = composingState?.pinyinOptions.orEmpty(),
                selectedIndex = composingState?.selectedPinyinIndex ?: -1,
            )
            val composingCandidates = composingState?.candidates
            if (composingCandidates != null) {
                val raw = composingState.rawBuffer.ifEmpty { composingState.text }
                val corrections = chineseWordCorrectionProvider(raw)
                val secondaryEnglish = chineseEnglishSecondaryProvider(raw)
                // Put word-level corrections before Rime's often-long primary
                // list so a correction such as woziang -> 我想 is visible on
                // the first page instead of being hidden behind the chevron.
                view.setChineseCandidates(
                    corrections + composingCandidates,
                    secondaryEnglish,
                )
            } else if (profile.showsChinesePredictions && view.showsChinesePredictions()) {
                val predictor = chinesePredictorProvider()
                val predictions = if (predictor != null && predictor.isReady) {
                    val before = connectionProvider()?.getTextBeforeCursor(
                        ChinesePredictor.CONTEXT_CHARS,
                        0,
                    )
                    predictor.suggest(before)
                } else {
                    emptyList()
                }
                view.setChinesePredictions(predictions)
            } else {
                // Keep the strip blank on planes or sensitive fields where idle predictions are hidden.
                view.setChinesePredictions(emptyList())
            }
            return
        }

        view.setSuggestionBarVisible(englishEligible)
        if (!englishEligible || session == null) {
            view.setSuggestions(emptyList())
            view.setSpellCheckError(false)
            return
        }
        val capitalization = when (view.shiftState) {
            ShiftState.CAPS -> Capitalization.CAPS
            ShiftState.SHIFT -> Capitalization.SHIFT
            ShiftState.OFF -> Capitalization.OFF
        }
        session.updateContext(sharedBefore, capitalization, settings.autoCapitalizationEnabled)
        val currentWord = trailingWord(sharedBefore)
        val mixed = if (settings.predictiveTextEnabled &&
            profile.allowsTypingAids &&
            currentWord.length >= 2
        ) {
            mixedSuggestionProvider(currentWord)
        } else {
            emptyList()
        }
        if (settings.predictiveTextEnabled) {
            if (mixed.isNotEmpty()) {
                session.addMixedSuggestions(mixed)
            } else {
                val contextWord = currentWord.ifEmpty { previousWord(sharedBefore) }
                if (profile.allowsTypingAids && contextWord.length >= 3) {
                    session.setEmojiSuggestions(
                        emojis = emojiSuggestionProvider(contextWord),
                        leadingSpace = currentWord.isNotEmpty(),
                    )
                }
            }
        }
        if (settings.predictiveTextEnabled && profile.allowsTypingAids && currentWord.length >= 2) {
            val dictionary = dictionarySuggestionProvider(currentWord)
            if (dictionary.isNotEmpty()) session.addMixedSuggestions(dictionary)
        }
        val spellError = profile.allowsTypingAids &&
            settings.spellCheckEnabled &&
            mixed.isEmpty() &&
            session.hasSpellingError(sharedBefore)
        view.setSpellCheckError(spellError)
        view.setSuggestions(
            if (settings.predictiveTextEnabled) session.suggestions.map { it.label } else emptyList(),
        )
        if (spellError && currentWord.isNotEmpty() && selectionFreshProvider()) {
            val cursor = selectionStartProvider()
            if (cursor >= currentWord.length) {
                val candidates = session.suggestions
                    .filter {
                        it.kind == SuggestionKind.COMPLETION &&
                            it.replacePrefix == currentWord.length
                    }
                    .map { it.copy(appendSpace = false, leadingSpace = false) }
                annotateSpelling(cursor - currentWord.length, cursor, candidates)
            }
        } else if (settings.inlinePredictionsEnabled) {
            maybeShowInlinePrediction(session, sharedBefore, profile)
        }
    }

    /** Removes an inline prediction from the editor without committing it. */
    fun clearInlinePrediction() {
        clearAnnotation()
        if (!inlinePredictionActive) return
        inlinePredictionActive = false
        inlinePredictionObserved = false
        connectionProvider()?.setComposingText("", 1)
    }

    /** Commits the inline prediction (used when Space accepts it). */
    fun acceptInlinePrediction(): Boolean {
        if (!inlinePredictionActive) return false
        inlinePredictionActive = false
        inlinePredictionObserved = false
        connectionProvider()?.finishComposingText()
        return true
    }

    /** Underlines a just-auto-corrected word and remembers its original spelling. */
    fun annotateCorrection(start: Int, end: Int, original: String) {
        if (start < 0 || end <= start || original.isEmpty()) return
        beginAnnotation(
            start = start,
            end = end,
            candidates = listOf(
                Suggestion(
                    label = original,
                    commitText = original,
                    kind = SuggestionKind.COMPLETION,
                    replacePrefix = end - start,
                    appendSpace = false,
                ),
            ),
        )
    }

    /** Underlines a misspelled word; tapping it shows these correction candidates. */
    fun annotateSpelling(start: Int, end: Int, candidates: List<Suggestion>) {
        if (start < 0 || end <= start) return
        beginAnnotation(start, end, candidates)
    }

    private fun beginAnnotation(start: Int, end: Int, candidates: List<Suggestion>) {
        clearAnnotation()
        annotationStart = start
        annotationEnd = end
        annotationCandidates = candidates
        annotationShown = false
        annotationSettling = true
        connectionProvider()?.setComposingRegion(start, end)
    }

    fun clearAnnotation() {
        if (annotationStart < 0) return
        annotationStart = -1
        annotationEnd = -1
        annotationCandidates = emptyList()
        annotationShown = false
        annotationSettling = false
        connectionProvider()?.finishComposingText()
    }

    fun takeAnnotationSuggestion(index: Int): Suggestion? =
        if (annotationShown) annotationCandidates.getOrNull(index) else null

    /**
     * While an underlined word is present, taps inside it reveal the saved
     * candidates. Our own composing-region callbacks are ignored so they do not
     * rebuild the QuickType row.
     */
    fun onSelectionUpdateForAnnotation(
        newSelStart: Int,
        candidatesStart: Int,
        candidatesEnd: Int,
    ): Boolean {
        if (annotationStart < 0) return false
        if (newSelStart in annotationStart until annotationEnd) {
            if (!annotationShown) {
                annotationShown = true
                connectionProvider()?.setSelection(annotationEnd, annotationEnd)
                targetProvider()?.setSuggestions(annotationCandidates.map { it.label })
            }
            return true
        }
        if (newSelStart == annotationEnd || newSelStart == annotationEnd + 1) {
            annotationSettling = false
            return true
        }
        clearAnnotation()
        return false
    }

    /**
     * While the editor is acknowledging our inline composing span, selection
     * callbacks are our own and must not trigger another suggestion refresh.
     */
    fun onSelectionUpdateForInline(candidatesStart: Int, candidatesEnd: Int): Boolean {
        if (!inlinePredictionActive) return false
        if (candidatesStart >= 0 && candidatesEnd > candidatesStart) {
            inlinePredictionObserved = true
            return true
        }
        if (!inlinePredictionObserved) return true
        inlinePredictionActive = false
        inlinePredictionObserved = false
        return true
    }

    private fun maybeShowInlinePrediction(
        session: InputSession,
        before: CharSequence?,
        profile: EditorFieldProfile,
    ) {
        if (!profile.allowsTypingAids) return
        val token = trailingWord(before)
        if (token.length < 2 || token.any { it.isDigit() } || token.any { !it.isLetter() && it != '\'' && it != '’' }) {
            return
        }
        val tokenCodePoints = token.codePointCount(0, token.length)
        val completion = session.suggestions.firstOrNull {
            it.kind == SuggestionKind.COMPLETION && it.replacePrefix == tokenCodePoints
        } ?: return
        val label = completion.commitText
        if (label.length <= token.length || !label.startsWith(token, ignoreCase = true)) return
        val suffix = label.substring(token.length)
        if (suffix.isEmpty()) return
        val styled: CharSequence = try {
            SpannableStringBuilder(suffix).apply {
                setSpan(
                    ForegroundColorSpan(0xFF9A9A9E.toInt()),
                    0,
                    suffix.length,
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
                )
            }
        } catch (_: Throwable) {
            // JVM tests have no Android span implementation; the device path
            // uses the gray span and the plain suffix is a safe fallback.
            suffix
        }
        inlinePredictionActive = true
        inlinePredictionObserved = false
        connectionProvider()?.setComposingText(styled, 1)
    }

    private fun trailingWord(before: CharSequence?): String {
        val text = before?.toString().orEmpty()
        var index = text.length
        while (index > 0) {
            val ch = text[index - 1]
            if (ch.isLetter() || ch == '\'' || ch == '’') index-- else break
        }
        return text.substring(index)
    }

    private fun previousWord(before: CharSequence?): String {
        val text = before?.toString().orEmpty()
        var end = text.length
        while (end > 0 && text[end - 1].isWhitespace()) end--
        var start = end
        while (start > 0) {
            val ch = text[start - 1]
            if (ch.isLetter() || ch == '\'' || ch == '’') start-- else break
        }
        return text.substring(start, end)
    }

    private fun updateReturnKey(info: EditorInfo?, view: Target) {
        val chinese = inputModeProvider().isChinese
        val state = ReturnKey.resolve(info, chinese = chinese)
        view.setReturnKey(state.label, state.active)
    }

    private fun isSuggestionBarEligible(info: EditorInfo): Boolean {
        val profile = EditorFieldProfile.from(info)
        return if (inputModeProvider().isChinese) {
            profile.allowsChinese
        } else {
            profile.showsEnglishSuggestions
        }
    }
}
