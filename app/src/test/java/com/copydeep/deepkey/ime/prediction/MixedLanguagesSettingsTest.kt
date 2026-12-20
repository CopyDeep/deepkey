package com.copydeep.deepkey.ime.prediction

import com.copydeep.deepkey.keyboard.style.KeyboardSettings
import com.copydeep.deepkey.keyboard.style.MixedLanguage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MixedLanguagesSettingsTest {

    @Test
    fun mixedPredictionAllowsAtMostTwoSecondaryLanguages() {
        val settings = KeyboardSettings(
            mixedPredictionLanguages = MixedLanguage.entries.toSet(),
        ).sanitized()
        assertEquals(2, settings.mixedPredictionLanguages.size)
        assertTrue(MixedLanguage.CHINESE_PINYIN in settings.mixedPredictionLanguages)
    }
}
