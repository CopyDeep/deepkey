package com.copydeep.deepkey.ime

import android.text.InputType
import android.view.inputmethod.EditorInfo
import com.copydeep.deepkey.keyboard.InputMode
import com.copydeep.deepkey.keyboard.style.ChineseLayout
import com.copydeep.deepkey.keyboard.style.KeyboardSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class InputModeManagerTest {

    private data class SwitchEvent(
        val mode: InputMode,
        val refreshSuggestions: Boolean,
    )

    private class Harness(
        var settings: KeyboardSettings = KeyboardSettings(chineseLayout = ChineseLayout.QWERTY),
        var persistedMode: InputMode = InputMode.CHINESE_PINYIN,
    ) {
        val switches = mutableListOf<SwitchEvent>()
        val appliedSettings = mutableListOf<KeyboardSettings>()
        var beforeSwitches = 0
        var silentResolutions = 0

        val manager = InputModeManager(
            loadSettings = { settings },
            registerSettingsListener = {},
            unregisterSettingsListener = {},
            loadInputMode = { persistedMode },
            saveInputMode = { persistedMode = it },
            host = object : InputModeManager.Host {
                override fun currentEditorInfo(): EditorInfo? = null

                override fun applySettingsToView(settings: KeyboardSettings) {
                    appliedSettings += settings
                }

                override fun onChineseEnabledTurnedOn() = Unit

                override fun onModeResolvedSilently(mode: InputMode) {
                    silentResolutions++
                }

                override fun onBeforeModeSwitch() {
                    beforeSwitches++
                }

                override fun onAfterModeSwitch(mode: InputMode, refreshSuggestions: Boolean) {
                    switches += SwitchEvent(mode, refreshSuggestions)
                }
            },
        )

        init {
            manager.syncFromStore(persistResolved = true, refreshView = false)
            switches.clear()
            appliedSettings.clear()
            beforeSwitches = 0
            silentResolutions = 0
        }
    }

    private fun field(id: Int, inputType: Int): EditorFieldKey =
        EditorFieldKey(packageName = "com.example.app", inputType = inputType, fieldId = id, hint = null)

    @Test
    fun syncForEditorSwitchesInOnePassWithoutIntermediateSuggestionRefresh() {
        val h = Harness(
            settings = KeyboardSettings(chineseLayout = ChineseLayout.QWERTY),
            persistedMode = InputMode.CHINESE_PINYIN,
        )
        val emailType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
        val normalType = InputType.TYPE_CLASS_TEXT

        // Enter email field: SOFT fallback switches once with refreshSuggestions = false,
        // without overwriting persisted Chinese mode.
        h.manager.syncForEditor(emailType, 0, field(1, emailType))
        assertEquals(InputMode.ENGLISH, h.manager.inputMode)
        assertEquals(InputMode.CHINESE_PINYIN, h.persistedMode)
        assertEquals(listOf(SwitchEvent(InputMode.ENGLISH, refreshSuggestions = false)), h.switches)
        assertEquals(1, h.beforeSwitches)

        // Move to normal text field: restores Chinese in a single pass.
        h.switches.clear()
        h.manager.syncForEditor(normalType, 0, field(2, normalType))
        assertEquals(InputMode.CHINESE_PINYIN, h.manager.inputMode)
        assertEquals(listOf(SwitchEvent(InputMode.CHINESE_PINYIN, refreshSuggestions = false)), h.switches)
    }

    @Test
    fun settingsChangeCombinedWithFallbackFieldProducesSingleTransition() {
        val h = Harness(
            settings = KeyboardSettings(chineseLayout = ChineseLayout.QWERTY),
            persistedMode = InputMode.CHINESE_PINYIN,
        )
        // User switches Chinese layout to T9 in settings, then focuses a password field.
        h.settings = KeyboardSettings(chineseLayout = ChineseLayout.T9)
        val passwordType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD

        h.manager.syncForEditor(passwordType, 0, field(1, passwordType))
        assertEquals(InputMode.ENGLISH, h.manager.inputMode)
        assertEquals(InputMode.CHINESE_T9, h.persistedMode)
        // Must jump directly from PINYIN -> ENGLISH (not PINYIN -> T9 -> ENGLISH).
        assertEquals(listOf(SwitchEvent(InputMode.ENGLISH, refreshSuggestions = false)), h.switches)

        // Leaving password field restores the newly configured T9 mode.
        h.switches.clear()
        val normalType = InputType.TYPE_CLASS_TEXT
        h.manager.syncForEditor(normalType, 0, field(2, normalType))
        assertEquals(InputMode.CHINESE_T9, h.manager.inputMode)
        assertEquals(listOf(SwitchEvent(InputMode.CHINESE_T9, refreshSuggestions = false)), h.switches)
    }

    @Test
    fun consecutiveFallbackFieldsPreserveSavedChineseModeUntilNormalField() {
        val h = Harness(
            settings = KeyboardSettings(chineseLayout = ChineseLayout.QWERTY),
            persistedMode = InputMode.CHINESE_PINYIN,
        )
        val emailType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
        val passwordType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        val numberType = InputType.TYPE_CLASS_NUMBER
        val normalType = InputType.TYPE_CLASS_TEXT

        h.manager.syncForEditor(emailType, 0, field(1, emailType))
        h.manager.syncForEditor(passwordType, 0, field(2, passwordType))
        h.manager.syncForEditor(numberType, 0, field(3, numberType))
        assertEquals(InputMode.ENGLISH, h.manager.inputMode)
        assertEquals(1, h.switches.size)

        h.manager.syncForEditor(normalType, 0, field(4, normalType))
        assertEquals(InputMode.CHINESE_PINYIN, h.manager.inputMode)
        assertEquals(2, h.switches.size)
    }

    @Test
    fun manualSoftOverrideSurvivesSameFieldRestartAndHardFieldBlocksGlobe() {
        val h = Harness(
            settings = KeyboardSettings(chineseLayout = ChineseLayout.QWERTY),
            persistedMode = InputMode.CHINESE_PINYIN,
        )
        val emailType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
        val emailField = field(1, emailType)

        h.manager.syncForEditor(emailType, 0, emailField)
        assertEquals(InputMode.ENGLISH, h.manager.inputMode)

        // Manual Globe tap overrides SOFT fallback and triggers suggestion refresh.
        h.switches.clear()
        h.manager.onLanguageSwitch(emailType, 0, emailField)
        assertEquals(InputMode.CHINESE_PINYIN, h.manager.inputMode)
        assertEquals(listOf(SwitchEvent(InputMode.CHINESE_PINYIN, refreshSuggestions = true)), h.switches)

        // Same-field restart / rotation keeps the manual override.
        h.switches.clear()
        h.manager.syncForEditor(emailType, 0, emailField)
        assertEquals(InputMode.CHINESE_PINYIN, h.manager.inputMode)
        assertTrue(h.switches.isEmpty())

        // HARD fallback field blocks manual Globe switching back to Chinese.
        val passwordType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        val passwordField = field(2, passwordType)
        h.manager.syncForEditor(passwordType, 0, passwordField)
        assertEquals(InputMode.ENGLISH, h.manager.inputMode)
        h.switches.clear()
        h.manager.onLanguageSwitch(passwordType, 0, passwordField)
        assertEquals(InputMode.ENGLISH, h.manager.inputMode)
        assertTrue(h.switches.isEmpty())
    }

    @Test
    fun malformedClasslessMultilineKeepsChineseAndVisiblePasswordAndForceAsciiAllowSoftOverride() {
        val h = Harness(
            settings = KeyboardSettings(chineseLayout = ChineseLayout.QWERTY),
            persistedMode = InputMode.CHINESE_PINYIN,
        )

        // Douyin livestream comment (inputType=0x20000, imeOptions=0x10000004) keeps Chinese and allows switching.
        val douyinType = InputType.TYPE_TEXT_FLAG_MULTI_LINE
        val douyinImeOptions = EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_ACTION_SEND
        val douyinField = EditorFieldKey("com.ss.android.ugc.aweme", douyinType, -1, null, douyinImeOptions)
        h.manager.syncForEditor(douyinType, douyinImeOptions, douyinField)
        assertEquals(InputMode.CHINESE_PINYIN, h.manager.inputMode)
        assertTrue(h.switches.isEmpty())
        h.manager.onLanguageSwitch(douyinType, douyinImeOptions, douyinField)
        assertEquals(InputMode.ENGLISH, h.manager.inputMode)
        h.manager.onLanguageSwitch(douyinType, douyinImeOptions, douyinField)
        assertEquals(InputMode.CHINESE_PINYIN, h.manager.inputMode)

        // VISIBLE_PASSWORD, Termux 0x00080090, and IME_FLAG_FORCE_ASCII use SOFT fallback:
        // default to English on entry, allow manual Globe switch back to Chinese, and restore on leave.
        val softCases = listOf(
            Triple(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD, 0, 10),
            Triple(InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS, 0, 11),
            Triple(InputType.TYPE_CLASS_TEXT, EditorInfo.IME_FLAG_FORCE_ASCII, 12),
        )
        for ((inputType, imeOptions, id) in softCases) {
            val softField = EditorFieldKey("com.example.app", inputType, id, null, imeOptions)
            h.manager.syncForEditor(inputType, imeOptions, softField)
            assertEquals(InputMode.ENGLISH, h.manager.inputMode)

            h.switches.clear()
            h.manager.onLanguageSwitch(inputType, imeOptions, softField)
            assertEquals(InputMode.CHINESE_PINYIN, h.manager.inputMode)
            assertEquals(listOf(SwitchEvent(InputMode.CHINESE_PINYIN, refreshSuggestions = true)), h.switches)

            // Same-field restart keeps manual override.
            h.switches.clear()
            h.manager.syncForEditor(inputType, imeOptions, softField)
            assertEquals(InputMode.CHINESE_PINYIN, h.manager.inputMode)
            assertTrue(h.switches.isEmpty())
        }
    }

    @Test
    fun viewRecreationDuringPasswordFallbackKeepsEnglishAndSyncsChineseToggle() {
        val h = Harness(
            settings = KeyboardSettings(chineseLayout = ChineseLayout.T9),
            persistedMode = InputMode.CHINESE_T9,
        )
        val passwordType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        h.manager.syncForEditor(passwordType, 0, field(1, passwordType))
        assertEquals(InputMode.ENGLISH, h.manager.inputMode)

        // Rotation recreates the input view while still in password fallback:
        // must stay ENGLISH instead of briefly jumping back to CHINESE_T9.
        h.manager.syncForViewCreation()
        assertEquals(InputMode.ENGLISH, h.manager.inputMode)
        assertEquals(InputMode.CHINESE_T9, h.persistedMode)

        // Disabling Chinese while in password fallback clears persisted Chinese mode
        // so re-enabling and rotating does not unexpectedly resurrect Chinese.
        h.settings = KeyboardSettings(chineseLayout = null)
        h.manager.syncFromStore(persistResolved = true, refreshView = true)
        assertEquals(InputMode.ENGLISH, h.persistedMode)
        assertEquals(InputMode.ENGLISH, h.manager.inputMode)

        h.settings = KeyboardSettings(chineseLayout = ChineseLayout.T9)
        h.manager.syncForViewCreation()
        assertEquals(InputMode.ENGLISH, h.manager.inputMode)
    }
}
