package com.copydeep.deepkey.ime

import android.text.InputType
import android.view.inputmethod.EditorInfo

/**
 * Identity of the editor field currently being edited. Used to decide whether
 * a rotation is still in the same field and a Chinese composition may be
 * restored.
 */
data class EditorFieldKey(
    val packageName: String,
    val inputType: Int,
    val fieldId: Int,
    val hint: String?,
    val imeOptions: Int = 0,
    val fieldName: String? = null,
) {
    /**
     * Loose structural match used only inside an active rotation settle window
     * when a host Activity recreates a view with a newly generated dynamic
     * [fieldId] (e.g. Jetpack Compose / `View.generateViewId()`) or adjusts
     * orientation-dependent [imeOptions] / [hint]. Callers MUST still verify
     * the exact composing text at the editor cursor before restoring.
     */
    fun matchesAcrossRotation(other: EditorFieldKey): Boolean {
        if (this == other) return true
        if (packageName.isEmpty() || packageName != other.packageName) return false
        val thisClass = inputType and InputType.TYPE_MASK_CLASS
        val otherClass = other.inputType and InputType.TYPE_MASK_CLASS
        if (thisClass != otherClass) return false
        val thisVariation = inputType and InputType.TYPE_MASK_VARIATION
        val otherVariation = other.inputType and InputType.TYPE_MASK_VARIATION
        if (thisVariation != otherVariation) return false
        if (!fieldName.isNullOrEmpty() && !other.fieldName.isNullOrEmpty() && fieldName != other.fieldName) {
            return false
        }
        // Two distinct compiled XML resource IDs (package byte != 0, not NO_ID)
        // identify different layout views and must never bridge across rotation.
        if (isStaticResourceId(fieldId) && isStaticResourceId(other.fieldId) && fieldId != other.fieldId) {
            return false
        }
        return true
    }

    companion object {
        fun from(info: EditorInfo): EditorFieldKey = EditorFieldKey(
            packageName = info.packageName.orEmpty(),
            inputType = info.inputType,
            fieldId = info.fieldId,
            hint = info.hintText?.toString(),
            imeOptions = info.imeOptions,
            fieldName = info.fieldName,
        )

        private fun isStaticResourceId(id: Int): Boolean =
            id != -1 && (id ushr 24) != 0
    }
}
