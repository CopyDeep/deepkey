package com.copydeep.deepkey.ime

import android.content.SharedPreferences
import android.view.inputmethod.EditorInfo
import com.copydeep.deepkey.ime.prediction.SuggestionEligibility
import com.copydeep.deepkey.keyboard.InputMode
import com.copydeep.deepkey.keyboard.style.KeyboardSettings

/**
 * Owns the active [KeyboardSettings], resolved [InputMode], SharedPreferences
 * observation, language-switch cycling, and temporary English QWERTY fallback
 * for password, `IME_FLAG_FORCE_ASCII`, numeric (in Pinyin mode), classless
 * compat, and email fields.
 */
internal class InputModeManager(
    private val settingsStore: KeyboardSettingsStore,
    private val inputModeStore: InputModeStore,
    private val host: Host,
) {
    interface Host {
        fun currentEditorInfo(): EditorInfo?
        fun applySettingsToView(settings: KeyboardSettings)
        fun onChineseEnabledTurnedOn()
        fun onModeResolvedSilently(mode: InputMode)
        fun onBeforeModeSwitch()
        fun onAfterModeSwitch(mode: InputMode)
    }

    var currentSettings: KeyboardSettings = KeyboardSettings.Default
        private set

    var inputMode: InputMode = InputMode.ENGLISH
        private set

    /** Saved Chinese mode while temporarily showing English QWERTY for the current field. */
    private var modeBeforeFallback: InputMode? = null

    /** Field where the user explicitly tapped Globe to override a [SuggestionEligibility.EnglishFallback.SOFT] fallback. */
    private var softOverrideFieldKey: EditorFieldKey? = null

    private val settingsListener =
        SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (KeyboardSettingsStore.isSettingsKey(key)) {
                applySettings(settingsStore.load())
            }
        }

    fun register() {
        settingsStore.registerListener(settingsListener)
    }

    fun unregister() {
        settingsStore.unregisterListener(settingsListener)
    }

    fun syncFromStore(persistResolved: Boolean, refreshView: Boolean) {
        syncSettingsAndMode(
            newSettings = settingsStore.load(),
            persistResolved = persistResolved,
            refreshView = refreshView,
        )
    }

    fun onLanguageSwitch() {
        val next = currentSettings.toggledInputMode(inputMode) ?: return
        val info = host.currentEditorInfo()
        val fallback = info?.let {
            SuggestionEligibility.englishFallback(next, it.inputType, it.imeOptions)
        } ?: SuggestionEligibility.EnglishFallback.NONE
        if (fallback == SuggestionEligibility.EnglishFallback.HARD) {
            // Field requires ASCII / disallows Chinese for [next]; stay on
            // English QWERTY without dropping the saved return mode.
            return
        }
        softOverrideFieldKey = if (fallback == SuggestionEligibility.EnglishFallback.SOFT && info != null) {
            EditorFieldKey.from(info)
        } else {
            null
        }
        modeBeforeFallback = null
        switchInputMode(next)
    }

    /**
     * Applies temporary English QWERTY fallback (without overwriting the
     * persisted mode) based on [SuggestionEligibility.englishFallback], and
     * restores the saved Chinese mode automatically once focus moves to a
     * field that no longer requires fallback.
     *
     * Preserves the saved mode across consecutive fallback fields (e.g.
     * email -> password -> numeric) and respects manual Globe overrides on
     * [SuggestionEligibility.EnglishFallback.SOFT] fields across restarts or
     * orientation changes of the same field.
     */
    fun applyEditorModeFallback(
        info: EditorInfo,
        fieldKey: EditorFieldKey = EditorFieldKey.from(info),
    ) {
        if (softOverrideFieldKey != null && softOverrideFieldKey != fieldKey) {
            softOverrideFieldKey = null
        }
        val restore = modeBeforeFallback
        if (restore != null) {
            val resolvedRestore = currentSettings.resolveInputMode(restore)
            val fallbackForRestore = SuggestionEligibility.englishFallback(
                resolvedRestore,
                info.inputType,
                info.imeOptions,
            )
            if (fallbackForRestore != SuggestionEligibility.EnglishFallback.NONE) {
                modeBeforeFallback = resolvedRestore
                if (inputMode != InputMode.ENGLISH) {
                    switchInputMode(InputMode.ENGLISH, persist = false)
                }
                return
            }
            modeBeforeFallback = null
            if (resolvedRestore != inputMode) {
                switchInputMode(resolvedRestore, persist = false)
            }
            return
        }

        val fallback = SuggestionEligibility.englishFallback(
            inputMode,
            info.inputType,
            info.imeOptions,
        )
        val shouldFallback = fallback == SuggestionEligibility.EnglishFallback.HARD ||
            (fallback == SuggestionEligibility.EnglishFallback.SOFT && softOverrideFieldKey != fieldKey)
        if (shouldFallback) {
            modeBeforeFallback = inputMode
            switchInputMode(InputMode.ENGLISH, persist = false)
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
        val baseMode = if (refreshView) inputMode else inputModeStore.load()
        val resolved = newSettings.resolveInputMode(baseMode)
        if (refreshView) {
            if (resolved != inputMode) {
                switchInputMode(resolved)
            }
        } else {
            inputMode = resolved
            host.onModeResolvedSilently(resolved)
            if (persistResolved && resolved != baseMode) {
                inputModeStore.save(resolved)
            }
        }
    }

    private fun switchInputMode(next: InputMode, persist: Boolean = true) {
        host.onBeforeModeSwitch()
        inputMode = next
        if (persist) {
            inputModeStore.save(next)
        }
        host.onAfterModeSwitch(next)
    }
}
