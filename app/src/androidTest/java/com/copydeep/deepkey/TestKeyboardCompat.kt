package com.copydeep.deepkey

import android.view.inputmethod.EditorInfo
import com.copydeep.deepkey.ime.EditorFieldProfile
import com.copydeep.deepkey.keyboard.KeyboardView

/** Test helper bridging raw [EditorInfo] to [KeyboardView.onEditorField]. */
internal fun KeyboardView.onEditorInfo(info: EditorInfo) {
    onEditorField(EditorFieldProfile.from(info).toKeyboardFieldConfig())
}
