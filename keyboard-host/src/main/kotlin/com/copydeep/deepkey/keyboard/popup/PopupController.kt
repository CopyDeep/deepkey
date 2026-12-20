package com.copydeep.deepkey.keyboard.popup

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.copydeep.deepkey.core.model.AccentRow
import com.copydeep.deepkey.core.model.Plane
import com.copydeep.deepkey.core.model.ShiftState
import com.copydeep.deepkey.keyboard.KeyRect
import com.copydeep.deepkey.keyboard.KeyboardMetrics
import com.copydeep.deepkey.keyboard.core.DelayedTimer
import com.copydeep.deepkey.keyboard.core.FeedbackEvent
import com.copydeep.deepkey.keyboard.overlay.SharedOverlayHost
import com.copydeep.deepkey.keyboard.render.KeyLabels
import com.copydeep.deepkey.keyboard.theme.KeyboardTheme
import com.copydeep.deepkey.keyboard.tuning.KeyboardTuning
import com.copydeep.deepkey.keyboard.tuning.ResolvedCancelThresholds
import kotlin.math.abs

/**
 * Pure QWERTY key callout and long-press accent menu state machine backed by
 * [SharedOverlayHost]. Owns callout handover/min-display timing and accent
 * pointer tracking, with zero coupling to T9 or any other pack overlay.
 */
class PopupController(
    private val overlayHost: SharedOverlayHost,
    private val tuning: KeyboardTuning,
    private val feedback: (FeedbackEvent) -> Unit,
    private val invalidate: () -> Unit,
    private val isKeyStillPressed: (pointerId: Int, key: KeyRect) -> Boolean,
    private val canOpenAccent: () -> Boolean = { true },
    private val onAccentOpened: (pointerId: Int) -> Unit = {},
    private val resolveCurrentKey: (keyId: String) -> KeyRect? = { null },
    private val currentMetrics: () -> KeyboardMetrics? = { null },
    private val currentTheme: () -> KeyboardTheme? = { null },
    handler: Handler = Handler(Looper.getMainLooper()),
    private val clock: () -> Long = SystemClock::uptimeMillis,
) {

    private data class QueuedCallout(
        val pointerId: Int,
        val key: KeyRect,
        val label: String,
        val metrics: KeyboardMetrics,
        val theme: KeyboardTheme,
        var released: Boolean = false,
    )

    private var popupInstance: KeyboardPopup? = null
    private fun requirePopup(): KeyboardPopup =
        popupInstance ?: KeyboardPopup(overlayHost, tuning).also { popupInstance = it }

    private val accentTimer = DelayedTimer(handler)
    private val calloutDismissTimer = DelayedTimer(handler)
    private val onOverlayPreempted: () -> Unit = ::clearStateWithoutDismissingWindow

    var calloutKey: KeyRect? = null
        private set

    private var calloutPointer = -1
    private var calloutShownAtMs = 0L
    private var queuedCallout: QueuedCallout? = null

    var accentActive = false
        private set

    private var accentPointer = -1

    var accentKey: KeyRect? = null
        private set

    private var accentOptions: List<String> = emptyList()
    private var accentSelected = 0
    private var accentGeometry: AccentGeometry? = null
    private var accentPressX = 0f
    private var accentKeyBottom = 0f
    private var accentDragUnlocked = false
    private var accentCancelThresholds = ResolvedCancelThresholds()
    private var accentPendingPointer = -1
    private var accentPendingX = 0f

    fun previewKey(
        pointerId: Int,
        key: KeyRect,
        pressX: Float,
        plane: Plane,
        shiftState: ShiftState,
        metrics: KeyboardMetrics,
        theme: KeyboardTheme,
    ) {
        if (accentActive && pointerId != accentPointer) return
        if (accentActive) {
            cancelAccent()
        } else {
            cancelPendingAccent()
        }
        val label = KeyLabels.labelOf(key.key, plane, shiftState)
        val row = key.key.accentRows[label]
        if (row != null) {
            scheduleAccent(pointerId, key, row, pressX, metrics, theme)
        }

        val currentKey = calloutKey
        val samePointerSlide = pointerId == calloutPointer
        val handoverMinMs = tuning.animation.calloutHandoverMinMs
        if (currentKey != null &&
            !samePointerSlide &&
            currentKey.key.id != key.key.id &&
            handoverMinMs > 0L
        ) {
            val elapsed = (clock() - calloutShownAtMs).coerceAtLeast(0L)
            val remaining = handoverMinMs - elapsed
            if (remaining > 0L) {
                queuedCallout = QueuedCallout(
                    pointerId = pointerId,
                    key = key,
                    label = label,
                    metrics = metrics,
                    theme = theme,
                )
                calloutDismissTimer.schedule(remaining) {
                    promoteQueuedOrDismiss()
                }
                invalidate()
                return
            }
        }

        showCalloutNow(pointerId, key, label, metrics, theme)
    }

    fun clearPreview(pointerId: Int) {
        if (accentPendingPointer == pointerId) {
            cancelPendingAccent()
        }
        if (accentActive && accentPointer == pointerId) {
            cancelAccent()
        }
        if (queuedCallout?.pointerId == pointerId) {
            queuedCallout = null
            if (calloutPointer < 0 && calloutKey != null) {
                val remaining = tuning.animation.calloutMinDisplayMs -
                    (clock() - calloutShownAtMs).coerceAtLeast(0L)
                if (remaining <= 0L) {
                    dismissCallout()
                } else {
                    calloutDismissTimer.schedule(remaining) { promoteQueuedOrDismiss() }
                }
            } else {
                calloutDismissTimer.cancel()
            }
            return
        }
        if (calloutPointer == pointerId) {
            if (queuedCallout != null) {
                promoteQueuedOrDismiss()
            } else {
                dismissCallout()
            }
        }
    }

    fun releaseCallout(pointerId: Int) {
        if (accentPendingPointer == pointerId) {
            cancelPendingAccent()
        }
        val queued = queuedCallout
        if (queued != null && queued.pointerId == pointerId) {
            queued.released = true
            return
        }
        if (calloutPointer != pointerId) return
        calloutPointer = -1
        if (queuedCallout != null) {
            return
        }
        val minMs = tuning.animation.calloutMinDisplayMs
        val elapsed = (clock() - calloutShownAtMs).coerceAtLeast(0L)
        val remaining = minMs - elapsed
        if (remaining <= 0L) {
            dismissCallout()
            return
        }
        calloutDismissTimer.schedule(remaining) {
            promoteQueuedOrDismiss()
        }
    }

    fun dismissPendingCallout() {
        cancelPendingAccent()
        queuedCallout = null
        if (calloutKey != null && calloutPointer < 0) {
            dismissCallout()
        } else {
            calloutDismissTimer.cancel()
        }
    }

    fun dismissCallout() {
        calloutDismissTimer.cancel()
        queuedCallout = null
        calloutKey = null
        calloutPointer = -1
        if (!accentActive) {
            popupInstance?.dismiss()
        }
        invalidate()
    }

    private fun showCalloutNow(
        pointerId: Int,
        key: KeyRect,
        label: String,
        metrics: KeyboardMetrics,
        theme: KeyboardTheme,
    ) {
        calloutDismissTimer.cancel()
        queuedCallout = null
        calloutKey = key
        calloutPointer = pointerId
        calloutShownAtMs = clock()
        val shown = requirePopup().showCallout(
            rect = key.rect,
            label = label,
            hostWidth = overlayHost.hostWidthPx,
            theme = theme,
            metrics = metrics,
            onPreempted = onOverlayPreempted,
        )
        if (!shown && overlayHost.isHostAttached) {
            calloutKey = null
            calloutPointer = -1
        }
        invalidate()
    }

    private fun promoteQueuedOrDismiss() {
        calloutDismissTimer.cancel()
        val queued = queuedCallout
        if (queued == null) {
            dismissCallout()
            return
        }
        queuedCallout = null
        val liveKey = resolveCurrentKey(queued.key.key.id) ?: queued.key
        val liveMetrics = currentMetrics() ?: queued.metrics
        val liveTheme = currentTheme() ?: queued.theme
        val stillHeld = !queued.released && isKeyStillPressed(queued.pointerId, liveKey)
        calloutKey = liveKey
        calloutPointer = if (stillHeld) queued.pointerId else -1
        calloutShownAtMs = clock()
        val shown = requirePopup().showCallout(
            rect = liveKey.rect,
            label = queued.label,
            hostWidth = overlayHost.hostWidthPx,
            theme = liveTheme,
            metrics = liveMetrics,
            onPreempted = onOverlayPreempted,
        )
        if (!shown && overlayHost.isHostAttached) {
            calloutKey = null
            calloutPointer = -1
            invalidate()
            return
        }
        invalidate()
        if (!stillHeld) {
            val minMs = tuning.animation.calloutMinDisplayMs
            if (minMs <= 0L) {
                dismissCallout()
            } else {
                calloutDismissTimer.schedule(minMs) {
                    promoteQueuedOrDismiss()
                }
            }
        }
    }

    fun updatePendingAccentX(pointerId: Int, x: Float) {
        if (accentPendingPointer == pointerId && x.isFinite()) {
            accentPendingX = x
        }
    }

    private fun scheduleAccent(
        pointerId: Int,
        key: KeyRect,
        row: AccentRow,
        pressX: Float,
        metrics: KeyboardMetrics,
        theme: KeyboardTheme,
    ) {
        cancelPendingAccent()
        accentPendingPointer = pointerId
        accentPendingX = pressX
        accentTimer.schedule(tuning.gestures.longPressMs) {
            accentPendingPointer = -1
            val liveKey = resolveCurrentKey(key.key.id) ?: key
            if (!isKeyStillPressed(pointerId, liveKey)) return@schedule
            if (!canOpenAccent()) return@schedule
            val options = buildList {
                addAll(row.left)
                add(row.anchor)
                addAll(row.right)
            }
            if (options.size <= 1) return@schedule
            val selectedIndex = row.left.size
            val liveMetrics = currentMetrics() ?: metrics
            val liveTheme = currentTheme() ?: theme

            calloutDismissTimer.cancel()
            queuedCallout = null
            calloutKey = null
            calloutPointer = -1

            val geometry = PopupGeometry.computeAccentGeometry(
                liveKey.rect,
                overlayHost.hostWidthPx,
                options.size,
                selectedIndex,
                liveMetrics,
            )

            val shown = requirePopup().morphToAccents(
                keyRect = liveKey.rect,
                geometry = geometry,
                accents = options,
                selected = selectedIndex,
                theme = liveTheme,
                metrics = liveMetrics,
                showWidthBadge = row.showWidthBadge,
                onPreempted = onOverlayPreempted,
            )
            if (!shown && overlayHost.isHostAttached) {
                clearAccentStateOnly()
                invalidate()
                return@schedule
            }

            accentActive = true
            accentPointer = pointerId
            accentKey = liveKey
            accentOptions = options
            accentSelected = selectedIndex
            accentGeometry = geometry
            accentPressX = accentPendingX
            accentKeyBottom = liveKey.rect.bottom
            accentDragUnlocked = false
            accentCancelThresholds = tuning.gestures.accentCancel.resolve(
                landscape = liveMetrics.isLandscape,
                keyWidthPx = liveKey.rect.width(),
                keyHeightPx = liveKey.rect.height(),
                visualPtPx = liveMetrics.appearance.visualPtPx,
                contentWidthPx = liveMetrics.contentWidthPx,
            )
            onAccentOpened(pointerId)
            feedback(FeedbackEvent.LONG_PRESS_OPEN)
            invalidate()
        }
    }

    fun onAccentHorizontalMove(x: Float, slopPx: Float) {
        if (!accentActive) return
        if (!accentDragUnlocked && abs(x - accentPressX) >= slopPx) {
            accentDragUnlocked = true
        }
        if (accentDragUnlocked) {
            updateAccentSelection(x)
        }
    }

    fun updateAccentSelection(x: Float) {
        val g = accentGeometry ?: return
        if (!accentActive || accentOptions.isEmpty()) return
        val index = g.indexAt(x, accentOptions.size)
        if (index != accentSelected) {
            accentSelected = index
            requirePopup().updateAccentSelection(index)
            feedback(FeedbackEvent.SELECTION_TICK)
        }
    }

    private fun cancelPendingAccent() {
        accentTimer.cancel()
        accentPendingPointer = -1
    }

    fun cancelAccent() {
        cancelPendingAccent()
        if (accentActive) popupInstance?.dismiss()
        clearAccentStateOnly()
    }

    private fun clearAccentStateOnly() {
        accentActive = false
        accentPointer = -1
        accentKey = null
        accentOptions = emptyList()
        accentSelected = 0
        accentGeometry = null
        accentKeyBottom = 0f
        accentDragUnlocked = false
        accentCancelThresholds = ResolvedCancelThresholds()
    }

    private fun clearStateWithoutDismissingWindow() {
        val hadVisibleState = calloutKey != null || accentActive || accentKey != null
        calloutDismissTimer.cancel()
        queuedCallout = null
        calloutKey = null
        calloutPointer = -1
        cancelPendingAccent()
        clearAccentStateOnly()
        if (hadVisibleState) invalidate()
    }

    fun dismiss() {
        calloutDismissTimer.cancel()
        queuedCallout = null
        cancelAccent()
        calloutKey = null
        calloutPointer = -1
        popupInstance?.dismiss()
        invalidate()
    }

    fun ownsCallout(pointerId: Int): Boolean =
        pointerId == calloutPointer || queuedCallout?.pointerId == pointerId

    fun hasPreviewFor(pointerId: Int): Boolean =
        ownsCallout(pointerId) || accentPendingPointer == pointerId || isAccentActiveFor(pointerId)

    fun isAccentActiveFor(pointerId: Int): Boolean =
        accentActive && pointerId == accentPointer

    /** Text to commit when the accent finger lifts; [fallback] is the key label. */
    fun accentCommitText(fallback: String): String =
        accentOptions.getOrNull(accentSelected) ?: fallback

    fun isAccentCancelled(x: Float, y: Float): Boolean =
        accentActive && accentCancelThresholds.isExceeded(overflowDown = y - accentKeyBottom)
}
