package com.copydeep.deepkey.keyboard.gesture

import com.copydeep.deepkey.keyboard.KeyType

/**
 * Pure gesture policy: key-type roles, slide targets and blacklists.
 *
 * Timings, slop distances and trackpad steps live in
 * [com.copydeep.deepkey.keyboard.tuning.GestureTuning] so they can be
 * overridden in one place; this object only answers which keys participate.
 *
 * Keep this file free of Android classes so the rules can be unit-tested on the
 * JVM. Across all slide gestures, modifier and action keys (Shift, Delete,
 * Return, Globe, 123/#+=/ABC) can only be activated by pressing them directly,
 * never by sliding in from another key:
 *
 *  - A plain slide (originating on a character, kaomoji, or Space key) may only
 *    land on characters, kaomoji, or Space (and sliding onto Space never starts
 *    the trackpad).
 *  - Isolated action keys (Delete, Return, Globe) cancel their press as soon as
 *    the finger leaves the key, without spilling into neighbouring keys.
 *  - A temporary plane switch (`123`/`#+=`/`ABC`) may land on characters,
 *    kaomoji, space, or the target plane's return switch key, while excluding
 *    Delete, Return, Globe, and `#+=`.
 *  - A temporary Shift slide only produces characters and Space.
 */
object GesturePolicy {

    /**
     * Maximum number of simultaneously tracked touch pointers on the main
     * keyboard. Regular bar phones only need up to two concurrent fingers
     * (two-thumb rollover or modifier/plane-switch chord); ignoring a 3rd+
     * incoming pointer prevents palm/edge mis-touches and 3-way state races.
     */
    const val MAX_ACTIVE_POINTERS = 2

    /**
     * Keys a plain slide (started on CHAR, KAOMOJI, or SPACE) may enter and
     * commit on release. Sliding onto SPACE commits a normal space without
     * activating the spacebar trackpad.
     */
    val plainSlideAllowed: Set<KeyType> = setOf(
        KeyType.CHAR,
        KeyType.KAOMOJI,
        KeyType.SPACE,
    )

    /**
     * Self-contained action keys whose press tracks only that key: sliding off
     * cancels the press permanently for that touch without spilling into
     * neighbouring keys, and sliding in from another key never activates them.
     */
    val isolatedActionKeys: Set<KeyType> = setOf(
        KeyType.DELETE,
        KeyType.RETURN,
        KeyType.LANGUAGE,
    )

    /** Keys that must not fire during primary-finger [PlaneSwitchController.Mode.SLIDE]. */
    val planeSwitchSlideExcluded: Set<KeyType> = setOf(
        KeyType.SHIFT,
        KeyType.DELETE,
        KeyType.RETURN,
        KeyType.LANGUAGE,
        // #+= / #@¥ switches into symbols; holding 123/#@¥ must not slide into it.
        KeyType.SWITCH_SYMBOLS,
        // T9 grid control keys that must only activate via direct tap or chord.
        KeyType.T9_MORE,
        KeyType.T9_PINYIN_SELECT,
        KeyType.T9_DELIMITER,
    )

    /**
     * Keys ignored for a second finger while a temporary plane switch is held
     * ([PlaneSwitchController.Mode.PENDING] / [PlaneSwitchController.Mode.CHORD])
     * so nested page, sub-page, language, or full-page switches cannot hijack
     * the primary hold.
     */
    val planeSwitchChordBlocked: Set<KeyType> = setOf(
        KeyType.SWITCH_NUMBERS,
        KeyType.SWITCH_SYMBOLS,
        KeyType.SWITCH_ALPHA,
        KeyType.T9_MORE,
        KeyType.LANGUAGE,
    )

    /** Keys a temporary Shift slide may press while the finger moves. */
    val shiftSlideAllowed: Set<KeyType> = setOf(
        KeyType.CHAR,
        KeyType.SPACE,
    )

    fun isPlainSlideTarget(type: KeyType): Boolean = type in plainSlideAllowed

    fun isIsolatedActionKey(type: KeyType): Boolean = type in isolatedActionKeys

    fun isPlaneSwitchSlideExcluded(type: KeyType): Boolean = type in planeSwitchSlideExcluded

    fun isPlaneSwitchChordBlocked(type: KeyType): Boolean = type in planeSwitchChordBlocked

    /** Candidate strip taps/scrolls are allowed normally and during chord hold, never during slide. */
    fun allowsCandidateStrip(planeSwitchMode: PlaneSwitchController.Mode?): Boolean =
        planeSwitchMode != PlaneSwitchController.Mode.SLIDE

    /** Expanding the candidate panel over the key area is disabled while any temporary page switch is active. */
    fun allowsCandidatePanelExpand(planeSwitchMode: PlaneSwitchController.Mode?): Boolean =
        planeSwitchMode == null

    /** Portrait T9 top pinyin bar taps/scrolls are allowed normally and during chord hold, never during slide. */
    fun allowsPinyinBar(planeSwitchMode: PlaneSwitchController.Mode?): Boolean =
        planeSwitchMode != PlaneSwitchController.Mode.SLIDE

    fun isShiftSlideTarget(type: KeyType): Boolean = type in shiftSlideAllowed
}
