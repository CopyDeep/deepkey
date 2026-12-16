package com.copydeep.deepkey.ime

import android.text.InputType
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import com.copydeep.deepkey.ime.prediction.Capitalization
import com.copydeep.deepkey.ime.prediction.ChinesePredictor
import com.copydeep.deepkey.ime.prediction.SuggestionEligibility
import com.copydeep.deepkey.keyboard.InputMode
import com.copydeep.deepkey.keyboard.KeyboardView
import com.copydeep.deepkey.keyboard.gesture.ShiftState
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
    @Suppress("UNUSED_PARAMETER") marker: Unit,
) {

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
        fun setChinesePredictions(list: List<String>)
        fun setSuggestions(list: List<String>)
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
        override fun setChinesePredictions(list: List<String>) = view.setChinesePredictions(list)
        override fun setSuggestions(list: List<String>) = view.setSuggestions(list)
    }

    constructor(
        viewProvider: () -> KeyboardView?,
        sessionProvider: () -> InputSession?,
        editorInfoProvider: () -> EditorInfo?,
        inputModeProvider: () -> InputMode,
        connectionProvider: () -> InputConnection?,
        inputTuning: InputTuning = InputTuning(),
        chinesePredictorProvider: () -> ChinesePredictor? = { null },
    ) : this(
        targetProvider = { viewProvider()?.let(::KeyboardViewTarget) },
        sessionProvider = sessionProvider,
        editorInfoProvider = editorInfoProvider,
        inputModeProvider = inputModeProvider,
        connectionProvider = connectionProvider,
        inputTuning = inputTuning,
        chinesePredictorProvider = chinesePredictorProvider,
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
        ): SuggestionCoordinator = SuggestionCoordinator(
            targetProvider = targetProvider,
            sessionProvider = sessionProvider,
            editorInfoProvider = editorInfoProvider,
            inputModeProvider = inputModeProvider,
            connectionProvider = connectionProvider,
            inputTuning = inputTuning,
            chinesePredictorProvider = chinesePredictorProvider,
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
        // A full-page picker (emoji or clipboard) owns the whole keyboard;
        // update the strip/Return key again when the page closes.
        if (view.isEmojiPageActive || view.isClipboardPageActive) return
        val info = editorInfoProvider()
        val session = sessionProvider()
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
        val englishEligible = !chinese && info != null &&
            SuggestionEligibility.showsSuggestions(info.inputType)
        val autoCapsEligible = !chinese && info != null && AutoCaps.isEligible(info.inputType)
        val needAutoCapsContext = refreshAutoCaps && autoCapsEligible &&
            (info!!.inputType and InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS) == 0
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
        if (info == null) {
            if (chinese) {
                view.setT9PinyinOptions(emptyList(), -1)
                view.setChineseCandidates(emptyList())
            } else {
                view.setSuggestions(emptyList())
            }
            return
        }

        if (chinese) {
            val eligible = SuggestionEligibility.allowsChinese(info.inputType, info.imeOptions)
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
                view.setChineseCandidates(composingCandidates)
            } else if (view.showsChinesePredictions()) {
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
                // Keep the strip blank on planes where idle predictions are hidden.
                view.setChinesePredictions(emptyList())
            }
            return
        }

        view.setSuggestionBarVisible(englishEligible)
        if (!englishEligible || session == null) {
            view.setSuggestions(emptyList())
            return
        }
        val capitalization = when (view.shiftState) {
            ShiftState.CAPS -> Capitalization.CAPS
            ShiftState.SHIFT -> Capitalization.SHIFT
            ShiftState.OFF -> Capitalization.OFF
        }
        session.updateContext(sharedBefore, capitalization)
        view.setSuggestions(session.suggestions.map { it.label })
    }

    private fun updateReturnKey(info: EditorInfo?, view: Target) {
        val chinese = inputModeProvider().isChinese
        val state = ReturnKey.resolve(info, chinese = chinese)
        view.setReturnKey(state.label, state.active)
    }

    private fun isSuggestionBarEligible(info: EditorInfo): Boolean =
        if (inputModeProvider().isChinese) {
            SuggestionEligibility.allowsChinese(info.inputType, info.imeOptions)
        } else {
            SuggestionEligibility.showsSuggestions(info.inputType)
        }
}
