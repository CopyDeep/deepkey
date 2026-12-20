package com.copydeep.deepkey.ime

import android.content.SharedPreferences
import android.view.inputmethod.EditorInfo
import com.copydeep.deepkey.keyboard.InputMode
import com.copydeep.deepkey.keyboard.style.KeyboardSettings

/**
 * Owns the active [KeyboardSettings], resolved [InputMode], SharedPreferences
 * observation, language-switch cycling, and temporary English QWERTY fallback
 * resolved from [EditorFieldProfile].
 */
internal class InputModeManager internal constructor(
    private val loadSettings: () -> KeyboardSettings,
    private val registerSettingsListener: (SharedPreferences.OnSharedPreferenceChangeListener) -> Unit,
    private val unregisterSettingsListener: (SharedPreferences.OnSharedPreferenceChangeListener) -> Unit,
    private val loadInputMode: () -> InputMode,
    private val saveInputMode: (InputMode) -> Unit,
    private val host: Host,
) {
    constructor(
        settingsStore: KeyboardSettingsStore,
        inputModeStore: InputModeStore,
        host: Host,
    ) : this(
        loadSettings = settingsStore::load,
        registerSettingsListener = settingsStore::registerListener,
        unregisterSettingsListener = settingsStore::unregisterListener,
        loadInputMode = inputModeStore::load,
        saveInputMode = inputModeStore::save,
        host = host,
    )

    interface Host {
        fun currentEditorInfo(): EditorInfo?
        fun applySettingsToView(settings: KeyboardSettings)
        fun onChineseEnabledTurnedOn()
        fun onModeResolvedSilently(mode: InputMode)
        fun onBeforeModeSwitch()
        fun onAfterModeSwitch(mode: InputMode, refreshSuggestions: Boolean = true)
    }

    var currentSettings: KeyboardSettings = KeyboardSettings.Default
        private set

    var inputMode: InputMode = InputMode.ENGLISH
        private set

    /** Saved Chinese mode while temporarily showing English QWERTY for the current field. */
    private var modeBeforeFallback: InputMode? = null

    /** Field where the user explicitly tapped Globe to override an [EditorFieldProfile.EnglishFallback.SOFT] fallback. */
    private var softOverrideFieldKey: EditorFieldKey? = null

    private var initializedFromStore = false

    private val settingsListener =
        SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (KeyboardSettingsStore.isSettingsKey(key)) {
                applySettings(loadSettings())
            }
        }

    fun register() {
        registerSettingsListener(settingsListener)
    }

    fun unregister() {
        unregisterSettingsListener(settingsListener)
    }

    fun syncFromStore(persistResolved: Boolean, refreshView: Boolean) {
        syncSettingsAndMode(
            newSettings = loadSettings(),
            persistResolved = persistResolved,
            refreshView = refreshView,
        )
    }

    /**
     * Syncs settings and mode when (re)creating the input view (including across
     * orientation changes). Preserves an active fallback or already-resolved
     * in-memory mode instead of overwriting it with stale persisted storage, and
     * applies field fallback upfront when [Host.currentEditorInfo] is already known.
     */
    fun syncForViewCreation() {
        if (!initializedFromStore) {
            syncFromStore(persistResolved = true, refreshView = false)
        } else {
            val newSettings = loadSettings()
            currentSettings = newSettings
            if (reconcileFallbackMode(newSettings, persist = true)) {
                inputMode = InputMode.ENGLISH
                host.onModeResolvedSilently(inputMode)
                return
            }
            val resolved = newSettings.resolveInputMode(inputMode)
            if (resolved != inputMode) {
                saveInputMode(resolved)
                inputMode = resolved
            }
        }
        val info = host.currentEditorInfo()
        if (info != null && modeBeforeFallback == null) {
            val fieldKey = EditorFieldKey.from(info)
            val fallback = EditorFieldProfile.from(info).englishFallback(inputMode)
            val shouldFallback = fallback == EditorFieldProfile.EnglishFallback.HARD ||
                (fallback == EditorFieldProfile.EnglishFallback.SOFT && softOverrideFieldKey != fieldKey)
            if (shouldFallback) {
                modeBeforeFallback = inputMode
                inputMode = InputMode.ENGLISH
            }
        }
        host.onModeResolvedSilently(inputMode)
    }

    /** Explicitly selects a keyboard from the globe menu's keyboard list. */
    internal fun selectInputMode(mode: InputMode) {
        val target = currentSettings.resolveInputMode(mode)
        if (target == inputMode) return
        val info = host.currentEditorInfo()
        val fallback = if (info != null) {
            EditorFieldProfile.from(info.inputType, info.imeOptions).englishFallback(target)
        } else {
            EditorFieldProfile.EnglishFallback.NONE
        }
        if (fallback == EditorFieldProfile.EnglishFallback.HARD) return
        softOverrideFieldKey = null
        modeBeforeFallback = null
        switchInputMode(target, persist = true, refreshSuggestions = true)
    }

    fun onLanguageSwitch() {
        val info = host.currentEditorInfo()
        onLanguageSwitch(
            inputType = info?.inputType,
            imeOptions = info?.imeOptions ?: 0,
            fieldKey = info?.let(EditorFieldKey::from),
        )
    }

    internal fun onLanguageSwitch(
        inputType: Int?,
        imeOptions: Int = 0,
        fieldKey: EditorFieldKey? = null,
    ) {
        val next = currentSettings.toggledInputMode(inputMode) ?: return
        val fallback = if (inputType != null) {
            EditorFieldProfile.from(inputType, imeOptions).englishFallback(next)
        } else {
            EditorFieldProfile.EnglishFallback.NONE
        }
        if (fallback == EditorFieldProfile.EnglishFallback.HARD) {
            // Field disallows Chinese for [next]; stay on English QWERTY
            // without dropping the saved return mode.
            return
        }
        softOverrideFieldKey = if (fallback == EditorFieldProfile.EnglishFallback.SOFT && fieldKey != null) {
            fieldKey
        } else {
            null
        }
        modeBeforeFallback = null
        switchInputMode(next, persist = true, refreshSuggestions = true)
    }

    /**
     * Synchronizes settings from storage and resolves any temporary English
     * QWERTY fallback (or restores the saved Chinese mode) for the newly
     * focused editor in one pass, without firing an intermediate suggestion
     * refresh before the view applies the new [EditorInfo].
     *
     * Preserves the saved mode across consecutive fallback fields (e.g.
     * email -> password -> numeric) and respects manual Globe overrides on
     * [EditorFieldProfile.EnglishFallback.SOFT] fields across restarts or
     * orientation changes of the same field.
     */
    fun syncForEditor(
        info: EditorInfo,
        fieldKey: EditorFieldKey = EditorFieldKey.from(info),
    ) {
        syncForEditor(info.inputType, info.imeOptions, fieldKey)
    }

    internal fun syncForEditor(
        inputType: Int,
        imeOptions: Int,
        fieldKey: EditorFieldKey,
    ) {
        val previousMode = inputMode
        val newSettings = loadSettings()
        currentSettings = newSettings
        host.applySettingsToView(newSettings)

        var targetMode = newSettings.resolveInputMode(inputMode)
        if (targetMode != inputMode) {
            saveInputMode(targetMode)
        }

        if (softOverrideFieldKey != null && softOverrideFieldKey != fieldKey) {
            softOverrideFieldKey = null
        }

        val profile = EditorFieldProfile.from(inputType, imeOptions)
        val restore = modeBeforeFallback
        if (restore != null) {
            val resolvedRestore = newSettings.resolveInputMode(restore)
            val fallbackForRestore = profile.englishFallback(resolvedRestore)
            if (fallbackForRestore != EditorFieldProfile.EnglishFallback.NONE) {
                modeBeforeFallback = resolvedRestore
                targetMode = InputMode.ENGLISH
            } else {
                modeBeforeFallback = null
                targetMode = resolvedRestore
            }
        } else {
            val fallback = profile.englishFallback(targetMode)
            val shouldFallback = fallback == EditorFieldProfile.EnglishFallback.HARD ||
                (fallback == EditorFieldProfile.EnglishFallback.SOFT && softOverrideFieldKey != fieldKey)
            if (shouldFallback) {
                modeBeforeFallback = targetMode
                targetMode = InputMode.ENGLISH
            }
        }

        if (targetMode != previousMode) {
            switchInputMode(targetMode, persist = false, refreshSuggestions = false)
        } else if (targetMode.isChinese) {
            host.onModeResolvedSilently(targetMode)
        }
    }

    private fun applySettings(newSettings: KeyboardSettings) {
        val chineseTurnedOn = !currentSettings.chineseEnabled && newSettings.chineseEnabled
        syncSettingsAndMode(newSettings, persistResolved = true, refreshView = true)
        if (chineseTurnedOn) {
            host.onChineseEnabledTurnedOn()
        }
    }

    private fun syncSettingsAndMode(
        newSettings: KeyboardSettings,
        persistResolved: Boolean,
        refreshView: Boolean,
    ) {
        currentSettings = newSettings
        if (refreshView) {
            host.applySettingsToView(newSettings)
        }
        val baseMode = if (refreshView) inputMode else loadInputMode()
        if (!refreshView) initializedFromStore = true
        val resolved = newSettings.resolveInputMode(baseMode)
        if (refreshView) {
            reconcileFallbackMode(newSettings, persist = persistResolved)
            if (resolved != inputMode) {
                switchInputMode(resolved, persist = true, refreshSuggestions = true)
            }
        } else {
            inputMode = resolved
            host.onModeResolvedSilently(resolved)
            if (persistResolved && resolved != baseMode) {
                saveInputMode(resolved)
            }
        }
    }

    /** Updates or clears [modeBeforeFallback] against [newSettings]; returns true if fallback was active. */
    private fun reconcileFallbackMode(newSettings: KeyboardSettings, persist: Boolean): Boolean {
        val restore = modeBeforeFallback ?: return false
        val resolvedRestore = newSettings.resolveInputMode(restore)
        if (!resolvedRestore.isChinese) {
            modeBeforeFallback = null
            if (persist) saveInputMode(resolvedRestore)
        } else if (resolvedRestore != restore) {
            modeBeforeFallback = resolvedRestore
            if (persist) saveInputMode(resolvedRestore)
        }
        return true
    }

    private fun switchInputMode(
        next: InputMode,
        persist: Boolean = true,
        refreshSuggestions: Boolean = true,
    ) {
        host.onBeforeModeSwitch()
        inputMode = next
        if (persist) {
            saveInputMode(next)
        }
        host.onAfterModeSwitch(next, refreshSuggestions)
    }
}
