package com.copydeep.deepkey.ime

import android.view.inputmethod.EditorInfo
import com.copydeep.deepkey.core.spi.KeyboardFieldConfig

/**
 * Immutable snapshot parsed once per editor focus so downstream controllers
 * share one [EditorFieldProfile], [EditorFieldKey], and [KeyboardFieldConfig]
 * instead of re-parsing raw `EditorInfo` bitmasks on every keystroke.
 */
data class EditorContext(
    val info: EditorInfo,
    val profile: EditorFieldProfile,
    val fieldKey: EditorFieldKey,
    val fieldConfig: KeyboardFieldConfig,
) {
    companion object {
        fun from(info: EditorInfo): EditorContext {
            val profile = EditorFieldProfile.from(info)
            return EditorContext(
                info = info,
                profile = profile,
                fieldKey = EditorFieldKey.from(info),
                fieldConfig = profile.toKeyboardFieldConfig(),
            )
        }
    }
}
