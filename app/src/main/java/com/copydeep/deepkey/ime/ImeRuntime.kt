package com.copydeep.deepkey.ime

import android.inputmethodservice.InputMethodService
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import com.copydeep.deepkey.core.model.ClipboardTab
import com.copydeep.deepkey.core.model.EmojiData
import com.copydeep.deepkey.core.model.FullPageId
import com.copydeep.deepkey.core.model.KeyboardCapabilities
import com.copydeep.deepkey.core.model.KeyboardPackId
import com.copydeep.deepkey.core.model.ShiftState
import com.copydeep.deepkey.core.spi.KeyboardFieldConfig
import com.copydeep.deepkey.core.spi.MainScheduler
import com.copydeep.deepkey.core.spi.PackInputDriver
import com.copydeep.deepkey.core.spi.PackSurfaceState
import com.copydeep.deepkey.ime.chinese.ChineseDriverHost
import com.copydeep.deepkey.ime.chinese.PendingChineseEngine
import com.copydeep.deepkey.ime.clipboard.ClipboardCoordinator
import com.copydeep.deepkey.ime.emoji.EmojiHistoryStore
import com.copydeep.deepkey.ime.kaomoji.KaomojiHistoryStore
import com.copydeep.deepkey.ime.phrase.CustomPhraseStore
import com.copydeep.deepkey.ime.prediction.EnglishPredictor
import com.copydeep.deepkey.ime.prediction.FileUserHistory
import com.copydeep.deepkey.ime.prediction.Suggestion
import com.copydeep.deepkey.keyboard.KeyboardUiState
import com.copydeep.deepkey.keyboard.KeyboardView
import com.copydeep.deepkey.keyboard.clipboard.CapsuleInsetsCoordinator
import com.copydeep.deepkey.keyboard.clipboard.ClipboardCapsuleView
import com.copydeep.deepkey.keyboard.clipboard.ImeContainerLayout
import com.copydeep.deepkey.keyboard.pack.HostKeyboardPackRegistry
import com.copydeep.deepkey.keyboard.style.KeyboardSettings
import com.copydeep.deepkey.keyboard.theme.KeyboardTheme
import com.copydeep.deepkey.keyboard.tuning.KeyboardTuning
import com.copydeep.deepkey.packs.enqwerty.EnInputDriver
import com.copydeep.deepkey.packs.zhqwerty.ZhQwertyInputDriver
import com.copydeep.deepkey.packs.zht9.ZhT9InputDriver

/**
 * Pure Composition Root for [DeepKeyService]: wires engines, stores, pack
 * drivers, and dedicated coordinators ([ImeLifecycleCoordinator],
 * [ImeEventRouter], [ImeResourceCoordinator]) in topological order once per
 * service lifetime with zero `lateinit var` and zero pack-specific UI logic.
 */
internal class ImeRuntime(
    private val service: InputMethodService,
    private val tuning: KeyboardTuning = KeyboardTuning.Default,
    private val packRegistry: HostKeyboardPackRegistry = DefaultKeyboardPacks.registry(),
) {
    val handler = Handler(Looper.getMainLooper())
    private val mainScheduler = HandlerMainScheduler(handler)
    val inputController = InputController(service)

    var currentView: KeyboardView? = null
        private set

    @Volatile
    var destroyed: Boolean = false
        private set

    private var inputSession: InputSession? = null
    private var appliedFuzzyPinyin: Boolean? = null
    private var appliedPinyinCorrection: Boolean? = null
    private var appliedMixedEnglish: Boolean? = null

    val lifecycle: ImeLifecycleCoordinator = ImeLifecycleCoordinator(
        host = createLifecycleHost(),
        scheduler = mainScheduler,
        settleMs = tuning.input.configurationSettleMs,
    )

    private val composingSpan: ComposingSpanTracker get() = lifecycle.composingSpan
    private val editorContext: EditorContext? get() = lifecycle.editorContext
    private val editorInfo: EditorInfo? get() = editorContext?.info
    private val keyboardShown: Boolean get() = lifecycle.keyboardShown

    val activePackId: KeyboardPackId get() = modeManager.activePackId
    val activeCapabilities: KeyboardCapabilities get() = modeManager.activeCapabilities
    val currentSettings: KeyboardSettings get() = modeManager.currentSettings

    val capsuleInsets = CapsuleInsetsCoordinator(
        isDestroyed = { destroyed },
        isKeyboardShown = { keyboardShown },
        isCapsuleSettingEnabled = { currentSettings.clipboardCapsuleEnabled },
        isEditorCapsuleAllowed = {
            editorContext?.fieldConfig?.allowsClipboardCapsule ?: true
        },
        pendingCapsuleText = { clipboard.pendingCapsuleText() },
        consumePendingCapsule = { clipboard.consumePendingCapsule() },
    )

    val modeManager: InputModeManager = InputModeManager(
        settingsStore = KeyboardSettingsStore(service),
        inputModeStore = InputModeStore(service),
        host = createModeManagerHost(),
        registry = packRegistry.coreRegistry,
        settingsScheduler = mainScheduler,
    )

    val chineseInput: ChineseInputController = ChineseInputController(
        editor = inputController,
        onClearCandidates = { currentView?.setChineseCandidates(emptyList()) },
        sessionProvider = { inputSession },
        scheduler = mainScheduler,
        settleMs = tuning.input.configurationSettleMs,
        isChineseMode = { activeCapabilities.usesComposingEngine },
        canCompose = { chineseEligible() },
        textBeforeCursor = inputController::textBeforeCursor,
        onComposingSpanEnded = composingSpan::reset,
    )

    val suggestions: SuggestionCoordinator = SuggestionCoordinator(
        viewProvider = { currentView },
        sessionProvider = { inputSession },
        editorContextProvider = { editorContext },
        capabilitiesProvider = { activeCapabilities },
        connectionProvider = { service.currentInputConnection },
        inputTuning = tuning.input,
        chinesePredictorProvider = { resources.chinesePredictor },
        onComposingStateSynced = { state -> activeDriver().onComposingStateChanged(state) },
        onFullRefreshCompleted = inputController::armCommitSelectionEcho,
    )

    val englishHistory: FileUserHistory = FileUserHistory.loadAsync(
        file = StoragePaths.predictionHistoryFile(service),
        executor = HistorySaveScheduler::execute,
        onLoaded = {
            handler.post {
                if (!destroyed && keyboardShown && inputSession != null && !activeCapabilities.usesComposingEngine) {
                    suggestions.refresh(refreshAutoCaps = false)
                }
            }
        },
    )

    val emojiHistory: EmojiHistoryStore = EmojiHistoryStore.loadAsync(
        file = StoragePaths.emojiHistoryFile(service),
        executor = HistorySaveScheduler::execute,
        onLoaded = {
            handler.post {
                if (!destroyed) currentView?.setEmojiHistory(emojiHistory.sorted())
            }
        },
    )

    val kaomojiHistory: KaomojiHistoryStore = KaomojiHistoryStore.loadAsync(
        file = StoragePaths.kaomojiHistoryFile(service),
        executor = HistorySaveScheduler::execute,
        onLoaded = {
            handler.post {
                if (!destroyed) resources.refreshKaomojiIfActive()
            }
        },
    )

    private val customPhrases: CustomPhraseStore = CustomPhraseStore.shared(service)

    private val customPhraseListener = CustomPhraseStore.Listener { index ->
        if (!destroyed) {
            inputSession?.setCustomPhrases(index)
            if (keyboardShown) {
                suggestions.refresh(refreshAutoCaps = false)
            }
        }
    }

    val clipboard: ClipboardCoordinator = ClipboardCoordinator(
        context = service,
        handler = handler,
        ioExecutor = HistorySaveScheduler::execute,
        viewProvider = { currentView },
        isKeyboardShown = { keyboardShown },
        isCapsuleEnabled = { currentSettings.clipboardCapsuleEnabled },
        onNewClip = { text -> capsuleInsets.onNewClip(text, currentView) },
        onCapsuleInvalidated = capsuleInsets::hide,
    )

    val rime: RimeController = RimeController(
        context = service,
        handler = handler,
        appVersionName = { StoragePaths.appVersionName(service, fallback = "0") },
        isActive = { !destroyed },
        onAsyncStateUpdated = { state ->
            if (!destroyed && keyboardShown && activeCapabilities.usesComposingEngine && chineseInput.isComposing) {
                chineseInput.onAsyncComposingUpdated(state)
                suggestions.refresh(refreshAutoCaps = false)
            }
        },
        onReady = { engine ->
            val buffered = inputSession?.chineseComposing
            val targetSchema = if (activeCapabilities.usesComposingEngine) {
                activeCapabilities.chineseSchema
            } else {
                engine.schema
            }
            val schemaOk = engine.configure(
                targetSchema,
                currentSettings.fuzzyPinyinEnabled,
                currentSettings.pinyinCorrectionEnabled,
                currentSettings.mixedEnglishEnabled,
            )
            inputSession?.replaceChineseEngine(engine)
            if (schemaOk) {
                chineseInput.onEngineReady(
                    bufferedPinyin = buffered?.rawBuffer,
                    lockedPinyin = buffered?.lockedPinyin,
                    bufferedText = buffered?.text,
                    bufferedCaretIndex = buffered?.caretIndex,
                )
            } else {
                composingSpan.reset()
                if (buffered != null) inputController.finishComposing()
                chineseInput.reset()
            }
            if (keyboardShown) suggestions.refresh(refreshAutoCaps = false)
        },
        onError = { error ->
            val view = currentView
            if (!destroyed && keyboardShown && activeCapabilities.usesComposingEngine && view != null) {
                view.showToast(resources.rimeErrorText(error))
                true
            } else {
                false
            }
        },
        onRuntimeRevoked = {
            if (!destroyed) {
                chineseInput.commitTypedLetters()
                driversByPackId.values.forEach { it.onReset() }
                composingSpan.reset()
                inputSession?.replaceChineseEngine(PendingChineseEngine(activeCapabilities.chineseSchema))
                if (keyboardShown) {
                    suggestions.refresh(refreshAutoCaps = false)
                    if (currentSettings.chineseEnabled && activeCapabilities.usesComposingEngine) {
                        resources.prepareChineseResources()
                    }
                }
            }
        },
    )

    private val resources: ImeResourceCoordinator = ImeResourceCoordinator(
        context = service,
        handler = handler,
        englishHistory = englishHistory,
        kaomojiHistory = kaomojiHistory,
        rime = rime,
        host = createResourceHost(),
    )

    private val enDriver = EnInputDriver(createEnDriverHost())

    private val driversByPackId: Map<KeyboardPackId, PackInputDriver> = mapOf(
        KeyboardPackId.EN_QWERTY to enDriver,
        KeyboardPackId.ZH_QWERTY to ZhQwertyInputDriver(
            object : SharedChineseDriverSupport(), ZhQwertyInputDriver.Host {},
        ),
        KeyboardPackId.ZH_T9 to ZhT9InputDriver(
            object : SharedChineseDriverSupport(), ZhT9InputDriver.Host {
                override val scheduler: MainScheduler get() = mainScheduler
                override val punctCycleTimeoutMs: Long get() = tuning.gestures.t9PunctCycleTimeoutMs
                override fun setComposingText(text: String) = inputController.setComposingText(text)
                override fun finishComposing() = inputController.finishComposing()
                override fun clearComposing() = inputController.clearComposing()
                override fun onComposingSpanEnded() = composingSpan.reset()
                override fun updatePackState(state: PackSurfaceState) {
                    currentView?.updatePackState(state)
                }
                override fun setPackPunctuationStrip(
                    candidates: List<String>?,
                    statePayload: PackSurfaceState?,
                ) {
                    currentView?.setPackPunctuationStrip(candidates, statePayload)
                }
                override fun onPunctTimeoutConfirmed() {
                    if (!destroyed && keyboardShown) suggestions.refresh(refreshAutoCaps = false)
                }
            },
        ),
    )

    val eventRouter: ImeEventRouter = ImeEventRouter(createEventRouterHost())

    private val userDataBridge = UserDataServiceBridge(
        englishHistory = englishHistory,
        emojiHistory = emojiHistory,
        kaomojiHistory = kaomojiHistory,
        clipboard = clipboard,
        rime = rime,
        legacyChineseHistoryFile = StoragePaths.chinesePredictionHistoryFile(service),
        host = createUserDataBridgeHost(),
    )

    /** Activates listeners, creates the initial [InputSession], and warms up Chinese assets if enabled. */
    fun start() {
        modeManager.register()
        clipboard.attach()
        modeManager.syncFromStore(persistResolved = true, refreshView = false)
        // Scrub any legacy idle Chinese prediction history file left by earlier versions.
        val legacyChineseHistory = StoragePaths.chinesePredictionHistoryFile(service)
        HistorySaveScheduler.execute {
            StoragePaths.deleteFileAndTemp(legacyChineseHistory)
        }
        inputSession = InputSession(
            predictor = null,
            chinese = PendingChineseEngine(activeCapabilities.chineseSchema),
        ).apply {
            setCustomPhrases(customPhrases.currentIndex)
        }
        customPhrases.addListener(customPhraseListener)
        customPhrases.ensureHydratedAsync { index ->
            if (!destroyed) {
                inputSession?.setCustomPhrases(index)
                if (keyboardShown) {
                    suggestions.refresh(refreshAutoCaps = false)
                }
            }
        }
        if (currentSettings.chineseEnabled) {
            rime.ensureAssets()
            if (activeCapabilities.usesComposingEngine) {
                resources.prepareChineseResources()
            }
        }
        UserDataManager.attach(userDataBridge)
    }

    /** Creates and attaches the [ImeContainerLayout] hosting [KeyboardView] and [ClipboardCapsuleView]. */
    fun createInputView(): View {
        modeManager.syncForViewCreation()
        val targetPackId = activePackId
        val view = KeyboardView(
            context = service,
            tuning = tuning,
            packRegistry = packRegistry,
            initialPackId = targetPackId,
            initialSettings = currentSettings,
            initialTheme = KeyboardTheme.from(service),
        ).apply {
            listener = eventRouter
            onBeforeShowToast = { capsuleInsets.onBeforeShowToast(isFullPageActive) }
            onMetricsUpdated = { capsuleInsets.updateLayout(this) }
            onExpandCandidatesRequested = {
                if (!destroyed && activeCapabilities.usesComposingEngine && chineseInput.expandCandidates()) {
                    this@ImeRuntime.suggestions.refresh(refreshAutoCaps = false)
                }
            }
        }
        currentView = view
        val capsuleView = ClipboardCapsuleView(service, tuning).apply {
            onPaste = eventRouter::onClipboardCapsulePaste
            onDismiss = eventRouter::onClipboardCapsuleDismiss
            onFeedback = { event -> view.feedback(event) }
            onTouchableBoundsChanged = capsuleInsets::requestRelayoutIfIdle
        }
        val container = ImeContainerLayout(service, view, capsuleView)
        capsuleInsets.attachViews(container, capsuleView)
        resources.ensurePredictor()
        view.setEmojiHistory(emojiHistory.sorted())
        if (currentSettings.chineseEnabled && activeCapabilities.usesComposingEngine) {
            resources.prepareChineseResources()
        }
        return container
    }

    fun computeInsets(outInsets: InputMethodService.Insets) {
        capsuleInsets.computeInsets(outInsets = outInsets, surface = currentView)
    }

    fun shouldSuppressFinishComposingForRotation(): Boolean =
        chineseInput.isPreservingAcrossRotation

    fun destroy() {
        destroyed = true
        customPhrases.removeListener(customPhraseListener)
        resources.destroy()
        modeManager.unregister()
        driversByPackId.values.forEach { it.onReset() }
        chineseInput.onDestroy()
        lifecycle.onDestroy()
        handler.removeCallbacksAndMessages(null)
        inputSession?.close()
        inputSession = null
        // Enqueue final async disk flushes on HistorySaveScheduler BEFORE
        // detaching from UserDataManager so any subsequent offline inspect on
        // the same single-thread scheduler observes the flushed state.
        englishHistory.close(async = true)
        emojiHistory.close(async = true)
        kaomojiHistory.close(async = true)
        clipboard.close(async = true)
        UserDataManager.detach(userDataBridge)
        rime.close()
        currentView = null
    }

    private fun activeDriver(): PackInputDriver =
        driversByPackId[activePackId] ?: enDriver

    private fun chineseEligible(): Boolean = editorContext?.profile?.allowsChinese == true

    private fun allowsPersonalizedLearning(): Boolean =
        editorContext?.profile?.allowsPersonalizedLearning == true

    private fun createEnDriverHost(): EnInputDriver.Host = object : EnInputDriver.Host {
        override val beforeContextChars: Int get() = tuning.input.beforeContextChars
        override fun session(): InputSession? = inputSession
        override fun isLearningAllowed(): Boolean = allowsPersonalizedLearning()
        override fun textBeforeCursor(maxChars: Int): CharSequence? =
            service.currentInputConnection?.getTextBeforeCursor(maxChars, 0)
        override fun commit(text: String) = inputController.commit(text)
        override fun commitSuggestion(suggestion: Suggestion) = inputController.commitSuggestion(suggestion)
        override fun delete(isRepeat: Boolean): Boolean = inputController.delete(editorInfo, isRepeat = isRepeat)
        override fun space() = inputController.space()
        override fun performReturn() = inputController.performReturn(editorInfo)
        override fun moveCursor(direction: Int): Boolean = inputController.moveCursor(direction, editorInfo)
        override fun onBeforeNonChineseInput() {
            eventRouter.finishTransientInput()
        }
        override fun refreshSuggestions(refreshAutoCaps: Boolean) {
            suggestions.refresh(refreshAutoCaps = refreshAutoCaps)
        }
    }

    private open inner class SharedChineseDriverSupport : ChineseDriverHost {
        override val chineseInput: ChineseInputController get() = this@ImeRuntime.chineseInput
        override fun canCompose(): Boolean = chineseEligible()
        override fun isLearningAllowed(): Boolean = allowsPersonalizedLearning()
        override fun commit(text: String) = inputController.commit(text)
        override fun delete(isRepeat: Boolean): Boolean = inputController.delete(editorInfo, isRepeat = isRepeat)
        override fun space() = inputController.space()
        override fun performReturn() = inputController.performReturn(editorInfo)
        override fun moveCursor(direction: Int): Boolean = inputController.moveCursor(direction, editorInfo)
        override fun exitKaomoji() = resources.exitKaomojiTransient()
        override fun openKaomojiStrip(): Boolean = resources.openKaomojiStripAsync()
        override fun recordKaomoji(text: String) = kaomojiHistory.record(text)
        override fun refreshSuggestions(refreshAutoCaps: Boolean) {
            suggestions.refresh(refreshAutoCaps = refreshAutoCaps)
        }
    }

    private fun createResourceHost(): ImeResourceCoordinator.Host = object : ImeResourceCoordinator.Host {
        override val isDestroyed: Boolean get() = destroyed
        override val isKeyboardShown: Boolean get() = keyboardShown
        override val isFullPageActive: Boolean get() = currentView?.isFullPageActive == true
        override val isKaomojiActive: Boolean get() = currentView?.isKaomojiActive == true
        override val isDriverComposing: Boolean get() = activeDriver().isComposing
        override val activeCapabilities: KeyboardCapabilities get() = this@ImeRuntime.activeCapabilities
        override val currentSettings: KeyboardSettings get() = this@ImeRuntime.currentSettings
        override val chineseEligible: Boolean get() = this@ImeRuntime.chineseEligible()

        override fun inputSession(): InputSession? = inputSession
        override fun hasAttachedView(): Boolean = currentView != null
        override fun onEnglishPredictorReady(predictor: EnglishPredictor) {
            val session = inputSession ?: return
            session.setPredictor(predictor)
            editorContext?.profile?.let(session::updateEditorPolicy)
            if (keyboardShown) suggestions.refresh(refreshAutoCaps = false)
        }
        override fun onChinesePredictorReady() {
            if (activeCapabilities.usesComposingEngine && keyboardShown) {
                suggestions.refresh(refreshAutoCaps = false)
            }
        }
        override fun onEmojiDataReady(data: EmojiData) {
            currentView?.setEmojiData(data)
        }
        override fun setKaomojiCandidates(items: List<String>) {
            currentView?.setKaomojiCandidates(items)
        }
        override fun exitKaomojiInView() {
            currentView?.exitKaomoji(notify = false)
        }
    }

    private fun createEventRouterHost(): ImeEventRouter.Host = object : ImeEventRouter.Host {
        override val isDestroyed: Boolean get() = destroyed
        override val isKeyboardShown: Boolean get() = keyboardShown

        override fun activeDriver(): PackInputDriver = this@ImeRuntime.activeDriver()
        override fun switchNextKeyboard() = modeManager.onLanguageSwitch()
        override fun hideCapsule() = capsuleInsets.hide()
        override fun syncCapsuleVisibility(animate: Boolean) =
            capsuleInsets.syncVisibility(currentView, animate = animate)
        override fun showFullPage(pageId: FullPageId) {
            when (pageId) {
                FullPageId.EMOJI -> currentView?.showEmojiPage()
                FullPageId.CLIPBOARD -> currentView?.showClipboardPage()
            }
        }
        override fun ensureEmojiDataLoaded() = resources.ensureEmojiDataLoaded()
        override fun syncClipboardEntriesToView() = clipboard.syncEntriesToView()
        override fun requestHideSelf() = service.requestHideSelf(0)
        override fun onEmojiSelected(text: String) {
            if (allowsPersonalizedLearning()) {
                emojiHistory.record(text)
                currentView?.setEmojiHistory(emojiHistory.sorted())
            }
            inputController.commit(text)
        }
        override fun onClipboardEntrySelected(text: String) {
            clipboard.consumePendingCapsuleIfMatches(text)
            inputController.commit(text)
        }
        override fun onClipboardClear(tab: ClipboardTab) = clipboard.clearTab(tab)
        override fun onClipboardDelete(tab: ClipboardTab, text: String) = clipboard.deleteItem(tab, text)
        override fun onClipboardFavorite(text: String) = clipboard.addFavorite(text)
        override fun onClipboardMoveFavorite(text: String, delta: Int) = clipboard.moveFavorite(text, delta)
        override fun consumePendingCapsule() = clipboard.consumePendingCapsule()
        override fun commitDirect(text: String) = inputController.commit(text)
        override fun invalidateKaomojiRequest() = resources.invalidateKaomojiRequest()
        override fun exitKaomojiTransient() = resources.exitKaomojiTransient()
        override fun refreshSuggestions() = suggestions.refresh()
    }

    private fun currentDisplayRotation(): Int {
        val decorDisplay = service.window?.window?.decorView?.display
        if (decorDisplay != null) return decorDisplay.rotation
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val display = runCatching { service.display }.getOrNull()
            if (display != null) return display.rotation
        }
        @Suppress("DEPRECATION")
        return service.getSystemService(WindowManager::class.java)?.defaultDisplay?.rotation ?: -1
    }

    private fun createLifecycleHost(): ImeLifecycleCoordinator.Host = object : ImeLifecycleCoordinator.Host {
        override val hasAttachedView: Boolean get() = currentView != null
        override val isDriverComposing: Boolean get() = activeDriver().isComposing
        override fun currentDisplayRotation(): Int = this@ImeRuntime.currentDisplayRotation()

        override fun onSelectionChanged(selStart: Int, selEnd: Int) =
            inputController.onSelectionChanged(selStart, selEnd)
        override fun onSelectionChanged(
            selStart: Int,
            selEnd: Int,
            candidatesStart: Int,
            candidatesEnd: Int,
        ) = inputController.onSelectionChanged(selStart, selEnd, candidatesStart, candidatesEnd)
        override fun resetSelection() = inputController.resetSelection()
        override fun consumeExpectedSelectionEcho(
            selStart: Int,
            selEnd: Int,
            candidatesStart: Int,
            candidatesEnd: Int,
        ): Boolean = inputController.consumeExpectedSelectionEcho(
            selStart,
            selEnd,
            candidatesStart,
            candidatesEnd,
        )
        override fun confirmAuxiliaryTransient() {
            activeDriver().onConfirmAuxiliaryTransient()
        }
        override fun resetAuxiliaryTransient() {
            activeDriver().onResetAuxiliaryTransient()
        }
        override fun syncModeAndSuggestionsForEditor(context: EditorContext) {
            inputController.clearExpectedSelectionEcho()
            modeManager.syncForEditor(context)
            suggestions.onEditorContextChanged(context)
        }
        override fun onChineseInputStartView(fieldKey: EditorFieldKey, restarting: Boolean) =
            chineseInput.onStartInputView(fieldKey, restarting)
        override fun prepareViewForEditor(fieldConfig: KeyboardFieldConfig) {
            val view = currentView ?: return
            resources.exitKaomojiTransient()
            view.theme = KeyboardTheme.from(service)
            view.onEditorField(fieldConfig)
        }
        override fun ensureInputResources() {
            resources.ensurePredictor()
            if (currentSettings.chineseEnabled && activeCapabilities.usesComposingEngine) {
                resources.prepareChineseResources()
            }
        }
        override fun syncClipboardEntriesToView() = clipboard.syncEntriesToView()
        override fun snapshotUiState(): KeyboardUiState? = currentView?.snapshotUiState()
        override fun restoreUiState(state: KeyboardUiState) {
            currentView?.restoreUiState(state)
        }
        override fun ensureEmojiDataLoaded() = resources.ensureEmojiDataLoaded()
        override fun refreshSuggestions() = suggestions.refresh()
        override fun refreshSuggestionsFromSelectionUpdate() =
            suggestions.refresh(fromSelectionUpdate = true)
        override fun restoreShift(state: ShiftState, manual: Boolean) {
            currentView?.restoreShift(state, manual)
        }
        override fun restoreKaomojiStripIfEligible() = resources.restoreKaomojiStripIfEligible()
        override fun syncClipboardFromSystemAndCapsule() {
            clipboard.syncFromSystem(fromListener = false)
            currentView?.let { capsuleInsets.syncVisibility(it, animate = false) }
        }
        override fun cancelExternalComposing() = cancelExternalComposing(finishEditorSpan = false)
        override fun cancelExternalComposing(finishEditorSpan: Boolean) {
            if (finishEditorSpan) inputController.finishComposing()
            activeDriver().onExternalComposingCancelled()
        }
        override fun onComposingSelectionUpdated(
            candidatesStart: Int,
            candidatesEnd: Int,
            selStart: Int,
            selEnd: Int,
        ): Boolean = chineseInput.onEditorSelectionInsideComposing(
            candidatesStart = candidatesStart,
            candidatesEnd = candidatesEnd,
            selStart = selStart,
            selEnd = selEnd,
        )
        override fun onChineseInputFinishView() = chineseInput.onFinishInputView()
        override fun teardownTransientViewUi() {
            capsuleInsets.hide()
            resources.invalidateKaomojiRequest()
            currentView?.let { view ->
                view.dismissToast()
                view.clearSpaceHint()
                view.exitKaomoji(notify = false)
                view.closeEmojiPage(notify = false)
                view.closeClipboardPage(notify = false)
                view.cancelTouch()
            }
        }
        override fun onChineseInputConfigurationChanged() = chineseInput.onConfigurationChanged()
        override fun refreshThemeAndCapsuleLayout() {
            val view = currentView ?: return
            view.theme = KeyboardTheme.from(service)
            capsuleInsets.updateLayout(view)
        }
        override fun onFinishInputCleanup() {
            resources.exitKaomojiTransient()
            activeDriver().onResetAuxiliaryTransient()
            chineseInput.onFinishInput()
        }
    }

    private fun createModeManagerHost(): InputModeManager.Host = object : InputModeManager.Host {
        override fun currentEditorContext(): EditorContext? = editorContext

        override fun applySettingsToView(settings: KeyboardSettings, commitTransient: Boolean) {
            currentView?.setSettings(settings)
            val fuzzyChanged = appliedFuzzyPinyin != null &&
                appliedFuzzyPinyin != settings.fuzzyPinyinEnabled
            appliedFuzzyPinyin = settings.fuzzyPinyinEnabled
            val correctionChanged = appliedPinyinCorrection != null &&
                appliedPinyinCorrection != settings.pinyinCorrectionEnabled
            appliedPinyinCorrection = settings.pinyinCorrectionEnabled
            val mixedEnglishChanged = appliedMixedEnglish != null &&
                appliedMixedEnglish != settings.mixedEnglishEnabled
            appliedMixedEnglish = settings.mixedEnglishEnabled
            val activeSchemaAffected = fuzzyChanged ||
                ((correctionChanged || mixedEnglishChanged) && activeCapabilities.supportsPinyinCorrection)
            if (activeSchemaAffected && chineseInput.isComposing) {
                if (commitTransient) {
                    eventRouter.finishTransientInput(chineseCommit = ImeEventRouter.ChineseCommit.TYPED_LETTERS)
                } else {
                    resources.exitKaomojiTransient()
                    activeDriver().onReset()
                }
            }
            inputSession?.let { session ->
                val targetSchema = if (activeCapabilities.usesComposingEngine) {
                    activeCapabilities.chineseSchema
                } else {
                    session.chineseSchema
                }
                session.configureChinese(
                    targetSchema,
                    settings.fuzzyPinyinEnabled,
                    settings.pinyinCorrectionEnabled,
                    settings.mixedEnglishEnabled,
                )
            }
            if (activeSchemaAffected && keyboardShown && activeCapabilities.usesComposingEngine) {
                suggestions.refresh(refreshAutoCaps = false)
            }
            clipboard.onCapsuleSettingChanged(settings.clipboardCapsuleEnabled)
            capsuleInsets.onSettingChanged(settings.clipboardCapsuleEnabled)
        }

        override fun onChineseEnabledTurnedOn() {
            rime.ensureAssets()
        }

        override fun onPackResolvedSilently(packId: KeyboardPackId) {
            val caps = modeManager.capabilitiesOf(packId)
            if (caps.usesComposingEngine) {
                inputSession?.setChineseSchema(caps.chineseSchema)
            }
        }

        override fun onBeforePackSwitch(commitTransient: Boolean) {
            if (commitTransient) {
                // Same rule as Return: typed letters go to the editor,
                // unselected candidate is discarded.
                eventRouter.finishTransientInput(
                    chineseCommit = ImeEventRouter.ChineseCommit.TYPED_LETTERS,
                )
            } else {
                // Focus switched to another editor: discard old in-memory
                // transient state without writing to the new field's InputConnection.
                resources.exitKaomojiTransient()
            }
            activeDriver().onReset()
        }

        override fun onAfterPackSwitch(
            packId: KeyboardPackId,
            refreshSuggestions: Boolean,
            showSpaceHint: Boolean,
        ) {
            inputController.clearExpectedSelectionEcho()
            suggestions.invalidateSelectionSnapshot()
            currentView?.setPack(packId, showSpaceHint = showSpaceHint)
            val caps = modeManager.capabilitiesOf(packId)
            if (caps.usesComposingEngine) {
                inputSession?.configureChinese(
                    caps.chineseSchema,
                    currentSettings.fuzzyPinyinEnabled,
                    currentSettings.pinyinCorrectionEnabled,
                    currentSettings.mixedEnglishEnabled,
                )
                rime.clearError()
                resources.prepareChineseResources()
            }
            if (refreshSuggestions && currentView != null) {
                suggestions.refresh()
            }
        }
    }

    private fun createUserDataBridgeHost(): UserDataServiceBridge.Host = object : UserDataServiceBridge.Host {
        override val isDestroyed: Boolean get() = destroyed
        override val isKeyboardShown: Boolean get() = keyboardShown
        override val activeCapabilities: KeyboardCapabilities get() = this@ImeRuntime.activeCapabilities
        override val fuzzyPinyinEnabled: Boolean get() = currentSettings.fuzzyPinyinEnabled
        override val pinyinCorrectionEnabled: Boolean get() = currentSettings.pinyinCorrectionEnabled
        override val mixedEnglishEnabled: Boolean get() = currentSettings.mixedEnglishEnabled

        override fun prepareChineseEngineReset() {
            chineseInput.commitTypedLetters()
            driversByPackId.values.forEach { it.onReset() }
            composingSpan.reset()
            rime.cancelPending()
            inputSession?.replaceChineseEngine(PendingChineseEngine(activeCapabilities.chineseSchema))
            suggestions.refresh(refreshAutoCaps = false)
        }

        override fun refreshSuggestions() = suggestions.refresh(refreshAutoCaps = false)
        override fun clearEmojiHistoryInView() {
            currentView?.setEmojiHistory(emptyList())
        }
        override fun refreshKaomojiIfActive() = resources.refreshKaomojiIfActive()
    }
}
