package com.copydeep.deepkey.ime

import android.content.Context
import com.copydeep.deepkey.core.model.KeyboardPackId

/**
 * Persists the active [KeyboardPackId] in the shared `"keyboard"`
 * SharedPreferences file alongside [KeyboardSettingsStore]. Legacy value
 * normalization is handled upfront by [KeyboardPrefsMigration.open].
 */
class InputModeStore(context: Context) {

    private val preferences = KeyboardPrefsMigration.open(context)

    fun load(): KeyboardPackId {
        val raw = runCatching { preferences.getString(KEY_INPUT_MODE, null) }
            .getOrNull()
            ?.trim()
            .orEmpty()
        return if (raw.isEmpty()) KeyboardPackId.EN_QWERTY else KeyboardPackId(raw)
    }

    fun save(packId: KeyboardPackId) {
        preferences.edit().putString(KEY_INPUT_MODE, packId.value).apply()
    }

    internal companion object {
        const val KEY_INPUT_MODE = "input_mode"
    }
}
