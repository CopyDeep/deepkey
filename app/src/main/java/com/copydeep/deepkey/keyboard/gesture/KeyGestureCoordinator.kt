package com.copydeep.deepkey.keyboard.gesture

import android.os.SystemClock
import android.util.SparseArray
import android.util.SparseBooleanArray
import android.util.SparseLongArray
import android.view.MotionEvent
import com.copydeep.deepkey.keyboard.KeyRect
import com.copydeep.deepkey.keyboard.KeyType
import com.copydeep.deepkey.keyboard.SecondaryKeyLabels
import com.copydeep.deepkey.keyboard.KeyboardView
import com.copydeep.deepkey.keyboard.candidate.CandidateTouchController
import com.copydeep.deepkey.keyboard.core.FeedbackPolicy

/**
 * Multi-pointer key gesture coordinator.
 *
 * Tracks which pointer holds which key and the character each pointer will
 * commit, routing events to the view's Shift, temporary plane-switch,
 * delete-repeat, space-trackpad, language-menu and popup controllers.
 * Candidate-strip and expanded-panel touch handling lives in
 * [CandidateTouchController].
 */
class KeyGestureCoordinator(
    private val view: KeyboardView,
    private val clock: () -> Long = SystemClock::uptimeMillis,
) {

    private val pressed = SparseArray<KeyRect>()
    private val pressedDownAt = SparseLongArray()
    private val pendingText = SparseArray<String>()
    /** Pointers that originated on a slide-capable key (CHAR, KAOMOJI, or SPACE). */
    private val slideCapablePointers = SparseBooleanArray()
    private val lingeringPressed = HashMap<String, Runnable>()

    /** At most one Slide to Type trace is collected at a time. */
    private val glideSessions = HashMap<Int, GlideSession>()

    /** Per-pointer slide-up session for the secondary character above a letter key. */
    private val swipeUpSessions = HashMap<Int, SwipeUpSession>()

    private class SwipeUpSession(
        val keyId: String,
        val startX: Float,
        val startY: Float,
        val symbol: String,
        val keyWidthPx: Float,
        val keyHeightPx: Float,
    ) {
        var active: Boolean = false

        fun shouldActivate(x: Float, y: Float): Boolean {
            val upward = startY - y
            val drift = kotlin.math.abs(x - startX)
            return upward >= keyHeightPx * SWIPE_UP_TRIGGER_FRACTION &&
                drift <= keyWidthPx * SWIPE_UP_MAX_DRIFT_FRACTION
        }

        companion object {
            const val SWIPE_UP_TRIGGER_FRACTION = 0.30f
            const val SWIPE_UP_MAX_DRIFT_FRACTION = 0.8f
        }
    }

    private class GlideSession(startX: Float, startY: Float) {
        val points = ArrayList<Float>(128)
        val visitedLetters = HashSet<Char>(8)
        var pathLengthPx = 0f
            private set
        private var lastX = startX
        private var lastY = startY

        init {
            points.add(startX)
            points.add(startY)
        }

        fun move(x: Float, y: Float, letter: Char?) {
            val dx = x - lastX
            val dy = y - lastY
            val distance = kotlin.math.sqrt(dx * dx + dy * dy)
            if (distance < MOVE_SAMPLE_PX) return
            pathLengthPx += distance
            lastX = x
            lastY = y
            if (points.size < MAX_POINTS * 2) {
                points.add(x)
                points.add(y)
            }
            if (letter != null) visitedLetters.add(letter)
        }

        fun finish(x: Float, y: Float) {
            val dx = x - lastX
            val dy = y - lastY
            val distance = kotlin.math.sqrt(dx * dx + dy * dy)
            pathLengthPx += distance
            lastX = x
            lastY = y
            if (points.size < MAX_POINTS * 2) {
                points.add(x)
                points.add(y)
            }
        }

        fun qualifies(): Boolean =
            visitedLetters.size >= MIN_GLIDE_LETTERS && points.size >= 3

        fun toFloatArray(): FloatArray = FloatArray(points.size) { points[it] }

        companion object {
            const val MOVE_SAMPLE_PX = 2f
            const val MAX_POINTS = 320
            const val MIN_GLIDE_LETTERS = 3
        }
    }

    /** Handles the key part of ACTION_DOWN / ACTION_POINTER_DOWN. */
    fun onPointerDown(event: MotionEvent, index: Int) {
        if (view.hasExclusiveModalGesture()) return
        view.quickTypeFade.clearArm()
        val pointerId = event.getPointerId(index)
        val x = event.getX(index)
        val y = event.getY(index)
        val key = view.findKey(x, y) ?: return

        if (view.planeSwitch.isActive &&
            pointerId != view.planeSwitch.activePointerId &&
            GesturePolicy.isPlaneSwitchChordBlocked(key.key.type)
        ) {
            // While a temporary plane switch is held (PENDING/CHORD), secondary
            // page/sub-page switch keys are ignored so the primary hold stays intact.
            return
        }
        val switchTarget = view.switchTargetFor(key.key.type)
        if (switchTarget != null) {
            view.cancelCompetingGestures(
                except = KeyboardView.ModalGesture.PLANE_SWITCH,
                keepPointerId = pointerId,
            )
            view.feedback(FeedbackPolicy.eventForKey(key.key.type))
            view.planeSwitch.begin(pointerId, switchTarget, x, y)
            return
        }
        // Disabled page-switch keys (e.g. T9 `拼音` in locked-numeric fields)
        // must stay completely inert with no press highlight or feedback.
        if (key.key.type == KeyType.SWITCH_ALPHA ||
            key.key.type == KeyType.SWITCH_NUMBERS ||
            key.key.type == KeyType.SWITCH_SYMBOLS
        ) {
            return
        }
        // A second finger on Shift, Delete, Space, or Globe while one already owns it is ignored.
        if (key.key.type == KeyType.SHIFT && (view.shift.isHeld || view.shift.isSliding)) return
        if (key.key.type == KeyType.DELETE && (view.deleteRepeat.isActive || isKeyTypePressed(KeyType.DELETE))) return
        if (key.key.type == KeyType.SPACE && (view.trackpad.activePointerId >= 0 || isKeyTypePressed(KeyType.SPACE))) return
        if (key.key.type == KeyType.LANGUAGE && view.languageMenu.activePointerId >= 0) return

        if (view.planeSwitch.isActive && pointerId != view.planeSwitch.activePointerId) {
            view.planeSwitch.onChordInteraction()
        }
        pressed.put(pointerId, key)
        pressedDownAt.put(pointerId, clock())
        if (!view.isT9Grid && GesturePolicy.isPlainSlideTarget(key.key.type)) {
            slideCapablePointers.put(pointerId, true)
        } else {
            slideCapablePointers.delete(pointerId)
        }
        if (canStartGlide(key)) {
            // Only the primary gesture pointer owns a glide; a second finger cancels it
            // and keeps the regular two-thumb/chord behaviour.
            if (glideSessions.isNotEmpty()) glideSessions.clear()
            glideSessions[pointerId] = GlideSession(x, y).also { it.visitedLetters.add(glideLetterOf(key)!!) }
        } else {
            if (glideSessions.isNotEmpty()) glideSessions.clear()
        }
        val secondary = SecondaryKeyLabels.forKey(
            plane = view.plane,
            key = key.key,
            chineseKeyboard = view.inputMode.isChinese,
        )
        if (secondary != null) {
            if (swipeUpSessions.isNotEmpty()) {
                swipeUpSessions.clear()
                view.swipeUpKeyId = null
            }
            swipeUpSessions[pointerId] = SwipeUpSession(
                keyId = key.key.id,
                startX = x,
                startY = y,
                symbol = secondary,
                keyWidthPx = key.rect.width(),
                keyHeightPx = key.rect.height(),
            )
        } else if (swipeUpSessions.isNotEmpty()) {
            // A second pointer (or a non-letter key) cancels the pending slide-up.
            swipeUpSessions.clear()
            view.swipeUpKeyId = null
        }
        cancelLingeringPress(key.key.id)
        view.feedback(FeedbackPolicy.eventForKey(key.key.type))
        if (key.key.type == KeyType.LANGUAGE) {
            view.languageMenu.start(pointerId, key, x, y)
        }
        if (key.key.type == KeyType.SHIFT) {
            view.shift.onShiftDown(pointerId)
        }
        if (!view.isT9Grid) {
            if (key.key.type == KeyType.CHAR) {
                pressCharKey(pointerId, key, x, notifyChord = true)
            }
        } else if (key.key.type == KeyType.CHAR) {
            pendingText.put(pointerId, view.labelOf(key.key))
        }
        when (key.key.type) {
            KeyType.DELETE -> view.deleteRepeat.start(pointerId)
            KeyType.SPACE -> view.trackpad.start(pointerId, x)
            else -> Unit
        }
        view.invalidate()
    }

    /** Handles every key pointer during ACTION_MOVE. */
    fun onMove(event: MotionEvent) {
        for (i in 0 until event.pointerCount) {
            val pointerId = event.getPointerId(i)
            val x = event.getX(i)
            val y = event.getY(i)
            // An open accent menu owns the gesture: move its highlight or
            // cancel the press, and ignore other pointers so a finger held
            // before the menu opened cannot slide into keys and dismiss it.
            if (view.popupController.isAccentActiveFor(pointerId)) {
                val cancelled = handleAccentMove(pointerId, x, y)
                if (cancelled) {
                    if (pointerId == view.planeSwitch.activePointerId) {
                        // A cancelled plane-switch press leaves no output and
                        // returns to the plane the user started from.
                        view.planeSwitch.cancel(revert = true)
                    } else if (pointerId == view.shift.slidePointerId) {
                        cancelShiftSlide(pointerId)
                    }
                }
                continue
            }
            if (view.popupController.accentActive) continue
            val menuWasActive = view.languageMenu.isActive
            if (view.languageMenu.move(pointerId, x, y)) {
                if (menuWasActive && !view.languageMenu.isActive) {
                    // Dragging far enough right cancelled the open globe menu;
                    // drop the press so lifting or sliding further has no action.
                    removePointer(pointerId)
                    view.invalidate()
                }
                continue
            }
            if (view.languageMenu.isActive) continue
            if (view.trackpad.isDictationGesture(pointerId)) continue
            // Once active, the spacebar trackpad owns the keyboard regardless
            // of where the finger travels (including outside the key area), and
            // other pointers must not interfere.
            if (view.trackpad.isActive) {
                if (pointerId == view.trackpad.activePointerId) {
                    view.trackpad.move(x)
                }
                continue
            }
            if (view.deleteRepeat.isRepeating && pointerId != view.deleteRepeat.activePointerId) {
                continue
            }
            if (pointerId == view.planeSwitch.activePointerId) {
                view.planeSwitch.update(pointerId, x, y)
                continue
            }
            if (pointerId == view.shift.slidePointerId) {
                glideSessions.remove(pointerId)
                handleShiftSlideMove(pointerId, x, y)
                continue
            }

            val swipeUp = swipeUpSessions[pointerId]
            if (swipeUp != null) {
                if (view.popupController.isAccentActiveFor(pointerId)) {
                    cancelSwipeUp(pointerId)
                } else if (!swipeUp.active && swipeUp.shouldActivate(x, y)) {
                    swipeUp.active = true
                    glideSessions.remove(pointerId)
                    if (view.popupController.ownsCallout(pointerId)) {
                        view.popupController.dismissCallout()
                    }
                    view.popupController.clearPreview(pointerId)
                    view.geometry.keyRects.firstOrNull { it.key.id == swipeUp.keyId }?.let { rect ->
                        pressed.put(pointerId, rect)
                    }
                    view.swipeUpKeyId = swipeUp.keyId
                    view.invalidate()
                    continue
                }
                if (swipeUp.active) continue
            }

            glideSessions[pointerId]?.let { session ->
                if (view.popupController.isAccentActiveFor(pointerId)) {
                    glideSessions.remove(pointerId)
                } else {
                    session.move(x, y, glideLetterAt(x, y))
                }
            }

            val key = pressed.get(pointerId)
            val target = view.findKey(x, y)
            if (key == null) {
                if (slideCapablePointers.get(pointerId)) {
                    handlePlainSlideTarget(pointerId, target, x, y)
                }
                continue
            }

            if (key.key.type == KeyType.SPACE &&
                pointerId == view.trackpad.activePointerId
            ) {
                // Before long-press activates, allow small movement inside
                // Space (matched by key.id to survive rebuild()). Sliding off
                // Space cancels the pending trackpad and falls through to a
                // regular slide; returning to Space will not re-arm trackpad.
                if (target != null && target.key.id == key.key.id) {
                    pressed.put(pointerId, target)
                    view.trackpad.move(x)
                    continue
                }
            }

            if (target != null && target.key.id == key.key.id) {
                // Keep the latest KeyRect instance in case rebuild() ran mid-press.
                pressed.put(pointerId, target)
                view.popupController.updatePendingAccentX(pointerId, x)
                continue
            }
            switchPressedKey(pointerId, key, target, x, y)
        }
    }

    /** Handles the key part of ACTION_UP / ACTION_POINTER_UP. */
    fun onPointerUp(event: MotionEvent, index: Int) {
        val pointerId = event.getPointerId(index)

        val swipeUp = swipeUpSessions.remove(pointerId)
        if (swipeUp != null) {
            if (view.swipeUpKeyId == swipeUp.keyId) view.swipeUpKeyId = null
            if (swipeUp.active && !view.popupController.isAccentActiveFor(pointerId)) {
                if (view.popupController.ownsCallout(pointerId)) {
                    view.popupController.dismissCallout()
                }
                view.popupController.clearPreview(pointerId)
                removePointer(pointerId)
                view.listener?.onAccentChar(swipeUp.symbol)
                view.invalidate()
                return
            }
        }

        if (view.languageMenu.up(pointerId)) {
            removePointer(pointerId)
            view.invalidate()
            return
        }
        if (view.languageMenu.isActive) {
            // Another finger lifted while the globe menu owns the gesture.
            cleanupSecondaryPointer(pointerId, releaseShiftHold = false)
            return
        }
        if (view.popupController.accentActive &&
            !view.popupController.isAccentActiveFor(pointerId)
        ) {
            // Another finger lifted while an accent menu owns the gesture.
            // If it was the chord plane-switch finger, drop the hold without
            // reverting the plane so the open accent menu stays undisturbed.
            if (pointerId == view.planeSwitch.activePointerId) {
                removePointer(pointerId)
                view.planeSwitch.cancel(revert = false)
                view.invalidate()
            } else {
                // Release a held Shift chord cleanly, without disturbing the accent menu.
                cleanupSecondaryPointer(pointerId, releaseShiftHold = true)
            }
            return
        }
        if (view.t9Gesture.isCrossPopupActive &&
            !view.t9Gesture.isCrossPopupActiveFor(pointerId)
        ) {
            // Another finger lifted while a T9 cross popup owns the keyboard.
            // If it was the chord plane-switch finger, drop the hold without
            // switching pages so the open cross popup stays undisturbed.
            if (pointerId == view.planeSwitch.activePointerId) {
                view.planeSwitch.cancel(revert = false)
            } else {
                cleanupSecondaryPointer(pointerId, releaseShiftHold = false)
            }
            return
        }
        if (view.trackpad.isActive && pointerId != view.trackpad.activePointerId) {
            // Another finger lifted while the spacebar trackpad owns the gesture.
            cleanupSecondaryPointer(pointerId, releaseShiftHold = false)
            return
        }
        if (view.deleteRepeat.isRepeating && pointerId != view.deleteRepeat.activePointerId) {
            // Another finger lifted while delete-repeat owns the gesture.
            cleanupSecondaryPointer(pointerId, releaseShiftHold = false)
            return
        }

        if (pointerId == view.planeSwitch.activePointerId) {
            if (view.commitAccentIfActive(pointerId)) {
                // The accent replaced the slide target; finish the temporary
                // plane switch without also committing the key underneath.
                view.planeSwitch.cancel(revert = true)
            } else {
                view.planeSwitch.commit(pointerId)
            }
            return
        }
        if (pointerId == view.shift.slidePointerId) {
            if (view.popupController.isAccentActiveFor(pointerId)) {
                removePointer(pointerId)
                // Clear temporary slide state before committing so synchronous
                // setAutoCaps() updates (e.g. CAP_CHARACTERS) are not suppressed.
                view.shift.clearSlide()
                view.commitAccentIfActive(pointerId)
                view.invalidate()
                return
            }
            val slideKey = pressed.get(pointerId)
            val slidePending = pendingText.get(pointerId)
            if (slideKey != null) {
                removePointer(pointerId)
                if (view.popupController.ownsCallout(pointerId)) {
                    view.popupController.releaseCallout(pointerId)
                }
                if (slideKey.key.type == KeyType.SPACE) {
                    // Space performs its own action; end the temporary Shift
                    // state first so auto-caps can re-evaluate.
                    view.shift.restoreAfterSlide()
                    view.performKey(slideKey, null)
                } else {
                    view.shift.clearSlide()
                    view.performKey(slideKey, slidePending)
                }
            } else {
                // Released on a blacklisted key: no output; restore the Shift
                // state from before the hold.
                cancelShiftSlide(pointerId)
            }
            view.invalidate()
            return
        }

        val pendingGlide = glideSessions.remove(pointerId)
        if (pendingGlide != null &&
            !view.popupController.isAccentActiveFor(pointerId) &&
            pointerId != view.shift.slidePointerId &&
            pointerId != view.shift.holdPointerId
        ) {
            pendingGlide.finish(event.getX(index), event.getY(index))
            if (pendingGlide.qualifies() &&
                view.width > 0 &&
                pendingGlide.pathLengthPx / view.width >= MIN_GLIDE_PATH_WIDTH_FRACTION
            ) {
                val trace = view.buildGlideTrace(pendingGlide.toFloatArray())
                if (trace != null) {
                    if (view.popupController.ownsCallout(pointerId)) {
                        view.popupController.dismissCallout()
                    }
                    view.popupController.clearPreview(pointerId)
                    removePointer(pointerId)
                    view.listener?.onGlide(trace)
                    view.invalidate()
                    return
                }
            }
        }

        val key = pressed.get(pointerId)
        val downAt = pressedDownAt.get(pointerId, 0L)
        val pending = pendingText.get(pointerId)
        removePointer(pointerId)

        if (view.commitAccentIfActive(pointerId)) {
            return
        }

        if (pointerId == view.shift.holdPointerId) {
            view.shift.onShiftUp()
            if (view.popupController.ownsCallout(pointerId)) {
                view.popupController.dismissCallout()
            }
            view.invalidate()
            return
        }

        if (pointerId == view.deleteRepeat.activePointerId || key?.key?.type == KeyType.DELETE) {
            // The character was deleted on press; releasing only stops the
            // repeat (if still active) and never deletes again even after
            // auto-stopping at document start [0, 0].
            if (pointerId == view.deleteRepeat.activePointerId) {
                view.deleteRepeat.cancel()
            }
            if (key != null) retainPressHighlightIfNeeded(key, downAt)
            if (view.popupController.ownsCallout(pointerId)) {
                view.popupController.dismissCallout()
            }
        } else if (pointerId == view.trackpad.activePointerId) {
            val wasTrackpad = view.trackpad.isActive
            val wasDictation = view.trackpad.isDictationGesture(pointerId)
            view.trackpad.cancel()
            if (view.popupController.ownsCallout(pointerId)) {
                view.popupController.dismissCallout()
            }
            if (wasTrackpad) {
                view.onTrackpadEnded()
            } else if (!wasDictation && key != null) {
                view.performKey(key, pending)
            }
        } else if (key != null && !view.trackpad.isActive) {
            // Only the finger that opened a callout may release it; other
            // fingers lifting must not clear an unrelated popup.
            if (view.popupController.ownsCallout(pointerId)) {
                view.popupController.releaseCallout(pointerId)
            }
            if (key.key.type == KeyType.RETURN) {
                retainPressHighlightIfNeeded(key, downAt)
            }
            val tapHint = if (key.key.type == KeyType.CHAR) {
                view.findLetterTapHint(event.getX(index), event.getY(index), key)
            } else {
                null
            }
            view.performKey(key, pending, tapHint)
        }
        view.invalidate()
    }

    /** Stops any held chord pointers from sliding onto keys of the newly switched plane. */
    fun lockSlideOnPlaneSwitch() {
        slideCapablePointers.clear()
    }

    private fun isKeyTypePressed(type: KeyType): Boolean {
        for (i in 0 until pressed.size()) {
            if (pressed.valueAt(i).key.type == type) return true
        }
        return false
    }

    fun clear() {
        clearLingeringPresses()
        pressed.clear()
        pressedDownAt.clear()
        pendingText.clear()
        slideCapablePointers.clear()
        glideSessions.clear()
        swipeUpSessions.clear()
        view.swipeUpKeyId = null
    }

    private fun cancelSwipeUp(pointerId: Int) {
        if (swipeUpSessions.remove(pointerId) != null) {
            view.swipeUpKeyId = null
            view.invalidate()
        }
    }

    private fun canStartGlide(key: KeyRect): Boolean =
        view.glideInputEnabled &&
            !view.isT9Grid &&
            !view.inputMode.isChinese &&
            glideLetterOf(key) != null

    private fun glideLetterOf(key: KeyRect): Char? {
        if (key.key.type != KeyType.CHAR) return null
        val label = view.labelOf(key.key)
        if (label.length != 1) return null
        val ch = label[0].lowercaseChar()
        return if (ch in 'a'..'z') ch else null
    }

    private fun glideLetterAt(x: Float, y: Float): Char? =
        view.findKey(x, y)?.let(::glideLetterOf)

    private companion object {
        /** Minimum trace length as a fraction of keyboard width (~2.5 letter keys). */
        const val MIN_GLIDE_PATH_WIDTH_FRACTION = 0.22f
    }

    /** Clears any short post-release pressed-color timers (e.g. on plane switch). */
    fun clearLingeringPresses() {
        if (lingeringPressed.isEmpty()) return
        for (runnable in lingeringPressed.values) {
            view.handler.removeCallbacks(runnable)
        }
        lingeringPressed.clear()
    }

    /** Drops every tracked pointer except [keepPointerId] and [secondKeepPointerId] (-1 drops all). */
    fun clearOtherPointers(keepPointerId: Int, secondKeepPointerId: Int = -1) {
        clearLingeringPresses()
        if (keepPointerId < 0 && secondKeepPointerId < 0) {
            pressed.clear()
            pressedDownAt.clear()
            pendingText.clear()
            slideCapablePointers.clear()
            glideSessions.clear()
            swipeUpSessions.clear()
            view.swipeUpKeyId = null
            return
        }
        val kept1Key = if (keepPointerId >= 0) pressed.get(keepPointerId) else null
        val kept1DownAtIndex = if (keepPointerId >= 0) pressedDownAt.indexOfKey(keepPointerId) else -1
        val kept1DownAt = if (kept1DownAtIndex >= 0) pressedDownAt.valueAt(kept1DownAtIndex) else 0L
        val kept1Text = if (keepPointerId >= 0) pendingText.get(keepPointerId) else null
        val kept1Slide = keepPointerId >= 0 && slideCapablePointers.get(keepPointerId)

        val keepSecond = secondKeepPointerId >= 0 && secondKeepPointerId != keepPointerId
        val kept2Key = if (keepSecond) pressed.get(secondKeepPointerId) else null
        val kept2DownAtIndex = if (keepSecond) pressedDownAt.indexOfKey(secondKeepPointerId) else -1
        val kept2DownAt = if (kept2DownAtIndex >= 0) pressedDownAt.valueAt(kept2DownAtIndex) else 0L
        val kept2Text = if (keepSecond) pendingText.get(secondKeepPointerId) else null
        val kept2Slide = keepSecond && slideCapablePointers.get(secondKeepPointerId)

        pressed.clear()
        pressedDownAt.clear()
        pendingText.clear()
        slideCapablePointers.clear()
        glideSessions.keys.retainAll(setOf(keepPointerId, secondKeepPointerId))
        swipeUpSessions.keys.retainAll(setOf(keepPointerId, secondKeepPointerId))
        if (kept1Key != null) pressed.put(keepPointerId, kept1Key)
        if (kept1DownAtIndex >= 0) pressedDownAt.put(keepPointerId, kept1DownAt)
        if (kept1Text != null) pendingText.put(keepPointerId, kept1Text)
        if (kept1Slide) slideCapablePointers.put(keepPointerId, true)
        if (kept2Key != null) pressed.put(secondKeepPointerId, kept2Key)
        if (kept2DownAtIndex >= 0) pressedDownAt.put(secondKeepPointerId, kept2DownAt)
        if (kept2Text != null) pendingText.put(secondKeepPointerId, kept2Text)
        if (kept2Slide) slideCapablePointers.put(secondKeepPointerId, true)
    }

    fun isPressed(item: KeyRect): Boolean {
        val id = item.key.id
        if (id in lingeringPressed) return true
        for (i in 0 until pressed.size()) {
            if (pressed.valueAt(i).key.id == id) return true
        }
        return false
    }

    fun isPressedBy(pointerId: Int, item: KeyRect): Boolean =
        pressed.get(pointerId)?.key?.id == item.key.id

    /** Invokes [action] for each active pointer ID tracked by this coordinator; returns true if [action] short-circuited. */
    internal fun forEachActivePointer(action: (Int) -> Boolean): Boolean {
        for (i in 0 until pressed.size()) {
            if (action(pressed.keyAt(i))) return true
        }
        for (i in 0 until slideCapablePointers.size()) {
            if (slideCapablePointers.valueAt(i) && action(slideCapablePointers.keyAt(i))) return true
        }
        return false
    }

    private fun clearPointerSelection(pointerId: Int) {
        pressed.remove(pointerId)
        pressedDownAt.delete(pointerId)
        pendingText.remove(pointerId)
    }

    private fun removePointer(pointerId: Int) {
        clearPointerSelection(pointerId)
        slideCapablePointers.delete(pointerId)
    }

    private fun cancelLingeringPress(keyId: String) {
        lingeringPressed.remove(keyId)?.let(view.handler::removeCallbacks)
    }

    private fun retainPressHighlightIfNeeded(key: KeyRect, downAtMs: Long) {
        val minMs = view.tuning.animation.keyPressMinHighlightMs
        if (minMs <= 0L || downAtMs <= 0L) return
        val elapsed = (clock() - downAtMs).coerceAtLeast(0L)
        val remaining = minMs - elapsed
        if (remaining <= 0L) return
        val keyId = key.key.id
        cancelLingeringPress(keyId)
        val clear = Runnable {
            lingeringPressed.remove(keyId)
            view.invalidate()
        }
        lingeringPressed[keyId] = clear
        view.handler.postDelayed(clear, remaining)
    }

    /**
     * Routes a pointer leaving [from] onto [to] according to [GesturePolicy]:
     * - Leaving Shift enters temporary Shift slide.
     * - Leaving an isolated action key (Delete, Return, Globe) permanently
     *   cancels that touch so it neither fires nor spills into neighbouring keys.
     * - Leaving a slide-capable key (CHAR, KAOMOJI, SPACE) updates the plain
     *   slide target, allowing only CHAR/KAOMOJI/SPACE and never starting the
     *   spacebar trackpad or activating modifier/action keys.
     */
    private fun switchPressedKey(
        pointerId: Int,
        from: KeyRect,
        to: KeyRect?,
        x: Float,
        y: Float,
    ) {
        if (from.key.type == KeyType.SHIFT) {
            // Leaving Shift starts a temporary uppercase slide. Keep the Shift
            // state until release and let the Shift-slide handler process the
            // entered key identically to subsequent moves.
            view.shift.beginSlide(pointerId)
            removePointer(pointerId)
            handleShiftSlideMove(pointerId, x, y, to)
            return
        }
        if (view.isT9Grid || GesturePolicy.isIsolatedActionKey(from.key.type)) {
            if (pointerId == view.deleteRepeat.activePointerId) view.deleteRepeat.cancel()
            if (pointerId == view.languageMenu.activePointerId) view.languageMenu.cancel()
            if (pointerId == view.trackpad.activePointerId) view.trackpad.cancel()
            removePointer(pointerId)
            view.invalidate()
            return
        }
        handlePlainSlideTarget(pointerId, to, x, y)
    }

    /**
     * Updates a plain slide (originating on CHAR, KAOMOJI, or SPACE). Ignored
     * modifier/action keys and off-key areas clear the current selection while
     * keeping the pointer alive so sliding back to a valid key still works.
     */
    private fun handlePlainSlideTarget(
        pointerId: Int,
        target: KeyRect?,
        x: Float,
        y: Float,
    ) {
        if (pointerId == view.trackpad.activePointerId) {
            view.trackpad.cancel()
        }
        val type = target?.key?.type
        val spaceOwnedByOther = type == KeyType.SPACE &&
            view.trackpad.activePointerId >= 0 &&
            view.trackpad.activePointerId != pointerId
        if (target == null || type == null || !GesturePolicy.isPlainSlideTarget(type) || spaceOwnedByOther) {
            val hadSelection = pressed.get(pointerId) != null ||
                pendingText.get(pointerId) != null ||
                view.popupController.hasPreviewFor(pointerId)
            clearPointerSelection(pointerId)
            view.popupController.clearPreview(pointerId)
            if (hadSelection) view.invalidate()
            return
        }

        pendingText.remove(pointerId)
        if (type != KeyType.CHAR) {
            view.popupController.clearPreview(pointerId)
        }
        pressed.put(pointerId, target)
        pressedDownAt.put(pointerId, clock())
        cancelLingeringPress(target.key.id)
        when (type) {
            KeyType.CHAR -> pressCharKey(pointerId, target, x, notifyChord = true)
            KeyType.KAOMOJI,
            KeyType.SPACE,
            -> Unit // Kaomoji and Space show cap press feedback without a callout bubble.
            else -> Unit
        }
        view.invalidate()
    }

    private fun pressCharKey(
        pointerId: Int,
        key: KeyRect,
        x: Float,
        notifyChord: Boolean,
    ) {
        pendingText.put(pointerId, view.labelOf(key.key))
        if (notifyChord) view.shift.onChordKeyDown()
        view.previewCharKey(pointerId, key, x)
    }

    private fun cancelShiftSlide(pointerId: Int) {
        removePointer(pointerId)
        if (view.popupController.ownsCallout(pointerId)) {
            view.popupController.dismissCallout()
        }
        view.shift.restoreAfterSlide()
        view.invalidate()
    }

    /**
     * Handles a pointer that currently owns an accent menu. Returns true when
     * dragging far enough below the key cancelled the press.
     */
    private fun handleAccentMove(pointerId: Int, x: Float, y: Float): Boolean {
        if (view.popupController.isAccentCancelled(x, y)) {
            removePointer(pointerId)
            view.popupController.dismiss()
            view.invalidate()
            return true
        }
        view.popupController.onAccentHorizontalMove(
            x = x,
            slopPx = view.moveSlopPx,
        )
        return false
    }

    private fun cleanupSecondaryPointer(pointerId: Int, releaseShiftHold: Boolean) {
        removePointer(pointerId)
        if (pointerId == view.shift.holdPointerId) {
            if (releaseShiftHold) view.shift.onShiftUp() else view.shift.cancelHold()
        } else if (pointerId == view.shift.slidePointerId) {
            view.shift.restoreAfterSlide()
        }
        if (pointerId == view.planeSwitch.activePointerId) view.planeSwitch.cancel(revert = true)
        if (pointerId == view.deleteRepeat.activePointerId) view.deleteRepeat.cancel()
        if (pointerId == view.trackpad.activePointerId) view.trackpad.cancel()
        view.invalidate()
    }

    private fun handleShiftSlideMove(
        pointerId: Int,
        x: Float,
        y: Float,
        target: KeyRect? = view.findKey(x, y),
    ) {
        val current = pressed.get(pointerId)
        val type = target?.key?.type
        if (target != null && type != null && GesturePolicy.isShiftSlideTarget(type)) {
            if (current?.key?.id != target.key.id) {
                pressed.put(pointerId, target)
                if (type == KeyType.CHAR) {
                    pressCharKey(pointerId, target, x, notifyChord = false)
                } else {
                    pendingText.remove(pointerId)
                    view.popupController.clearPreview(pointerId)
                }
                view.invalidate()
            } else {
                // Keep the latest KeyRect instance in case rebuild() ran mid-slide.
                pressed.put(pointerId, target)
            }
            return
        }
        // Other blacklisted/non-character keys are not activated while moving;
        // the gesture stays alive so returning to a letter or space still works.
        if (current != null ||
            pendingText.get(pointerId) != null ||
            view.popupController.hasPreviewFor(pointerId)
        ) {
            removePointer(pointerId)
            view.popupController.clearPreview(pointerId)
            view.invalidate()
        }
    }
}
