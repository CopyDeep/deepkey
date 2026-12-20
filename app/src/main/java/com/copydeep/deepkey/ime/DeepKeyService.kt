package com.copydeep.deepkey.ime

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.inputmethodservice.InputMethodService
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.view.View
import android.view.WindowInsetsController
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import com.copydeep.deepkey.R
import com.copydeep.deepkey.DictationPermissionActivity
import com.copydeep.deepkey.DictationPermissionBridge
import com.copydeep.deepkey.KeyboardSettingsActivity
import com.copydeep.deepkey.ime.chinese.PendingChineseEngine
import com.copydeep.deepkey.ime.chinese.PinyinTapHint
import com.copydeep.deepkey.ime.chinese.RimeAssets
import com.copydeep.deepkey.ime.chinese.T9PunctSet
import com.copydeep.deepkey.ime.chinese.T9PunctuationCycler
import com.copydeep.deepkey.ime.clipboard.ClipboardCoordinator
import com.copydeep.deepkey.ime.clipboard.ClipboardTab
import com.copydeep.deepkey.ime.emoji.EmojiData
import com.copydeep.deepkey.ime.emoji.EmojiHistoryStore
import com.copydeep.deepkey.ime.emoji.EmojiRepository
import com.copydeep.deepkey.ime.emoji.EmojiSearch
import com.copydeep.deepkey.ime.emoji.EmojiSearchEntry
import com.copydeep.deepkey.ime.kaomoji.KaomojiHistoryStore
import com.copydeep.deepkey.ime.kaomoji.KaomojiRepository
import com.copydeep.deepkey.ime.prediction.AssetLexicon
import com.copydeep.deepkey.ime.prediction.ChineseAssetLexicon
import com.copydeep.deepkey.ime.prediction.ChineseLearningTracker
import com.copydeep.deepkey.ime.prediction.ChinesePredictor
import com.copydeep.deepkey.ime.prediction.Capitalization
import com.copydeep.deepkey.ime.prediction.EnglishPredictor
import com.copydeep.deepkey.ime.prediction.PinyinCorrectionExtraLexicon
import com.copydeep.deepkey.ime.prediction.WordPinyinCorrectionPlanner
import com.copydeep.deepkey.ime.prediction.FileChineseUserHistory
import com.copydeep.deepkey.ime.prediction.GlideDecoder
import com.copydeep.deepkey.ime.prediction.FileUserHistory
import com.copydeep.deepkey.ime.prediction.GlideTrace
import com.copydeep.deepkey.ime.prediction.Suggestion
import com.copydeep.deepkey.ime.prediction.SuggestionKind
import com.copydeep.deepkey.ime.prediction.MixedPredictionEngine
import com.copydeep.deepkey.keyboard.style.MixedLanguage
import com.copydeep.deepkey.keyboard.InputMode
import com.copydeep.deepkey.keyboard.style.OneHandedMode
import com.copydeep.deepkey.keyboard.KeyboardPage
import com.copydeep.deepkey.keyboard.KeyboardUiState
import com.copydeep.deepkey.keyboard.KeyboardView
import com.copydeep.deepkey.keyboard.clipboard.ClipboardCapsuleView
import com.copydeep.deepkey.keyboard.style.KeyboardSettings
import com.copydeep.deepkey.keyboard.theme.KeyboardTheme
import com.copydeep.deepkey.keyboard.tuning.KeyboardStrings
import com.copydeep.deepkey.keyboard.tuning.KeyboardTuning
import java.util.concurrent.ExecutorService
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.Locale

class DeepKeyService : InputMethodService(), KeyboardView.Listener {

    private lateinit var keyboardView: KeyboardView
    private val tuning = KeyboardTuning.Default
    private val inputController by lazy { InputController(this) }
    private val composingSpan = ComposingSpanTracker()
    private val capsuleInsets = CapsuleInsetsCoordinator(
        isDestroyed = { destroyed },
        isKeyboardShown = { keyboardShown },
        isCapsuleSettingEnabled = { currentSettings.clipboardCapsuleEnabled },
        editorInfoProvider = { editorInfo },
        pendingCapsuleText = { if (::clipboard.isInitialized) clipboard.pendingCapsuleText() else null },
        consumePendingCapsule = { if (::clipboard.isInitialized) clipboard.consumePendingCapsule() },
    )
    private var editorInfo: EditorInfo? = null
    private var editorProfile: EditorFieldProfile? = null
    private var lastViewFieldKey: EditorFieldKey? = null

    private val handler = Handler(Looper.getMainLooper())
    private var speechRecognizer: SpeechRecognizer? = null
    private var dictationActive = false
    private var dictationSilenceTimer: Runnable? = null
    private var spaceDictationHeld = false
    private var emojiSearchEntries: List<EmojiSearchEntry> = emptyList()
    private lateinit var mixedPrediction: AsyncResourceLoader<MixedPredictionEngine>
    private var mixedPredictionEngine: MixedPredictionEngine? = null
    private lateinit var correctionExtra: AsyncResourceLoader<PinyinCorrectionExtraLexicon>
    private var correctionExtraLexicon: PinyinCorrectionExtraLexicon? = null
    private val wordPinyinCorrectionPlanner = WordPinyinCorrectionPlanner()
    private var chineseWordCorrections: List<String> = emptyList()
    private var wordCorrectionRaw: String? = null
    private var wordCorrectionWords: List<String> = emptyList()
    private var latestWordCorrectionRaw: String? = null
    private var pendingWordCorrectionRaw: String? = null
    private val wordCorrectionRunnable = Runnable {
        val raw = pendingWordCorrectionRaw ?: return@Runnable
        if (raw != latestWordCorrectionRaw) return@Runnable
        val corrections = computeWordCorrections(raw)
        wordCorrectionRaw = raw
        wordCorrectionWords = corrections
        chineseWordCorrections = corrections
        if (::suggestions.isInitialized && keyboardShown) {
            suggestions.refresh(refreshAutoCaps = false)
        }
    }
    private var appliedMixedLanguages: Set<MixedLanguage> = emptySet()
    private var chineseSecondaryEnglish: List<String> = emptyList()
    private var selectionUpdateInProgress = false
    private data class PendingCorrectionAnnotation(
        val corrected: String,
        val original: String,
    )
    private var pendingCorrectionAnnotation: PendingCorrectionAnnotation? = null
    private var background: ExecutorService? = null
    private var inputSession: InputSession? = null
    private lateinit var modeManager: InputModeManager
    private lateinit var chineseInput: ChineseInputController
    private lateinit var t9PunctCycler: T9PunctuationCycler
    private var t9PunctTimeout: Runnable? = null
    private lateinit var suggestions: SuggestionCoordinator
    private lateinit var navigation: NavigationStateController
    private lateinit var prediction: AsyncResourceLoader<EnglishPredictor>
    private lateinit var chinesePrediction: AsyncResourceLoader<ChinesePredictor>
    private var chinesePredictor: ChinesePredictor? = null
    private lateinit var englishHistory: FileUserHistory
    private lateinit var chineseHistory: FileChineseUserHistory
    private lateinit var chineseLearning: ChineseLearningTracker
    private lateinit var emoji: AsyncResourceLoader<EmojiData>
    private lateinit var emojiHistory: EmojiHistoryStore
    private lateinit var kaomojiHistory: KaomojiHistoryStore
    private lateinit var clipboard: ClipboardCoordinator
    private lateinit var rime: RimeController
    private lateinit var userDataBridge: UserDataServiceBridge
    private var kaomoji: List<String>? = null
    @Volatile
    private var destroyed = false
    private var keyboardShown = false
    private var appliedFuzzyPinyin: Boolean? = null
    private var appliedPinyinCorrection: Boolean? = null
    private lateinit var settingsStore: KeyboardSettingsStore
    private var textReplacementEngine = TextReplacementEngine()
    /** Code points (word + trailing space) the next Delete removes after Slide to Type. */
    private var glideUndoCodePoints = 0
    /** Selection position observed immediately after a transient suggestion commit. */
    private var transientSelectionAnchor = -1
    /** Ignore selection callbacks caused by the commit itself until this uptime. */
    private var transientGuardUntilMs = 0L

    private val inputMode: InputMode get() = modeManager.inputMode
    private val currentSettings: KeyboardSettings get() = modeManager.currentSettings

    override fun onCreate() {
        super.onCreate()
        settingsStore = KeyboardSettingsStore(this)
        textReplacementEngine = TextReplacementEngine(settingsStore.loadTextReplacements())
        modeManager = InputModeManager(
            settingsStore = settingsStore,
            inputModeStore = InputModeStore(this),
            host = createModeManagerHost(),
        ).apply { register() }

        chineseInput = ChineseInputController(
            editor = inputController,
            viewProvider = { if (::keyboardView.isInitialized) keyboardView else null },
            sessionProvider = { inputSession },
            handler = handler,
            settleMs = tuning.input.configurationSettleMs,
            isChineseMode = { inputMode.isChinese },
            canCompose = { chineseEligible() },
            textBeforeCursor = { length ->
                currentInputConnection?.getTextBeforeCursor(length, 0)
            },
            onWordCommitted = { committed, contextBefore ->
                chineseLearning.onChineseCommitted(
                    committed = committed,
                    contextBeforeWord = contextBefore,
                    fromPrediction = false,
                    learningAllowed = allowsPersonalizedLearning(),
                )
            },
            isLearningAllowed = ::allowsPersonalizedLearning,
            onComposingSpanEnded = composingSpan::reset,
        )
        t9PunctCycler = T9PunctuationCycler(
            host = createT9PunctCyclerHost(),
            timeoutMs = tuning.gestures.t9PunctCycleTimeoutMs,
        )
        suggestions = SuggestionCoordinator(
            viewProvider = { if (::keyboardView.isInitialized) keyboardView else null },
            sessionProvider = { inputSession },
            editorInfoProvider = { editorInfo },
            inputModeProvider = { inputMode },
            connectionProvider = { currentInputConnection },
            inputTuning = tuning.input,
            chinesePredictorProvider = { chinesePredictor },
            emojiSuggestionProvider = { word ->
                if (emojiSearchEntries.isEmpty()) emptyList()
                else EmojiSearch.search(emojiSearchEntries, word, limit = 2)
            },
            chineseWordCorrectionProvider = { raw ->
                val enabled = currentSettings.pinyinCorrectionEnabled &&
                    inputMode == InputMode.CHINESE_PINYIN &&
                    mixedPredictionEngine != null
                latestWordCorrectionRaw = raw
                if (!enabled || raw.length < 4) {
                    handler.removeCallbacks(wordCorrectionRunnable)
                    pendingWordCorrectionRaw = null
                    wordCorrectionRaw = null
                    wordCorrectionWords = emptyList()
                    chineseWordCorrections = emptyList()
                    emptyList()
                } else if (raw == wordCorrectionRaw) {
                    chineseWordCorrections = wordCorrectionWords
                    wordCorrectionWords
                } else {
                    pendingWordCorrectionRaw = raw
                    handler.removeCallbacks(wordCorrectionRunnable)
                    handler.postDelayed(wordCorrectionRunnable, WORD_CORRECTION_DEBOUNCE_MS)
                    chineseWordCorrections = emptyList()
                    emptyList()
                }
            },
            chineseEnglishSecondaryProvider = { raw ->
                if (!currentSettings.pinyinEnglishSecondaryEnabled || inputMode.isT9) {
                    chineseSecondaryEnglish = emptyList()
                    emptyList()
                } else {
                    inputSession?.secondaryEnglishCandidates(raw, limit = 2).orEmpty().also {
                        chineseSecondaryEnglish = it
                    }
                }
            },
            dictionarySuggestionProvider = { token ->
                if (!currentSettings.textReplacementEnabled) {
                    emptyList()
                } else {
                    textReplacementEngine.dictionaryMatches(token, limit = 2).map { phrase ->
                        Suggestion(
                            label = phrase,
                            commitText = phrase,
                            kind = SuggestionKind.COMPLETION,
                            replacePrefix = token.codePointCount(0, token.length),
                            appendSpace = true,
                        )
                    }
                }
            },
            mixedSuggestionProvider = { token ->
                val languages = currentSettings.mixedPredictionLanguages
                val engine = mixedPredictionEngine
                if (languages.isEmpty() || engine == null) {
                    emptyList()
                } else {
                    engine.suggest(token, languages).map { mixed ->
                        Suggestion(
                            label = mixed.text,
                            commitText = mixed.text,
                            kind = SuggestionKind.COMPLETION,
                            replacePrefix = token.codePointCount(0, token.length),
                            appendSpace = mixed.language != MixedLanguage.CHINESE_PINYIN,
                        )
                    }
                }
            },
            selectionStartProvider = { inputController.selectionStart },
            selectionFreshProvider = { selectionUpdateInProgress },
            settingsProvider = { currentSettings },
        )
        navigation = NavigationStateController(
            host = object : NavigationStateController.Host {
                override fun currentFieldKey(): EditorFieldKey? =
                    editorInfo?.let(EditorFieldKey::from)

                override fun snapshotUiState(): KeyboardUiState? =
                    if (::keyboardView.isInitialized) keyboardView.snapshotUiState() else null

                override fun restoreUiState(state: KeyboardUiState) {
                    if (::keyboardView.isInitialized) keyboardView.restoreUiState(state)
                }

                override fun postDelayed(runnable: Runnable, delayMs: Long) {
                    handler.postDelayed(runnable, delayMs)
                }

                override fun removeCallbacks(runnable: Runnable) {
                    handler.removeCallbacks(runnable)
                }
            },
            settleMs = tuning.input.configurationSettleMs,
        )
        initAsyncStoresAndLoaders()
        // Warm up prebuilt extraction and librime right on service creation
        // when Chinese is enabled so the first Chinese switch is immediate.
        modeManager.syncFromStore(persistResolved = true, refreshView = false)
        // Create InputSession immediately with PendingChineseEngine so Chinese
        // typing buffers cleanly from the very first keystroke without waiting
        // for the 32k English lexicon to finish parsing.
        inputSession = InputSession(
            predictor = null,
            chinese = PendingChineseEngine(inputMode.chineseSchema),
        )
        if (currentSettings.chineseEnabled) {
            rime.ensureAssets()
            if (inputMode.isChinese) {
                rime.prepare(
                    inputMode.chineseSchema,
                    currentSettings.fuzzyPinyinEnabled,
                    currentSettings.pinyinCorrectionEnabled,
                )
                ensureChinesePredictor()
            }
        }
        userDataBridge = UserDataServiceBridge(
            englishHistory = englishHistory,
            chineseHistory = chineseHistory,
            emojiHistory = emojiHistory,
            kaomojiHistory = kaomojiHistory,
            clipboard = clipboard,
            rime = rime,
            host = createUserDataBridgeHost(),
        )
        UserDataManager.attach(userDataBridge)
    }

    private fun initAsyncStoresAndLoaders() {
        englishHistory = FileUserHistory.loadAsync(
            file = StoragePaths.predictionHistoryFile(this),
            executor = HistorySaveScheduler::execute,
            onLoaded = {
                handler.post {
                    if (!destroyed && keyboardShown && inputSession != null && !inputMode.isChinese) {
                        suggestions.refresh(refreshAutoCaps = false)
                    }
                }
            },
        )
        prediction = AsyncResourceLoader(
            context = this,
            handler = handler,
            executor = ::backgroundExecutor,
            isActive = { !destroyed },
            logTag = "PredictionLoader",
            load = { app -> EnglishPredictor(AssetLexicon.load(app), englishHistory) },
        )
        mixedPrediction = AsyncResourceLoader(
            context = this,
            handler = handler,
            executor = ::backgroundExecutor,
            isActive = { !destroyed },
            logTag = "MixedPredictionLoader",
            cacheResult = true,
            shouldCache = { it.isReady },
            load = { app -> MixedPredictionEngine.load(app) },
        )
        correctionExtra = AsyncResourceLoader(
            context = this,
            handler = handler,
            executor = ::backgroundExecutor,
            isActive = { !destroyed },
            logTag = "PinyinCorrectionExtraLoader",
            cacheResult = true,
            load = { app -> PinyinCorrectionExtraLexicon.load(app) },
        )
        chineseHistory = FileChineseUserHistory.loadAsync(
            file = StoragePaths.chinesePredictionHistoryFile(this),
            executor = HistorySaveScheduler::execute,
            onLoaded = {
                handler.post {
                    if (!destroyed && inputMode.isChinese && keyboardShown) {
                        suggestions.refresh(refreshAutoCaps = false)
                    }
                }
            },
        )
        chineseLearning = ChineseLearningTracker(
            history = chineseHistory,
            matchedHeadProvider = { before -> chinesePredictor?.matchedHead(before) },
        )
        chinesePrediction = AsyncResourceLoader(
            context = this,
            handler = handler,
            executor = ::backgroundExecutor,
            isActive = { !destroyed },
            logTag = "ChinesePredictionLoader",
            cacheResult = true,
            shouldCache = { it.isReady },
            load = { app -> ChinesePredictor(ChineseAssetLexicon.load(app), chineseHistory) },
        )
        emoji = AsyncResourceLoader(
            context = this,
            handler = handler,
            executor = ::backgroundExecutor,
            isActive = { !destroyed },
            logTag = "EmojiLoader",
            cacheResult = true,
            shouldCache = { it.sections.isNotEmpty() },
            load = EmojiRepository::load,
        )
        emojiHistory = EmojiHistoryStore.loadAsync(
            file = StoragePaths.emojiHistoryFile(this),
            executor = HistorySaveScheduler::execute,
            onLoaded = {
                handler.post {
                    if (!destroyed && ::keyboardView.isInitialized) {
                        keyboardView.setEmojiHistory(emojiHistory.sorted())
                    }
                }
            },
        )
        kaomojiHistory = KaomojiHistoryStore.loadAsync(
            file = StoragePaths.kaomojiHistoryFile(this),
            executor = HistorySaveScheduler::execute,
            onLoaded = {
                handler.post {
                    if (!destroyed) refreshKaomojiIfActive()
                }
            },
        )
        clipboard = ClipboardCoordinator(
            context = this,
            handler = handler,
            ioExecutor = HistorySaveScheduler::execute,
            viewProvider = { if (::keyboardView.isInitialized) keyboardView else null },
            isKeyboardShown = { keyboardShown },
            isCapsuleEnabled = { currentSettings.clipboardCapsuleEnabled },
            onNewClip = { text ->
                capsuleInsets.onNewClip(text, if (::keyboardView.isInitialized) keyboardView else null)
            },
            onCapsuleInvalidated = capsuleInsets::hide,
        ).apply { attach() }
        rime = RimeController(
            context = this,
            handler = handler,
            appVersionName = ::appVersionName,
            isActive = { !destroyed },
            onAsyncStateUpdated = { state ->
                if (!destroyed && keyboardShown && inputMode.isChinese && chineseInput.isComposing) {
                    chineseInput.onAsyncComposingUpdated(state)
                    suggestions.refresh(refreshAutoCaps = false)
                }
            },
            onReady = { engine ->
                val buffered = inputSession?.chineseComposing
                val targetSchema = if (inputMode.isChinese) inputMode.chineseSchema else engine.schema
                val schemaOk = engine.configure(
                    targetSchema,
                    currentSettings.fuzzyPinyinEnabled,
                    currentSettings.pinyinCorrectionEnabled,
                )
                inputSession?.replaceChineseEngine(engine)
                if (schemaOk) {
                    chineseInput.onEngineReady(buffered?.rawBuffer, buffered?.lockedPinyin)
                } else {
                    composingSpan.reset()
                    if (buffered != null) {
                        inputController.finishComposing()
                    }
                    chineseInput.reset()
                }
                if (keyboardShown) {
                    suggestions.refresh(refreshAutoCaps = false)
                }
            },
            onError = { error ->
                if (!destroyed && keyboardShown && inputMode.isChinese && ::keyboardView.isInitialized) {
                    keyboardView.showToast(rimeErrorText(error))
                    true
                } else {
                    false
                }
            },
        )
    }

    override fun onCreateInputView(): View {
        extendWindowIntoCutout()
        modeManager.syncForViewCreation()
        keyboardView = KeyboardView(this, tuning = tuning).apply {
            listener = this@DeepKeyService
            onBeforeShowToast = { capsuleInsets.onBeforeShowToast(isFullPageActive) }
            onMetricsUpdated = { capsuleInsets.updateLayout(this) }
            // Qualify: inside apply, an unqualified read would resolve to the
            // view's own inputMode and the restored mode would be dropped.
            setInputMode(this@DeepKeyService.inputMode)
            theme = KeyboardTheme.from(this@DeepKeyService)
            setSettings(currentSettings)
        }
        val capsuleView = ClipboardCapsuleView(this).apply {
            onPaste = ::onClipboardCapsulePaste
            onDismiss = ::onClipboardCapsuleDismiss
            onFeedback = { event -> keyboardView.feedback(event) }
            onTouchableBoundsChanged = capsuleInsets::requestRelayoutIfIdle
        }
        val container = ImeContainerLayout(this, keyboardView, capsuleView)
        container.setOneHandedMode(currentSettings.oneHandedMode)
        container.onRecenterRequested = {
            settingsStore.saveOneHandedMode(com.copydeep.deepkey.keyboard.style.OneHandedMode.OFF)
        }
        capsuleInsets.attachViews(container, capsuleView)
        syncNavigationBar(keyboardView.theme)
        ensurePredictor()
        keyboardView.setEmojiHistory(emojiHistory.sorted())
        if (currentSettings.chineseEnabled && inputMode.isChinese) {
            rime.prepare(
                inputMode.chineseSchema,
                currentSettings.fuzzyPinyinEnabled,
                currentSettings.pinyinCorrectionEnabled,
            )
            ensureChinesePredictor()
        }
        // Also feeds contextual emoji suggestions in the QuickType strip,
        // independently of whether the emoji picker has been opened.
        emoji.ensureLoaded { data -> applyEmojiData(data) }
        return container
    }

    override fun onStartInput(attribute: EditorInfo?, restarting: Boolean) {
        super.onStartInput(attribute, restarting)
        editorInfo = attribute
        editorProfile = attribute?.let(EditorFieldProfile::from)
        if (attribute != null) {
            inputController.onSelectionChanged(attribute.initialSelStart, attribute.initialSelEnd)
        } else {
            inputController.resetSelection()
        }
    }

    override fun onStartInputView(info: EditorInfo, restarting: Boolean) {
        // Capture the old view before super/onEditorInfo resets or rebuilds it.
        val previousFieldKey = lastViewFieldKey
        val fieldKey = EditorFieldKey.from(info)
        val preResetState =
            if (::keyboardView.isInitialized) keyboardView.snapshotUiState() else null
        val restorePreReset = restarting && previousFieldKey == fieldKey

        super.onStartInputView(info, restarting)
        editorInfo = info
        editorProfile = EditorFieldProfile.from(info)
        lastViewFieldKey = fieldKey
        inputController.onSelectionChanged(info.initialSelStart, info.initialSelEnd)
        chineseLearning.reset()
        composingSpan.reset()
        keyboardShown = true
        t9PunctCycler.confirm()
        chineseInput.onStartInputView(fieldKey, restarting)

        // Resolve settings and any temporary English fallback before updating
        // editor policy, KeyboardView, and suggestion bar visibility so every
        // downstream step sees the final InputMode in a single pass.
        modeManager.syncForEditor(info, fieldKey)
        updateTypingAidGates()
        suggestions.onEditorInfoChanged(info)
        if (!::keyboardView.isInitialized) return
        keyboardView.exitKaomoji(notify = false)
        keyboardView.theme = KeyboardTheme.from(this)
        (keyboardView.parent as? ImeContainerLayout)?.syncBackground()
        syncNavigationBar(keyboardView.theme)
        keyboardView.onEditorInfo(info)
        ensurePredictor()
        ensureMixedPredictionLoaded()
        // Retry an earlier failed install/start on the next field focus.
        if (currentSettings.chineseEnabled && inputMode.isChinese) {
            rime.prepare(
                inputMode.chineseSchema,
                currentSettings.fuzzyPinyinEnabled,
                currentSettings.pinyinCorrectionEnabled,
            )
            ensureChinesePredictor()
        }
        // The rotation snapshot is applied after onEditorInfo() has reset the
        // new view; clipboard entries are reloaded first so a restored
        // clipboard page has its records.
        clipboard.syncEntriesToView()
        var restored = navigation.restore(fieldKey)
        if (restored == null && restorePreReset && preResetState != null) {
            // The service can see onStartInputView before onConfigurationChanged
            // (or the view may be rebuilt during super). Fall back to the
            // snapshot taken before this method reset anything.
            keyboardView.restoreUiState(preResetState)
            restored = preResetState
        }
        if (restored?.page == KeyboardPage.EMOJI) {
            emoji.ensureLoaded { data -> applyEmojiData(data) }
        }
        suggestions.refresh()
        if (restored != null && restored.page == null) {
            // Shift and the kaomoji strip depend on the candidates that
            // suggestions.refresh() has just installed, so restore them after
            // it; auto-capitalization must not override the saved modifier.
            keyboardView.restoreShift(restored.shiftState, restored.shiftManual)
            if (restored.kaomojiActive &&
                inputMode.isChinese &&
                chineseEligible()
            ) {
                val list = kaomojiList()
                if (list.isNotEmpty()) keyboardView.setKaomojiCandidates(list)
            }
        }
        // Copies made while the keyboard was hidden may have been received by
        // the process-level listener; if the process was restarted, compare the
        // system clipboard with the stored history instead.
        clipboard.syncFromSystem(fromListener = false)
        capsuleInsets.syncVisibility(keyboardView, animate = false)
    }

    override fun onUpdateSelection(
        oldSelStart: Int,
        oldSelEnd: Int,
        newSelStart: Int,
        newSelEnd: Int,
        candidatesStart: Int,
        candidatesEnd: Int,
    ) {
        super.onUpdateSelection(oldSelStart, oldSelEnd, newSelStart, newSelEnd, candidatesStart, candidatesEnd)
        inputController.onSelectionChanged(newSelStart, newSelEnd)
        if (hasActiveTypingTransients()) {
            if (android.os.SystemClock.uptimeMillis() <= transientGuardUntilMs) {
                transientSelectionAnchor = newSelStart
            } else if (transientSelectionAnchor >= 0 && newSelStart != transientSelectionAnchor) {
                // The user tapped or dragged to another cursor position: transient
                // undo/alternative cells would replace the wrong range, so drop them.
                clearTypingAidTransients()
            }
        }
        val hasLocalComposing = (::chineseInput.isInitialized && chineseInput.isComposing) ||
            (::t9PunctCycler.isInitialized && t9PunctCycler.isActive)
        if (composingSpan.onSelectionUpdate(hasLocalComposing, candidatesStart, candidatesEnd)) {
            if (::t9PunctCycler.isInitialized && t9PunctCycler.isActive) {
                t9PunctCycler.reset()
            }
            if (::chineseInput.isInitialized && chineseInput.isComposing) {
                chineseInput.reset()
                chineseLearning.reset()
            }
        }
        var correctionAnnotationSet = false
        pendingCorrectionAnnotation?.let { pending ->
            pendingCorrectionAnnotation = null
            val connection = currentInputConnection
            if (connection != null && newSelStart == newSelEnd && newSelStart > 0) {
                val expected = pending.corrected + " "
                val actual = connection.getTextBeforeCursor(expected.length, 0)?.toString()
                if (actual == expected && ::suggestions.isInitialized) {
                    val end = newSelStart - 1
                    val start = end - pending.corrected.length
                    if (start >= 0) {
                        suggestions.annotateCorrection(start, end, pending.original)
                        correctionAnnotationSet = true
                    }
                }
            }
        }
        val annotationSelectionFrame =
            ::suggestions.isInitialized &&
                suggestions.onSelectionUpdateForAnnotation(
                    newSelStart = newSelStart,
                    candidatesStart = candidatesStart,
                    candidatesEnd = candidatesEnd,
                )
        val inlineSelectionFrame =
            ::suggestions.isInitialized && suggestions.onSelectionUpdateForInline(candidatesStart, candidatesEnd)
        if (keyboardShown && !inlineSelectionFrame && !annotationSelectionFrame && !correctionAnnotationSet) {
            selectionUpdateInProgress = true
            try {
                suggestions.refresh()
            } finally {
                selectionUpdateInProgress = false
            }
        }
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        if (dictationActive) cancelDictation()
        if (::suggestions.isInitialized) suggestions.clearInlinePrediction()
        keyboardShown = false
        composingSpan.reset()
        t9PunctCycler.confirm()
        chineseInput.onFinishInputView()
        capsuleInsets.hide()
        if (::keyboardView.isInitialized) {
            keyboardView.dismissToast()
            keyboardView.exitKaomoji(notify = false)
            keyboardView.closeEmojiPage(notify = false)
            keyboardView.closeClipboardPage(notify = false)
            keyboardView.cancelTouch()
        }
        super.onFinishInputView(finishingInput)
    }

    override fun onComputeInsets(outInsets: Insets) {
        super.onComputeInsets(outInsets)
        capsuleInsets.computeInsets(
            outInsets = outInsets,
            view = if (::keyboardView.isInitialized) keyboardView else null,
        )
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        // Capture rotation-sensitive state before the framework resets or
        // rebuilds the input view inside super.onConfigurationChanged().
        if (::t9PunctCycler.isInitialized) t9PunctCycler.confirm()
        if (::navigation.isInitialized) navigation.onConfigurationChanged()
        if (::chineseInput.isInitialized) chineseInput.onConfigurationChanged()
        super.onConfigurationChanged(newConfig)
        extendWindowIntoCutout()
        if (::keyboardView.isInitialized) {
            keyboardView.theme = KeyboardTheme.from(this)
            (keyboardView.parent as? ImeContainerLayout)?.syncBackground()
            syncNavigationBar(keyboardView.theme)
            capsuleInsets.updateLayout(keyboardView)
        }
    }

    override fun onWindowShown() {
        super.onWindowShown()
        if (::keyboardView.isInitialized) syncNavigationBar(keyboardView.theme)
    }

    /**
     * Paint the system navigation-bar strip under the keyboard with the same
     * surface color as the keyboard and keep the gesture handle / buttons
     * legible in light and dark themes.
     */
    private fun syncNavigationBar(theme: KeyboardTheme) {
        val wmWindow = window?.window ?: return
        wmWindow.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS)
        @Suppress("DEPRECATION")
        wmWindow.navigationBarColor = theme.background
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            @Suppress("DEPRECATION")
            wmWindow.isNavigationBarContrastEnforced = false
        }
        val lightBars = WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            wmWindow.insetsController?.setSystemBarsAppearance(
                if (theme.isDark) 0 else lightBars,
                lightBars,
            )
        } else {
            @Suppress("DEPRECATION")
            var flags = wmWindow.decorView.systemUiVisibility
            flags = if (theme.isDark) {
                flags and View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR.inv()
            } else {
                flags or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
            }
            @Suppress("DEPRECATION")
            wmWindow.decorView.systemUiVisibility = flags
        }
    }

    override fun onFinishInput() {
        if (::suggestions.isInitialized) suggestions.clearInlinePrediction()
        editorInfo = null
        editorProfile = null
        lastViewFieldKey = null
        inputController.resetSelection()
        composingSpan.reset()
        if (::t9PunctCycler.isInitialized) t9PunctCycler.reset()
        if (::chineseLearning.isInitialized) chineseLearning.reset()
        if (::chineseInput.isInitialized) chineseInput.onFinishInput()
        super.onFinishInput()
    }

    override fun onDestroy() {
        destroyed = true
        if (::suggestions.isInitialized) suggestions.clearInlinePrediction()
        cleanupDictation()
        DictationPermissionBridge.pending = null
        if (::userDataBridge.isInitialized) UserDataManager.detach(userDataBridge)
        if (::modeManager.isInitialized) modeManager.unregister()
        if (::t9PunctCycler.isInitialized) t9PunctCycler.reset()
        if (::chineseInput.isInitialized) chineseInput.onDestroy()
        if (::navigation.isInitialized) navigation.reset()
        handler.removeCallbacksAndMessages(null)
        background?.shutdown()
        inputSession?.close()
        inputSession = null
        if (::englishHistory.isInitialized) englishHistory.close(async = true)
        if (::chineseHistory.isInitialized) chineseHistory.close(async = true)
        if (::emojiHistory.isInitialized) emojiHistory.close(async = true)
        if (::kaomojiHistory.isInitialized) kaomojiHistory.close(async = true)
        if (::clipboard.isInitialized) clipboard.close(async = true)
        if (::rime.isInitialized) rime.close()
        super.onDestroy()
    }

    override fun onEvaluateFullscreenMode(): Boolean = false

    /**
     * Let the IME window paint the keyboard background under the camera
     * cutout. The key content stays in its safe centered area; this only
     * removes the app-colored strip beside it in full-screen apps.
     */
    private fun extendWindowIntoCutout() {
        val wmWindow = window?.window ?: return
        wmWindow.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        val attrs = wmWindow.attributes
        val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        } else {
            WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        if (attrs.layoutInDisplayCutoutMode != mode) {
            attrs.layoutInDisplayCutoutMode = mode
            wmWindow.attributes = attrs
        }
    }

    /** Slide to Type (QuickPath-style gesture typing) result callback. */
    override fun onGlide(trace: GlideTrace) {
        if (::suggestions.isInitialized) suggestions.clearInlinePrediction()
        if (destroyed || inputMode != InputMode.ENGLISH || !allowsTypingAidsNow()) return
        if (!currentSettings.slideToTypeEnabled) return
        val results = inputSession?.decodeGlide(trace, GLIDE_RESULT_LIMIT).orEmpty()
        val best = results.firstOrNull() ?: return
        if (best.score > GlideDecoder.MAX_ACCEPTABLE_SCORE) return
        val word = best.display
        val wordCodePoints = word.codePointCount(0, word.length)
        clearTypingAidTransients()
        armTransientSelectionGuard()
        inputController.commit("$word ")
        glideUndoCodePoints = wordCodePoints + 1
        val alternatives = results.drop(1).map { result ->
            Suggestion(
                label = result.display,
                commitText = result.display,
                kind = SuggestionKind.PREDICTION,
                replacePrefix = wordCodePoints + 1,
                appendSpace = true,
                learnWord = result.word,
            )
        }
        inputSession?.setAlternativeSuggestions(alternatives)
        inputSession?.recordCommitted(word, null)
        suggestions.refresh()
    }

    private fun allowsTypingAidsNow(): Boolean {
        if (inputMode != InputMode.ENGLISH) return false
        val profile = editorProfile ?: return false
        return profile.allowsTypingAids
    }

    private fun updateTypingAidGates() {
        if (!::keyboardView.isInitialized) return
        val profile = editorInfo?.let(EditorFieldProfile::from)
        keyboardView.glideInputEnabled = currentSettings.slideToTypeEnabled &&
            inputMode == InputMode.ENGLISH &&
            profile?.allowsTypingAids == true
    }

    private fun clearTypingAidTransients() {
        inputSession?.clearTransientSuggestions()
        glideUndoCodePoints = 0
    }

    private fun hasActiveTypingTransients(): Boolean =
        glideUndoCodePoints > 0 || inputSession?.hasTransientSuggestions == true

    /** Marks the upcoming commit as our own selection change, not a user cursor move. */
    private fun armTransientSelectionGuard() {
        transientSelectionAnchor = -1
        transientGuardUntilMs = android.os.SystemClock.uptimeMillis() + TRANSIENT_SELECTION_GUARD_MS
    }

    private fun currentCapitalization(): Capitalization = when (keyboardView.shiftState) {
        com.copydeep.deepkey.keyboard.gesture.ShiftState.CAPS -> Capitalization.CAPS
        com.copydeep.deepkey.keyboard.gesture.ShiftState.SHIFT -> Capitalization.SHIFT
        com.copydeep.deepkey.keyboard.gesture.ShiftState.OFF -> Capitalization.OFF
    }

    private fun trailingWord(before: CharSequence?): String? {
        val text = before?.toString() ?: return null
        var index = text.length
        while (index > 0) {
            val ch = text[index - 1]
            if (ch.isLetterOrDigit() || ch == '\'' || ch == '’') index-- else break
        }
        return if (index < text.length) text.substring(index) else null
    }

    /** Expands a Text Replacement shortcut matching the trailing token, if any. */
    private fun expandTextReplacement(): Boolean {
        if (!currentSettings.textReplacementEnabled) return false
        val before = currentInputConnection?.getTextBeforeCursor(TEXT_REPLACEMENT_CONTEXT, 0) ?: return false
        val match = textReplacementEngine.match(before) ?: return false
        inputController.replaceBeforeCursor(match.shortcutCodePoints, match.replacement.phrase)
        return true
    }

    /**
     * Applies Text Replacement and/or Smart Punctuation before committing a
     * punctuation character. Returns true when the character was committed.
     */
    private fun commitPunctuationWithTypingAids(text: String): Boolean {
        val expanded = expandTextReplacement()
        if (currentSettings.smartPunctuationEnabled) {
            val before = currentInputConnection?.getTextBeforeCursor(2, 0)
            val replacement = SmartPunctuation.transform(text, before)
            if (replacement != null) {
                inputController.replaceBeforeCursor(replacement.deleteBeforeCodePoints, replacement.text)
                return true
            }
        }
        if (expanded) {
            inputController.commit(text)
            return true
        }
        return false
    }

    /** iOS Period Shortcut: a second consecutive space becomes ". ". */
    private fun applyDoubleSpacePeriod(): Boolean {
        val before = currentInputConnection?.getTextBeforeCursor(2, 0)?.toString() ?: return false
        if (before.length != 2 || before[1] != ' ') return false
        val previous = before[0]
        if (previous.isLetterOrDigit() || previous in ")]}\"”’") {
            inputController.replaceBeforeCursor(1, ". ")
            return true
        }
        return false
    }

    /**
     * Rewrites the trailing English token with the best confident correction.
     * With [appendSpace] the correction replaces the word and inserts a space
     * (space/punctuation path), keeping the typed spelling as an undo cell.
     */
    private fun applyAutoCorrection(appendSpace: Boolean): Boolean {
        if (!currentSettings.autoCorrectionEnabled) return false
        val before = currentInputConnection?.getTextBeforeCursor(
            tuning.input.beforeContextChars,
            0,
        ) ?: return false
        val suggestion = inputSession?.autocorrect(before, currentCapitalization()) ?: return false
        val original = trailingWord(before) ?: return false
        val committed = if (appendSpace) suggestion else suggestion.copy(appendSpace = false)
        if (appendSpace) armTransientSelectionGuard()
        inputController.commitSuggestion(committed)
        if (appendSpace) {
            val correctedCodePoints = suggestion.commitText.codePointCount(0, suggestion.commitText.length)
            pendingCorrectionAnnotation = PendingCorrectionAnnotation(
                corrected = suggestion.commitText,
                original = original,
            )
            inputSession?.setCorrectionUndo(
                Suggestion(
                    label = "“$original”",
                    commitText = original,
                    kind = SuggestionKind.LITERAL,
                    replacePrefix = correctedCodePoints + 1,
                    appendSpace = true,
                ),
            )
        }
        suggestion.learnWord?.let { inputSession?.recordCommitted(it, suggestion.previousWord) }
        return true
    }

    private enum class ChineseCommit { NONE, TYPED_LETTERS, PENDING_CANDIDATE }

    private fun finishTransientInput(
        exitKaomoji: Boolean = true,
        confirmT9Punct: Boolean = true,
        chineseCommit: ChineseCommit = ChineseCommit.NONE,
        resetLearning: Boolean = false,
    ): Boolean {
        pendingCorrectionAnnotation = null
        if (::suggestions.isInitialized) suggestions.clearInlinePrediction()
        if (exitKaomoji && ::keyboardView.isInitialized) {
            keyboardView.exitKaomoji(notify = false)
        }
        if (confirmT9Punct && ::t9PunctCycler.isInitialized) {
            t9PunctCycler.confirm()
        }
        val committed = when (chineseCommit) {
            ChineseCommit.NONE -> false
            ChineseCommit.TYPED_LETTERS -> chineseInput.commitTypedLetters()
            ChineseCommit.PENDING_CANDIDATE -> chineseInput.commitPending()
        }
        if (resetLearning && ::chineseLearning.isInitialized) {
            chineseLearning.reset()
        }
        return committed
    }

    private fun finishComposingForOverlay() {
        finishTransientInput(chineseCommit = ChineseCommit.TYPED_LETTERS)
        suggestions.refresh()
    }

    override fun onChar(text: String) = onChar(text, tapHint = null)

    override fun onChar(text: String, tapHint: PinyinTapHint?) {
        finishTransientInput()
        if (chineseInput.inputChar(text, tapHint)) {
            clearTypingAidTransients()
            suggestions.refresh()
            return
        }
        chineseLearning.reset()
        clearTypingAidTransients()
        if (tapHint == null &&
            text.length == 1 &&
            !text[0].isLetterOrDigit() &&
            allowsTypingAidsNow() &&
            commitPunctuationWithTypingAids(text)
        ) {
            suggestions.refresh()
            return
        }
        inputController.commit(text)
        suggestions.refresh()
    }

    override fun onT9Token(token: Char) {
        finishTransientInput()
        if (chineseInput.inputT9Token(token)) {
            suggestions.refresh()
        }
    }

    override fun onT9PunctuationTap(keyId: String) {
        val set = T9PunctSet.forKeyId(keyId) ?: return
        val wasChineseComposing = chineseInput.isComposing
        finishTransientInput(
            confirmT9Punct = false,
            chineseCommit = ChineseCommit.PENDING_CANDIDATE,
            resetLearning = true,
        )
        val eligible = chineseEligible()
        t9PunctCycler.tap(set, allowComposing = eligible)
        if (!eligible || wasChineseComposing) {
            suggestions.refresh()
        }
    }

    override fun onT9PunctuationCandidateSelected(text: String) {
        chineseLearning.reset()
        if (!t9PunctCycler.selectCandidate(text)) {
            inputController.commit(text)
        }
        suggestions.refresh()
    }

    override fun onT9PunctuationConfirm() {
        if (t9PunctCycler.confirm()) {
            suggestions.refresh(refreshAutoCaps = false)
        }
    }

    override fun onT9PunctuationPanelExpandedChanged(expanded: Boolean) {
        t9PunctCycler.setPanelExpanded(expanded)
    }

    override fun onChinesePinyinSelected(index: Int) {
        if (!inputMode.isT9) return
        if (chineseInput.selectPinyin(index)) {
            suggestions.refresh(refreshAutoCaps = false)
        }
    }

    override fun onChinesePinyinCycle() {
        if (!inputMode.isT9) return
        if (chineseInput.cyclePinyin()) {
            suggestions.refresh(refreshAutoCaps = false)
        }
    }

    override fun onAccentChar(text: String) {
        // Tone-marked letters keep typed pinyin as literal text; punctuation
        // variants follow the standard "commit candidate first" rule.
        val commitMode = when {
            !inputMode.isChinese -> ChineseCommit.NONE
            text.any { it.isLetter() } -> ChineseCommit.TYPED_LETTERS
            else -> ChineseCommit.PENDING_CANDIDATE
        }
        finishTransientInput(chineseCommit = commitMode, resetLearning = true)
        clearTypingAidTransients()
        inputController.commit(text)
        suggestions.refresh()
    }

    override fun onDelete(): Boolean = onDelete(isRepeat = false)

    override fun onDelete(isRepeat: Boolean): Boolean {
        if (::suggestions.isInitialized) suggestions.clearInlinePrediction()
        keyboardView.exitKaomoji(notify = false)
        inputSession?.clearTransientSuggestions()
        if (t9PunctCycler.backspace()) {
            suggestions.refresh()
            return true
        }
        if (chineseInput.delete(isRepeat = isRepeat)) {
            glideUndoCodePoints = 0
            suggestions.refresh()
            return true
        }
        chineseLearning.reset()
        // iOS QuickPath contract: the first Delete after a slide-typed word
        // removes the whole word (and its trailing space) at once.
        if (!isRepeat && inputMode == InputMode.ENGLISH && glideUndoCodePoints > 0 &&
            currentSettings.deleteSlideToTypeByWordEnabled
        ) {
            val count = glideUndoCodePoints
            glideUndoCodePoints = 0
            inputController.deleteCodePointsBeforeCursor(count)
            suggestions.refresh()
            return true
        }
        glideUndoCodePoints = 0
        val deleted = inputController.delete(editorInfo, isRepeat = isRepeat)
        suggestions.refresh()
        return deleted
    }

    override fun onDeleteRepeatEnded() {
        if (destroyed || !keyboardShown) return
        chineseInput.finishDeleteRepeat()
        suggestions.refresh()
    }

    override fun onSpace() {
        if (::suggestions.isInitialized) suggestions.acceptInlinePrediction()
        finishTransientInput()
        // Input-code replacement also works while Chinese pinyin is composing:
        // an exact shortcut match wins over the normal first-candidate commit.
        if (chineseInput.isComposing && allowsTypingAidsNow()) {
            if (expandTextReplacement()) {
                chineseInput.reset()
                suggestions.refresh()
                return
            }
        }
        if (chineseInput.space()) {
            clearTypingAidTransients()
            suggestions.refresh()
            return
        }
        chineseLearning.reset()
        clearTypingAidTransients()
        if (allowsTypingAidsNow()) {
            // 1. Text Replacement expands the trailing shortcut before the delimiter.
            if (expandTextReplacement()) {
                inputController.space()
                suggestions.refresh()
                return
            }
            // 2. iOS Period Shortcut: double-tapping Space inserts ". ".
            if (currentSettings.periodShortcutEnabled && applyDoubleSpacePeriod()) {
                suggestions.refresh()
                return
            }
            // 3. iOS Auto-Correction rewrites a confident misspelling and keeps
            //    the typed spelling in the first QuickType cell for undo.
            if (applyAutoCorrection(appendSpace = true)) {
                suggestions.refresh()
                return
            }
        }
        // Capture the word before the space so local learning sees it.
        if (inputMode == InputMode.ENGLISH && allowsPersonalizedLearning()) {
            inputSession?.recordWordBefore(
                currentInputConnection?.getTextBeforeCursor(
                    tuning.input.beforeContextChars,
                    0,
                ),
            )
        }
        inputController.space()
        suggestions.refresh()
    }

    override fun onReturn() {
        if (::suggestions.isInitialized) suggestions.clearInlinePrediction()
        // Capture Chinese input state before commitTypedLetters() clears composing.
        val inChineseInputState = keyboardView.isChineseInputState()
        val committedPinyin = finishTransientInput(
            chineseCommit = ChineseCommit.TYPED_LETTERS,
            resetLearning = true,
        )
        // Chinese composing state (across letters, numbers, and symbols pages)
        // turns Return into iOS's 确认 key: commit only the typed letters with no
        // candidate, no editor action, and no newline, staying on the current page.
        if (inChineseInputState && committedPinyin) {
            suggestions.refresh()
            return
        }
        clearTypingAidTransients()
        if (allowsTypingAidsNow()) {
            val expanded = expandTextReplacement()
            if (!expanded && currentSettings.autoCorrectionEnabled) {
                applyAutoCorrection(appendSpace = false)
            }
        }
        clearTypingAidTransients()
        inputController.performReturn(editorInfo)
        suggestions.refresh()
    }

    override fun onLanguageSwitch() {
        if (::suggestions.isInitialized) suggestions.clearInlinePrediction()
        modeManager.onLanguageSwitch()
    }

    override fun onEmojiMenuSelected() {
        // The emoji page has no composing/candidate UI; follow the 确认 rule.
        finishComposingForOverlay()
        capsuleInsets.hide()
        keyboardView.showEmojiPage()
        emoji.ensureLoaded { data -> applyEmojiData(data) }
    }

    private fun applyEmojiData(data: EmojiData) {
        emojiSearchEntries = data.search
        keyboardView.setEmojiData(data)
        if (::suggestions.isInitialized && keyboardShown) {
            suggestions.refresh(refreshAutoCaps = false)
        }
    }

    override fun onKeyboardSettingsMenuSelected() {
        finishComposingForOverlay()
        capsuleInsets.hide()
        startActivity(
            Intent(this, KeyboardSettingsActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }

    override fun onOneHandedMenuSelected() {
        if (!::keyboardView.isInitialized) return
        val next = currentSettings.oneHandedMode.next()
        settingsStore.saveOneHandedMode(next)
        keyboardView.showToast(
            getString(
                when (next) {
                    OneHandedMode.OFF -> R.string.one_handed_off
                    OneHandedMode.LEFT -> R.string.one_handed_left
                    OneHandedMode.RIGHT -> R.string.one_handed_right
                },
            ),
        )
    }

    override fun onKeyboardMenuSelected() {
        if (!::keyboardView.isInitialized) return
        val modes = buildList {
            add(InputMode.ENGLISH)
            currentSettings.activeChineseMode?.let { add(it) }
        }
        keyboardView.showGlobeChoicePopup(
            labels = modes.map { mode ->
                getString(
                    when (mode) {
                        InputMode.ENGLISH -> R.string.english_keyboard_title
                        InputMode.CHINESE_PINYIN -> R.string.chinese_qwerty_keyboard_title
                        InputMode.CHINESE_T9 -> R.string.chinese_t9_keyboard_title
                    },
                )
            },
            selected = modes.indexOf(inputMode).coerceAtLeast(0),
        ) { index ->
            modes.getOrNull(index)?.let { modeManager.selectInputMode(it) }
        }
    }

    override fun onDictationMenuSelected() {
        spaceDictationHeld = true
        if (dictationActive) return
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            DictationPermissionBridge.pending = { granted ->
                handler.post {
                    if (granted && spaceDictationHeld) {
                        startDictation()
                    } else if (!granted) {
                        showDictationToast(
                            KeyboardStrings.dictationNeedPermission(chinese = inputMode.isChinese),
                        )
                    }
                }
            }
            startActivity(
                Intent(this, DictationPermissionActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
            return
        }
        startDictation()
    }

    override fun onSpaceDictationReleased() {
        if (!spaceDictationHeld) return
        spaceDictationHeld = false
        if (dictationActive) speechRecognizer?.stopListening()
    }

    private fun startDictation() {
        if (!spaceDictationHeld) return
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            spaceDictationHeld = false
            showDictationToast(KeyboardStrings.dictationUnavailable(chinese = inputMode.isChinese))
            return
        }
        speechRecognizer?.cancel()
        cleanupDictation()
        val recognizer = SpeechRecognizer.createSpeechRecognizer(this)
        speechRecognizer = recognizer
        recognizer.setRecognitionListener(
            object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) = Unit
                override fun onBeginningOfSpeech() = Unit
                override fun onRmsChanged(rmsdB: Float) {
                    if (rmsdB > 2f) armDictationSilenceTimer()
                }
                override fun onBufferReceived(buffer: ByteArray?) = Unit
                override fun onEndOfSpeech() = Unit
                override fun onPartialResults(partialResults: Bundle?) = Unit
                override fun onEvent(eventType: Int, params: Bundle?) = Unit

                override fun onResults(results: Bundle?) {
                    val text = results
                        ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()
                        ?.trim()
                        .orEmpty()
                    val wasActive = dictationActive
                    cleanupDictation()
                    spaceDictationHeld = false
                    val processed = DictationCommandProcessor.process(
                        raw = text,
                        chinese = inputMode.isChinese,
                        autoPunctuation = true,
                    )
                    if (wasActive && processed.text.isNotEmpty()) {
                        inputController.commit(processed.text)
                        suggestions.refresh()
                    }
                }

                override fun onError(error: Int) {
                    val noSpeech = error == SpeechRecognizer.ERROR_NO_MATCH ||
                        error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT
                    cleanupDictation()
                    spaceDictationHeld = false
                    showDictationToast(
                        if (noSpeech) {
                            KeyboardStrings.dictationNoSpeech(chinese = inputMode.isChinese)
                        } else {
                            KeyboardStrings.dictationFailed(chinese = inputMode.isChinese)
                        },
                    )
                }
            },
        )
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(
                RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                RecognizerIntent.LANGUAGE_MODEL_FREE_FORM,
            )
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(
                RecognizerIntent.EXTRA_LANGUAGE,
                if (inputMode.isChinese) {
                    Locale.SIMPLIFIED_CHINESE.toLanguageTag()
                } else {
                    Locale.US.toLanguageTag()
                },
            )
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, packageName)
        }
        dictationActive = true
        recognizer.startListening(intent)
        armDictationSilenceTimer()
        showDictationToast(KeyboardStrings.dictationListening(chinese = inputMode.isChinese))
    }

    private fun cancelDictation() {
        speechRecognizer?.cancel()
        cleanupDictation()
        spaceDictationHeld = false
    }

    private fun armDictationSilenceTimer() {
        dictationSilenceTimer?.let(handler::removeCallbacks)
        val runnable = Runnable {
            dictationSilenceTimer = null
            if (dictationActive) speechRecognizer?.stopListening()
        }
        dictationSilenceTimer = runnable
        handler.postDelayed(runnable, DICTATION_SILENCE_STOP_MS)
    }

    private fun cleanupDictation() {
        dictationSilenceTimer?.let(handler::removeCallbacks)
        dictationSilenceTimer = null
        speechRecognizer?.setRecognitionListener(null)
        speechRecognizer?.destroy()
        speechRecognizer = null
        dictationActive = false
    }

    private fun showDictationToast(message: String) {
        if (::keyboardView.isInitialized) keyboardView.showToast(message)
    }

    private fun computeWordCorrections(raw: String): List<String> {
        val hover = inputSession?.currentChineseTapHints().orEmpty()
        return wordPinyinCorrectionPlanner.correct(
            raw = raw,
            tapHints = hover,
            lookup = { query ->
                buildList {
                    mixedPredictionEngine
                        ?.lookup(MixedLanguage.CHINESE_PINYIN, query)
                        ?.let(::add)
                    correctionExtraLexicon?.lookup(query)?.let(::addAll)
                }
            },
            limit = 2,
        ).map { it.word }
    }

    private fun ensureMixedPredictionLoaded() {
        val needsCorrectionLexicon = currentSettings.pinyinCorrectionEnabled &&
            inputMode == InputMode.CHINESE_PINYIN
        if (currentSettings.mixedPredictionLanguages.isEmpty() && !needsCorrectionLexicon) return
        if (!::mixedPrediction.isInitialized) return
        if (::correctionExtra.isInitialized && correctionExtraLexicon == null) {
            correctionExtra.ensureLoaded { lexicon ->
                correctionExtraLexicon = lexicon
                wordCorrectionRaw = null
                wordCorrectionWords = emptyList()
                chineseWordCorrections = emptyList()
                if (::suggestions.isInitialized && keyboardShown) {
                    suggestions.refresh(refreshAutoCaps = false)
                }
            }
        }
        mixedPrediction.ensureLoaded { engine ->
            mixedPredictionEngine = engine
            if (::suggestions.isInitialized && keyboardShown) {
                suggestions.refresh(refreshAutoCaps = false)
            }
        }
    }

    override fun onClipboardMenuSelected() {
        // The clipboard page has no composing UI; follow the 确认 rule.
        finishComposingForOverlay()
        capsuleInsets.hide()
        clipboard.syncEntriesToView()
        keyboardView.showClipboardPage()
    }

    override fun onHideKeyboardMenuSelected() {
        finishComposingForOverlay()
        capsuleInsets.hide()
        requestHideSelf(0)
    }

    override fun onEmoji(text: String) {
        clearTypingAidTransients()
        chineseLearning.reset()
        if (allowsPersonalizedLearning()) {
            emojiHistory.record(text)
            keyboardView.setEmojiHistory(emojiHistory.sorted())
        }
        inputController.commit(text)
    }

    override fun onEmojiPageClosed() {
        suggestions.refresh()
        capsuleInsets.syncVisibility(
            if (::keyboardView.isInitialized) keyboardView else null,
            animate = true,
        )
    }

    override fun onClipboardEntry(text: String) {
        chineseLearning.reset()
        clearTypingAidTransients()
        clipboard.consumePendingCapsuleIfMatches(text)
        // The page stays open so several records can be inserted in a row.
        inputController.commit(text)
    }

    override fun onClipboardClear(tab: ClipboardTab) {
        clipboard.clearTab(tab)
    }

    override fun onClipboardDelete(tab: ClipboardTab, text: String) {
        clipboard.deleteItem(tab, text)
    }

    override fun onClipboardFavorite(text: String) {
        clipboard.addFavorite(text)
    }

    override fun onClipboardUnfavorite(text: String) {
        clipboard.removeFavorite(text)
    }

    override fun onClipboardMoveFavorite(text: String, delta: Int) {
        clipboard.moveFavorite(text, delta)
    }

    override fun onClipboardPageClosed() {
        suggestions.refresh()
        capsuleInsets.syncVisibility(
            if (::keyboardView.isInitialized) keyboardView else null,
            animate = true,
        )
    }

    private fun onClipboardCapsulePaste(text: String) {
        clipboard.consumePendingCapsule()
        capsuleInsets.hide()
        clearTypingAidTransients()
        finishTransientInput(
            chineseCommit = ChineseCommit.PENDING_CANDIDATE,
            resetLearning = true,
        )
        inputController.commit(text)
        suggestions.refresh()
    }

    private fun onClipboardCapsuleDismiss() {
        clipboard.consumePendingCapsule()
        capsuleInsets.hide()
    }

    override fun onKaomoji() {
        if (!inputMode.isChinese || !chineseEligible()) return
        // Entering the picker follows the punctuation jump rule: commit the
        // first candidate if composing, with no editor action or newline.
        finishTransientInput(exitKaomoji = false, chineseCommit = ChineseCommit.PENDING_CANDIDATE)
        val list = kaomojiList()
        if (list.isEmpty()) return
        keyboardView.setKaomojiCandidates(list)
        suggestions.refresh()
    }

    override fun onKaomojiSelected(text: String) {
        chineseLearning.reset()
        clearTypingAidTransients()
        if (allowsPersonalizedLearning() && ::kaomojiHistory.isInitialized) {
            kaomojiHistory.record(text)
        }
        inputController.commit(text)
        keyboardView.exitKaomoji(notify = false)
        suggestions.refresh()
    }

    override fun onKaomojiClosed() {
        suggestions.refresh()
    }

    override fun onMoveCursor(direction: Int) {
        clearTypingAidTransients()
        val committedPinyin = finishTransientInput(
            chineseCommit = ChineseCommit.TYPED_LETTERS,
            resetLearning = true,
        )
        val moved = inputController.moveCursor(direction, editorInfo)
        if (committedPinyin || moved) {
            suggestions.refresh()
        }
    }

    override fun onTrackpadEnded() {
        if (destroyed || !keyboardShown) return
        suggestions.refresh()
    }

    override fun onTrackpadSelectionBegan() {
        inputController.beginSelection()
    }

    override fun onTrackpadSelectionMoved(direction: Int) {
        inputController.moveSelection(direction)
    }

    override fun onTrackpadSelectionEnded() {
        inputController.endSelection()
    }

    override fun onSuggestion(index: Int) {
        if (inputMode != InputMode.ENGLISH) return
        if (::suggestions.isInitialized) {
            val annotated = suggestions.takeAnnotationSuggestion(index)
            if (annotated != null) {
                suggestions.clearAnnotation()
                inputController.commitSuggestion(annotated)
                suggestions.refresh()
                return
            }
        }
        val session = inputSession ?: return
        if (::suggestions.isInitialized) suggestions.clearInlinePrediction()
        val suggestion = session.takeSuggestion(index) ?: return
        inputController.commitSuggestion(suggestion)
        suggestion.learnWord?.let { session.recordCommitted(it, suggestion.previousWord) }
        suggestions.refresh()
    }

    override fun onCandidate(index: Int) {
        // Secondary English words are appended after the Rime candidate list.
        // They replace the current pinyin composition instead of selecting a
        // Chinese candidate.
        val composing = inputSession?.chineseComposing
        val primaryCount = composing?.candidates?.size ?: 0
        val correctionCount = chineseWordCorrections.size
        val primaryAndCorrectionCount = correctionCount + primaryCount
        if (correctionCount > 0 && index < correctionCount) {
            val word = chineseWordCorrections[index]
            if (chineseInput.commitReplacement(word, appendSpace = false)) {
                wordCorrectionRaw = null
                wordCorrectionWords = emptyList()
                pendingWordCorrectionRaw = null
                chineseWordCorrections = emptyList()
                suggestions.refresh()
            }
            return
        }
        if (composing != null && index >= primaryAndCorrectionCount) {
            val word = chineseSecondaryEnglish.getOrNull(index - primaryAndCorrectionCount) ?: return
            if (chineseInput.commitEnglishReplacement(word)) {
                chineseSecondaryEnglish = emptyList()
                suggestions.refresh()
            }
            return
        }
        chineseSecondaryEnglish = emptyList()
        // Clear editor-observed composing flag before prefix commit so any
        // transient candidatesStart = -1 callback on non-batching editors
        // cannot wipe the remaining composition.
        composingSpan.reset()
        if (!chineseInput.selectCandidate(index - correctionCount)) return
        suggestions.refresh()
    }

    override fun onChinesePredictionSelected(text: String) {
        if (!inputMode.isChinese) return
        finishTransientInput()
        val learningAllowed = allowsPersonalizedLearning()
        val before = if (learningAllowed) {
            currentInputConnection?.getTextBeforeCursor(
                ChinesePredictor.CONTEXT_CHARS,
                0,
            )
        } else {
            null
        }
        inputController.commit(text)
        chineseLearning.onChineseCommitted(
            committed = text,
            contextBeforeWord = before,
            fromPrediction = true,
            learningAllowed = learningAllowed,
        )
        suggestions.refresh()
    }

    override fun onPlaneChanged() {
        if (inputMode.isChinese) {
            suggestions.refresh(refreshAutoCaps = false)
        }
    }

    override fun onShiftStateChanged() {
        suggestions.refresh(refreshAutoCaps = false)
    }

    private fun createModeManagerHost(): InputModeManager.Host =
        object : InputModeManager.Host {
            override fun currentEditorInfo(): EditorInfo? = editorInfo

            override fun applySettingsToView(settings: KeyboardSettings) {
                if (::keyboardView.isInitialized) {
                    keyboardView.setSettings(settings)
                }
                if (::settingsStore.isInitialized) {
                    textReplacementEngine =
                        TextReplacementEngine(settingsStore.loadTextReplacements())
                }
                if (::keyboardView.isInitialized) {
                    (keyboardView.parent as? ImeContainerLayout)?.setOneHandedMode(settings.oneHandedMode)
                }
                updateTypingAidGates()
                if (settings.mixedPredictionLanguages != appliedMixedLanguages) {
                    appliedMixedLanguages = settings.mixedPredictionLanguages
                    if (settings.mixedPredictionLanguages.isNotEmpty()) ensureMixedPredictionLoaded()
                    if (::suggestions.isInitialized && keyboardShown) {
                        suggestions.refresh(refreshAutoCaps = false)
                    }
                }
                val fuzzyChanged = appliedFuzzyPinyin != null &&
                    appliedFuzzyPinyin != settings.fuzzyPinyinEnabled
                appliedFuzzyPinyin = settings.fuzzyPinyinEnabled
                val correctionChanged = appliedPinyinCorrection != null &&
                    appliedPinyinCorrection != settings.pinyinCorrectionEnabled
                appliedPinyinCorrection = settings.pinyinCorrectionEnabled
                val activeSchemaAffected = fuzzyChanged || (correctionChanged && !inputMode.isT9)
                if (activeSchemaAffected && ::chineseInput.isInitialized && chineseInput.isComposing) {
                    finishTransientInput(chineseCommit = ChineseCommit.TYPED_LETTERS)
                }
                inputSession?.let { session ->
                    val targetSchema = if (inputMode.isChinese) inputMode.chineseSchema else session.chineseSchema
                    session.configureChinese(
                        targetSchema,
                        settings.fuzzyPinyinEnabled,
                        settings.pinyinCorrectionEnabled,
                    )
                }
                if (activeSchemaAffected && keyboardShown && inputMode.isChinese) {
                    suggestions.refresh(refreshAutoCaps = false)
                }
                if (::clipboard.isInitialized) {
                    clipboard.onCapsuleSettingChanged(settings.clipboardCapsuleEnabled)
                }
                capsuleInsets.onSettingChanged(settings.clipboardCapsuleEnabled)
                ensureMixedPredictionLoaded()
                if (::suggestions.isInitialized && keyboardShown && !inputMode.isChinese) {
                    suggestions.refresh(refreshAutoCaps = true)
                }
            }

            override fun onChineseEnabledTurnedOn() {
                if (::rime.isInitialized) rime.ensureAssets()
            }

            override fun onModeResolvedSilently(mode: InputMode) {
                if (mode.isChinese) {
                    inputSession?.setChineseSchema(mode.chineseSchema)
                }
            }

            override fun onBeforeModeSwitch() {
                // Same rule as Return: typed letters go to the editor,
                // unselected candidate is discarded.
                finishTransientInput(
                    chineseCommit = if (::chineseInput.isInitialized) {
                        ChineseCommit.TYPED_LETTERS
                    } else {
                        ChineseCommit.NONE
                    },
                    resetLearning = true,
                )
                if (::chineseInput.isInitialized) {
                    chineseInput.reset()
                }
            }

            override fun onAfterModeSwitch(mode: InputMode, refreshSuggestions: Boolean) {
                inputSession?.clearTransientSuggestions()
                glideUndoCodePoints = 0
                if (::keyboardView.isInitialized) {
                    keyboardView.setInputMode(mode)
                }
                updateTypingAidGates()
                if (mode.isChinese) {
                    inputSession?.configureChinese(
                        mode.chineseSchema,
                        currentSettings.fuzzyPinyinEnabled,
                        currentSettings.pinyinCorrectionEnabled,
                    )
                    if (::rime.isInitialized) {
                        rime.clearError()
                        rime.prepare(
                            mode.chineseSchema,
                            currentSettings.fuzzyPinyinEnabled,
                            currentSettings.pinyinCorrectionEnabled,
                        )
                    }
                    ensureChinesePredictor()
                    ensureMixedPredictionLoaded()
                }
                if (refreshSuggestions && ::suggestions.isInitialized && ::keyboardView.isInitialized) {
                    suggestions.refresh()
                }
            }
        }

    private fun createUserDataBridgeHost(): UserDataServiceBridge.Host =
        object : UserDataServiceBridge.Host {
            override val isDestroyed: Boolean get() = destroyed
            override val isKeyboardShown: Boolean get() = keyboardShown
            override val inputMode: InputMode get() = this@DeepKeyService.inputMode
            override val fuzzyPinyinEnabled: Boolean get() = currentSettings.fuzzyPinyinEnabled
            override val pinyinCorrectionEnabled: Boolean get() = currentSettings.pinyinCorrectionEnabled

            override fun prepareChineseEngineReset() {
                chineseLearning.reset()
                chineseInput.commitTypedLetters()
                chineseInput.reset()
                composingSpan.reset()
                rime.cancelPending()
                inputSession?.replaceChineseEngine(PendingChineseEngine(inputMode.chineseSchema))
                suggestions.refresh(refreshAutoCaps = false)
            }

            override fun refreshSuggestions() {
                suggestions.refresh(refreshAutoCaps = false)
            }

            override fun clearEmojiHistoryInView() {
                if (::keyboardView.isInitialized) {
                    keyboardView.setEmojiHistory(emptyList())
                }
            }

            override fun refreshKaomojiIfActive() {
                this@DeepKeyService.refreshKaomojiIfActive()
            }
        }

    private fun createT9PunctCyclerHost(): T9PunctuationCycler.Host =
        object : T9PunctuationCycler.Host {
            override fun scheduleTimeout(delayMs: Long, action: () -> Unit) {
                cancelTimeout()
                val runnable = Runnable {
                    t9PunctTimeout = null
                    action()
                    if (!destroyed && keyboardShown && ::suggestions.isInitialized) {
                        suggestions.refresh(refreshAutoCaps = false)
                    }
                }
                t9PunctTimeout = runnable
                handler.postDelayed(runnable, delayMs)
            }

            override fun cancelTimeout() {
                t9PunctTimeout?.let(handler::removeCallbacks)
                t9PunctTimeout = null
            }

            override fun setComposingPunctuation(text: String) {
                inputController.setComposingText(text)
            }

            override fun commitReplacement(text: String) {
                composingSpan.reset()
                inputController.commit(text)
            }

            override fun finishComposingPunctuation() {
                composingSpan.reset()
                inputController.finishComposing()
            }

            override fun clearComposingPunctuation() {
                composingSpan.reset()
                inputController.clearComposing()
            }

            override fun onStateChanged(activeKeyId: String?, stripCandidates: List<String>?) {
                if (::keyboardView.isInitialized) {
                    keyboardView.setT9PunctuationState(activeKeyId, stripCandidates)
                }
            }
        }

    private fun refreshKaomojiIfActive() {
        if (::keyboardView.isInitialized && keyboardView.isKaomojiActive) {
            val list = kaomojiList()
            if (list.isNotEmpty()) keyboardView.setKaomojiCandidates(list)
        }
    }

    private fun ensureChinesePredictor() {
        if (destroyed || chinesePredictor != null) return
        chinesePrediction.ensureLoaded { predictor ->
            if (destroyed) return@ensureLoaded
            chinesePredictor = predictor
            if (inputMode.isChinese && keyboardShown) {
                suggestions.refresh(refreshAutoCaps = false)
            }
        }
    }

    private fun ensurePredictor() {
        val session = inputSession ?: return
        if (destroyed || session.hasEnglishPredictor) return
        prediction.ensureLoaded { predictor ->
            if (destroyed || !predictor.isReady) return@ensureLoaded
            val currentSession = inputSession ?: return@ensureLoaded
            currentSession.setPredictor(predictor)
            editorInfo?.let(currentSession::updateEditorPolicy)
            if (keyboardShown) {
                suggestions.refresh(refreshAutoCaps = false)
            }
        }
    }

    private fun rimeErrorText(error: RimeAssets.Error): String = when (error) {
        RimeAssets.Error.NO_SPACE -> KeyboardStrings.rimeNoSpace(RimeAssets.requiredSpaceMb(this))
        RimeAssets.Error.UNSUPPORTED -> KeyboardStrings.RIME_UNSUPPORTED
        RimeAssets.Error.VERSION_MISMATCH -> KeyboardStrings.RIME_VERSION_MISMATCH
        RimeAssets.Error.EXTRACT_FAILED -> KeyboardStrings.RIME_EXTRACT_FAILED
    }

    private fun backgroundExecutor(): ExecutorService {
        background?.let { return it }
        return ThreadPoolExecutor(
            1,
            1,
            30L,
            TimeUnit.SECONDS,
            LinkedBlockingQueue(),
        ) { runnable ->
            Thread(runnable, "engine-loader").apply { isDaemon = true }
        }.apply {
            allowCoreThreadTimeOut(true)
        }.also { background = it }
    }

    private fun appVersionName(): String =
        StoragePaths.appVersionName(this, fallback = "0")

    private fun chineseEligible(): Boolean =
        editorProfile?.allowsChinese == true

    private fun allowsPersonalizedLearning(): Boolean =
        editorProfile?.allowsPersonalizedLearning == true

    private fun kaomojiList(): List<String> {
        val catalog = kaomoji ?: KaomojiRepository.load(this).also { loaded ->
            if (loaded.isNotEmpty()) kaomoji = loaded
        }
        return if (::kaomojiHistory.isInitialized) {
            kaomojiHistory.orderCatalog(catalog)
        } else {
            catalog
        }
    }

    private companion object {
        private const val WORD_CORRECTION_DEBOUNCE_MS = 90L
        /** Text Replacement shortcuts are at most 32 code points; keep a safe tail window. */
        const val TEXT_REPLACEMENT_CONTEXT = 128
        const val GLIDE_RESULT_LIMIT = 3
        /** Window during which selection callbacks belong to our own commit. */
        const val TRANSIENT_SELECTION_GUARD_MS = 250L
        /** Stop listening after this much silence when the recognizer keeps going. */
        const val DICTATION_SILENCE_STOP_MS = 30_000L
    }
}
