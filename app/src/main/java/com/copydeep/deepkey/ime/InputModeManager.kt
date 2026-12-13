package com.copydeep.deepkey.ime

import android.content.SharedPreferences
import android.view.inputmethod.EditorInfo
import com.copydeep.deepkey.ime.prediction.SuggestionEligibility
import com.copydeep.deepkey.keyboard.InputMode
import com.copydeep.deepkey.keyboard.style.KeyboardSettings

/**
 * Owns the active [KeyboardSettings], resolved [InputMode], SharedPreferences
 * observation, language-switch cycling, and temporary English QWERTY fallback
 * for Chinese T9 inside text password fields.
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

    /** Saved Chinese T9 mode while temporarily showing English QWERTY in a text password field. */
    private var modeBeforePasswordFallback: InputMode? = null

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
        // Text password fields disable Chinese composing, leaving T9 letter
        // keys inert; silently stay on English QWERTY without dropping the
        // saved password-fallback return mode.
        if (next.isT9 && host.currentEditorInfo()?.let {
                SuggestionEligibility.requiresEnglishForT9(it.inputType)
            } == true
        ) {
            return
        }
        modeBeforePasswordFallback = null
        switchInputMode(next)
    }

    /**
     * Text password fields disable Chinese composing, which would leave T9
     * letter keys (`ABC`..`WXYZ`) unable to produce Latin characters. Fall back
     * temporarily to English QWERTY without overwriting the persisted mode, and
     * restore T9 automatically on the next non-password field.
     */
    fun applyT9PasswordFallback(info: EditorInfo) {
        val needsEnglish = SuggestionEligibility.requiresEnglishForT9(info.inputType)
        if (needsEnglish && inputMode.isT9) {
            modeBeforePasswordFallback = inputMode
            switchInputMode(InputMode.ENGLISH, persist = false)
            return
        }
        val restore = modeBeforePasswordFallback
        if (!needsEnglish && restore != null) {
            modeBeforePasswordFallback = null
            val target = currentSettings.resolveInputMode(restore)
            if (target != inputMode) {
                switchInputMode(target, persist = false)
            }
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
