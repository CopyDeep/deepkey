package com.copydeep.deepkey.ime.clipboard

import com.copydeep.deepkey.ime.KeyboardSettingsStore
import com.copydeep.deepkey.keyboard.style.KeyboardSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ClipboardCapsuleStateTest {

    @Test
    fun liveListenerClipTriggersAndExpiresAfterFreshnessWindow() {
        var elapsed = 1_000L
        val state = ClipboardCapsuleState(
            freshnessMs = 180_000L,
            nowElapsedMs = { elapsed },
            nowWallMs = { 10_000_000L },
        )

        assertTrue(state.onClipCaptured("482910", clipTimestampMs = 0L, fromListener = true, enabled = true))
        assertEquals("482910", state.pendingText(enabled = true))

        elapsed += 180_000L
        assertEquals("482910", state.pendingText(enabled = true))

        elapsed += 1L
        assertNull(state.pendingText(enabled = true))
    }

    @Test
    fun startupSyncOnlyAcceptsFreshWallClockTimestamp() {
        val wallNow = 10_000_000L
        val state = ClipboardCapsuleState(
            freshnessMs = 180_000L,
            nowElapsedMs = { 5_000L },
            nowWallMs = { wallNow },
        )

        assertFalse(state.onClipCaptured("old-no-ts", clipTimestampMs = 0L, fromListener = false, enabled = true))
        assertFalse(
            state.onClipCaptured(
                "old-yesterday",
                clipTimestampMs = wallNow - 180_001L,
                fromListener = false,
                enabled = true,
            ),
        )
        assertNull(state.pendingText(enabled = true))

        assertTrue(
            state.onClipCaptured(
                "recent-otp",
                clipTimestampMs = wallNow - 5_000L,
                fromListener = false,
                enabled = true,
            ),
        )
        assertEquals("recent-otp", state.pendingText(enabled = true))
    }

    @Test
    fun startupSyncSubtractsClipAgeAndToleratesSmallClockSkew() {
        var elapsed = 100_000L
        val wallNow = 10_000_000L
        val state = ClipboardCapsuleState(
            freshnessMs = 180_000L,
            nowElapsedMs = { elapsed },
            nowWallMs = { wallNow },
        )

        // Copied 175s before cold start -> only 5s of freshness remain (not another 180s).
        assertTrue(
            state.onClipCaptured(
                "almost-expired",
                clipTimestampMs = wallNow - 175_000L,
                fromListener = false,
                enabled = true,
            ),
        )
        elapsed += 5_000L
        assertEquals("almost-expired", state.pendingText(enabled = true))
        elapsed += 1L
        assertNull(state.pendingText(enabled = true))

        // Minor negative wall-clock skew (e.g. NTP adjustment) does not drop a fresh clip.
        assertTrue(
            state.onClipCaptured(
                "ntp-skew",
                clipTimestampMs = wallNow + 500L,
                fromListener = false,
                enabled = true,
            ),
        )
        assertEquals("ntp-skew", state.pendingText(enabled = true))
    }

    @Test
    fun consumeAndMatchingConsumeClearPendingCapsule() {
        val state = ClipboardCapsuleState(
            nowElapsedMs = { 1_000L },
            nowWallMs = { 10_000_000L },
        )
        state.onClipCaptured("alpha", clipTimestampMs = 0L, fromListener = true, enabled = true)

        assertFalse(state.consumeIfMatches("beta"))
        assertEquals("alpha", state.pendingText(enabled = true))

        assertTrue(state.consumeIfMatches("alpha"))
        assertNull(state.pendingText(enabled = true))

        state.onClipCaptured("gamma", clipTimestampMs = 0L, fromListener = true, enabled = true)
        state.consume()
        assertNull(state.pendingText(enabled = true))
    }

    @Test
    fun disabledSettingIgnoresNewClipsAndInvalidatesExisting() {
        val state = ClipboardCapsuleState(
            nowElapsedMs = { 1_000L },
            nowWallMs = { 10_000_000L },
        )

        // Copies made while disabled must not appear when re-enabled later.
        assertFalse(state.onClipCaptured("copied-while-off", clipTimestampMs = 0L, fromListener = true, enabled = false))
        assertNull(state.pendingText(enabled = true))

        assertTrue(state.onClipCaptured("copied-while-on", clipTimestampMs = 0L, fromListener = true, enabled = true))
        assertNull(state.pendingText(enabled = false))
        assertTrue(state.invalidate())
        assertFalse(state.invalidate())
        assertNull(state.pendingText(enabled = true))
    }

    @Test
    fun settingsDefaultAndMetadataMatchContract() {
        val defaults = KeyboardSettings.Default
        assertTrue(defaults.clipboardCapsuleEnabled)
        assertTrue(defaults.fuzzyPinyinEnabled)
        assertTrue(defaults.pinyinCorrectionEnabled)
        assertFalse(defaults.hasCustomizedFeatures())
        assertFalse(defaults.hasCustomizedInteraction())
        assertFalse(defaults.hasCustomizedSettings(isButtonNavigation = false))

        val capsuleOff = defaults.copy(clipboardCapsuleEnabled = false)
        assertTrue(defaults.hasSameAppearance(capsuleOff))
        assertTrue(capsuleOff.hasCustomizedFeatures())
        assertTrue(capsuleOff.hasCustomizedInteraction())
        assertTrue(capsuleOff.hasCustomizedSettings(isButtonNavigation = false))

        val fuzzyOff = defaults.copy(fuzzyPinyinEnabled = false)
        assertTrue(defaults.hasSameAppearance(fuzzyOff))
        assertTrue(fuzzyOff.hasCustomizedFeatures())
        assertTrue(fuzzyOff.hasCustomizedInteraction())
        assertTrue(fuzzyOff.hasCustomizedSettings(isButtonNavigation = false))

        val correctionOff = defaults.copy(pinyinCorrectionEnabled = false)
        assertTrue(defaults.hasSameAppearance(correctionOff))
        assertTrue(correctionOff.hasCustomizedFeatures())
        assertTrue(correctionOff.hasCustomizedInteraction())
        assertTrue(correctionOff.hasCustomizedSettings(isButtonNavigation = false))

        assertTrue(KeyboardSettingsStore.isSettingsKey(KeyboardSettingsStore.KEY_CLIPBOARD_CAPSULE_ENABLED))
        assertTrue(KeyboardSettingsStore.isSettingsKey(KeyboardSettingsStore.KEY_FUZZY_PINYIN_ENABLED))
        assertTrue(KeyboardSettingsStore.isSettingsKey(KeyboardSettingsStore.KEY_PINYIN_CORRECTION_ENABLED))
    }
}
