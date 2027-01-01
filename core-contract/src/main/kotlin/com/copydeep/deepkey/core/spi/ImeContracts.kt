package com.copydeep.deepkey.core.spi

import com.copydeep.deepkey.core.model.ClipboardTab
import com.copydeep.deepkey.core.model.ComposingState
import com.copydeep.deepkey.core.model.FullPageId
import com.copydeep.deepkey.core.model.KeyPageId
import com.copydeep.deepkey.core.model.KeyboardCapabilities
import com.copydeep.deepkey.core.model.KeyboardPackId
import com.copydeep.deepkey.core.model.PinyinTapHint
import com.copydeep.deepkey.core.model.Plane
import com.copydeep.deepkey.core.model.ShiftState

/**
 * Platform-independent delayed timer scheduler shared across IME and keyboard
 * gesture controllers so delayed tasks remain deterministically testable on the JVM.
 */
interface TimerScheduler {
    fun postDelayed(runnable: Runnable, delayMs: Long)
    fun removeCallbacks(runnable: Runnable)
}

/**
 * Platform-independent main-thread scheduler so IME controllers can run in
 * pure JVM unit tests without depending on `android.os.Handler`.
 */
interface MainScheduler : TimerScheduler {
    fun post(runnable: Runnable)
}

/**
 * View-facing editor policy snapshot derived once from `EditorFieldProfile`
 * so the keyboard host never depends on `ime` or `EditorInfo` bitmask rules.
 */
data class KeyboardFieldConfig(
    val allowsChinese: Boolean = true,
    val initialPlane: Plane = Plane.LETTERS,
    val allowsAutoCaps: Boolean = true,
    val showsEnglishSuggestions: Boolean = true,
    val allowsPersonalizedLearning: Boolean = true,
    val isPassword: Boolean = false,
    val allowsClipboardCapsule: Boolean = !isPassword,
) {
    companion object {
        val Default = KeyboardFieldConfig()
    }
}

/**
 * Narrow view-facing gateway used by clipboard business logic in `:engine` so
 * it never depends on `KeyboardView` or `:keyboard-host`.
 */
interface ClipboardViewGateway {
    val isClipboardPageActive: Boolean
    val chromeLanguageTag: String
    fun setClipboardEntries(recent: List<String>, favorites: List<String> = emptyList())
    fun showToast(message: String)
}

/**
 * Outcome of a synchronous read-back verifying where the host editor's caret
 * actually sits inside the active composing span (acting as a FIFO barrier
 * behind prior asynchronous `InputConnection.setSelection` calls).
 */
sealed interface ComposingCaretVerification {
    /** Host confirmed the caret landed at the expected offset. */
    data class Verified(val caretIndex: Int) : ComposingCaretVerification

    /** Host ignored or clamped `setSelection`; caret actually sits at [caretIndex]. */
    data class Corrected(val caretIndex: Int) : ComposingCaretVerification

    /** Host neither echoed selection updates nor exposed readable context. */
    data object Unverified : ComposingCaretVerification
}

/**
 * Outcome of replacing existing text with a composing span and optional
 * mid-span caret position (e.g. during rotation restore).
 */
enum class ComposingReplaceResult {
    /** Text mismatch against readable editor context; no span restored. */
    FAILED,
    /** InputConnection was null, inactive, or transiently rejected the write (e.g. stale IC during rotation). */
    CONNECTION_UNAVAILABLE,
    /** Composing text was replaced cleanly, with the editor caret left at the end of the span. */
    REPLACED_AT_END,
    /** Composing text was replaced and `setSelection` succeeded for a mid-span caret. */
    REPLACED_AT_CARET,
}

/**
 * Narrow gateway encapsulating reads and writes against Android's
 * `InputConnection` so IME controllers and pack drivers remain JVM-testable.
 */
interface EditorGateway {
    fun textBeforeCursor(maxChars: Int): CharSequence?
    fun textAfterCursor(maxChars: Int): CharSequence? = null
    fun commit(text: String)
    fun batchEdit(block: () -> Unit)
    fun setComposingText(text: String)

    /**
     * Replaces the active composing span with [text] and positions the caret at
     * [caretIndex] (`0..text.length`) inside the span. Defaults to
     * [setComposingText] when [caretIndex] is at the end.
     */
    fun setComposingTextWithCaret(text: String, caretIndex: Int): Boolean {
        setComposingText(text)
        return true
    }

    /**
     * Moves the editor selection to [caretIndex] inside the active composing
     * span (matching [expectedText]) without re-emitting `setComposingText`.
     * Returns `false` if the composing span bounds cannot be verified safely.
     */
    fun setSelectionInComposing(
        caretIndex: Int,
        expectedText: String,
        previousCaretIndex: Int = expectedText.length,
    ): Boolean = false

    /**
     * Performs a synchronous read-back against the host editor (acting as a
     * FIFO barrier behind prior asynchronous `setSelection` IPCs) to verify
     * whether the composing caret actually landed at [expectedCaret].
     */
    fun verifyComposingCaret(
        expectedText: String,
        expectedCaret: Int,
        anchorCaret: Int = expectedText.length,
    ): ComposingCaretVerification =
        ComposingCaretVerification.Verified(expectedCaret.coerceIn(0, expectedText.length))

    fun replaceWithComposing(text: String, existingText: String = text)

    /**
     * Re-enters composition for [text] by replacing [existingText], returning
     * `false` if the editor text no longer matches or could not be replaced so
     * callers can reset stale composing state instead of appending duplicates.
     *
     * Default implementation preserves source compatibility for existing
     * [EditorGateway] implementations that only override [replaceWithComposing].
     */
    fun tryReplaceWithComposing(text: String, existingText: String = text): Boolean {
        replaceWithComposing(text, existingText)
        return true
    }

    /**
     * Caret-aware variant of [tryReplaceWithComposing] used when restoring a
     * composition whose caret sat inside the composing span across rotation.
     */
    fun tryReplaceWithComposingWithCaret(
        text: String,
        existingText: String,
        caretIndex: Int,
        existingCaretIndex: Int,
    ): Boolean = tryReplaceWithComposing(text, existingText)

    /**
     * Structured variant of [tryReplaceWithComposingWithCaret] distinguishing
     * replacement failure, end-of-span fallback (when `setSelection` failed or
     * span bounds were unavailable), and confirmed mid-span caret positioning.
     */
    fun tryReplaceWithComposingWithCaretResult(
        text: String,
        existingText: String,
        caretIndex: Int,
        existingCaretIndex: Int,
    ): ComposingReplaceResult {
        if (!tryReplaceWithComposingWithCaret(text, existingText, caretIndex, existingCaretIndex)) {
            return ComposingReplaceResult.FAILED
        }
        val clamped = caretIndex.coerceIn(0, text.length)
        return if (clamped < text.length) {
            ComposingReplaceResult.REPLACED_AT_CARET
        } else {
            ComposingReplaceResult.REPLACED_AT_END
        }
    }

    fun clearComposing()
    fun finishComposing()
    fun space()
}

/** Standard page transition triggers inside a keyboard pack. */
sealed interface PageSwitchRequest {
    data object ToNumbers : PageSwitchRequest
    data object ToSymbols : PageSwitchRequest
    data object ToLetters : PageSwitchRequest
    data object ToggleMore : PageSwitchRequest
    data class Explicit(val target: KeyPageId) : PageSwitchRequest
}

/** Marker interface for pack-private input events routed via [PackKeyEvent.Custom]. */
interface PackCustomEvent

/** Marker interface for pack-private visual state updates routed to a pack surface extension. */
interface PackSurfaceState

/**
 * Global host-level events handled by the IME runtime independent of which
 * keyboard pack is active.
 */
sealed interface GlobalImeEvent {
    data object SwitchNextKeyboard : GlobalImeEvent
    data class OpenFullPage(val pageId: FullPageId) : GlobalImeEvent
    data class CloseFullPage(val pageId: FullPageId) : GlobalImeEvent
    data object HideKeyboard : GlobalImeEvent
    data class EmojiSelected(val text: String) : GlobalImeEvent
    data class ClipboardEntrySelected(val text: String) : GlobalImeEvent
    data class ClipboardClear(val tab: ClipboardTab) : GlobalImeEvent
    data class ClipboardDelete(val tab: ClipboardTab, val text: String) : GlobalImeEvent
    data class ClipboardFavorite(val text: String) : GlobalImeEvent
    data class ClipboardMoveFavorite(val text: String, val delta: Int) : GlobalImeEvent
}

/**
 * Key and candidate events routed to the active pack's [PackInputDriver].
 * Pack-specific interactions travel inside [Custom] and stay completely
 * encapsulated inside the owning pack module.
 */
sealed interface PackKeyEvent {
    data class CharTap(val text: String, val tapHint: PinyinTapHint? = null) : PackKeyEvent
    data class AccentSelected(val text: String) : PackKeyEvent
    data class Delete(val isRepeat: Boolean) : PackKeyEvent
    data object DeleteRepeatEnded : PackKeyEvent
    data object Space : PackKeyEvent
    data object Return : PackKeyEvent
    data class MoveCursor(val direction: Int) : PackKeyEvent
    data object TrackpadEnded : PackKeyEvent
    data class SuggestionSelected(val index: Int) : PackKeyEvent
    data class CandidateSelected(val index: Int) : PackKeyEvent
    data class PredictionSelected(val text: String) : PackKeyEvent
    data object KaomojiOpen : PackKeyEvent
    data class KaomojiSelected(val text: String) : PackKeyEvent
    data object KaomojiClosed : PackKeyEvent
    data class ShiftChanged(val state: ShiftState) : PackKeyEvent
    data class PageChanged(val pageId: KeyPageId) : PackKeyEvent
    data class Custom(val payload: PackCustomEvent) : PackKeyEvent
}

/**
 * Per-pack input state machine consuming [PackKeyEvent]s and driving the editor
 * and candidate surface.
 */
interface PackInputDriver {
    val packId: KeyboardPackId
    val isComposing: Boolean
    fun onEvent(event: PackKeyEvent): Boolean
    fun onCommitTransient(commitTypedLetters: Boolean)
    /** Confirms pack-owned auxiliary transient state (e.g. T9 punctuation cycling) without ending primary composition. */
    fun onConfirmAuxiliaryTransient(): Boolean = false
    /** Resets pack-owned auxiliary transient state without touching the active editor InputConnection. */
    fun onResetAuxiliaryTransient() {}
    /** Synchronizes pack-owned auxiliary surface state whenever the host refreshes composing candidates. */
    fun onComposingStateChanged(state: ComposingState?) {}
    /**
     * Cancels active composing after the host editor externally cleared or
     * escaped the composing span (e.g. tap elsewhere or rotation IC teardown).
     * Defaults to [onReset] for drivers without rotation-aware preservation.
     */
    fun onExternalComposingCancelled() {
        onReset()
    }
    fun onReset()
}

/**
 * Top-level SPI implemented by every independent keyboard pack module
 * (`:packs:en-qwerty`, `:packs:zh-qwerty`, `:packs:zh-t9`, or third-party packs).
 */
interface KeyboardPack {
    val id: KeyboardPackId
    val group: String
    val capabilities: KeyboardCapabilities
    val defaultPageId: KeyPageId
    val pages: Set<KeyPageId>

    fun resolveInitialPage(fieldConfig: KeyboardFieldConfig): KeyPageId
    fun resolvePageSwitch(current: KeyPageId, request: PageSwitchRequest): KeyPageId?
}
