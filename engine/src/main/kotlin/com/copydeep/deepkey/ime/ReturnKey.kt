package com.copydeep.deepkey.ime

import android.view.inputmethod.EditorInfo
import com.copydeep.deepkey.core.tuning.KeyboardStrings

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
        languageTag: String = KeyboardStrings.LANG_EN,
    ): State {
        if (editorInfo == null) {
            return plainReturn(languageTag = languageTag, multiline = false)
        }
        return resolve(
            imeOptions = editorInfo.imeOptions,
            inputType = editorInfo.inputType,
            actionLabel = editorInfo.actionLabel,
            actionId = editorInfo.actionId,
            languageTag = languageTag,
        )
    }

    fun resolve(
        imeOptions: Int,
        inputType: Int,
        actionLabel: CharSequence? = null,
        actionId: Int = EditorInfo.IME_ACTION_UNSPECIFIED,
        languageTag: String = KeyboardStrings.LANG_EN,
    ): State {
        val multiline = isMultilineText(inputType)
        if (imeOptions and EditorInfo.IME_FLAG_NO_ENTER_ACTION != 0) {
            return plainReturn(languageTag = languageTag, multiline = multiline)
        }

        val standardAction = imeOptions and EditorInfo.IME_MASK_ACTION
        val hasStandardAction = isStandardAction(standardAction)

        val customLabel = sanitizeCustomLabel(actionLabel)
        if (customLabel != null) {
            val resolvedCustomId = when {
                actionId != EditorInfo.IME_ACTION_UNSPECIFIED &&
                    actionId != EditorInfo.IME_ACTION_NONE -> actionId
                actionId == EditorInfo.IME_ACTION_UNSPECIFIED &&
                    hasStandardAction -> standardAction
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

        if (hasStandardAction) {
            return State(
                label = standardActionLabel(standardAction, languageTag),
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
            if (isStandardAction(navigateAction)) {
                return State(
                    label = standardActionLabel(navigateAction, languageTag),
                    active = true,
                    behavior = Behavior.PerformAction(navigateAction),
                )
            }
        }

        return plainReturn(languageTag = languageTag, multiline = multiline)
    }

    /** True for standard or implicit text fields carrying `TYPE_TEXT_FLAG_MULTI_LINE`. */
    fun isMultilineText(inputType: Int): Boolean =
        EditorFieldProfile.from(inputType).isMultilineText

    private fun isStandardAction(action: Int): Boolean = when (action) {
        EditorInfo.IME_ACTION_GO,
        EditorInfo.IME_ACTION_SEARCH,
        EditorInfo.IME_ACTION_SEND,
        EditorInfo.IME_ACTION_NEXT,
        EditorInfo.IME_ACTION_DONE,
        EditorInfo.IME_ACTION_PREVIOUS,
        -> true
        else -> false
    }

    private fun standardActionLabel(action: Int, languageTag: String): String =
        KeyboardStrings.locale(languageTag).returnActionLabel(action)
            ?: KeyboardStrings.ENGLISH.returnActionLabel(action)
            ?: KeyboardStrings.locale(languageTag).returnDefault

    private fun plainReturn(languageTag: String, multiline: Boolean): State = State(
        label = KeyboardStrings.locale(languageTag).returnDefault,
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
