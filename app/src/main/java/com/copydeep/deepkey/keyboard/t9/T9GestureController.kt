package com.copydeep.deepkey.keyboard.t9

import com.copydeep.deepkey.keyboard.KeyType
import com.copydeep.deepkey.keyboard.tuning.GestureTuning
import com.copydeep.deepkey.keyboard.tuning.ResolvedCancelThresholds
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/** Pure-Kotlin axis-aligned bounds used by [T9GestureController] and cross-popup geometry. */
data class T9Rect(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
) {
    val width: Float get() = right - left
    val height: Float get() = bottom - top
    val centerX: Float get() = (left + right) * 0.5f
    val centerY: Float get() = (top + bottom) * 0.5f

    fun contains(x: Float, y: Float): Boolean =
        x >= left && x <= right && y >= top && y <= bottom

    fun squaredDistanceTo(x: Float, y: Float): Float {
        val dx = when {
            x < left -> left - x
            x > right -> x - right
            else -> 0f
        }
        val dy = when {
            y < top -> top - y
            y > bottom -> y - bottom
            else -> 0f
        }
        return dx * dx + dy * dy
    }
}

/** Selection target inside an open T9 cross / inverted-T long-press popup. */
enum class T9CrossPopupSelection {
    CENTER,
    LEFT,
    UP,
    RIGHT,
    DOWN,
    /** Finger dragged past the cancel threshold: popup remains visible with no blue highlight; lift cancels. */
    NONE,
    ;

    fun toDirectionOrNull(): T9FlickDirection? = when (this) {
        LEFT -> T9FlickDirection.LEFT
        UP -> T9FlickDirection.UP
        RIGHT -> T9FlickDirection.RIGHT
        DOWN -> T9FlickDirection.DOWN
        CENTER, NONE -> null
    }
}

/** Resolved rectangles for the center cell and valid arms of a T9 cross / inverted-T popup. */
data class T9CrossPopupCells(
    val center: T9Rect,
    val left: T9Rect,
    val up: T9Rect,
    val right: T9Rect,
    val down: T9Rect?,
) {
    fun rectFor(selection: T9CrossPopupSelection): T9Rect? = when (selection) {
        T9CrossPopupSelection.CENTER -> center
        T9CrossPopupSelection.LEFT -> left
        T9CrossPopupSelection.UP -> up
        T9CrossPopupSelection.RIGHT -> right
        T9CrossPopupSelection.DOWN -> down
        T9CrossPopupSelection.NONE -> null
    }

    /**
     * Resolves the active cell of an open T9 cross / inverted-T popup:
     * - Inside any valid cell selects that cell.
     * - Outside all cells, evaluates the smooth elliptical overflow past each
     *   valid cell's boundary using [cancelThresholds] (horizontal anchored to
     *   key width, vertical anchored to key height):
     *   - If still inside at least one valid cell's cancel envelope (`normSq < 1f`),
     *     snaps smoothly to the cell with the smallest normalized overflow.
     *   - Once outside every valid cell's cancel envelope, clears the highlight
     *     to [T9CrossPopupSelection.NONE] (keeping the cross visible; lifting cancels).
     */
    fun hitTest(
        x: Float,
        y: Float,
        cancelThresholds: ResolvedCancelThresholds,
    ): T9CrossPopupSelection {
        if (center.contains(x, y)) return T9CrossPopupSelection.CENTER
        if (left.contains(x, y)) return T9CrossPopupSelection.LEFT
        if (up.contains(x, y)) return T9CrossPopupSelection.UP
        if (right.contains(x, y)) return T9CrossPopupSelection.RIGHT
        if (down != null && down.contains(x, y)) return T9CrossPopupSelection.DOWN

        var bestNearest = T9CrossPopupSelection.CENTER
        var bestDistSq = Float.POSITIVE_INFINITY
        var bestInEnvelope: T9CrossPopupSelection? = null
        var bestNormSq = 1f

        fun check(sel: T9CrossPopupSelection, rect: T9Rect?) {
            if (rect == null) return
            val d = rect.squaredDistanceTo(x, y)
            if (d < bestDistSq) {
                bestDistSq = d
                bestNearest = sel
            }
            if (cancelThresholds.hasAny) {
                val normSq = cancelThresholds.normalizedOverflowSquared(
                    overflowLeft = rect.left - x,
                    overflowRight = x - rect.right,
                    overflowUp = rect.top - y,
                    overflowDown = y - rect.bottom,
                )
                if (normSq < bestNormSq) {
                    bestNormSq = normSq
                    bestInEnvelope = sel
                }
            }
        }
        check(T9CrossPopupSelection.CENTER, center)
        check(T9CrossPopupSelection.LEFT, left)
        check(T9CrossPopupSelection.UP, up)
        check(T9CrossPopupSelection.RIGHT, right)
        check(T9CrossPopupSelection.DOWN, down)

        return if (cancelThresholds.hasAny) {
            bestInEnvelope ?: T9CrossPopupSelection.NONE
        } else {
            bestNearest
        }
    }

    companion object {
        /**
         * Builds the fused cross / inverted-T cell geometry aligned to the T9
         * grid pitch (`colPitchPx` horizontally, `rowPitchPx` vertically),
         * clamped horizontally inside `[contentLeftPx, contentRightPx]`.
         */
        fun compute(
            keyBounds: T9Rect,
            directions: T9KeyDirections,
            colPitchPx: Float,
            rowPitchPx: Float,
            contentLeftPx: Float,
            contentRightPx: Float,
        ): T9CrossPopupCells {
            val leftArmLeft = max(contentLeftPx, keyBounds.left - colPitchPx)
            val rightArmRight = min(contentRightPx, keyBounds.right + colPitchPx)
            val leftRect = T9Rect(leftArmLeft, keyBounds.top, keyBounds.left, keyBounds.bottom)
            val rightRect = T9Rect(keyBounds.right, keyBounds.top, rightArmRight, keyBounds.bottom)
            val upRect = T9Rect(keyBounds.left, keyBounds.top - rowPitchPx, keyBounds.right, keyBounds.top)
            val downRect = if (directions.down != null) {
                T9Rect(keyBounds.left, keyBounds.bottom, keyBounds.right, keyBounds.bottom + rowPitchPx)
            } else {
                null
            }
            return T9CrossPopupCells(
                center = keyBounds,
                left = leftRect,
                up = upRect,
                right = rightRect,
                down = downRect,
            )
        }
    }
}

/** Snapshot of an open T9 cross / inverted-T long-press popup for rendering. */
data class T9CrossPopupState(
    val keyId: String,
    val keyLabel: String,
    val directions: T9KeyDirections,
    val cells: T9CrossPopupCells,
    val selection: T9CrossPopupSelection,
)

/** Snapshot of an active 4-way T9 flick pointed bubble for rendering. */
data class T9FlickBubbleState(
    val keyId: String,
    val keyBounds: T9Rect,
    val direction: T9FlickDirection,
    val option: T9FlickOption,
)

/**
 * Pure-Kotlin gesture state machine for regular keys on T9 grid pages
 * (`LETTERS`, `NUMBERS`, `NUMBERS_MORE`):
 *
 * - **Lock-on numeric / More keys** (`1`–`9`, `0`, 11 More symbols): lock on
 *   press, remain highlighted regardless of finger travel, and always commit
 *   the locked key on release.
 * - **Flickable keys** (8 letter keys + `,。?!` + `.,:`):
 *   1. `PRESSED_INSIDE`: locked on press, highlighted, 400ms cross-popup timer armed.
 *   2. `OUTSIDE_CANCELLED`: finger is outside the key in an invalid direction;
 *      key returns to normal unpressed cap and lifting cancels input. Returning
 *      anywhere inside the key restores `PRESSED_INSIDE` (gray highlight, tap on
 *      lift, without re-arming long-press).
 *   3. `FLICKING(dir)`: entered once the finger crosses the key edge into a valid
 *      direction sector; key turns blank pressed gray and shows the directional
 *      pointed bubble; lifting commits the exact character. Returning inside the
 *      key restores `PRESSED_INSIDE`.
 *   4. `CROSS_POPUP`: opened after holding in `PRESSED_INSIDE` for 400ms; exclusive
 *      modal gesture with boundary-overflow elliptical deselection/cancellation.
 */
class T9GestureController(
    private val host: Host,
    private val longPressMs: Long = GestureTuning().longPressMs,
) {

    interface Host {
        val moveSlopPx: Float
        val colPitchPx: Float
        val rowPitchPx: Float
        val contentLeftPx: Float
        val contentRightPx: Float

        fun crossPopupCancelThresholds(keyBounds: T9Rect): ResolvedCancelThresholds

        fun canOpenCrossPopup(): Boolean
        fun isSlideCrossPopupStillTargeted(pointerId: Int, keyId: String): Boolean = true
        fun scheduleLongPress(pointerId: Int, delayMs: Long, action: () -> Unit)
        fun cancelLongPress(pointerId: Int)
        fun onCrossPopupOpened(pointerId: Int)
        fun onPressFeedback(type: KeyType)
        fun onLongPressOpenFeedback()
        fun onSelectionTickFeedback()
        fun onCommitTap(keyId: String, type: KeyType, commitText: String)
        fun onCommitFlickOption(option: T9FlickOption)
        fun invalidate()
    }

    private sealed interface Phase {
        data object LockedChar : Phase
        data object PressedInside : Phase
        data object OutsideCancelled : Phase
        data class Flicking(val direction: T9FlickDirection) : Phase
        data class CrossPopup(
            val cells: T9CrossPopupCells,
            val cancelThresholds: ResolvedCancelThresholds,
            var selection: T9CrossPopupSelection,
        ) : Phase
    }

    private class Entry(
        val pointerId: Int,
        val keyId: String,
        val keyType: KeyType,
        val keyLabel: String,
        val tapCommitText: String,
        /** Visual key cap bounds (used to anchor flick bubbles and cross popups). */
        val bounds: T9Rect,
        /** Seamless touch bounds (key cap + half inter-key gaps, clamped to grid edges). */
        val hitBounds: T9Rect,
        val directions: T9KeyDirections?,
        val downX: Float,
        val downY: Float,
        var phase: Phase,
        var longPressArmed: Boolean,
    )

    private class PendingSlideCrossPopup(
        val pointerId: Int,
        val keyId: String,
        val keyType: KeyType,
        val keyLabel: String,
        val tapCommitText: String,
        val bounds: T9Rect,
        val directions: T9KeyDirections,
        var lastX: Float,
        var lastY: Float,
    )

    private val entries = LinkedHashMap<Int, Entry>()
    private val pendingSlidePopups = LinkedHashMap<Int, PendingSlideCrossPopup>()
    private var crossPopupPointerId = -1
    private var popupCacheDirty = true
    private var cachedCrossPopupState: T9CrossPopupState? = null
    private var cachedFlickBubbleState: T9FlickBubbleState? = null

    val isCrossPopupActive: Boolean
        get() = crossPopupPointerId >= 0 && entries[crossPopupPointerId]?.phase is Phase.CrossPopup

    fun isCrossPopupActiveFor(pointerId: Int): Boolean =
        crossPopupPointerId == pointerId && entries[pointerId]?.phase is Phase.CrossPopup

    val crossPopupState: T9CrossPopupState?
        get() {
            ensurePopupCache()
            return cachedCrossPopupState
        }

    val flickBubbleState: T9FlickBubbleState?
        get() {
            ensurePopupCache()
            return cachedFlickBubbleState
        }

    private fun ensurePopupCache() {
        if (!popupCacheDirty) return
        popupCacheDirty = false
        val crossEntry = entries[crossPopupPointerId]
        val crossPhase = crossEntry?.phase as? Phase.CrossPopup
        val crossDirs = crossEntry?.directions
        if (crossEntry != null && crossPhase != null && crossDirs != null) {
            cachedCrossPopupState = T9CrossPopupState(
                keyId = crossEntry.keyId,
                keyLabel = crossEntry.keyLabel,
                directions = crossDirs,
                cells = crossPhase.cells,
                selection = crossPhase.selection,
            )
            cachedFlickBubbleState = null
            return
        }
        cachedCrossPopupState = null
        var flickResult: T9FlickBubbleState? = null
        for (entry in entries.values) {
            val flick = entry.phase as? Phase.Flicking ?: continue
            val option = entry.directions?.get(flick.direction) ?: continue
            flickResult = T9FlickBubbleState(
                keyId = entry.keyId,
                keyBounds = entry.bounds,
                direction = flick.direction,
                option = option,
            )
            break
        }
        cachedFlickBubbleState = flickResult
    }

    private fun invalidatePopupState() {
        popupCacheDirty = true
        host.invalidate()
    }

    /** Key ID whose cap should render blank pressed gray under a flick bubble. */
    val blankKeyId: String?
        get() = flickBubbleState?.keyId

    /** True when [keyId] should paint its pressed gray highlight. */
    fun isKeyHighlighted(keyId: String): Boolean {
        for (entry in entries.values) {
            if (entry.keyId != keyId) continue
            when (entry.phase) {
                Phase.LockedChar,
                Phase.PressedInside,
                is Phase.Flicking,
                -> return true
                Phase.OutsideCancelled,
                is Phase.CrossPopup,
                -> Unit
            }
        }
        return false
    }

    fun ownsPointer(pointerId: Int): Boolean = pointerId in entries

    /** Invokes [action] for each active T9 pointer ID; returns true if [action] short-circuited. */
    fun forEachActivePointer(action: (Int) -> Boolean): Boolean {
        for (pointerId in entries.keys) {
            if (action(pointerId)) return true
        }
        return false
    }

    private fun hasOtherFlickingPointer(pointerId: Int): Boolean {
        for (entry in entries.values) {
            if (entry.pointerId != pointerId && entry.phase is Phase.Flicking) return true
        }
        return false
    }

    /**
     * Attempts to claim a pointer press on a T9 grid key. Returns `true` for
     * lock-on numeric/More keys and flickable letter/punctuation keys; returns
     * `false` for function keys (`123`, `拼音`, `#@¥`, Globe, Delete, `^^`,
     * `分隔`, `更多`, `选拼音`, `空格`, `换行`) so [com.copydeep.deepkey.keyboard.gesture.KeyGestureCoordinator]
     * handles them with standard isolated/trackpad/repeat/menu behaviour.
     */
    fun onPointerDown(
        pointerId: Int,
        keyId: String,
        keyType: KeyType,
        keyLabel: String,
        tapCommitText: String,
        bounds: T9Rect,
        x: Float,
        y: Float,
        hitBounds: T9Rect = bounds,
    ): Boolean {
        val lockOn = T9FlickSpec.isLockOnPressKey(keyType)
        val directions = if (T9FlickSpec.isFlickableKey(keyType, keyId)) {
            T9FlickSpec.directionsFor(keyId)
        } else {
            null
        }
        if (!lockOn && directions == null) return false

        // Ignore secondary touches while an exclusive cross popup is open.
        if (isCrossPopupActive) return true

        cancelSlideCrossPopup(pointerId)
        cancelEntryTimer(pointerId)
        val phase: Phase = if (lockOn) Phase.LockedChar else Phase.PressedInside
        val entry = Entry(
            pointerId = pointerId,
            keyId = keyId,
            keyType = keyType,
            keyLabel = keyLabel,
            tapCommitText = tapCommitText,
            bounds = bounds,
            hitBounds = hitBounds,
            directions = directions,
            downX = x,
            downY = y,
            phase = phase,
            longPressArmed = !lockOn,
        )
        entries[pointerId] = entry
        host.onPressFeedback(keyType)

        if (!lockOn && directions != null) {
            host.scheduleLongPress(pointerId, longPressMs) {
                openCrossPopup(pointerId)
            }
        }
        invalidatePopupState()
        return true
    }

    /** Updates the gesture state for [pointerId] during `ACTION_MOVE`. */
    fun onPointerMove(pointerId: Int, x: Float, y: Float) {
        val entry = entries[pointerId] ?: return
        when (val phase = entry.phase) {
            Phase.LockedChar -> {
                // Digit / More keys remain locked and highlighted anywhere on screen.
                return
            }

            is Phase.CrossPopup -> {
                val next = phase.cells.hitTest(
                    x = x,
                    y = y,
                    cancelThresholds = phase.cancelThresholds,
                )
                if (next != phase.selection) {
                    phase.selection = next
                    if (next != T9CrossPopupSelection.NONE) {
                        host.onSelectionTickFeedback()
                    }
                    invalidatePopupState()
                }
                return
            }

            Phase.PressedInside -> {
                val dirs = entry.directions ?: return
                val dx = x - entry.downX
                val dy = y - entry.downY
                val dist = hypot(dx, dy)
                if (entry.longPressArmed && dist >= host.moveSlopPx) {
                    disarmLongPress(entry)
                }
                if (entry.hitBounds.contains(x, y)) {
                    return
                }
                // Finger crossed outside the key's hit bounds: enter FLICKING if valid sector
                // and no other pointer currently owns the single flick bubble slot,
                // else OUTSIDE_CANCELLED.
                disarmLongPress(entry)
                val dir = sectorOutsideBounds(entry.hitBounds, x, y)
                entry.phase = if (dirs.hasDirection(dir) && !hasOtherFlickingPointer(pointerId)) {
                    Phase.Flicking(dir)
                } else {
                    Phase.OutsideCancelled
                }
                invalidatePopupState()
            }

            Phase.OutsideCancelled -> {
                val dirs = entry.directions ?: return
                if (entry.hitBounds.contains(x, y)) {
                    // Returning inside the key hit bounds always restores the gray pressed
                    // highlight (without re-arming long-press; lifting commits a tap).
                    entry.phase = Phase.PressedInside
                    invalidatePopupState()
                    return
                }
                val dir = sectorOutsideBounds(entry.hitBounds, x, y)
                if (dirs.hasDirection(dir) && !hasOtherFlickingPointer(pointerId)) {
                    entry.phase = Phase.Flicking(dir)
                    invalidatePopupState()
                }
            }

            is Phase.Flicking -> {
                val dirs = entry.directions ?: return
                if (entry.hitBounds.contains(x, y)) {
                    // Entering anywhere inside the key's hit bounds dismisses the flick
                    // bubble and restores the normal pressed-key highlight (without
                    // re-arming long-press), matching iOS 18's 字母页点按.PNG.
                    entry.phase = Phase.PressedInside
                    invalidatePopupState()
                    return
                }
                val nextDir = sectorOutsideBounds(entry.hitBounds, x, y).takeIf(dirs::hasDirection)
                if (nextDir == null) {
                    entry.phase = Phase.OutsideCancelled
                    invalidatePopupState()
                } else if (nextDir != phase.direction) {
                    entry.phase = Phase.Flicking(nextDir)
                    invalidatePopupState()
                }
            }
        }
    }

    /** Handles pointer release; returns `true` when this controller owned [pointerId]. */
    fun onPointerUp(pointerId: Int): Boolean {
        val entry = entries.remove(pointerId) ?: return false
        popupCacheDirty = true
        disarmLongPress(entry)
        if (crossPopupPointerId == pointerId) {
            crossPopupPointerId = -1
        }
        when (val phase = entry.phase) {
            Phase.LockedChar,
            Phase.PressedInside,
            -> host.onCommitTap(entry.keyId, entry.keyType, entry.tapCommitText)

            Phase.OutsideCancelled -> Unit // Cancelled press; no output.

            is Phase.Flicking -> {
                val option = entry.directions?.get(phase.direction)
                if (option != null) {
                    host.onCommitFlickOption(option)
                }
            }

            is Phase.CrossPopup -> when (val selected = phase.selection) {
                T9CrossPopupSelection.NONE -> Unit // Dragged away past cancel threshold; no output.
                T9CrossPopupSelection.CENTER -> {
                    // On iOS 18, releasing on the center cell of a long-pressed
                    // punctuation key (,。?! or .,: ) directly commits the primary
                    // mark (full-width ， or .) without entering tap-cycling wait state.
                    if (entry.keyType == KeyType.T9_PUNCT_CYCLE) {
                        val primaryOption = entry.directions?.left
                        if (primaryOption != null) {
                            host.onCommitFlickOption(primaryOption)
                        }
                    } else {
                        host.onCommitTap(entry.keyId, entry.keyType, entry.tapCommitText)
                    }
                }
                else -> {
                    val option = selected.toDirectionOrNull()?.let { entry.directions?.get(it) }
                    if (option != null) {
                        host.onCommitFlickOption(option)
                    }
                }
            }
        }
        host.invalidate()
        return true
    }

    /**
     * Schedules a 400ms cross / inverted-T long-press popup while a finger holds
     * a plane-switch key (`拼音` / `123`) and pauses on a flickable T9 key.
     * The pointer is not claimed into [entries] until the timer fires, so quick
     * slide-and-release keeps flowing through [com.copydeep.deepkey.keyboard.gesture.PlaneSwitchController].
     */
    fun scheduleSlideCrossPopup(
        pointerId: Int,
        keyId: String,
        keyType: KeyType,
        keyLabel: String,
        tapCommitText: String,
        bounds: T9Rect,
        x: Float,
        y: Float,
    ) {
        cancelSlideCrossPopup(pointerId)
        if (isCrossPopupActive) return
        if (!T9FlickSpec.isFlickableKey(keyType, keyId)) return
        val directions = T9FlickSpec.directionsFor(keyId) ?: return
        pendingSlidePopups[pointerId] = PendingSlideCrossPopup(
            pointerId = pointerId,
            keyId = keyId,
            keyType = keyType,
            keyLabel = keyLabel,
            tapCommitText = tapCommitText,
            bounds = bounds,
            directions = directions,
            lastX = x,
            lastY = y,
        )
        host.scheduleLongPress(pointerId, longPressMs) {
            openSlideCrossPopup(pointerId)
        }
    }

    /** Tracks the finger's latest coordinates while a slide cross-popup timer is armed. */
    fun updateSlideCrossPopupPosition(pointerId: Int, x: Float, y: Float) {
        val pending = pendingSlidePopups[pointerId] ?: return
        pending.lastX = x
        pending.lastY = y
    }

    /** Cancels any pending slide-triggered cross-popup timer for [pointerId]. */
    fun cancelSlideCrossPopup(pointerId: Int) {
        if (pendingSlidePopups.remove(pointerId) != null) {
            host.cancelLongPress(pointerId)
        }
    }

    /** Drops every tracked pointer except [keepPointerId] (`-1` drops all). */
    fun clearOtherPointers(keepPointerId: Int = -1) {
        var changed = false
        if (pendingSlidePopups.isNotEmpty()) {
            val pendingIt = pendingSlidePopups.entries.iterator()
            while (pendingIt.hasNext()) {
                val (id, _) = pendingIt.next()
                if (id == keepPointerId) continue
                host.cancelLongPress(id)
                pendingIt.remove()
            }
        }
        if (entries.isEmpty()) return
        val iterator = entries.entries.iterator()
        while (iterator.hasNext()) {
            val (id, entry) = iterator.next()
            if (id == keepPointerId) continue
            disarmLongPress(entry)
            if (crossPopupPointerId == id) crossPopupPointerId = -1
            iterator.remove()
            changed = true
        }
        if (changed) invalidatePopupState()
    }

    fun clear() {
        clearOtherPointers(keepPointerId = -1)
    }

    private fun openSlideCrossPopup(pointerId: Int) {
        val pending = pendingSlidePopups.remove(pointerId) ?: return
        if (!host.canOpenCrossPopup()) return
        if (!host.isSlideCrossPopupStillTargeted(pointerId, pending.keyId)) return
        val cells = T9CrossPopupCells.compute(
            keyBounds = pending.bounds,
            directions = pending.directions,
            colPitchPx = host.colPitchPx,
            rowPitchPx = host.rowPitchPx,
            contentLeftPx = host.contentLeftPx,
            contentRightPx = host.contentRightPx,
        )
        entries[pointerId] = Entry(
            pointerId = pointerId,
            keyId = pending.keyId,
            keyType = pending.keyType,
            keyLabel = pending.keyLabel,
            tapCommitText = pending.tapCommitText,
            bounds = pending.bounds,
            hitBounds = pending.bounds,
            directions = pending.directions,
            downX = pending.lastX,
            downY = pending.lastY,
            phase = Phase.CrossPopup(
                cells = cells,
                cancelThresholds = host.crossPopupCancelThresholds(pending.bounds),
                selection = T9CrossPopupSelection.CENTER,
            ),
            longPressArmed = false,
        )
        crossPopupPointerId = pointerId
        popupCacheDirty = true
        clearOtherPointers(keepPointerId = pointerId)
        host.onCrossPopupOpened(pointerId)
        host.onLongPressOpenFeedback()
        invalidatePopupState()
    }

    private fun openCrossPopup(pointerId: Int) {
        val entry = entries[pointerId] ?: return
        if (entry.phase != Phase.PressedInside) return
        val dirs = entry.directions ?: return
        if (!host.canOpenCrossPopup()) return
        entry.longPressArmed = false
        val cells = T9CrossPopupCells.compute(
            keyBounds = entry.bounds,
            directions = dirs,
            colPitchPx = host.colPitchPx,
            rowPitchPx = host.rowPitchPx,
            contentLeftPx = host.contentLeftPx,
            contentRightPx = host.contentRightPx,
        )
        crossPopupPointerId = pointerId
        entry.phase = Phase.CrossPopup(
            cells = cells,
            cancelThresholds = host.crossPopupCancelThresholds(entry.bounds),
            selection = T9CrossPopupSelection.CENTER,
        )
        popupCacheDirty = true
        clearOtherPointers(keepPointerId = pointerId)
        host.onCrossPopupOpened(pointerId)
        host.onLongPressOpenFeedback()
        invalidatePopupState()
    }

    private fun disarmLongPress(entry: Entry) {
        if (!entry.longPressArmed) return
        entry.longPressArmed = false
        host.cancelLongPress(entry.pointerId)
    }

    private fun cancelEntryTimer(pointerId: Int) {
        entries[pointerId]?.let(::disarmLongPress)
    }

    internal companion object {
        fun dominantDirection(dx: Float, dy: Float): T9FlickDirection =
            if (abs(dx) >= abs(dy)) {
                if (dx < 0f) T9FlickDirection.LEFT else T9FlickDirection.RIGHT
            } else {
                if (dy < 0f) T9FlickDirection.UP else T9FlickDirection.DOWN
            }

        /**
         * Resolves the cardinal sector of a point outside [bounds] using
         * aspect-normalized offsets so the 4 sector rays pass cleanly through
         * the 4 corners of [bounds].
         */
        fun sectorOutsideBounds(bounds: T9Rect, x: Float, y: Float): T9FlickDirection {
            val halfW = max(1f, bounds.width * 0.5f)
            val halfH = max(1f, bounds.height * 0.5f)
            val nx = (x - bounds.centerX) / halfW
            val ny = (y - bounds.centerY) / halfH
            return dominantDirection(nx, ny)
        }
    }
}
