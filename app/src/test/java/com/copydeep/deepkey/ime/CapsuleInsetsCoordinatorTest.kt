package com.copydeep.deepkey.ime

import android.text.InputType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CapsuleInsetsCoordinatorTest {

    @Test
    fun isCapsuleAllowedBlocksDisabledSettingAndAllPasswordVariants() {
        assertFalse(CapsuleInsetsCoordinator.isCapsuleAllowed(settingEnabled = false, inputType = InputType.TYPE_CLASS_TEXT))
        assertFalse(CapsuleInsetsCoordinator.isCapsuleAllowed(settingEnabled = false, inputType = null))

        assertTrue(CapsuleInsetsCoordinator.isCapsuleAllowed(settingEnabled = true, inputType = null))
        assertTrue(CapsuleInsetsCoordinator.isCapsuleAllowed(settingEnabled = true, inputType = InputType.TYPE_CLASS_TEXT))

        val passwordTypes = listOf(
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD,
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD,
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD,
            InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD,
            InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS,
        )
        for (type in passwordTypes) {
            assertFalse("expected password inputType=$type to suppress capsule", CapsuleInsetsCoordinator.isCapsuleAllowed(true, type))
        }
        assertTrue(CapsuleInsetsCoordinator.isCapsuleAllowed(true, InputType.TYPE_TEXT_FLAG_MULTI_LINE))
    }

    @Test
    fun computeEffectiveTopLiftsOnlyWhenCapsuleBandRisesAboveKeyboard() {
        // No visible capsule -> keyboard top unchanged.
        assertEquals(
            1200,
            CapsuleInsetsCoordinator.computeEffectiveTop(keyboardTop = 1200, capsuleViewTop = null, liftedBandTopInView = 40),
        )
        // Visible capsule positioned above keyboard -> lifts contentTop/visibleTop.
        assertEquals(
            1080,
            CapsuleInsetsCoordinator.computeEffectiveTop(keyboardTop = 1200, capsuleViewTop = 1040, liftedBandTopInView = 40),
        )
        // Defensively clamped to keyboardTop if capsule band is lower than keyboardTop.
        assertEquals(
            1200,
            CapsuleInsetsCoordinator.computeEffectiveTop(keyboardTop = 1200, capsuleViewTop = 1190, liftedBandTopInView = 40),
        )
    }
}
