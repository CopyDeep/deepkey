package com.copydeep.deepkey.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KeyboardPackRegistryTest {

    private fun sampleRegistry(): KeyboardPackRegistry = KeyboardPackRegistry(
        listOf(
            KeyboardPackDescriptor(
                id = KeyboardPackId.EN_QWERTY,
                group = KeyboardPackDescriptor.GROUP_ENGLISH,
                capabilities = KeyboardCapabilities(
                    isAsciiSafe = true,
                    supportsAutoCaps = true,
                    usesComposingEngine = false,
                    preferredLanguageTag = "en",
                    usesT9Grid = false,
                ),
            ),
            KeyboardPackDescriptor(
                id = KeyboardPackId.ZH_QWERTY,
                group = KeyboardPackDescriptor.GROUP_ZH_CN,
                capabilities = KeyboardCapabilities(
                    isAsciiSafe = false,
                    supportsAutoCaps = false,
                    usesComposingEngine = true,
                    preferredLanguageTag = "zh",
                    usesT9Grid = false,
                ),
            ),
            KeyboardPackDescriptor(
                id = KeyboardPackId.ZH_T9,
                group = KeyboardPackDescriptor.GROUP_ZH_CN,
                capabilities = KeyboardCapabilities(
                    isAsciiSafe = false,
                    supportsAutoCaps = false,
                    usesComposingEngine = true,
                    preferredLanguageTag = "zh",
                    usesT9Grid = true,
                ),
            ),
        ),
    )

    @Test
    fun standardDualPolicyKeepsEnglishAndAtMostOneChinesePack() {
        val registry = sampleRegistry()
        val raw = KeyboardSelectionConfig(
            enabledPackIds = listOf(
                KeyboardPackId.ZH_QWERTY,
                KeyboardPackId.ZH_T9,
                KeyboardPackId.EN_QWERTY,
            ),
            activePackId = KeyboardPackId.ZH_T9,
        )
        val normalized = registry.normalize(raw, StandardDualLayoutPolicy)
        assertEquals(listOf(KeyboardPackId.EN_QWERTY, KeyboardPackId.ZH_QWERTY), normalized.enabledPackIds)
        assertEquals(KeyboardPackId.EN_QWERTY, normalized.activePackId)
        assertEquals(KeyboardPackId.ZH_QWERTY, normalized.nextPackId())
    }

    @Test
    fun multiSelectPolicyPreservesThreeEnabledPacksAndCyclesInOrder() {
        val registry = sampleRegistry()
        val raw = KeyboardSelectionConfig(
            enabledPackIds = listOf(
                KeyboardPackId.EN_QWERTY,
                KeyboardPackId.ZH_QWERTY,
                KeyboardPackId.ZH_T9,
            ),
            activePackId = KeyboardPackId.ZH_QWERTY,
        )
        val normalized = registry.normalize(raw, MultiSelectLayoutPolicy)
        assertEquals(
            listOf(KeyboardPackId.EN_QWERTY, KeyboardPackId.ZH_QWERTY, KeyboardPackId.ZH_T9),
            normalized.enabledPackIds,
        )
        assertEquals(KeyboardPackId.ZH_T9, normalized.nextPackId())

        val atLast = normalized.copy(activePackId = KeyboardPackId.ZH_T9)
        assertEquals(KeyboardPackId.EN_QWERTY, atLast.nextPackId())
    }

    @Test
    fun multiSelectPolicyAlwaysGuaranteesAsciiSafeFallbackPack() {
        val registry = sampleRegistry()
        val onlyChinese = KeyboardSelectionConfig(
            enabledPackIds = listOf(KeyboardPackId.ZH_T9),
            activePackId = KeyboardPackId.ZH_T9,
        )
        val normalized = registry.normalize(onlyChinese, MultiSelectLayoutPolicy)
        assertEquals(listOf(KeyboardPackId.EN_QWERTY, KeyboardPackId.ZH_T9), normalized.enabledPackIds)
        assertEquals(KeyboardPackId.ZH_T9, normalized.activePackId)
    }

    @Test
    fun singleEnabledPackCannotCycle() {
        val registry = sampleRegistry()
        val single = registry.normalize(
            KeyboardSelectionConfig(
                enabledPackIds = listOf(KeyboardPackId.EN_QWERTY),
                activePackId = KeyboardPackId.EN_QWERTY,
            ),
            StandardDualLayoutPolicy,
        )
        assertFalse(single.canCycle)
        assertNull(single.nextPackId())
    }

    @Test
    fun declarativeKeyTypeTraitsMatchExpectedRoles() {
        assertTrue(KeyType.CHAR.isPlainSlideTarget)
        assertTrue(KeyType.CHAR.isShiftSlideTarget)
        assertFalse(KeyType.CHAR.isModifierCap)
        assertEquals(KeyFeedbackRole.STANDARD, KeyType.CHAR.feedbackRole)

        assertTrue(KeyType.DELETE.isModifierCap)
        assertTrue(KeyType.DELETE.isIsolatedAction)
        assertEquals(KeyFeedbackRole.DELETE, KeyType.DELETE.feedbackRole)

        assertTrue(KeyType.T9_MORE.isModifierCap)
        assertTrue(KeyType.T9_MORE.isPlaneSwitchSlideExcluded)
        assertTrue(KeyType.T9_MORE.isPlaneSwitchChordBlocked)
        assertFalse(KeyType.T9_PINYIN_SELECT.isModifierCap)
    }
}
