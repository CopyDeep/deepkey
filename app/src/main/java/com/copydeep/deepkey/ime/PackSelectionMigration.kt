package com.copydeep.deepkey.ime

import com.copydeep.deepkey.core.model.KeyboardPackId
import com.copydeep.deepkey.core.model.KeyboardPackRegistry
import com.copydeep.deepkey.core.model.KeyboardSelectionConfig
import com.copydeep.deepkey.core.model.KeyboardSelectionPolicy
import com.copydeep.deepkey.core.model.StandardDualLayoutPolicy
import com.copydeep.deepkey.keyboard.style.ChineseLayout

/**
 * Pure-JVM bridge converting legacy `(chinese_layout, activePackId)` settings
 * into a normalized [KeyboardSelectionConfig].
 */
object PackSelectionMigration {

    /** Builds a normalized [KeyboardSelectionConfig] from legacy settings + active pack. */
    fun fromLegacy(
        chineseLayout: ChineseLayout?,
        activePackId: KeyboardPackId,
        registry: KeyboardPackRegistry = DefaultKeyboardPacks.coreRegistry,
        policy: KeyboardSelectionPolicy = StandardDualLayoutPolicy,
    ): KeyboardSelectionConfig {
        val enabled = buildList {
            add(KeyboardPackId.EN_QWERTY)
            chineseLayout?.packId?.let(::add)
        }
        return registry.normalize(
            KeyboardSelectionConfig(
                enabledPackIds = enabled,
                activePackId = activePackId,
            ),
            policy,
        )
    }
}
