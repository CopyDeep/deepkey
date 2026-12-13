package com.copydeep.deepkey.ime

import android.text.InputType
import android.view.inputmethod.EditorInfo
import com.copydeep.deepkey.keyboard.tuning.KeyboardStrings

/**
 * Single source of truth for the Return key's displayed label, highlight state
 * and InputConnection dispatch behavior.
 *
 * Follows Android's `EditorInfo` contract:
 * - [EditorInfo.IME_FLAG_NO_ENTER_ACTION] is the sole flag that suppresses
 *   inline editor actions. Multiline fields (`TYPE_TEXT_FLAG_MULTI_LINE`) get
 *   that flag automatically from `TextView`; fields that explicitly clear it
 *   (e.g. translation boxes, chat "enter to send", Compose multiline search)
 *   intentionally want an inline action key.
 * - A non-blank custom [EditorInfo.actionLabel] takes precedence when paired
 *   with a valid action id: either an explicit non-zero, non-`IME_ACTION_NONE`
 *   [EditorInfo.actionId], or `actionId == 0` (`IME_ACTION_UNSPECIFIED`) paired
 *   with one of the six standard `imeOptions & IME_MASK_ACTION` actions (matching
 *   XML `android:imeActionLabel` + `android:imeOptions`).
 * - Standard actions (`GO`/`SEARCH`/`SEND`/`NEXT`/`DONE`/`PREVIOUS`) use
 *   localized iOS 18 labels with blue highlight. When `IME_MASK_ACTION` is
 *   `IME_ACTION_UNSPECIFIED` on a non-multiline field without `NO_ENTER_ACTION`,
 *   `IME_FLAG_NAVIGATE_NEXT` / `IME_FLAG_NAVIGATE_PREVIOUS` resolve to `NEXT` /
 *   `PREVIOUS` (without overriding explicit `IME_ACTION_NONE`).
 * - Unknown/reserved action codes fall back to plain return rather than showing
 *   a highlighted newline key.
 * - Plain return dispatches `commitText("\n", 1)` for multiline text fields
 *   (avoiding IM `OnKeyListener` interceptors) and `KEYCODE_ENTER` for
 *   single-line fields and `TYPE_NULL` connections (terminals, games, custom
 *   `OnKeyListener` fields).
 */
object ReturnKey {

    sealed interface Behavior {
        /** Invoke `InputConnection.performEditorAction(actionId)`. */
        data class PerformAction(val actionId: Int) : Behavior

        /** Insert a literal newline via `InputConnection.commitText("\n", 1)`. */
        data object CommitNewline : Behavior

        /** Dispatch a virtual `KeyEvent.KEYCODE_ENTER` down/up event pair. */
        data object SendEnterKey : Behavior
    }

    data class State(
        val label: String,
        /** True for highlighted editor actions (standard or custom); false for plain return/newline. */
        val active: Boolean,
        /** Execution behavior guaranteed to match the displayed Return key. */
        val behavior: Behavior,
    )

    fun resolve(
        editorInfo: EditorInfo?,
        chinese: Boolean,
    ): State {
        if (editorInfo == null) {
            return plainReturn(chinese = chinese, multiline = false)
        }
        return resolve(
            imeOptions = editorInfo.imeOptions,
            inputType = editorInfo.inputType,
            actionLabel = editorInfo.actionLabel,
            actionId = editorInfo.actionId,
            chinese = chinese,
        )
    }

    fun resolve(
        imeOptions: Int,
        inputType: Int,
        actionLabel: CharSequence? = null,
        actionId: Int = EditorInfo.IME_ACTION_UNSPECIFIED,
        chinese: Boolean = false,
    ): State {
        val multiline = isMultilineText(inputType)
        if (imeOptions and EditorInfo.IME_FLAG_NO_ENTER_ACTION != 0) {
            return plainReturn(chinese = chinese, multiline = multiline)
        }

        val standardAction = imeOptions and EditorInfo.IME_MASK_ACTION
        val standardLabel = standardActionLabel(standardAction, chinese)

        val customLabel = sanitizeCustomLabel(actionLabel)
        if (customLabel != null) {
            val resolvedCustomId = when {
                actionId != EditorInfo.IME_ACTION_UNSPECIFIED &&
                    actionId != EditorInfo.IME_ACTION_NONE -> actionId
                actionId == EditorInfo.IME_ACTION_UNSPECIFIED &&
                    standardLabel != null -> standardAction
                else -> EditorInfo.IME_ACTION_UNSPECIFIED
            }
            if (resolvedCustomId != EditorInfo.IME_ACTION_UNSPECIFIED) {
                return State(
                    label = customLabel,
                    active = true,
                    behavior = Behavior.PerformAction(resolvedCustomId),
                )
            }
        }

        if (standardLabel != null) {
            return State(
                label = standardLabel,
                active = true,
                behavior = Behavior.PerformAction(standardAction),
            )
        }

        if (!multiline && standardAction == EditorInfo.IME_ACTION_UNSPECIFIED) {
            val navigateAction = when {
                imeOptions and EditorInfo.IME_FLAG_NAVIGATE_NEXT != 0 -> EditorInfo.IME_ACTION_NEXT
                imeOptions and EditorInfo.IME_FLAG_NAVIGATE_PREVIOUS != 0 -> EditorInfo.IME_ACTION_PREVIOUS
                else -> EditorInfo.IME_ACTION_UNSPECIFIED
            }
            val navigateLabel = standardActionLabel(navigateAction, chinese)
            if (navigateLabel != null) {
                return State(
                    label = navigateLabel,
                    active = true,
                    behavior = Behavior.PerformAction(navigateAction),
                )
            }
        }

        return plainReturn(chinese = chinese, multiline = multiline)
    }

    /** True for `TYPE_CLASS_TEXT` fields that explicitly carry `TYPE_TEXT_FLAG_MULTI_LINE`. */
    fun isMultilineText(inputType: Int): Boolean =
        (inputType and InputType.TYPE_MASK_CLASS) == InputType.TYPE_CLASS_TEXT &&
            (inputType and InputType.TYPE_TEXT_FLAG_MULTI_LINE) != 0

    private fun standardActionLabel(action: Int, chinese: Boolean): String? =
        KeyboardStrings.returnActionLabel(action, chinese)

    private fun plainReturn(chinese: Boolean, multiline: Boolean): State = State(
        label = KeyboardStrings.returnLabel(chinese),
        active = false,
        behavior = if (multiline) Behavior.CommitNewline else Behavior.SendEnterKey,
    )

    /** Normalizes a custom `actionLabel` onto one trimmed line, or returns null when blank. */
    private fun sanitizeCustomLabel(raw: CharSequence?): String? {
        if (raw.isNullOrEmpty()) return null
        val sb = StringBuilder(raw.length)
        var pendingSpace = false
        for (i in 0 until raw.length) {
            val ch = raw[i]
            if (ch.isWhitespace() || Character.isISOControl(ch)) {
                if (sb.isNotEmpty()) pendingSpace = true
            } else {
                if (pendingSpace) {
                    sb.append(' ')
                    pendingSpace = false
                }
                sb.append(ch)
            }
        }
        return if (sb.isEmpty()) null else sb.toString()
    }
}
