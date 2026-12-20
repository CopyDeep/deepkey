package com.copydeep.deepkey.keyboard.render

import com.copydeep.deepkey.core.model.KeySpec
import com.copydeep.deepkey.core.model.KeyType
import com.copydeep.deepkey.core.model.Plane
import com.copydeep.deepkey.core.model.ShiftState
/**
 * Key-label rules shared by rendering, pending-char capture and popup
 * ownership.
 *
 * [labelOf] is the committed value and the accent-row key. [displayLabelOf]
 * is the key face; a CHAR key may override it for display without changing
 * the committed value.
 */
object KeyLabels {

    fun labelOf(key: KeySpec, plane: Plane, shiftState: ShiftState): String {
        if (key.chars.isEmpty()) return key.label
        if (plane == Plane.LETTERS && key.chars.size > 1 && shiftState != ShiftState.OFF) {
            return key.chars[1]
        }
        return key.chars[0]
    }

    /** The label painted on the key; CHAR keys may override it for display. */
    fun displayLabelOf(key: KeySpec, plane: Plane, shiftState: ShiftState): String =
        key.label.ifEmpty { labelOf(key, plane, shiftState) }

    fun isModifier(type: KeyType): Boolean = type.isModifierCap
}
